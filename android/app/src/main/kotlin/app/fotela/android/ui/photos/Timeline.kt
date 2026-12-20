package app.fotela.android.ui.photos

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fotela.android.R
import app.fotela.android.ui.colours
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import uniffi.fotela_app_core.justify
import uniffi.fotela_app_core.rowHeightFor

// The parts of a timeline: days, justified rows, tiles and the month scrubber, for the phone's
// photos and the server's.

/** Space between tiles and between rows, in dp. */
const val TILE_GAP = 3.0

/** Dates as a person reads them: in the phone's time zone and language. */
class Dates(val zone: ZoneId = ZoneId.systemDefault(), val locale: Locale = Locale.getDefault(), hour: Char = 'j') {
    /** With the clock of 12 or 24 hours the person set on the phone, not only their language's. */
    constructor(context: Context) : this(hour = if (DateFormat.is24HourFormat(context)) 'H' else 'h')

    private fun format(skeleton: String) = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)

    private val dayFormat = format("EEEdMMMy")
    private val monthFormat = format("MMMy")
    private val momentFormat = format("EEEdMMMy${hour}mm")
    private val timeFormat = format("${hour}mm")
    private val shortFormat = format("dMMMy")
    private val fullFormat = format("dMMMy${hour}mmss")

    fun dayOf(at: Instant): LocalDate = at.atZone(zone).toLocalDate()
    fun day(date: LocalDate): String = dayFormat.format(date)
    fun month(month: YearMonth): String = monthFormat.format(month)
    fun time(at: ZonedDateTime): String = timeFormat.format(at)
    fun short(date: LocalDate): String = shortFormat.format(date)
    fun full(at: ZonedDateTime): String = fullFormat.format(at)
    fun moment(at: Instant): String = momentFormat.format(at.atZone(zone))

    /** A time as a clock showed it where the photo was taken, whatever the phone's own zone is. */
    fun moment(at: LocalDateTime): String = momentFormat.format(at)
    fun time(at: LocalDateTime): String = timeFormat.format(at)
    fun full(at: LocalDateTime): String = fullFormat.format(at)
}

/** One tile of a row: which item, and where it stands in the row, in dp. */
@Immutable
class RowCell(val index: Int, val x: Float, val width: Float)

/** A line of the timeline: a day's heading, one of its rows, or a month not read yet. */
sealed interface TimelineEntry {
    /** Lasts while the same photos are in the same days, so the list keeps its place. */
    val key: String

    /** The day, as `2026-10-18`; [UNDATED] for photos without a date. */
    val day: String

    /** Null for photos without a date, which come last. */
    val month: YearMonth?
}

@Immutable
class DayEntry(override val key: String, override val day: String, override val month: YearMonth?, val title: String, val count: Int) : TimelineEntry

@Immutable
class RowEntry(override val key: String, override val day: String, override val month: YearMonth?, val height: Float, val cells: List<RowCell>) : TimelineEntry

/**
 * A month that is not read yet, as a heading over an empty block of about the height it will have.
 * It has the key of the month's first day, which takes its place: a list that stands anywhere in the
 * block then stands as far into the month once it is read.
 */
@Immutable
class WaitingEntry(override val key: String, override val month: YearMonth?, val title: String, val count: Int, val height: Float) : TimelineEntry {
    override val day get() = month?.toString() ?: UNDATED
}

/** Stands for the day and the month of photos without a date. */
const val UNDATED = "undated"

/** Where a month begins in [TimelineLayout.entries]. */
@Immutable
class MonthMark(val month: YearMonth, val label: String, val entry: Int)

/** Every day of a list of photos newest first, each with its justified rows, for one width. */
@Immutable
class TimelineLayout(val width: Double, val entries: List<TimelineEntry>, val months: List<MonthMark>) {
    fun indexOfKey(key: String) = entries.indexOfFirst { it.key == key }
    fun indexOfDay(day: String) = entries.indexOfFirst { it is DayEntry && it.day == day }
}

