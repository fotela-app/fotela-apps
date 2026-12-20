package app.fotela.android.ui.trash

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.photos.takenAt
import app.fotela.android.ui.viewer.LightBarIcons
import app.fotela.android.ui.viewer.OnStage
import app.fotela.android.ui.viewer.OnStageMuted
import app.fotela.android.ui.viewer.Stage
import app.fotela.android.ui.viewer.ViewerTopBar
import coil3.ImageLoader
import coil3.compose.AsyncImage
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import uniffi.fotela_app_core.TrashItem

/** The edge of a trashed photo's picture, in pixels: the full-screen one. */
private const val PICTURE_EDGE = 1440u

/**
 * The trash's times as a person reads them: in the phone's zone and language. A day more than 183
 * days from [now] has its year; [now] is a parameter so that a test can say what today is.
 */
class TrashDates(val zone: ZoneId, val locale: Locale, val now: Instant) {
    /** Today, in the phone's zone. */
    val today: LocalDate = now.atZone(zone).toLocalDate()
    private val withoutYear = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMMM"), locale)
    private val withYear = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMMMy"), locale)

    /** "12 December", or "12 December 2026" when the day is far from now. */
    fun name(day: LocalDate): String {
        val far = Duration.between(now, day.atStartOfDay(zone).toInstant()).abs() > Duration.ofDays(FAR_DAYS)
        return (if (far) withYear else withoutYear).format(day)
    }

    /** The day of a time the server gave; the text as it is when it is not a time. */
    fun dayOf(text: String): String = parseInstant(text)?.let { name(it.atZone(zone).toLocalDate()) } ?: text

    /** The earliest "kept until" of [items], as a day. */
    fun keptUntil(items: List<TrashItem>): String {
        val earliest = items.mapNotNull { parseInstant(it.keptUntil) }.minOrNull() ?: return items.first().keptUntil
        return name(earliest.atZone(zone).toLocalDate())
    }

    private companion object {
        const val FAR_DAYS = 183L
    }
}

/** The photos moved to the trash on one day; [date] is null when their time cannot be read, and [raw] is then that text. */
class TrashDay(val date: LocalDate?, val raw: String, val items: List<TrashItem>) {
    val key: String get() = date?.toString() ?: "raw:$raw"
}

/** The trashed photos by the day they were moved in [zone], the newest day first; days whose time cannot be read come last. */
fun trashDays(items: List<TrashItem>, zone: ZoneId): List<TrashDay> {
    val dated = items
        .mapNotNull { item -> parseInstant(item.trashedAt)?.let { it.atZone(zone).toLocalDate() to item } }
        .groupBy({ it.first }, { it.second })
        .map { (day, of) -> TrashDay(day, "", of) }
        .sortedByDescending { it.date }
    val undated = items.filter { parseInstant(it.trashedAt) == null }
        .groupBy { it.trashedAt }
        .map { (raw, of) -> TrashDay(null, raw, of) }
    return dated + undated
}

/** One photo of the trash, full screen on black: when it was taken, when it was moved and kept until, and restoring. */
@Composable
fun TrashPhoto(
    entry: TrashItem,
    library: Library,
    dates: Dates,
    trashDates: TrashDates,
    imageLoader: ImageLoader,
    busy: Boolean,
    onRestore: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    LightBarIcons()
    val taken = entry.item.takenAt?.let { dates.moment(it) } ?: stringResource(R.string.timeline_no_date)
    val moved = stringResource(R.string.trash_photo_moved, trashDates.dayOf(entry.trashedAt), trashDates.dayOf(entry.keptUntil))
    Box(Modifier.fillMaxSize().background(Stage)) {
        val picture = library.picture(entry.item, PICTURE_EDGE, inTrash = true)
        if (picture != null) {
            AsyncImage(
                picture, contentDescription = stringResource(R.string.timeline_photo), imageLoader = imageLoader,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
            )
        } else {
            Text(entry.item.name.orEmpty(), Modifier.align(Alignment.Center).padding(32.dp), color = OnStageMuted, textAlign = TextAlign.Center)
        }
        ViewerTopBar(taken, "", onBack, Modifier.align(Alignment.TopStart))
        Column(
            // The words stay readable over a photo as tall as the phone.
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Stage.copy(alpha = 0.7f))))
                .windowInsetsPadding(WindowInsets.navigationBars).padding(start = 16.dp, end = 16.dp, top = 32.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(moved, color = OnStage, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            if (library.canWrite) {
                FilledTonalButton(onRestore, enabled = !busy) { Text(stringResource(R.string.trash_restore_action)) }
            }
        }
    }
}

private fun parseInstant(text: String): Instant? = try {
    Instant.parse(text)
} catch (_: DateTimeParseException) {
    null
}
