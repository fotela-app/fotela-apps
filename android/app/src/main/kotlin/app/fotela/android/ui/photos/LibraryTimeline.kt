package app.fotela.android.ui.photos

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Tone
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.organise.SelectionActions
import app.fotela.library.NotUnderstood
import app.fotela.server.ServerException
import coil3.ImageLoader
import coil3.SingletonImageLoader
import java.io.IOException
import java.time.YearMonth
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.TimelineItem
import uniffi.fotela_app_core.rowHeightFor

/** How many photos a month has; [month] is null for those without a date. */
class MonthSize(val month: YearMonth?, val count: Int) {
    val name: String get() = month?.toString() ?: UNDATED
}

/** Where a library's timeline is read from. */
interface MonthSource {
    /** Newest first, those without a date last. */
    suspend fun sizes(): List<MonthSize>

    /** All of one month, by the [MonthSize.name] it has. */
    suspend fun items(month: String): List<TimelineItem>
}

private class LibraryMonths(private val library: Library) : MonthSource {
    override suspend fun sizes(): List<MonthSize> {
        val months = library.client.months(library.slug).map { MonthSize(YearMonth.parse(it.month), it.count.toInt()) }
        val undated = library.info.undated.toInt()
        return if (undated > 0) months + MonthSize(null, undated) else months
    }

    override suspend fun items(month: String): List<TimelineItem> =
        if (month == UNDATED) library.client.undated(library.slug) else library.client.month(library.slug, month)
}

/** A library's timeline for one width. The cells of a row index into its month's items. */
@Immutable
class LibraryLaid(val layout: TimelineLayout, private val read: Map<String, List<TimelineItem>>, private val order: List<String>) {
    fun item(row: RowEntry, cell: RowCell): TimelineItem = read.getValue(row.monthName)[cell.index]

    /** Every photo read so far, in the timeline's order. */
    fun all(): List<TimelineItem> = order.flatMap { read[it].orEmpty() }

    fun ofDay(day: String): List<TimelineItem> =
        if (day == UNDATED) read[UNDATED].orEmpty() else read[day.take(MONTH_LENGTH)].orEmpty().filter { it.day?.toString() == day }

    private companion object {
        const val MONTH_LENGTH = 7
    }
}

/**
 * A library's photos by day. How many each month has is read first, so the list has about its whole
 * length at once; a month itself is read when it comes on the screen, with its neighbours. After a
 * change what was read stays until it has been read again.
 */
class LibraryTimelineModel(val dates: Dates, private val undated: String) : ViewModel() {
    private class Laid(val width: Double, val entries: List<TimelineEntry>)

    val selection = Selection()
    val place = ListPlace()

    private val _laid = MutableStateFlow<LibraryLaid?>(null)
    val laid: StateFlow<LibraryLaid?> = _laid
    private val _problem = MutableStateFlow<IOException?>(null)

    /** Why the latest reading failed; null once one works. */
    val problem: StateFlow<IOException?> = _problem

    // All of this is touched on the main thread only; the layouts are worked out elsewhere.
    private var source: MonthSource? = null
    private var sizes: List<MonthSize> = emptyList()
    private val read = HashMap<String, List<TimelineItem>>()
    private val laidOut = HashMap<String, Laid>()
    private val old = HashSet<String>()
    private val loading = HashMap<String, Job>()
    private var wanted = emptySet<String>()
    private var width = 0.0
    private val building = Mutex()

    /** Reads the months' sizes, and again whatever is on the screen. */
    suspend fun readAgain(from: MonthSource) {
        val new = try {
            from.sizes()
        } catch (e: IOException) {
            _problem.value = e
            return
        }
        source = from
        loading.values.forEach(Job::cancel)
        loading.clear()
        sizes = new
        val names = new.mapTo(HashSet()) { it.name }
        read.keys.retainAll(names)
        laidOut.keys.retainAll(names)
        old += read.keys
        _problem.value = null
        build()
        load()
    }

    /** The width of the list, in dp. */
    fun setWidth(dp: Double) {
        if (dp == width) return
        width = dp
        viewModelScope.launch { build() }
    }

    /** These months are on the screen. */
    fun want(months: Set<String>) {
        wanted = months
        load()
    }

    private fun load() {
        val names = sizes.map { it.name }
        val shown = names.indices.filter { names[it] in wanted }
        val beside = shown.flatMap { listOf(it - 1, it + 1) }.filter { it in names.indices }
        for (at in (shown + beside).distinct()) load(names[at])
    }

    private fun load(month: String) {
        val from = source ?: return
        if (month in loading || (month in read && month !in old)) return
        loading[month] = viewModelScope.launch {
            val job = coroutineContext[Job]
            try {
                val items = from.items(month)
                read[month] = items
                laidOut -= month
                old -= month
                _problem.value = null
            } catch (e: IOException) {
                // Asked for again when the list moves, or is read again; not from here, over and over.
                _problem.value = e
                return@launch
            } finally {
                if (loading[month] === job) loading -= month
            }
            build()
        }
    }

    private suspend fun build() = building.withLock {
        val w = width
        if (w <= 0 || source == null) return@withLock
        for ((month, items) in read.toMap()) {
            if (laidOut[month]?.width == w) continue
            val entries = withContext(Dispatchers.Default) {
                timelineEntries(items, w, dates, { it.day }, { it.aspect }, undated, firstKey = monthKey(month))
            }
            // Read again meanwhile: the next build has it.
            if (read[month] === items) laidOut[month] = Laid(w, entries)
        }
        val entries = sizes.flatMap { laidOut[it.name]?.entries ?: listOf(waiting(it, w)) }
        _laid.value = LibraryLaid(timelineLayout(w, entries, dates), read.toMap(), sizes.map { it.name })
    }

