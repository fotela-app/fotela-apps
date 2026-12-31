package app.fotela.android.ui.viewer

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fotela.android.app
import app.fotela.android.R
import app.fotela.android.data.PhonePhoto
import app.fotela.android.data.PhonePhotos
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.colours
import app.fotela.android.ui.photos.Dates
import app.fotela.sync.OriginalsRefused
import app.fotela.sync.SyncChoice
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the viewer knows of sync: whether this phone is logged in, what it chose, what the log says is sent. */
class PhoneSync(val loggedIn: Boolean, val choice: SyncChoice?, val onServer: Set<String>)

/** Why the server is not known to have a photo. */
sealed interface NotOnServer {
    data object SyncOff : NotOnServer
    data class Folder(val name: String) : NotOnServer
    data class Before(val since: Instant) : NotOnServer
    data object Waiting : NotOnServer
}

/** Null when the log has the photo. */
fun notOnServer(photo: PhonePhoto, sync: PhoneSync): NotOnServer? {
    if (photo.file.key in sync.onServer) return null
    val choice = sync.choice
    return when {
        !sync.loggedIn || choice == null -> NotOnServer.SyncOff
        photo.file.folder !in choice.folders -> NotOnServer.Folder(photo.folderName)
        !choice.everything && photo.file.taken <= choice.since -> NotOnServer.Before(choice.since)
        else -> NotOnServer.Waiting
    }
}

/** What a photo's own file says about it, besides what the MediaStore has: camera, offset of its time, place. */
data class PhoneFacts(val make: String?, val model: String?, val offsetMinutes: Int?, val place: Place?) {
    data class Place(val latitude: Double, val longitude: Double)

    companion object {
        val NONE = PhoneFacts(null, null, null, null)

        /** Off the main thread; a photo only, and anything that cannot be read leaves its part out. */
        suspend fun read(context: Context, source: PhonePhotos, photo: PhonePhoto): PhoneFacts = withContext(Dispatchers.IO) {
            if (photo.video) return@withContext NONE
            try {
                val exif = openOriginal(context, source, photo).use { ExifInterface(it) }
                val place = if (source.givesLocations()) exif.latLong?.let { Place(it[0], it[1]) } else null
                PhoneFacts(
                    make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()?.takeIf { it.isNotEmpty() },
                    model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() },
                    offsetMinutes = exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)?.let(::offsetMinutes),
                    place = place,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                NONE
            } catch (_: RuntimeException) {
                NONE
            }
        }

        /** "+01:00" or "-03:30" in minutes; null for anything else. */
        fun offsetMinutes(text: String): Int? {
            val sign = text.firstOrNull()?.takeIf { it == '+' || it == '-' } ?: return null
            val parts = text.drop(1).split(':')
            if (parts.size != 2) return null
            val hours = parts[0].toIntOrNull() ?: return null
            val minutes = parts[1].toIntOrNull() ?: return null
            if (hours !in 0..14 || minutes !in 0..59) return null
            return (if (sign == '-') -1 else 1) * (hours * 60 + minutes)
        }

        /** The make is not said twice: "Google" and "Pixel 9" give "Google Pixel 9", "Canon" and "Canon EOS R5" give the second. */
        fun camera(make: String?, model: String?): String = when {
            make == null -> model.orEmpty()
            model == null -> make
            model.startsWith(make, ignoreCase = true) -> model
            else -> "$make $model"
        }
    }
}

/** The file's own bytes; where Android keeps the location from the app, the file as it gives it out. */
private fun openOriginal(context: Context, source: PhonePhotos, photo: PhonePhoto): InputStream = try {
    source.open(photo.file)
} catch (_: OriginalsRefused) {
    context.contentResolver.openInputStream(photo.uri) ?: throw IOException("the photo did not open")
}