/** The layout of [entries], with the place each month begins at. */
fun timelineLayout(width: Double, entries: List<TimelineEntry>, dates: Dates): TimelineLayout {
    val months = ArrayList<MonthMark>()
    entries.forEachIndexed { n, entry ->
        val month = entry.month
        if (month != null && months.lastOrNull()?.month != month) months += MonthMark(month, dates.month(month), n)
    }
    return TimelineLayout(width, entries, months)
}

/**
 * Groups [items], newest first, by [day] (null for none, named [undated]) and justifies each day's
 * pictures to [width] dp. The cells index into [items]. The core is called once per day, so this is
 * for a thread that is not the main one. The first heading's key is [firstKey] when there is one.
 */
fun <T> timelineEntries(
    items: List<T>, width: Double, dates: Dates, day: (T) -> LocalDate?, aspect: (T) -> Double?, undated: String = "", firstKey: String? = null,
): List<TimelineEntry> {
    val rowHeight = rowHeightFor(width)
    val entries = ArrayList<TimelineEntry>(items.size / 2 + 16)
    val days = items.map(day)
    var start = 0
    while (start < items.size) {
        var end = start + 1
        while (end < items.size && days[end] == days[start]) end++
        val date = days[start]
        val name = date?.toString() ?: UNDATED
        val month = date?.let(YearMonth::from)
        entries += DayEntry(firstKey.takeIf { start == 0 } ?: "d:$name", name, month, date?.let(dates::day) ?: undated, end - start)
        val rows = justify((start until end).map { aspect(items[it]) }, width, rowHeight, TILE_GAP)
        rows.forEachIndexed { n, row ->
            entries += RowEntry("r:$name:$n", name, month, row.height.toFloat(), row.cells.map { RowCell(start + it.index.toInt(), it.x.toFloat(), it.width.toFloat()) })
        }
        start = end
    }
    return entries
}

/** What lies over a picture, whatever the theme: white, with a shadow to be seen on a pale one. */
private val overPicture = Color.White
private val shadowColour = Color.Black.copy(alpha = 0.55f)

/** A day's heading, with how many items it has at its right end. */
@Composable
fun DayTitle(title: String, count: Int) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp).semantics(mergeDescendants = true) { heading() },
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(title, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = colours.ink)
    Text(pluralStringResource(R.plurals.timeline_items, count, count), Modifier.padding(start = 12.dp), fontSize = 14.sp, color = colours.muted)
}

/** A row of tiles, each placed by the core. */
@Composable
fun JustifiedRow(row: RowEntry, tile: @Composable (RowCell, Modifier) -> Unit) = Box(Modifier.fillMaxWidth().height((row.height + TILE_GAP.toFloat()).dp)) {
    for (cell in row.cells) tile(cell, Modifier.offset(x = cell.x.dp).size(cell.width.dp, row.height.dp))
}

/** The ground of a picture before it is there, and when there is none. */
@Composable
fun Tile(modifier: Modifier, content: @Composable BoxScope.() -> Unit) = Box(modifier.background(colours.tile), content = content)

/** A video's length at the bottom right of its tile. */
@Composable
fun BoxScope.TileLength(text: String) = Text(
    text,
    Modifier.align(Alignment.BottomEnd).padding(6.dp),
    color = overPicture, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
    style = TextStyle(shadow = Shadow(shadowColour, Offset(0f, 1f), 3f)),
)

/** A small sign in a corner of a tile. */
@Composable
fun BoxScope.TileMark(icon: ImageVector, at: Alignment = Alignment.TopEnd) = Box(Modifier.align(at).padding(6.dp)) {
    Icon(icon, contentDescription = null, Modifier.offset(y = 1.dp).size(18.dp), tint = shadowColour)
    Icon(icon, contentDescription = null, Modifier.size(18.dp), tint = overPicture)
}

