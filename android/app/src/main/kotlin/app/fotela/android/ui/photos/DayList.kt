package app.fotela.android.ui.photos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Where a list was, by what is at the top rather than by a number, so that it can be found again in another layout. */
class Anchor(val key: String, val day: String, val offset: Int, val atTop: Boolean)

/** Holds a list's place for as long as its screen's model lives. */
class ListPlace {
    var anchor: Anchor? = null
}

/** The month an entry belongs to, as `2026-10`, or [UNDATED]. */
val TimelineEntry.monthName: String get() = month?.toString() ?: UNDATED

/**
 * The days of [layout] with the month scrubber at their side. It stays where it was when the layout
 * changes, and begins at [place]. [onMonths] is told which months are on the screen once the list
 * has stayed with them for a moment.
 */
@Composable
fun DayList(
    layout: TimelineLayout,
    place: ListPlace,
    onMonths: (Set<String>) -> Unit = {},
    tile: @Composable (RowEntry, RowCell, Modifier) -> Unit,
) {
    val entries = layout.entries
    val state = remember { startState(place.anchor, layout) }
    LaunchedEffect(layout) {
        // A layout for another width has other rows: the day that was at the top is put there again.
        place.anchor?.let { a ->
            val first = entries.getOrNull(state.firstVisibleItemIndex)
            if (a.atTop) {
                if (state.firstVisibleItemIndex != 0 || state.firstVisibleItemScrollOffset != 0) state.scrollToItem(0)
            } else if (first?.key != a.key) {
                val at = layout.indexOfKey(a.key).takeIf { it >= 0 } ?: layout.indexOfDay(a.day)
                if (at >= 0) state.scrollToItem(at, a.offset)
            }
        }
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }.collect { (index, offset) ->
            entries.getOrNull(index)?.let { place.anchor = Anchor(it.key, it.day, offset, index == 0 && offset == 0) }
        }
    }
    val tell by rememberUpdatedState(onMonths)
    LaunchedEffect(layout) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.mapNotNullTo(LinkedHashSet()) { entries.getOrNull(it.index)?.monthName } }
            .distinctUntilChanged()
            .collectLatest {
                // Flung past years of photos, or dragged there by the scrubber: only where it stays counts.
                delay(MONTH_STAYS_MS)
                tell(it)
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
            if (state.canScrollBackward && !state.canScrollForward) layout.months.lastOrNull()?.month
            else entries.getOrNull(state.firstVisibleItemIndex)?.month
        }
    }
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().testTag(TIMELINE_TAG), state) {
            items(entries, key = { it.key }, contentType = { it::class }) { entry ->
                when (entry) {
                    is DayEntry -> DayTitle(entry.title, entry.count)
                    is RowEntry -> JustifiedRow(entry) { cell, modifier -> tile(entry, cell, modifier) }
                    is WaitingEntry -> Column {
                        DayTitle(entry.title, entry.count)
                        Tile(Modifier.fillMaxWidth().height(entry.height.dp)) { Spacer(Modifier) }
                    }
                }
            }
        }
        MonthScrubber(layout.months, current, scrolling || recently, { mark -> scope.launch { state.scrollToItem(mark.entry) } })
    }
}

private fun startState(anchor: Anchor?, layout: TimelineLayout): LazyListState {
    val at = anchor?.let { layout.indexOfKey(it.key).takeIf { i -> i >= 0 } ?: layout.indexOfDay(it.day) } ?: -1
    return if (anchor != null && at >= 0) LazyListState(at, anchor.offset) else LazyListState()
}

const val TIMELINE_TAG = "timeline"
private const val SCRUBBER_LINGERS_MS = 1_500L
private const val MONTH_STAYS_MS = 80L