    private fun monthKey(month: String) = "m:$month"

    private fun waiting(size: MonthSize, width: Double): WaitingEntry {
        val rows = ceil(size.count / PICTURES_IN_A_ROW)
        return WaitingEntry(
            monthKey(size.name), size.month, size.month?.let(dates::month) ?: undated, size.count,
            (rows * (rowHeightFor(width) + TILE_GAP)).coerceAtMost(TALLEST_BLOCK).toFloat(),
        )
    }

    private companion object {
        const val PICTURES_IN_A_ROW = 3.0

        /** In dp. Compose cannot measure an item of some 260,000 pixels, which a month of 2,000 photos would be. */
        const val TALLEST_BLOCK = 20_000.0
    }
}

/** The Photos tab of a library on the server. [onBar] is given what stands in place of the tabs while the person selects. */
@Composable
fun LibraryTimelineScreen(
    library: Library,
    onOpen: (List<TimelineItem>, TimelineItem) -> Unit,
    onSource: () -> Unit,
    onSync: () -> Unit,
    onBar: ((@Composable () -> Unit)?) -> Unit,
) {
    val context = LocalContext.current
    val undated = stringResource(R.string.timeline_no_date)
    // A model for each library: each keeps its own place.
    val model = viewModel(key = "timeline/${library.slug}") { LibraryTimelineModel(Dates(context), undated) }
    LaunchedEffect(library.round, library.client) { model.readAgain(LibraryMonths(library)) }
    LibraryTimeline(
        model, library, rememberSyncPart(), SingletonImageLoader.get(context), refresh = { context.app.libraries.refresh() },
        onOpen = onOpen, onSource = onSource, onSync = onSync, onBar = onBar,
    )
}

/** The screen for what [model] has read; [LibraryTimelineScreen] has it read from the server. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryTimeline(
    model: LibraryTimelineModel,
    library: Library,
    sync: SyncPart,
    imageLoader: ImageLoader,
    refresh: suspend () -> Unit,
    onOpen: (List<TimelineItem>, TimelineItem) -> Unit,
    onSource: () -> Unit,
    onSync: () -> Unit,
    onBar: ((@Composable () -> Unit)?) -> Unit,
) {
    val laid by model.laid.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val selection = model.selection
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val read: () -> Unit = {
        scope.launch {
            refreshing = true
            try {
                refresh()
            } finally {
                refreshing = false
            }
        }
    }
    BackHandler(selection.on) { selection.end() }
    DisposableEffect(selection.on, library.slug, library.client) {
        onBar(if (selection.on) ({ SelectionActions(library, selection.picked, onDone = selection::end) }) else null)
        onDispose { onBar(null) }
    }
    val total = (library.info.dated + library.info.undated).toInt()
    val items = pluralStringResource(R.plurals.timeline_items, total, total)
    Column(Modifier.fillMaxSize().background(colours.bg)) {
        if (selection.on) {
            SelectionTopBar(selection, onSelectDay = {
                model.place.anchor?.let { a -> laid?.ofDay(a.day) }?.let(selection::add)
            })
        } else {
            TimelineTopBar(
                library.info.name, stringResource(R.string.timeline_on_server, library.client.server.base.host, items), sync, onSource, onSetUp = {}, onSync = onSync,
            ) {
                if (total > 0) IconButton({ selection.start() }) { Icon(Icons.Select, stringResource(R.string.select), tint = colours.ink) }
            }
        }
        val now = laid
        val trouble = problem?.let { timelineTrouble(it, anyRead = now != null) }
        if (trouble != null && now != null && total > 0) Banner(Icons.NoNetwork, trouble, Tone.Warn)
        val density = LocalDensity.current.density
        PullToRefreshBox(refreshing, read, Modifier.fillMaxSize().onSizeChanged { model.setWidth(it.width / density.toDouble()) }) {
            when {
                now == null && problem != null -> Explain(stringResource(R.string.timeline_not_read_title), trouble.orEmpty(), Icons.NoNetwork) {
                    FilledTonalButton(read) { Text(stringResource(R.string.try_again)) }
                }
                now == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(36.dp)) }
                total == 0 -> Explain(stringResource(R.string.timeline_library_empty_title), stringResource(R.string.timeline_library_empty_detail)) {
                    FilledTonalButton(onSync) { Text(stringResource(R.string.timeline_see_sync)) }
                }
                else -> DayList(now.layout, model.place, model::want) { row, cell, modifier ->
                    val item = now.item(row, cell)
                    val picture = remember(item.id, item.version) { library.picture(item, THUMBNAIL_EDGE) }
                    LibraryTile(item, picture, model.dates, imageLoader, { onOpen(now.all(), it) }, modifier, selection)
                }
            }
        }
    }
}

/** The smaller of the two pictures the server makes, for grids. */
val THUMBNAIL_EDGE = 256u

/** What a banner says of a reading that failed; null when the sync button already says it. */
@Composable
private fun timelineTrouble(problem: IOException, anyRead: Boolean): String? = when {
    problem is ServerException && problem.needsLogin -> null
    problem !is ServerException && problem !is NotUnderstood && anyRead -> stringResource(R.string.timeline_unreachable)
    else -> failureText(problem)
}
