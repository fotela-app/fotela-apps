package app.fotela.android.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Tone
import app.fotela.android.ui.albums.Collected
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.photos.Banner
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.photos.LibraryTile
import app.fotela.android.ui.photos.PhotoList
import app.fotela.android.ui.photos.PhotoSection
import app.fotela.android.ui.photos.THUMBNAIL_EDGE
import app.fotela.android.ui.photos.TILE_GAP
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import java.text.NumberFormat
import kotlinx.coroutines.flow.drop
import uniffi.fotela_app_core.Match
import uniffi.fotela_app_core.TimelineItem

/** The Search tab. [library] is null before there is a server. */
@Composable
fun SearchScreen(
    library: Library?, onSetUp: () -> Unit, onOpen: (List<TimelineItem>, TimelineItem) -> Unit, onAlbum: (String) -> Unit, onCollection: (Collected) -> Unit,
) {
    val context = LocalContext.current
    val model = viewModel(key = "search") { SearchModel(Dates(context)) }
    if (library == null) {
        LaunchedEffect(model) { model.forget() }
        return NoServer(onSetUp)
    }
    val libraries by context.app.libraries.state.collectAsStateWithLifecycle()
    SearchContent(model, library, libraries.administrator, SingletonImageLoader.get(context), onOpen, onAlbum, onCollection)
}

@Composable
private fun NoServer(onSetUp: () -> Unit) = Column(Modifier.fillMaxSize().background(colours.bg)) {
    Text(
        stringResource(R.string.search), Modifier.heightIn(min = 64.dp).padding(horizontal = 16.dp).padding(top = 16.dp).semantics { heading() },
        color = colours.ink, style = MaterialTheme.typography.titleLarge,
    )
    Explain(stringResource(R.string.search_unbound_title), stringResource(R.string.search_unbound_detail), Icons.Search) {
        FilledTonalButton(onSetUp) { Text(stringResource(R.string.set_up_sync)) }
    }
}

/** What stands under the field and the filters, in the order the checks are made. */
private enum class Stage { NamesOnly, Backwards, NotReady, NoWords, Failed, Searching, Found }

private fun SearchModel.stage() = when {
    !canSearch -> Stage.NamesOnly
    backwards -> Stage.Backwards
    standing?.ready == false -> Stage.NotReady
    trimmed.isEmpty() -> Stage.NoWords
    failed != null -> Stage.Failed
    !shown || standing == null -> Stage.Searching
    else -> Stage.Found
}

/** The screen for what [model] knows; [SearchScreen] has the model kept across tabs. */
@Composable
fun SearchContent(
    model: SearchModel,
    library: Library,
    administrator: Boolean,
    imageLoader: ImageLoader,
    onOpen: (List<TimelineItem>, TimelineItem) -> Unit,
    onAlbum: (String) -> Unit,
    onCollection: (Collected) -> Unit,
) {
    val context = LocalContext.current
    val dates = remember(context) { Dates(context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(library.slug, library.client, library.round) { model.bind(library) }
    // Read again every few seconds while search is being checked, and only while the screen is shown.
    LaunchedEffect(library.slug, library.client, library.round, model.canSearch, model.rewatch) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.watch() }
    }
    val stage = model.stage()
    val shown = model.shownItems
    val likelyCount = model.likelyCount
    val sections = remember(shown, likelyCount, stage) {
        if (stage != Stage.Found) {
            emptyList()
        } else {
            val best = shown.take(likelyCount)
            listOfNotNull(
                PhotoSection("likely", best).takeIf { best.isNotEmpty() },
                PhotoSection("less", shown.drop(best.size), heading = { LessLikelyHeading() }).takeIf { shown.size > best.size },
            )
        }
    }
    val hint = when {
        LocalDensity.current.fontScale > LARGE_TEXT -> stringResource(R.string.search)
        model.canSearch -> stringResource(R.string.search_hint_photos)
        else -> stringResource(R.string.search_hint_names)
    }
    Column(Modifier.fillMaxSize().background(colours.bg)) {
        SearchField(model.query, hint, model::type, model::submit, Modifier.padding(16.dp))
        if (model.canSearch) SearchFilterChips(model, dates, Modifier.padding(bottom = 8.dp))
        PhotoList(
            sections, library, onOpen = { onOpen(shown, it) }, Modifier.weight(1f), square = true, imageLoader = imageLoader,
            before = { photoStage(model, stage, administrator) },
            after = {
                photoActions(model, stage)
                names(model, stage, library, dates, imageLoader, onOpen, onAlbum, onCollection)
            },
        )
    }
}

