package app.fotela.android.ui.photos

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.PhonePhoto
import app.fotela.android.data.PhonePhotos
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Tone
import app.fotela.android.ui.colours
import app.fotela.android.ui.ground
import app.fotela.android.ui.ink
import app.fotela.sync.PhoneFile
import app.fotela.sync.PhotoAccess
import app.fotela.sync.SyncCard
import app.fotela.sync.SyncChoice
import app.fotela.sync.syncCard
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The phone's photos with their layout for one width; [layout]'s cells index into [items]. */
@Immutable
class Laid(val items: List<PhonePhoto>, val layout: TimelineLayout)

/** Where the list was, by what is at the top rather than by a number, so that it can be found again in another layout. */
class Anchor(val key: String, val day: String, val offset: Int, val atTop: Boolean)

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
            else withContext(Dispatchers.Default) { Laid(list, timelineLayout(list, w, dates, { it.file.taken }, { aspect(it) })) }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var anchor: Anchor? = null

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

/** What the top bar and the tiles show of sync. */
sealed interface SyncPart {
    /** Not worked out yet, a moment after the app starts. */
    data object Unknown : SyncPart

    /** Before there is an account. */
    data object NoAccount : SyncPart
    data class Account(val card: SyncCard, val choice: SyncChoice?, val onServer: Set<String>) : SyncPart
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
    val who by app.session.who.collectAsStateWithLifecycle()
    val status by app.sync.status.collectAsStateWithLifecycle()
    val settings by app.store.settings.collectAsStateWithLifecycle()
    val part = remember(who, status, settings, permission) {
        val now = who
        when {
            now == null -> SyncPart.Unknown
            now.account == null -> SyncPart.NoAccount
            else -> SyncPart.Account(syncCard(status, settings, now.needsLogin, permission.access, permission.locations), settings.choice, status.onServer)
        }
    }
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
        TopBar(subtitle, sync, onSource, onSetUp, onSync)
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
    val entries = laid.layout.entries
    val state = remember { startState(model.anchor, laid.layout) }
    LaunchedEffect(laid) {
        // A layout for another width has other rows: the day that was at the top is put there again.
        model.anchor?.let { a ->
            val first = entries.getOrNull(state.firstVisibleItemIndex)
            if (a.atTop) {
                if (state.firstVisibleItemIndex != 0 || state.firstVisibleItemScrollOffset != 0) state.scrollToItem(0)
            } else if (first?.key != a.key) {
                val at = laid.layout.indexOfKey(a.key).takeIf { it >= 0 } ?: laid.layout.indexOfDay(a.day)
                if (at >= 0) state.scrollToItem(at, a.offset)
            }
        }
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }.collect { (index, offset) ->
            entries.getOrNull(index)?.let { model.anchor = Anchor(it.key, it.day, offset, index == 0 && offset == 0) }
        }
    }
    val choice = (sync as? SyncPart.Account)?.choice
    val onServer = (sync as? SyncPart.Account)?.onServer
    // The log's key of a file is a call into the core, so it is made here and not while drawing.
    val unsent by produceState(emptySet<PhoneFile>(), laid, choice, onServer) {
        value = if (choice == null || onServer == null) emptySet() else withContext(Dispatchers.Default) {
            laid.items.filter { choice.wants(it.file) && it.file.key !in onServer }.mapTo(HashSet()) { it.file }
        }
    }
    var recently by remember { mutableStateOf(false) }
    val scrolling = state.isScrollInProgress
    LaunchedEffect(scrolling) {
        if (scrolling) recently = true else {
            delay(SCRUBBER_LINGERS_MS)
            recently = false
        }
    }
    // At the very end the last month stands for the position, though an earlier one is at the top.
    val current by remember(entries) {
        derivedStateOf {
            if (state.canScrollBackward && !state.canScrollForward) laid.layout.months.lastOrNull()?.month
            else entries.getOrNull(state.firstVisibleItemIndex)?.month
        }
    }
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().testTag(TIMELINE_TAG), state) {
            items(entries, key = { it.key }, contentType = { it is DayEntry }) { entry ->
                when (entry) {
                    is DayEntry -> DayTitle(entry.title, entry.count)
                    is RowEntry -> JustifiedRow(entry) { cell, modifier ->
                        val photo = laid.items[cell.index]
                        PhoneTile(photo, photo.file in unsent, model.dates, imageLoader, onOpen, modifier)
                    }
                }
            }
        }
        MonthScrubber(laid.layout.months, current, scrolling || recently, { mark -> scope.launch { state.scrollToItem(mark.entry) } })
    }
}

