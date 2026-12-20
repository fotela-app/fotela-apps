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
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.Icons
import app.fotela.android.ui.MenuButton
import app.fotela.android.ui.Tone
import app.fotela.android.ui.failureText
import app.fotela.android.ui.organise.AddToAlbumSheet
import app.fotela.android.ui.organise.ShareOriginals
import app.fotela.android.ui.photos.Banner
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.photos.day
import app.fotela.android.ui.photos.takenAt
import app.fotela.android.ui.photos.video
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.TimelineItem

/** Photos of the server full screen, beginning with the one with the id [start]. [album]: they were opened from it. */
@Composable
fun LibraryViewerScreen(
    library: Library, items: List<TimelineItem>, start: String, album: Album?, onAlbum: (String) -> Unit, onClose: () -> Unit,
) {
    val context = LocalContext.current
    LibraryViewer(library, items, start, album, SingletonImageLoader.get(context), onAlbum, onClose)
}

private const val PICTURE_EDGE = 1440u
private const val THUMBNAIL_EDGE = 256u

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
) {
    val made = viewModel(key = "viewer/${library.slug}") { ViewerChanges() }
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
        BackHandler(onBack = onClose)
        LightBarIcons()

        Box(Modifier.fillMaxSize().background(Stage)) {
            ViewerPager(pager, key = { visible[it].id }) { index ->
                val item = visible[index]
                val active = pager.currentPage == index
                if (item.video) {
                    VideoPage(library, item, active, bars, index, imageLoader, dataSource, { chrome = !chrome }, onClose)
                } else {
                    PhotoPage(library, item, active, bars, index, imageLoader, dataSource, { chrome = !chrome }, onClose)
                }
            }
            Column(Modifier.align(Alignment.TopCenter)) {
                AnimatedVisibility(bars, enter = fadeIn(), exit = fadeOut()) {
                    val taken = (if (current.id in made.captured) current.copy(captured = made.captured[current.id]) else current).takenAt
                    ViewerTopBar(
                        taken?.let { dates.day(it.toLocalDate()) } ?: stringResource(R.string.timeline_no_date),
                        taken?.let(dates::time), onClose,
                        end = if (!writer) null else ({
                            Heart(current.id, made.favourites[current.id] ?: current.favorite, !working) { on ->
                                val was = !on
                                made.favourites += current.id to on
                                made.change(library, Change.FavoriteSet(listOf(current.id), on), undo = { made.favourites += current.id to was })
                            }
                            if (album != null) {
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
                onAlbum = { onClose(); onAlbum(it) }, onNotSaved = { made.problem = it }, onClose = { detailsOf = null },
            )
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
    onTap: () -> Unit,
    onClose: () -> Unit,
) {
    val zoom = remember { ZoomState() }
    var playing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(active) { if (!active) playing = false }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playing = false }
    val dates = rememberDates()
    val picture = remember(item.id, item.version) { library.picture(item, PICTURE_EDGE) }
    val small = remember(item.id, item.version) { library.picture(item, THUMBNAIL_EDGE) }
    val aspect = item.aspect?.toFloat() ?: 0f
    Box(Modifier.fillMaxSize().testTag("page-$index")) {
        if (picture == null || small == null) {
            NoPicture(item, zoom, onTap, onClose)
        } else {
            ZoomableImage(
                data = picture, thumbnail = small, aspect = aspect,
                description = stringResource(R.string.viewer_photo_description, item.day?.let(dates::day) ?: stringResource(R.string.timeline_no_date)),
                state = zoom, onTap = onTap, onPulledDown = onClose, imageLoader = imageLoader,
            )
        }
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
