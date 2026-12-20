package app.fotela.android.ui.photos

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fotela.android.R
import app.fotela.android.ui.Icons
import app.fotela.android.ui.colours
import coil3.ImageLoader
import coil3.compose.AsyncImage
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException
import uniffi.fotela_app_core.TimelineItem

/** Which photos are picked while the person selects. One for each screen that selects. */
@Stable
class Selection {
    var on by mutableStateOf(false)
        private set
    private val byId = mutableStateMapOf<String, TimelineItem>()

    val count: Int get() = byId.size
    val picked: List<TimelineItem> get() = byId.values.toList()
    operator fun contains(item: TimelineItem) = item.id in byId

    fun start(with: TimelineItem? = null) {
        byId.clear()
        with?.let { byId[it.id] = it }
        on = true
    }

    fun toggle(item: TimelineItem) {
        if (byId.remove(item.id) == null) byId[item.id] = item
    }

    fun add(items: List<TimelineItem>) = byId.putAll(items.associateBy { it.id })

    fun end() {
        on = false
        byId.clear()
    }
}

/** The wall-clock time the photo was taken at, where it was taken; null when not known. */
val TimelineItem.takenAt: LocalDateTime?
    get() = try {
        captured?.let(LocalDateTime::parse)
    } catch (_: DateTimeParseException) {
        null
    }

val TimelineItem.day: LocalDate? get() = takenAt?.toLocalDate()

val TimelineItem.video: Boolean get() = mime.startsWith("video/")

/**
 * A photo of the server's in a grid. [picture] is the address of its thumbnail, null when it can
 * have none. While [selection] is on a tap picks; a long press begins to select, where there is one.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryTile(
    item: TimelineItem,
    picture: String?,
    dates: Dates,
    imageLoader: ImageLoader,
    onOpen: (TimelineItem) -> Unit,
    modifier: Modifier = Modifier,
    selection: Selection? = null,
) {
    val selecting = selection?.on == true
    val picked = selecting && item in selection
    val length = item.durationMs?.toLong()
    val what = if (item.video && length != null) stringResource(R.string.timeline_video, spokenLength(length)) else stringResource(R.string.timeline_photo)
    val moment = remember(item.captured, dates) { item.takenAt?.let(dates::moment) } ?: stringResource(R.string.timeline_no_date)
    val heart = if (item.favorite) stringResource(R.string.timeline_favourite) else null
    val description = listOfNotNull(what, moment, heart).joinToString(", ")
    Tile(
        modifier
            .semantics {
                contentDescription = description
                if (selecting) selected = picked
            }
            .combinedClickable(
                role = if (selecting) Role.Checkbox else Role.Image,
                onLongClickLabel = if (selection != null && !selecting) stringResource(R.string.select) else null,
                onLongClick = if (selection != null && !selecting) ({ selection.start(item) }) else null,
            ) { if (selecting) selection.toggle(item) else onOpen(item) },
    ) {
        val inset = if (picked) Modifier.scale(0.86f).clip(RoundedCornerShape(6.dp)) else Modifier
        if (picture != null) {
            AsyncImage(picture, contentDescription = null, imageLoader = imageLoader, modifier = Modifier.fillMaxSize().then(inset), contentScale = ContentScale.Crop)
        } else {
            Text(
                item.name.orEmpty(), Modifier.align(Alignment.Center).padding(4.dp), color = colours.muted, fontSize = 11.sp,
                textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
        length?.let { TileLength(lengthText(it)) }
        if (item.liveVideo) TileMark(Icons.Motion, Alignment.BottomEnd)
        if (selecting) PickMark(picked) else if (item.favorite) TileMark(Icons.HeartFull, Alignment.TopStart)
    }
}

/** The circle that says whether a photo is picked. */
@Composable
private fun BoxScope.PickMark(picked: Boolean) = Box(
    Modifier.align(Alignment.TopStart).offset(6.dp, 6.dp).size(22.dp)
        .background(if (picked) colours.accent else Color.Black.copy(alpha = 0.18f), CircleShape).border(2.dp, Color.White, CircleShape),
    contentAlignment = Alignment.Center,
) {
    if (picked) Icon(Icons.Check, contentDescription = null, Modifier.size(14.dp), tint = colours.onAccent)
}

/** What stands in place of a screen's top bar while the person selects. */
@Composable
fun SelectionTopBar(selection: Selection, onSelectDay: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().background(colours.tint).heightIn(min = 64.dp).padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    IconButton(selection::end) { Icon(Icons.Close, stringResource(R.string.stop_selecting), tint = colours.tintInk) }
    val title = if (selection.count == 0) stringResource(R.string.select_photos) else pluralStringResource(R.plurals.selected, selection.count, selection.count)
    Text(
        title, Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading(); liveRegion = LiveRegionMode.Polite },
        color = colours.tintInk, style = MaterialTheme.typography.titleLarge,
    )
    if (onSelectDay != null) TextButton(onSelectDay) { Text(stringResource(R.string.select_day), color = colours.tintInk) }
}
