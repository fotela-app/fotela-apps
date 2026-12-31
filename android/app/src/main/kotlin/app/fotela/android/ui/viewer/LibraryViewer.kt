package app.fotela.android.ui.viewer

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.Icons
import app.fotela.android.ui.MenuButton
import app.fotela.android.ui.Tone
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.organise.AddToAlbumSheet
import app.fotela.android.ui.organise.ShareOriginals
import app.fotela.android.ui.people.FaceBoxes
import app.fotela.android.ui.people.FaceQuestionSheet
import app.fotela.android.ui.people.FaceTouch
import app.fotela.android.ui.people.PhotoFaces
import app.fotela.android.ui.people.UnsavedBanner
import app.fotela.android.ui.people.ViewerFaces
import app.fotela.android.ui.people.askingFaces
import app.fotela.android.ui.photos.Banner
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.photos.day
import app.fotela.android.ui.photos.takenAt
import app.fotela.android.ui.photos.video
import app.fotela.faces.Outgoing
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.AssetFace
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.FaceBox
import uniffi.fotela_app_core.FaceState
import uniffi.fotela_app_core.TimelineItem
import uniffi.fotela_app_core.answerChanges

/** Photos of the server full screen, beginning with the one with the id [start]. [album]: they were opened from it. */
@Composable
fun LibraryViewerScreen(
    library: Library,
    items: List<TimelineItem>,
    start: String,
    album: Album?,
    onAlbum: (String) -> Unit,
    onPerson: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    LibraryViewer(library, items, start, album, SingletonImageLoader.get(context), onAlbum, onClose, onPerson)
}

private const val PICTURE_EDGE = 1440u
private const val THUMBNAIL_EDGE = 256u

/** What is kept of the face asked about: its photo, and the four numbers of its box. */
private const val FACE_ASKED = 5

/**
 * What was changed in the viewer, which goes through a snapshot of the photos, and the change on
 * its way. Both outlive turning the phone, so a change refused meanwhile is still said.
 */
internal class ViewerChanges : ViewModel() {
    /** The photos moved to the trash or out of the album. */
    var gone by mutableStateOf<Set<String>>(emptySet())
    var favourites by mutableStateOf<Map<String, Boolean>>(emptyMap())

    /** When the photos whose details were read were taken, as the server has it now. */
    var captured by mutableStateOf<Map<String, String?>>(emptyMap())
    var problem by mutableStateOf<IOException?>(null)

    /** One change at a time: the buttons that make one wait for it. */
    var working by mutableStateOf(false)
        private set
    val scope: CoroutineScope get() = viewModelScope

    fun change(library: Library, change: Change, undo: () -> Unit = {}, done: () -> Unit = {}) {
        if (working) return
        working = true
        problem = null
        viewModelScope.launch {
            try {
                library.change(change)
                done()
            } catch (e: IOException) {
                undo()
                problem = e
            } finally {
                working = false
            }
        }
    }
}