/** A photo that holds a short video at the end of its file. */
object MotionPhoto {
    /** How many bytes at the end of a file of [fileLength] are the video, or null when its XMP says there is none. */
    fun videoLength(xmp: String, fileLength: Long): Long? {
        val length = when {
            Regex("""MotionPhoto\s*=\s*["']1["']""").containsMatchIn(xmp) ->
                Regex("""<[\w]+:Item\b[^>]*>""").findAll(xmp).map { it.value }
                    .firstOrNull { Regex("""Semantic\s*=\s*["']MotionPhoto["']""").containsMatchIn(it) }
                    ?.let { Regex("""Length\s*=\s*["'](\d+)["']""").find(it)?.groupValues?.get(1)?.toLongOrNull() }
            Regex("""MicroVideo\s*=\s*["']1["']""").containsMatchIn(xmp) ->
                Regex("""MicroVideoOffset\s*=\s*["'](\d+)["']""").find(xmp)?.groupValues?.get(1)?.toLongOrNull()
            else -> null
        }
        return length?.takeIf { it in 1 until fileLength }
    }

    /** Off the main thread; null for anything that cannot be read. */
    suspend fun find(context: Context, source: PhonePhotos, photo: PhonePhoto): Long? = withContext(Dispatchers.IO) {
        if (photo.video) return@withContext null
        try {
            val xmp = openOriginal(context, source, photo).use { ExifInterface(it).getAttribute(ExifInterface.TAG_XMP) }
            xmp?.let { videoLength(it, photo.bytes) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    /** The video at the end of the photo, in a file of the app's cache; null when it is not an MP4 or cannot be read. */
    suspend fun extract(context: Context, source: PhonePhotos, photo: PhonePhoto, length: Long): Uri? = withContext(Dispatchers.IO) {
        try {
            val folder = File(context.cacheDir, "motion").apply { mkdirs() }
            folder.listFiles()?.forEach { it.delete() }
            val target = File(folder, "clip.mp4")
            openOriginal(context, source, photo).use { input ->
                var left = photo.bytes - length
                while (left > 0) {
                    val skipped = input.skip(left)
                    if (skipped <= 0) throw IOException("the photo ended early")
                    left -= skipped
                }
                target.outputStream().use { input.copyTo(it) }
            }
            val head = ByteArray(8)
            val read = target.inputStream().use { it.read(head) }
            if (read == 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp") target.toUri() else null
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }
}

/** What opens when the share button is pressed: the photo's own address, to be read by whoever takes it. */
fun shareIntent(photo: PhonePhoto): Intent = Intent(Intent.ACTION_SEND).apply {
    type = photo.mime
    putExtra(Intent.EXTRA_STREAM, photo.uri)
    // The chooser passes the permission on to the app chosen only for what the clip holds.
    clipData = ClipData.newRawUri(null, photo.uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

private fun mapsIntent(place: PhoneFacts.Place) = Intent(Intent.ACTION_VIEW, "geo:${place.latitude},${place.longitude}?q=${place.latitude},${place.longitude}".toUri())

@Composable
private fun rememberDates(): Dates {
    val context = LocalContext.current
    return remember(context) { Dates(context) }
}

/** The viewer as the person's logged in state and sync choice make it. */
@Composable
fun PhoneViewerScreen(photos: List<PhonePhoto>, start: String, onClose: () -> Unit) {
    val app = LocalContext.current.app
    val settings by app.store.settings.collectAsStateWithLifecycle()
    val status by app.sync.status.collectAsStateWithLifecycle()
    val who by app.session.who.collectAsStateWithLifecycle()
    val sync = PhoneSync(who?.let { it.server != null && !it.needsLogin } == true, settings.choice, status.onServer)
    val context = LocalContext.current
    PhoneViewer(photos, start, onClose, sync, app.photos) { context.startActivity(Intent.createChooser(it, null)) }
}

/** [share] is given the intent to send the photo with. */
@Composable
fun PhoneViewer(
    photos: List<PhonePhoto>,
    start: String,
    onClose: () -> Unit,
    sync: PhoneSync,
    source: PhonePhotos,
    share: (Intent) -> Unit,
) {
    if (photos.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    FotelaTheme(isDark = true) {
        val pager = rememberPagerState(photos.indexOfFirst { it.file.asset == start }.coerceAtLeast(0)) { photos.size }
        var chrome by rememberSaveable { mutableStateOf(true) }
        var details by remember { mutableStateOf<PhonePhoto?>(null) }
        val screenReader = rememberScreenReaderOn()
        val bars = chrome || screenReader
        val current = photos[pager.currentPage.coerceIn(photos.indices)]
        val dates = rememberDates()
        val taken = current.file.taken.atZone(dates.zone)
        BackHandler(onBack = onClose)
        LightBarIcons()
        Box(Modifier.fillMaxSize().background(Stage)) {
            ViewerPager(pager, key = { photos[it].file.asset }) { index ->
                val photo = photos[index]
                val active = pager.currentPage == index
                if (photo.video) {
                    VideoPage(photo, active, bars, index, { chrome = !chrome }, onClose)
                } else {
                    PhotoPage(photo, active, bars, index, source, { chrome = !chrome }, onClose)
                }
            }
            AnimatedVisibility(bars, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
                ViewerTopBar(dates.day(taken.toLocalDate()), dates.time(taken), onClose)
            }
            AnimatedVisibility(bars, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                ViewerBottomBar(
                    listOf(
                        ViewerAction(Icons.Share, stringResource(R.string.viewer_share)) { share(shareIntent(current)) },
                        ViewerAction(Icons.Info, stringResource(R.string.viewer_details)) { details = current },
                    ),
                )
            }
        }
        details?.let { PhoneDetails(it, notOnServer(it, sync), source) { details = null } }
    }
}

private fun aspectOf(photo: PhonePhoto) = if (photo.width > 0 && photo.height > 0) photo.width.toFloat() / photo.height else 0f

@Composable
private fun PhotoPage(
    photo: PhonePhoto,
    active: Boolean,
    bars: Boolean,
    index: Int,
    source: PhonePhotos,
    onTap: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val zoom = remember { ZoomState() }
    var shown by remember { mutableStateOf(false) }
    var motion by remember { mutableStateOf<Long?>(null) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(shown, active) {
        if (shown && active && motion == null) motion = MotionPhoto.find(context, source, photo)
    }
    LaunchedEffect(active) { if (!active) playing = false }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playing = false }
    val length = motion
    // Read out for as long as playing is wanted: a finger lifted before the clip is ready starts nothing.
    val clip by produceState<Uri?>(null, playing) {
        value = null
        if (!playing || length == null) return@produceState
        value = MotionPhoto.extract(context, source, photo, length)
        if (value == null) playing = false
    }
    val dates = rememberDates()
    val day = dates.day(dates.dayOf(photo.file.taken))
    Box(Modifier.fillMaxSize().testTag("page-$index")) {
        ZoomableImage(
            data = photo.uri, thumbnail = photo, aspect = aspectOf(photo),
            description = stringResource(R.string.viewer_photo_description, day),
            state = zoom, onTap = onTap, onPulledDown = onClose, onShown = { shown = true },
            onHold = if (length == null) null else ({ playing = it }),
        )
        if (playing) clip?.let { PlayingVideo(it, aspectOf(photo), mute = true, controls = false, onEnded = { playing = false }) }
        if (length != null && !playing) MotionPill(bars) { playing = true }
    }
}

/** The "Motion" button at the foot of a Live Photo, above the bottom bar while there is one. */
@Composable
fun BoxScope.MotionPill(bars: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.viewer_motion)
    val description = stringResource(R.string.viewer_motion_description)
    Box(
        Modifier.align(Alignment.BottomStart)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 8.dp, bottom = if (bars) 88.dp else 8.dp)
            .defaultMinSize(48.dp, 48.dp)
            .clickable(onClickLabel = description, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.heightIn(min = 28.dp).background(Stage.copy(alpha = 0.6f), RoundedCornerShape(14.dp)).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Motion, contentDescription = null, Modifier.size(16.dp), tint = OnStage)
            Text(label, color = OnStage, style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium))
        }
    }
}

@Composable
private fun VideoPage(photo: PhonePhoto, active: Boolean, bars: Boolean, index: Int, onTap: () -> Unit, onClose: () -> Unit) {
    val dates = rememberDates()
    val pull = remember { ZoomState() }
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(active) { if (!active) started = false }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { started = false }
    val stopped = stringResource(R.string.viewer_stopped)
    val description = stringResource(R.string.viewer_video_description, dates.day(dates.dayOf(photo.file.taken)))
    BoxWithConstraints(
        Modifier.fillMaxSize().testTag("page-$index")
            .semantics { if (!started) stateDescription = stopped },
    ) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        Zoomable(pull, aspectOf(photo), onTap, onClose, zooms = false) {
            VideoStill(photo.uri, width, height, description, if (started) null else ({ started = true }))
            if (started) PlayingVideo(photo.uri, aspectOf(photo), mute = false, controls = bars)
        }
    }
}

@Composable
private fun NoteRow(text: String) = Row(
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 24.dp, top = 8.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Icon(Icons.CloudOff, contentDescription = null, tint = colours.muted)
    Text(text, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
}

private fun offsetText(minutes: Int): String {
    val total = abs(minutes)
    val sign = if (minutes < 0) "-" else "+"
    return if (total % 60 == 0) "UTC$sign${total / 60}" else "UTC$sign${total / 60}:${String.format(Locale.ROOT, "%02d", total % 60)}"
}

/** What the phone knows about [photo]: the same on every Android, whether or not sync is set up. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneDetails(photo: PhonePhoto, note: NotOnServer?, source: PhonePhotos, onClose: () -> Unit) {
    val context = LocalContext.current
    val dates = rememberDates()
    val facts by produceState<PhoneFacts?>(null, photo.file.asset) { value = PhoneFacts.read(context, source, photo) }
    FotelaTheme(isDark = true) {
        ModalBottomSheet(onClose, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
            Column(Modifier.verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.navigationBars)) {
                when (note) {
                    null -> {}
                    NotOnServer.SyncOff -> NoteRow(stringResource(R.string.viewer_note_sync_off))
                    is NotOnServer.Folder -> NoteRow(stringResource(R.string.viewer_note_folder, note.name))
                    is NotOnServer.Before -> NoteRow(stringResource(R.string.viewer_note_before, dates.short(dates.dayOf(note.since))))
                    NotOnServer.Waiting -> NoteRow(stringResource(R.string.viewer_note_waiting))
                }
                val known = facts
                if (known != null) DetailRows(photo, known)
            }
        }
    }
}

@Composable
private fun DetailRows(photo: PhonePhoto, facts: PhoneFacts) {
    val context = LocalContext.current
    val dates = rememberDates()
    val offset = facts.offsetMinutes
    val at = photo.file.taken.atZone(offset?.let { ZoneOffset.ofTotalSeconds(it * 60) } ?: dates.zone)
    ListRow(
        dates.full(at),
        icon = Icons.Calendar,
        detail = if (offset != null) stringResource(R.string.viewer_offset_taken, offsetText(offset)) else stringResource(R.string.viewer_phone_zone),
    )
    val camera = PhoneFacts.camera(facts.make, facts.model)
    if (camera.isNotEmpty()) ListRow(camera, icon = Icons.Camera)
    val parts = buildList {
        if (photo.width > 0 && photo.height > 0) add(stringResource(R.string.viewer_size, photo.width, photo.height))
        add(Formatter.formatShortFileSize(context, photo.bytes))
        photo.durationMs?.let { add(clock(it)) }
    }
    ListRow(photo.file.name, icon = Icons.File, detail = parts.joinToString(" · "))
    facts.place?.let { PlaceRow(it.latitude, it.longitude) }
}

/** Where a picture was taken as degrees, with "Open in Maps" when an app takes it. */
@Composable
fun PlaceRow(latitude: Double, longitude: Double) {
    val context = LocalContext.current
    val place = PhoneFacts.Place(latitude, longitude)
    val north = stringResource(if (latitude < 0) R.string.viewer_south else R.string.viewer_north)
    val east = stringResource(if (longitude < 0) R.string.viewer_west else R.string.viewer_east)
    val text = stringResource(
        R.string.viewer_place,
        stringResource(R.string.viewer_degrees, String.format(Locale.ROOT, "%.4f", abs(latitude)), north),
        stringResource(R.string.viewer_degrees, String.format(Locale.ROOT, "%.4f", abs(longitude)), east),
    )
    val maps = remember(latitude, longitude) { mapsIntent(place) }
    val takesIt = remember(latitude, longitude) { context.packageManager.queryIntentActivities(maps, 0).isNotEmpty() }
    ListRow(text, icon = Icons.Place) {
        if (takesIt) TextButton({ context.startActivity(maps) }) { Text(stringResource(R.string.viewer_open_maps)) }
    }
}
