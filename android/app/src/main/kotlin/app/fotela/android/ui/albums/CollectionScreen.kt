package app.fotela.android.ui.albums

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.Opens
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.photos.PhotoList
import app.fotela.android.ui.photos.PhotoSection
import app.fotela.android.ui.rememberReading
import app.fotela.library.LibraryClient
import coil3.ImageLoader
import coil3.SingletonImageLoader
import java.text.NumberFormat
import java.time.YearMonth
import java.time.format.DateTimeParseException
import uniffi.fotela_app_core.Filter
import uniffi.fotela_app_core.TimelineItem

/** The favourites, the photos of a tag or a month, or those without a date. */
@Composable
fun CollectionScreen(
    library: Library,
    of: Collected,
    onOpen: (List<TimelineItem>, TimelineItem) -> Unit,
    onBack: () -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    val context = LocalContext.current
    val reading = rememberReading(library, "collection/${of.code()}") { client -> photosOf(client, library.slug, of) }
    val dates = remember(context) { Dates(context) }
    val title = when (of) {
        Collected.Favourites -> stringResource(R.string.favourites)
        Collected.Undated -> stringResource(R.string.no_date)
        is Collected.Tag -> of.name
        is Collected.Month -> try {
            dates.monthTitle(YearMonth.parse(of.month))
        } catch (_: DateTimeParseException) {
            of.month
        }
    }
    Frame(title, onBack = onBack) {
        Read(reading, { context.app.libraries.refresh() }) { items ->
            Pulling({ context.app.libraries.refresh() }) {
                if (items.isEmpty()) {
                    when (of) {
                        Collected.Favourites -> Explain(
                            stringResource(R.string.collection_favourites_empty_title), stringResource(R.string.collection_favourites_empty_detail), Icons.Heart,
                        )
                        Collected.Undated -> Explain(stringResource(R.string.collection_undated_empty_title), "", Icons.NoDate)
                        is Collected.Tag -> Explain(stringResource(R.string.collection_tag_empty_title), "", Icons.Tag)
                        is Collected.Month -> Explain(stringResource(R.string.collection_month_empty_title), "", Icons.Calendar)
                    }
                } else {
                    val sections = remember(items) { listOf(PhotoSection("collection", items)) }
                    val count = pluralStringResource(R.plurals.albums_items, items.size, items.size)
                    val head: LazyListScope.() -> Unit = {
                        item(key = "count", contentType = "head") {
                            Text(
                                count, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                                color = colours.muted, style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    PhotoList(sections, library, { onOpen(items, it) }, imageLoader = imageLoader, before = head)
                }
            }
        }
    }
}

private suspend fun photosOf(client: LibraryClient, slug: String, of: Collected): List<TimelineItem> = when (of) {
    Collected.Favourites -> client.collection(slug, Filter.Favorite)
    Collected.Undated -> client.collection(slug, Filter.Undated)
    is Collected.Tag -> client.collection(slug, Filter.Tag(of.name))
    is Collected.Month -> client.month(slug, of.month)
}

/** The library's tags. */
@Composable
fun TagsScreen(library: Library, onTag: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val reading = rememberReading(library, "tags") { client -> client.tags(library.slug) }
    val numbers = remember { NumberFormat.getIntegerInstance() }
    Frame(stringResource(R.string.tags), onBack = onBack) {
        Read(reading, { context.app.libraries.refresh() }) { tags ->
            Pulling({ context.app.libraries.refresh() }) {
                if (tags.isEmpty()) {
                    Explain(stringResource(R.string.tags_empty_title), stringResource(R.string.tags_empty_detail), Icons.Tag)
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(tags, key = { it.name }) { tag ->
                            ListRow(tag.name, icon = Icons.Tag, onClick = { onTag(tag.name) }) { Opens(numbers.format(tag.count.toLong())) }
                        }
                    }
                }
            }
        }
    }
}