/** The field: round, on a ground darker than the cards', with its icon at the start and "Clear" at the end. */
@Composable
private fun SearchField(text: String, hint: String, onChange: (String) -> Unit, onSearch: () -> Unit, modifier: Modifier = Modifier) = Surface(
    modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = colours.field,
) {
    // The model holds the words; the field starts with them, and tells the model of each change. Not
    // rememberTextFieldState, which would have Android keep the words on disk.
    val field = remember { TextFieldState(text) }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(field) { snapshotFlow { field.text.toString() }.drop(1).collect(onChange) }
    Row(Modifier.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Search, contentDescription = null, Modifier.padding(start = 16.dp, end = 12.dp), tint = colours.muted)
        BasicTextField(
            field, Modifier.weight(1f).testTag(FIELD_TAG), lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colours.ink),
            cursorBrush = SolidColor(colours.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
            onKeyboardAction = {
                onSearch()
                keyboard?.hide()
            },
            decorator = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (field.text.isEmpty()) Text(hint, color = colours.muted, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
        if (field.text.isNotEmpty()) {
            IconButton({ field.clearText() }) { Icon(Icons.Close, stringResource(R.string.search_clear), tint = colours.muted) }
        } else {
            Spacer(Modifier.size(16.dp))
        }
    }
}

@Composable
private fun LessLikelyHeading() = Text(
    stringResource(R.string.search_less_likely),
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).semantics { heading() },
    color = colours.ink, style = MaterialTheme.typography.titleSmall,
)

/** A line of text of the list, set in from the screen's edge like the rest. */
@Composable
private fun Line(text: String, modifier: Modifier = Modifier, colour: androidx.compose.ui.graphics.Color = colours.muted) =
    Text(text, modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), color = colour, style = MaterialTheme.typography.bodyMedium)