/** The viewer for what [LibraryViewerScreen] has. */
@Composable
fun LibraryViewer(
    library: Library,
    items: List<TimelineItem>,
    start: String,
    album: Album?,
    imageLoader: ImageLoader,
    onAlbum: (String) -> Unit,
    onClose: () -> Unit,
    onPerson: (String) -> Unit = {},
    /** Sends the changes an answer about a face makes; null: the app's own queue, which no screen waits for. */
    sendAnswers: ((String, List<Change>) -> Unit)? = null,
    /** What became of the answers sent; null: the app's own queue's. */
    outgoing: StateFlow<Outgoing>? = null,
    /** Goes on sending answers that stopped; null: the app's own queue's. */
    tryAgain: (() -> Unit)? = null,
) {
    val made = viewModel(key = "viewer/${library.slug}") { ViewerChanges() }
    val faces = viewModel(key = "faces/${library.slug}") { PhotoFaces() }
    // The face asked about: its photo and the four numbers of its box; empty when none is. Kept, so that turning the phone keeps the question.
    var asked by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var chrome by rememberSaveable { mutableStateOf(true) }
    var detailsOf by rememberSaveable { mutableStateOf<String?>(null) }
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    var sharing by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf<String?>(null) }
    val working = made.working
    val visible = remember(items, made.gone) { items.filter { it.id !in made.gone } }
    if (visible.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val dataSource = remember(library.client) { OkHttpDataSource.Factory(library.client.server.calls) }
    FotelaTheme(isDark = true) {
        val pager = rememberPagerState(visible.indexOfFirst { it.id == start }.coerceAtLeast(0)) { visible.size }
        val screenReader = rememberScreenReaderOn()
        val bars = chrome || screenReader
        val current = visible[pager.currentPage.coerceIn(visible.indices)]
        val context = LocalContext.current
        val dates = remember(context) { Dates(context) }
        val writer = library.canWrite
        val outbox = remember { if (sendAnswers == null || outgoing == null || tryAgain == null) context.app.faceAnswers else null }
        val unsaved by (outgoing ?: checkNotNull(outbox).state).collectAsStateWithLifecycle()
        val here = faces.shown(current.id)
        BackHandler(onBack = onClose)
        LightBarIcons()
        // The faces of the photo shown only: the pages beside it ask for nothing.
        LaunchedEffect(current.id, library.client, library.round) { if (!current.video) faces.read(library, current.id) }
        // A swipe closes the question; turning the phone does not, as the photo is then the same.
        LaunchedEffect(current.id) { if (asked.isNotEmpty() && asked[0] != current.id) asked = emptyList() }

        Box(Modifier.fillMaxSize().background(Stage)) {
            ViewerPager(pager, key = { visible[it].id }) { index ->
                val item = visible[index]
                val active = pager.currentPage == index
                if (item.video) {
                    VideoPage(library, item, active, bars, index, imageLoader, dataSource, { chrome = !chrome }, onClose)
                } else {
                    PhotoPage(
                        library, item, active, bars, index, imageLoader, dataSource,
                        if (ViewerFaces.shown) faces.shown(item.id) else emptyList(), writer,
                        onAsk = { face -> asked = listOf(item.id, face.faceBox.x.toString(), face.faceBox.y.toString(), face.faceBox.w.toString(), face.faceBox.h.toString()) },
                        { chrome = !chrome }, onClose,
                    )
                }
            }
            Column(Modifier.align(Alignment.TopCenter)) {
                AnimatedVisibility(bars, enter = fadeIn(), exit = fadeOut()) {
                    val taken = (if (current.id in made.captured) current.copy(captured = made.captured[current.id]) else current).takenAt
                    ViewerTopBar(
                        taken?.let { dates.day(it.toLocalDate()) } ?: stringResource(R.string.timeline_no_date),
                        taken?.let(dates::time), onClose,
                        end = if (!writer && here.isEmpty()) null else ({
                            if (here.isNotEmpty()) FacesButton(ViewerFaces.shown) { ViewerFaces.shown = !ViewerFaces.shown }
                            if (writer) Heart(current.id, made.favourites[current.id] ?: current.favorite, !working) { on ->
                                val was = !on
                                made.favourites += current.id to on
                                made.change(library, Change.FavoriteSet(listOf(current.id), on), undo = { made.favourites += current.id to was })
                            }
                            if (writer && album != null) {
                                MenuButton(OnStage) { close ->
                                    DropdownMenuItem(
                                        { Text(stringResource(R.string.library_viewer_remove_from_album)) },
                                        {
                                            close()
                                            made.change(library, Change.AlbumRemove(album.albumId, listOf(current.id)), done = { made.gone += current.id })
                                        },
                                        enabled = !working,
                                    )
                                }
                            }
                        }),
                    )
                }
                made.problem?.let {
                    Banner(
                        Icons.NoNetwork, failureText(it), Tone.Bad,
                        Modifier.then(if (bars) Modifier else Modifier.windowInsetsPadding(WindowInsets.statusBars)).padding(top = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .clickable(onClickLabel = stringResource(R.string.library_viewer_dismiss)) { made.problem = null },
                    )
                }
                // Also with the bars hidden: answers that were not saved are said until they are.
                UnsavedBanner(
                    unsaved, onTryAgain = tryAgain ?: checkNotNull(outbox)::tryAgain,
                    Modifier.then(if (bars) Modifier else Modifier.windowInsetsPadding(WindowInsets.statusBars)).padding(start = 16.dp, end = 16.dp, top = 4.dp),
                )
            }
            AnimatedVisibility(bars, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                ViewerBottomBar(
                    buildList {
                        add(ViewerAction(Icons.Share, stringResource(R.string.viewer_share)) { sharing = current.id })
                        if (writer) add(ViewerAction(Icons.AddToAlbum, stringResource(R.string.library_viewer_album)) { adding = current.id })
                        add(ViewerAction(Icons.Info, stringResource(R.string.viewer_details)) { detailsOf = current.id })
                        if (writer) add(ViewerAction(Icons.Trash, stringResource(R.string.library_viewer_trash)) { asking = current.id })
                    },
                )
            }
        }
        visible.find { it.id == sharing }?.let { ShareOriginals(library, listOf(it), onDone = { sharing = null }) }
        visible.find { it.id == adding }?.let { AddToAlbumSheet(library, listOf(it.id), onClose = { adding = null }) }
        visible.find { it.id == detailsOf }?.let { item ->
            LibraryDetails(
                library, item, made.scope,
                onRead = { made.captured += item.id to it.item.captured },
                onAlbum = { onClose(); onAlbum(it) }, onPerson = { onClose(); onPerson(it) }, imageLoader = imageLoader, onNotSaved = { made.problem = it }, onClose = { detailsOf = null },
            )
        }
        asked.takeIf { writer && it.size == FACE_ASKED && it[0] == current.id }?.let { at ->
            val box = FaceBox(at[1].toUShort(), at[2].toUShort(), at[3].toUShort(), at[4].toUShort())
            faces.face(current.id, box)?.takeIf { it.state != FaceState.ASSIGNED }?.let { face ->
                FaceQuestionSheet(
                    library, current.id, face, faces.people,
                    onAnswer = { answer ->
                        // Sent once, and not waited for: the boxes already show it.
                        if (faces.answered(current.id, face, answer)) (sendAnswers ?: checkNotNull(outbox)::send)(library.slug, answerChanges(answer))
                        asked = emptyList()
                    },
                    onClose = { asked = emptyList() },
                    imageLoader = imageLoader,
                )
            }
        }
        visible.find { it.id == asking }?.let { item ->
            Confirm(
                stringResource(R.string.library_viewer_trash_title), stringResource(R.string.library_viewer_trash_text),
                stringResource(R.string.library_viewer_trash_yes),
                onYes = {
                    // Another change is on its way: the question stays until it has been made.
                    if (!working) {
                        asking = null
                        made.change(library, Change.Trash(listOf(item.id)), done = { made.gone += item.id })
                    }
                },
                onNo = { asking = null },
                dangerous = true,
            )
        }
    }
}

/** Shows or hides the boxes over the faces, which TalkBack is told in the name. */
@Composable
private fun FacesButton(on: Boolean, onToggle: () -> Unit) {
    IconButton(onToggle, Modifier.testTag("faces-button")) {
        Icon(Icons.WhoIsThis, stringResource(if (on) R.string.faces_hide else R.string.faces_show), tint = if (on) colours.accent else OnStage)
    }
}

/** The heart at the top: filled for a favourite, which TalkBack is told. */
@Composable
private fun Heart(id: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val state = stringResource(if (on) R.string.library_viewer_is_favourite else R.string.library_viewer_not_favourite)
    IconButton({ onChange(!on) }, Modifier.testTag("heart-$id").semantics { stateDescription = state }, enabled = enabled) {
        Icon(if (on) Icons.HeartFull else Icons.Heart, stringResource(R.string.library_viewer_favourite), tint = OnStage)
    }
}

@Composable
private fun rememberDates(): Dates {
    val context = LocalContext.current
    return remember(context) { Dates(context) }
}

@Composable
private fun PhotoPage(
    library: Library,
    item: TimelineItem,
    active: Boolean,
    bars: Boolean,
    index: Int,
    imageLoader: ImageLoader,
    dataSource: DataSource.Factory,
    faces: List<AssetFace>,
    writer: Boolean,
    onAsk: (AssetFace) -> Unit,
    onTap: () -> Unit,
    onClose: () -> Unit,
) {
    val zoom = remember { ZoomState() }
    val touch = remember { FaceTouch() }
    // The boxes would not sit on the faces of a picture that is zoomed or pulled.
    val fits by remember { derivedStateOf { !zoom.zoomed && zoom.pull == 0f } }
    var playing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(active) { if (!active) playing = false }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playing = false }
    val dates = rememberDates()
    val picture = remember(item.id, item.version) { library.picture(item, PICTURE_EDGE) }
    val small = remember(item.id, item.version) { library.picture(item, THUMBNAIL_EDGE) }
    val aspect = item.aspect?.toFloat() ?: 0f
    Box(Modifier.fillMaxSize().testTag("page-$index").askingFaces(touch)) {
        if (picture == null || small == null) {
            NoPicture(item, zoom, onTap, onClose)
        } else {
            ZoomableImage(
                data = picture, thumbnail = small, aspect = aspect,
                description = stringResource(R.string.viewer_photo_description, item.day?.let(dates::day) ?: stringResource(R.string.timeline_no_date)),
                state = zoom, onTap = onTap, onPulledDown = onClose, imageLoader = imageLoader,
                onHold = if (!item.liveVideo) null else ({ held ->
                    touch.held = held
                    if (held) failed = false
                    playing = held
                }),
            )
        }
        if (picture != null && faces.isNotEmpty() && fits && !playing) FaceBoxes(faces, aspect, writer, touch, onAsk)
        if (playing) {
            PlayingVideo(
                library.original(item, liveVideo = true).toUri(), aspect, mute = true, controls = false,
                onEnded = { playing = false }, dataSource = dataSource, onFailed = { playing = false; failed = true },
            )
        }
        if (item.liveVideo && !playing) {
            MotionPill(bars) {
                failed = false
                playing = true
            }
        }
        if (failed) CannotPlay(bars)
    }
}

