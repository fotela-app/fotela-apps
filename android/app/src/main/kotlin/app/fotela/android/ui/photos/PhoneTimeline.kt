package app.fotela.android.ui.photos

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.PhonePhoto
import app.fotela.android.data.PhonePhotos
import app.fotela.android.ui.Icons
import app.fotela.android.ui.colours
import app.fotela.sync.PhoneFile
import app.fotela.sync.PhotoAccess
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The phone's photos with their layout for one width; [layout]'s cells index into [items]. */
@Immutable
class Laid(val items: List<PhonePhoto>, val layout: TimelineLayout)

/**
 * The phone's photos for the screen: read off the main thread, laid out once for each list and
 * width, and read again when the phone's photos change. It outlives the screen, so what was
 * scrolled to is still there when a photo is closed, another tab is left, or the phone is turned.
 */
class PhoneTimelineModel(private val read: suspend () -> List<PhonePhoto>, private val changes: Flow<Unit>) : ViewModel() {
    constructor(photos: PhonePhotos) : this(photos::photos, photos.changes)

    /** A list that does not change, for tests of layout and speed. */
    constructor(items: List<PhonePhoto>) : this({ items }, emptyFlow())

    val dates = Dates()
    private val items = MutableStateFlow<List<PhonePhoto>?>(null)
    private val width = MutableStateFlow(0.0)

    /** The old rows stay until the new ones are ready, so that a list read again does not jump. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val laid: StateFlow<Laid?> = combine(items, width) { list, w -> list to w }
        .mapLatest { (list, w) ->
            if (list == null || w <= 0.0) null
            else withContext(Dispatchers.Default) {
                val entries = timelineEntries(list, w, dates, { dates.dayOf(it.file.taken) }, { aspect(it) })
                Laid(list, timelineLayout(w, entries, dates))
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val place = ListPlace()

    /** The width of the list, in dp. */
    fun setWidth(dp: Double) {
        width.value = dp
    }

    /** Reads the photos now and whenever they change; goes on until cancelled. */
    suspend fun follow() {
        reload()
        changes.collectLatest { reload() }
    }

    private suspend fun reload() {
        try {
            items.value = read()
        } catch (e: IOException) {
            // What was shown stays, and the next change reads again.
            Log.w("PhoneTimeline", "the phone's photos could not be read", e)
        }
    }

    private fun aspect(photo: PhonePhoto) = if (photo.width > 0 && photo.height > 0) photo.width.toDouble() / photo.height else null
}

/** The Photos tab of the phone's own photos. */
@Composable
fun PhoneTimelineScreen(
    /** Given all the photos shown, to go on to from the one tapped. */
    onOpen: (List<PhonePhoto>, PhonePhoto) -> Unit,
    /** Null while there is nothing but this phone to choose. */
    onSource: (() -> Unit)?,
    onSetUp: () -> Unit,
    onSync: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    val model = viewModel { PhoneTimelineModel(app.photos) }
    val permission by app.permission.state.collectAsStateWithLifecycle()
    val part = rememberSyncPart()
    val asking = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { app.permission.answered() }
    PhoneTimeline(
        model, permission.access, part, SingletonImageLoader.get(context),
        ask = { asking.launch(PhonePhotos.toAsk()) },
        openSettings = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) },
        onOpen = { photo -> model.laid.value?.let { onOpen(it.items, photo) } }, onSource = onSource, onSetUp = onSetUp, onSync = onSync,
    )
}

