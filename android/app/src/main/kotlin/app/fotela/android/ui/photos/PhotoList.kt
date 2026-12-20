package app.fotela.android.ui.photos

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.fotela.android.data.Library
import coil3.ImageLoader
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.TimelineItem
import uniffi.fotela_app_core.justify
import uniffi.fotela_app_core.rowHeightFor

/** Photos that belong together in a [PhotoList]. [key] is its own among the sections. */
class PhotoSection(val key: String, val items: List<TimelineItem>, val heading: (@Composable () -> Unit)? = null)

/**
 * Photos in rows, not by day: an album, what a tag holds, the trash, what a search found. [square]
 * gives three equal tiles to a row, or more on a wide screen; otherwise each photo has its own shape.
 * [before] and [after] are the list's other items, which scroll with it.
 */
@Composable
fun PhotoList(
    sections: List<PhotoSection>,
    library: Library,
    onOpen: (TimelineItem) -> Unit,
    modifier: Modifier = Modifier,
    selection: Selection? = null,
    square: Boolean = false,
    inTrash: Boolean = false,
    state: LazyListState = rememberLazyListState(),
    padding: PaddingValues = PaddingValues(0.dp),
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
    before: LazyListScope.() -> Unit = {},
    after: LazyListScope.() -> Unit = {},
) = BoxWithConstraints(modifier.fillMaxSize()) {
    val context = LocalContext.current
    val dates = remember(context) { Dates(context) }
    val width = maxWidth.value.toDouble()
    // The rows before stay until the new ones are there, and the list with them.
    val laid by produceState<List<Pair<PhotoSection, List<RowEntry>>>?>(null, sections, width, square) {
        value = withContext(Dispatchers.Default) { sections.map { it to rows(it, width, square) } }
    }
    val shown = laid ?: return@BoxWithConstraints
    LazyColumn(Modifier.fillMaxSize().testTag(PHOTO_LIST_TAG), state, padding) {
        before()
        for ((section, rows) in shown) {
            section.heading?.let { item("h:${section.key}", "heading") { it() } }
            items(rows, key = { it.key }, contentType = { "row" }) { row ->
                JustifiedRow(row) { cell, place ->
                    val item = section.items[cell.index]
                    val picture = remember(item.id, item.version, inTrash) { library.picture(item, THUMBNAIL_EDGE, inTrash) }
                    LibraryTile(item, picture, dates, imageLoader, onOpen, place, selection)
                }
            }
        }
        after()
    }
}

private fun rows(section: PhotoSection, width: Double, square: Boolean): List<RowEntry> {
    if (!square) {
        return justify(section.items.map { it.aspect }, width, rowHeightFor(width), TILE_GAP).mapIndexed { n, row ->
            RowEntry("r:${section.key}:$n", "", null, row.height.toFloat(), row.cells.map { RowCell(it.index.toInt(), it.x.toFloat(), it.width.toFloat()) })
        }
    }
    val columns = maxOf(3, (width / SQUARE).toInt())
    val edge = ((width - (columns - 1) * TILE_GAP) / columns).toFloat()
    return section.items.indices.chunked(columns).mapIndexed { n, row ->
        RowEntry("r:${section.key}:$n", "", null, edge, row.mapIndexed { at, index -> RowCell(index, at * (edge + TILE_GAP.toFloat()), edge) })
    }
}

/** About how wide a square tile is on a wide screen, in dp. */
private const val SQUARE = 160.0
const val PHOTO_LIST_TAG = "photo-list"