@Composable
private fun VideoPage(
    library: Library,
    item: TimelineItem,
    active: Boolean,
    bars: Boolean,
    index: Int,
    imageLoader: ImageLoader,
    dataSource: DataSource.Factory,
    onTap: () -> Unit,
    onClose: () -> Unit,
) {
    val dates = rememberDates()
    val pull = remember { ZoomState() }
    var started by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(active) { if (!active) started = false }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { started = false }
    val stopped = stringResource(R.string.viewer_stopped)
    val description = stringResource(R.string.viewer_video_description, item.day?.let(dates::day) ?: stringResource(R.string.timeline_no_date))
    val picture = remember(item.id, item.version) { library.picture(item, PICTURE_EDGE) }
    val aspect = item.aspect?.toFloat() ?: 0f
    BoxWithConstraints(Modifier.fillMaxSize().testTag("page-$index").semantics { if (!started) stateDescription = stopped }) {
        Zoomable(pull, aspect, onTap, onClose, zooms = false) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (picture != null) {
                    AsyncImage(picture, description, imageLoader = imageLoader, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                } else {
                    Text(item.name.orEmpty(), color = OnStageMuted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                }
                if (!started) {
                    PlayButton({
                        failed = false
                        started = true
                    })
                } else {
                    PlayingVideo(
                        library.original(item).toUri(), aspect, mute = false, controls = bars,
                        dataSource = dataSource, onFailed = { started = false; failed = true },
                    )
                }
            }
        }
        if (failed) CannotPlay(bars)
    }
}

/** A photo that has no picture: its file's name, and that it cannot be shown. */
@Composable
private fun NoPicture(item: TimelineItem, zoom: ZoomState, onTap: () -> Unit, onClose: () -> Unit) {
    Zoomable(zoom, 0f, onTap, onClose, zooms = false) {
        Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            item.name?.let { Text(it, color = OnStage, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium) }
            Text(stringResource(R.string.library_viewer_no_picture), color = OnStageMuted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Said over a page whose video did not play. */
@Composable
private fun BoxScope.CannotPlay(bars: Boolean) {
    Text(
        stringResource(R.string.library_viewer_cannot_play),
        Modifier.align(Alignment.BottomCenter).padding(bottom = if (bars) 104.dp else 24.dp)
            .background(Stage.copy(alpha = 0.7f), RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        color = OnStage, style = MaterialTheme.typography.bodyMedium,
    )
}