/** Above the photos: why there are none yet, or how many there are. */
private fun LazyListScope.photoStage(model: SearchModel, stage: Stage, administrator: Boolean) {
    when (stage) {
        Stage.NamesOnly -> Unit
        Stage.Backwards -> item("stage", "line") { Line(stringResource(R.string.search_backwards), colour = colours.danger) }
        Stage.NotReady -> item("stage", "line") {
            val reason = model.standing?.reason
            Column(Modifier.fillMaxWidth()) {
                Line(if (reason != null) stringResource(R.string.search_not_ready_reason, reason) else stringResource(R.string.search_not_ready), colour = colours.ink)
                if (administrator) Line(stringResource(R.string.search_not_ready_admin))
            }
        }
        Stage.NoWords -> item("stage", "line") { Line(stringResource(R.string.search_describe)) }
        Stage.Failed -> item("stage", "line") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.search_failed), color = colours.ink, style = MaterialTheme.typography.bodyLarge)
                model.failed?.let { Text(failureText(it), color = colours.danger, style = MaterialTheme.typography.bodyMedium) }
                TextButton(model::again) { Text(stringResource(R.string.try_again)) }
            }
        }
        Stage.Searching -> item("stage", "line") {
            val searching = stringResource(R.string.search_searching)
            Row(
                Modifier.fillMaxWidth().padding(16.dp).semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Text(searching, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Stage.Found -> {
            val shown = model.shownItems
            if (shown.isEmpty() && !model.lessLikely) {
                item("stage", "line") { Box(Modifier.height(NO_MATCH_HEIGHT)) { Explain(stringResource(R.string.search_no_match), "", Icons.Search) } }
            } else {
                item("stage", "line") {
                    val count = if (shown.isEmpty()) {
                        stringResource(R.string.search_no_close)
                    } else {
                        val photos = pluralStringResource(R.plurals.search_found, shown.size, shown.size)
                        val on = model.filtersOn
                        if (on > 0) stringResource(R.string.search_found_filtered, photos, pluralStringResource(R.plurals.search_filters_on, on, on)) else photos
                    }
                    Line(count)
                }
            }
        }
    }
}

/** After the photos: the rest of them on request, and how many were not looked at. */
private fun LazyListScope.photoActions(model: SearchModel, stage: Stage) {
    if (stage != Stage.Found) return
    if (model.lessLikely || model.more) {
        item("more", "action") {
            val text = if (model.lessLikely) R.string.search_show_less_likely else R.string.search_show_more
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                Button({ if (model.lessLikely) model.showLessLikely() else model.showMore() }, enabled = !model.loadingMore) {
                    Text(stringResource(text))
                    if (model.loadingMore) CircularProgressIndicator(Modifier.padding(start = 8.dp).size(18.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
    if (model.waiting > 0) {
        item("waiting", "line") {
            val n = model.waiting.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            Line(pluralStringResource(R.plurals.search_not_searched, n, n))
        }
    }
}

/** Below: the tags, albums and months whose names match what is typed, and the best tag's photos. */
private fun LazyListScope.names(
    model: SearchModel,
    stage: Stage,
    library: Library,
    dates: Dates,
    imageLoader: ImageLoader,
    onOpen: (List<TimelineItem>, TimelineItem) -> Unit,
    onAlbum: (String) -> Unit,
    onCollection: (Collected) -> Unit,
) {
    val found = model.found
    val typed = model.query.isNotBlank()
    val any = found.tags.isNotEmpty() || found.albums.isNotEmpty() || found.months.isNotEmpty()
    model.namesProblem?.let { problem -> item("names-problem", "banner") { Banner(Icons.NoNetwork, failureText(problem), Tone.Warn, Modifier.padding(top = 8.dp)) } }
    if (stage == Stage.NamesOnly) {
        if (!typed) return item("names-hint", "line") { Line(stringResource(R.string.search_names_hint)) }
        if (!any) return item("names-none", "line") { Line(stringResource(R.string.search_nothing_named, model.query)) }
    } else if (!typed) {
        return
    }
    if (found.tags.isNotEmpty()) {
        item("h:tags", "heading") { Heading(stringResource(R.string.tags)) }
        rows(found.tags, "tag", { it.candidate.key }) { match -> NameRow(match, { Icon(Icons.Tag, null, tint = colours.muted) }) { onCollection(Collected.Tag(match.candidate.key)) } }
    }
    if (found.albums.isNotEmpty()) {
        item("h:albums", "heading") { Heading(stringResource(R.string.albums)) }
        rows(found.albums, "album", { it.candidate.key }) { match ->
            val cover = model.covers[match.candidate.key]
            NameRow(match, { AlbumCover(cover, library, imageLoader) }) { onAlbum(match.candidate.key) }
        }
    }
    if (found.months.isNotEmpty()) {
        item("h:months", "heading") { Heading(stringResource(R.string.search_months)) }
        rows(found.months, "month", { it.candidate.key }) { match -> NameRow(match, { Icon(Icons.Calendar, null, tint = colours.muted) }) { onCollection(Collected.Month(match.candidate.key)) } }
    }
    val tag = found.bestTag ?: return
    item("tagged", "heading") {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.search_tagged, tag), Modifier.weight(1f).semantics { heading() },
                color = colours.ink, style = MaterialTheme.typography.titleMedium,
            )
            TextButton({ onCollection(Collected.Tag(tag)) }) { Text(stringResource(R.string.search_see_all)) }
        }
    }
    val preview = model.tagItems
    val problem = model.tagProblem
    when {
        problem != null -> item("tag-problem", "line") { Line(failureText(problem), colour = colours.danger) }
        preview == null -> item("tag-wait", "line") { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) } }
        else -> rows(preview.chunked(PREVIEW_COLUMNS), "preview", { it.first().id }) { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = (TILE_GAP / 2).dp), horizontalArrangement = Arrangement.spacedBy(TILE_GAP.dp)) {
                for (item in row) {
                    val picture = remember(item.id, item.version) { library.picture(item, THUMBNAIL_EDGE) }
                    LibraryTile(item, picture, dates, imageLoader, { onOpen(preview, it) }, Modifier.weight(1f).aspectRatio(1f))
                }
                repeat(PREVIEW_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private fun <T> LazyListScope.rows(list: List<T>, kind: String, key: (T) -> String, content: @Composable (T) -> Unit) =
    items(list.size, key = { "$kind:${key(list[it])}" }, contentType = { kind }) { content(list[it]) }

/** One name that matched: its sign, the name with the matched part bold, and how many photos it holds. */
@Composable
private fun NameRow(match: Match, icon: @Composable () -> Unit, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(start = 16.dp, end = 24.dp, top = 8.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { icon() }
    Text(highlighted(match), Modifier.weight(1f), color = colours.ink, style = MaterialTheme.typography.bodyLarge)
    Text(NumberFormat.getIntegerInstance().format(match.candidate.count.toLong()), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
}

/** The name with the matched part bold. The core counts [Match.start] and [Match.length] in UTF-16 units, as a Kotlin string does. */
internal fun highlighted(match: Match): AnnotatedString {
    val label = match.candidate.label
    val start = match.start.toInt().coerceIn(0, label.length)
    val end = (start + match.length.toInt()).coerceIn(start, label.length)
    return buildAnnotatedString {
        append(label.substring(0, start))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(label.substring(start, end)) }
        append(label.substring(end))
    }
}

@Composable
private fun AlbumCover(cover: TimelineItem?, library: Library, imageLoader: ImageLoader) {
    val picture = cover?.let { remember(it.id, it.version) { library.picture(it, THUMBNAIL_EDGE) } }
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.size(40.dp).clip(shape).background(colours.tile), contentAlignment = Alignment.Center) {
        if (picture != null) {
            AsyncImage(picture, contentDescription = null, imageLoader = imageLoader, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(Icons.Albums, contentDescription = null, tint = colours.muted)
        }
    }
}

const val FIELD_TAG = "search-field"
private const val PREVIEW_COLUMNS = 3

/** The room "No photos match." has in the list, which cannot give it all the height there is. */
private val NO_MATCH_HEIGHT = 280.dp

/** From this size of text on, the field's hint is one word. */
private const val LARGE_TEXT = 1.5f