/** "0:24", or "1:02:05" from an hour on. */
fun lengthText(ms: Long): String {
    val seconds = ms / 1000
    val (h, m, s) = Triple(seconds / 3600, seconds / 60 % 60, seconds % 60)
    return if (h > 0) "%d:%02d:%02d".format(Locale.ROOT, h, m, s) else "%d:%02d".format(Locale.ROOT, m, s)
}

/** The same length as a person says it, for TalkBack. */
@Composable
fun spokenLength(ms: Long): String {
    val seconds = ms / 1000
    val (h, m, s) = Triple((seconds / 3600).toInt(), (seconds / 60 % 60).toInt(), (seconds % 60).toInt())
    return listOfNotNull(
        if (h > 0) pluralStringResource(R.plurals.timeline_spoken_hours, h, h) else null,
        if (m > 0) pluralStringResource(R.plurals.timeline_spoken_minutes, m, m) else null,
        if (s > 0 || seconds == 0L) pluralStringResource(R.plurals.timeline_spoken_seconds, s, s) else null,
    ).joinToString(" ")
}

private val LABEL_HEIGHT = 36.dp
private val HIT_HEIGHT = 48.dp

/**
 * The month label at the right edge: seen while the list scrolls and a moment after, standing at the
 * height its month has among all, and dragged to any month. [current] is the month at the top.
 */
@Composable
fun MonthScrubber(months: List<MonthMark>, current: YearMonth?, visible: Boolean, onPick: (MonthMark) -> Unit, modifier: Modifier = Modifier) {
    var dragged by remember { mutableStateOf<Int?>(null) }
    val index = dragged ?: months.indexOfFirst { it.month == current }.takeIf { it >= 0 } ?: return
    val shown = visible || dragged != null
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(250), label = "scrubber")
    val describedBy = stringResource(R.string.timeline_month)
    val density = LocalDensity.current
    // The label moves under the finger, so the finger is followed in the window's own coordinates.
    var trackTop by remember { mutableFloatStateOf(0f) }
    var label by remember { mutableStateOf<LayoutCoordinates?>(null) }
    BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { trackTop = it.positionInRoot().y }) {
        val track = with(density) { (maxHeight - HIT_HEIGHT).toPx() }.coerceAtLeast(1f)
        val last = (months.size - 1).coerceAtLeast(0)
        val fraction = if (last > 0) index / last.toFloat() else 0f
        Box(
            Modifier.align(Alignment.TopEnd)
                .offset { IntOffset(0, (fraction * track).roundToInt()) }
                .padding(end = 6.dp)
                .height(HIT_HEIGHT)
                .graphicsLayer { this.alpha = alpha }
                .onGloballyPositioned { label = it }
                .then(
                    if (!shown) Modifier else Modifier.pointerInput(months, track) {
                        detectVerticalDragGestures(onDragEnd = { dragged = null }, onDragCancel = { dragged = null }) { change, _ ->
                            change.consume()
                            val at = label?.localToRoot(change.position)?.y ?: return@detectVerticalDragGestures
                            val y = (at - trackTop - HIT_HEIGHT.toPx() / 2).coerceIn(0f, track)
                            val picked = if (last > 0) (y / track * last).roundToInt() else 0
                            if (picked != dragged) {
                                dragged = picked
                                onPick(months[picked])
                            }
                        }
                    },
                )
                .semantics {
                    contentDescription = describedBy
                    stateDescription = months[index].label
                    progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..last.toFloat(), (last - 1).coerceAtLeast(0))
                    setProgress { to ->
                        onPick(months[to.roundToInt().coerceIn(0, last)])
                        true
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // The label is sized in dp: a larger font would make it cover the photos.
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
                Surface(Modifier.height(LABEL_HEIGHT), shape = CircleShape, color = colours.surface, shadowElevation = 4.dp) {
                    Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                        Text(months[index].label, color = colours.ink, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
}