private fun startState(anchor: Anchor?, layout: TimelineLayout): LazyListState {
    val at = anchor?.let { layout.indexOfKey(it.key).takeIf { i -> i >= 0 } ?: layout.indexOfDay(it.day) } ?: -1
    return if (anchor != null && at >= 0) LazyListState(at, anchor.offset) else LazyListState()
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
private fun TopBar(subtitle: String, sync: SyncPart, onSource: (() -> Unit)?, onSetUp: () -> Unit, onSync: () -> Unit) {
    val title = stringResource(R.string.timeline_source)
    val described = stringResource(R.string.timeline_source_description, title, subtitle)
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .then(
                    if (onSource == null) Modifier.semantics(mergeDescendants = true) { heading() }
                    else Modifier.clickable(role = Role.Button, onClick = onSource).clearAndSetSemantics { contentDescription = described; role = Role.Button },
                )
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f, fill = false), color = colours.ink, style = MaterialTheme.typography.titleLarge)
                if (onSource != null) Icon(Icons.Down, contentDescription = null, Modifier.padding(start = 4.dp).size(20.dp), tint = colours.muted)
            }
            Text(subtitle, color = colours.muted, fontSize = 13.sp)
        }
        Box(Modifier.padding(start = 8.dp), contentAlignment = Alignment.CenterEnd) {
            when (sync) {
                SyncPart.Unknown -> {}
                SyncPart.NoAccount -> FilledTonalButton(onSetUp) { Text(stringResource(R.string.set_up_sync)) }
                is SyncPart.Account -> SyncButton(sync.card, onSync)
            }
        }
    }
}

private class SyncLook(val icon: ImageVector, val tone: Tone?, val description: String)

@Composable
private fun syncLook(card: SyncCard): SyncLook = when (card) {
    is SyncCard.UpToDate -> SyncLook(Icons.CloudDone, null, stringResource(R.string.timeline_sync_up_to_date))
    SyncCard.NothingYet -> SyncLook(Icons.CloudDone, null, stringResource(R.string.timeline_sync_nothing_yet))
    SyncCard.Reading -> SyncLook(Icons.CloudDone, null, stringResource(R.string.timeline_sync))
    is SyncCard.Sending -> SyncLook(Icons.CloudUp, null, pluralStringResource(R.plurals.timeline_sync_sending, card.left, card.left))
    is SyncCard.Paused, is SyncCard.Held, is SyncCard.Silent, SyncCard.AskAccess, SyncCard.Choose, is SyncCard.NeedsLocations, is SyncCard.NoSpace ->
        SyncLook(Icons.CloudOff, Tone.Warn, stringResource(R.string.timeline_sync_waiting))
    is SyncCard.Failed -> SyncLook(Icons.CloudBad, Tone.Bad, stringResource(R.string.timeline_sync_failed))
    is SyncCard.Stopped, SyncCard.NoAccess, is SyncCard.Refused -> SyncLook(Icons.CloudBad, Tone.Bad, stringResource(R.string.timeline_sync_stopped))
}

@Composable
private fun SyncButton(card: SyncCard, onSync: () -> Unit) {
    val look = syncLook(card)
    IconButton(onSync, Modifier.size(48.dp).semantics { contentDescription = look.description }) {
        val ground = if (look.tone == null) Modifier else Modifier.background(look.tone.ground, CircleShape)
        Box(Modifier.size(40.dp).then(ground), contentAlignment = Alignment.Center) {
            Icon(look.icon, contentDescription = null, tint = look.tone?.ink ?: colours.accent)
        }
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

/** What stands in place of the photos: a picture, what is the matter, and what to do about it if anything. */
@Composable
private fun Explain(title: String, detail: String, action: (@Composable () -> Unit)? = null) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 40.dp, vertical = 16.dp),
    Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    Alignment.CenterHorizontally,
) {
    Box(Modifier.size(64.dp).background(colours.tint, CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Photos, contentDescription = null, tint = colours.tintInk)
    }
    Text(title, Modifier.semantics { heading() }, color = colours.ink, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    Text(detail, color = colours.muted, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    action?.invoke()
}

const val TIMELINE_TAG = "timeline"
private const val SCRUBBER_LINGERS_MS = 1_500L