/** The screen for what the phone and sync say; [PhoneTimelineScreen] fills it in from the app. */
@Composable
fun PhoneTimeline(
    model: PhoneTimelineModel,
    access: PhotoAccess,
    sync: SyncPart,
    imageLoader: ImageLoader,
    ask: () -> Unit,
    openSettings: () -> Unit,
    onOpen: (PhonePhoto) -> Unit,
    onSource: (() -> Unit)?,
    onSetUp: () -> Unit,
    onSync: () -> Unit,
) {
    val readable = access == PhotoAccess.All || access == PhotoAccess.Some
    // Keyed by the access, so that more photos allowed are read at once.
    LaunchedEffect(access) { if (readable) model.follow() }
    val laid by model.laid.collectAsStateWithLifecycle()
    val shown = laid.takeIf { readable }
    val subtitle = when {
        access == PhotoAccess.NotAsked -> stringResource(R.string.timeline_not_shown_yet)
        access == PhotoAccess.None -> stringResource(R.string.timeline_no_access)
        shown == null -> ""
        shown.items.isEmpty() -> stringResource(R.string.timeline_no_items)
        else -> pluralStringResource(R.plurals.timeline_items, shown.items.size, shown.items.size)
    }
    Column(Modifier.fillMaxSize().background(colours.bg)) {
        TimelineTopBar(stringResource(R.string.timeline_source), subtitle, sync, onSource, onSetUp, onSync)
        if (access == PhotoAccess.Some) SomeBanner(ask)
        when {
            access == PhotoAccess.NotAsked -> Explain(
                stringResource(R.string.timeline_ask_title), stringResource(R.string.timeline_ask_detail),
            ) { Button(ask) { Text(stringResource(R.string.timeline_ask_action)) } }
            access == PhotoAccess.None -> Explain(
                stringResource(R.string.timeline_refused_title), stringResource(R.string.timeline_refused_detail),
            ) { FilledTonalButton(openSettings) { Text(stringResource(R.string.timeline_refused_action)) } }
            else -> Body(model, shown, sync, imageLoader, onOpen)
        }
    }
}

@Composable
private fun Body(model: PhoneTimelineModel, laid: Laid?, sync: SyncPart, imageLoader: ImageLoader, onOpen: (PhonePhoto) -> Unit) {
    val density = LocalDensity.current.density
    Box(Modifier.fillMaxSize().onSizeChanged { model.setWidth(it.width / density.toDouble()) }) {
        when {
            laid == null -> {}
            laid.items.isEmpty() -> Explain(stringResource(R.string.timeline_empty_title), stringResource(R.string.timeline_empty_detail))
            else -> Timeline(model, laid, sync, imageLoader, onOpen)
        }
    }
}

@Composable
private fun Timeline(model: PhoneTimelineModel, laid: Laid, sync: SyncPart, imageLoader: ImageLoader, onOpen: (PhonePhoto) -> Unit) {
    val choice = (sync as? SyncPart.Account)?.choice
    val onServer = (sync as? SyncPart.Account)?.onServer
    // The log's key of a file is a call into the core, so it is made here and not while drawing.
    val unsent by produceState(emptySet<PhoneFile>(), laid, choice, onServer) {
        value = if (choice == null || onServer == null) emptySet() else withContext(Dispatchers.Default) {
            laid.items.filter { choice.wants(it.file) && it.file.key !in onServer }.mapTo(HashSet()) { it.file }
        }
    }
    DayList(laid.layout, model.place) { _, cell, modifier ->
        val photo = laid.items[cell.index]
        PhoneTile(photo, photo.file in unsent, model.dates, imageLoader, onOpen, modifier)
    }
}

@Composable
private fun PhoneTile(photo: PhonePhoto, unsent: Boolean, dates: Dates, imageLoader: ImageLoader, onOpen: (PhonePhoto) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val request = remember(photo.file.asset, photo.file.resource) {
        ImageRequest.Builder(context).data(photo).diskCachePolicy(CachePolicy.DISABLED).build()
    }
    val what = if (photo.durationMs != null) stringResource(R.string.timeline_video, spokenLength(photo.durationMs)) else stringResource(R.string.timeline_photo)
    val moment = dates.moment(photo.file.taken)
    val missing = if (unsent) stringResource(R.string.timeline_not_on_server) else null
    val description = listOfNotNull(what, moment, missing).joinToString(", ")
    Tile(modifier.semantics { contentDescription = description }.clickable(role = Role.Image) { onOpen(photo) }) {
        AsyncImage(request, contentDescription = null, imageLoader = imageLoader, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        photo.durationMs?.let { TileLength(lengthText(it)) }
        if (unsent) TileMark(Icons.CloudOff)
    }
}

@Composable
private fun SomeBanner(ask: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).background(colours.tint, RoundedCornerShape(12.dp)).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(stringResource(R.string.timeline_some), Modifier.weight(1f), color = colours.tintInk, style = MaterialTheme.typography.bodyMedium)
    TextButton(ask) { Text(stringResource(R.string.timeline_some_action)) }
}
