package app.fotela.android.ui.albums

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.Icons
import app.fotela.android.ui.MenuButton
import app.fotela.android.ui.Read
import app.fotela.android.ui.Tone
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.photos.Banner
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.photos.PhotoList
import app.fotela.android.ui.photos.PhotoSection
import app.fotela.android.ui.photos.SelectionTopBar
import app.fotela.android.ui.photos.takenAt
import app.fotela.android.ui.rememberReading
import app.fotela.android.ui.share.AlbumShareSheet
import app.fotela.server.ServerException
import coil3.ImageLoader
import coil3.SingletonImageLoader
import java.io.IOException
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.TimelineItem

private class AlbumRead(val album: Album, val items: List<TimelineItem>, val belongs: Boolean)

/**
 * One album with its photos. [onOpen] is given all of them, the one pressed, and the album when this
 * account may change it. An album shown by somebody else, or to a reader, is only looked at.
 */
@Composable
fun AlbumScreen(
    library: Library,
    albumId: String,
    onOpen: (List<TimelineItem>, TimelineItem, Album?) -> Unit,
    onBack: () -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
    /** For an album that is not of this library but shown to this account. */
    onOpenShown: (List<TimelineItem>, TimelineItem) -> Unit = { all, one -> onOpen(all, one, null) },
    onShownTo: () -> Unit = {},
    onWaiting: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sharing by rememberSaveable { mutableStateOf(false) }
    val reading = rememberReading(library, "album/$albumId") { client ->
        AlbumRead(client.album(albumId), client.albumItems(albumId), client.albums(library.slug).any { it.albumId == albumId })
    }
    val selection = reading.selection
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    // Deleted from here: that it is no longer there is no news while the screen goes.
    var leaving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<IOException?>(null) }
    val value = reading.value
    val editable = library.canWrite && value?.belongs == true
    val gone = !leaving && reading.problem.let { it is ServerException && it.status == 404 }

    BackHandler(selection.on) { selection.end() }

    // A change that was made is a screen read again; one that failed is said, and what was picked stays.
    fun change(what: Change, then: () -> Unit) {
        if (working) return
        working = true
        scope.launch {
            try {
                library.change(what)
                problem = null
                then()
            } catch (e: IOException) {
                problem = e
            } finally {
                working = false
            }
        }
    }

    Frame(
        "",
        onBack = onBack,
        actions = {
            if (editable && !gone) {
                IconButton({ sharing = true }) { Icon(Icons.Share, stringResource(R.string.share_album)) }
                MenuButton { close ->
                    DropdownMenuItem(
                        { Text(stringResource(R.string.select)) },
                        { close(); selection.start() },
                        leadingIcon = { Icon(Icons.Select, null) },
                        enabled = value.items.isNotEmpty(),
                    )
                    DropdownMenuItem({ Text(stringResource(R.string.album_rename)) }, { close(); renaming = true }, leadingIcon = { Icon(Icons.Pencil, null) })
                    DropdownMenuItem(
                        { Text(stringResource(R.string.album_delete), color = colours.danger) },
                        { close(); deleting = true },
                        leadingIcon = { Icon(Icons.Trash, null, tint = colours.danger) },
                    )
                }
            }
        },
        topBar = if (selection.on) ({
            Box(Modifier.background(colours.tint).windowInsetsPadding(WindowInsets.statusBars)) { SelectionTopBar(selection) }
        }) else null,
        bottomBar = if (selection.on) ({
            Box(Modifier.fillMaxWidth().background(colours.bg).windowInsetsPadding(WindowInsets.navigationBars).padding(16.dp), Alignment.Center) {
                FilledTonalButton(
                    {
                        val ids = selection.picked.map { it.id }
                        if (ids.isNotEmpty()) change(Change.AlbumRemove(albumId, ids)) { selection.end() }
                    },
                    Modifier.heightIn(min = 48.dp),
                    enabled = selection.count > 0 && !working,
                ) { Text(stringResource(R.string.album_remove)) }
            }
        }) else null,
    ) {
        Column(Modifier.fillMaxSize()) {
            problem?.let { Banner(Icons.Info, failureText(it), Tone.Bad) }
            if (gone) {
                Explain(stringResource(R.string.album_gone), "", Icons.Albums)
            } else {
                Read(reading, { context.app.libraries.refresh() }) { read ->
                    Pulling({ context.app.libraries.refresh() }) {
                        Photos(read, library, imageLoader, if (editable) selection else null) { one ->
                            if (read.belongs) onOpen(read.items, one, if (editable) read.album else null) else onOpenShown(read.items, one)
                        }
                    }
                }
            }
        }
    }

    if (sharing && editable && !gone) {
        // Closed first: the sheet would lie over the screen that opens.
        AlbumShareSheet(
            library, albumId, value.items, onShownTo = { sharing = false; onShownTo() }, onWaiting = { sharing = false; onWaiting() }, onClose = { sharing = false },
        )
    }
    if (renaming && value != null) {
        TitleDialog(
            stringResource(R.string.album_rename_title), stringResource(R.string.album_rename), value.album.title,
            change = { library.change(Change.AlbumRename(albumId, it)) },
            onClose = { renaming = false },
        )
    }
    if (deleting) {
        Confirm(
            stringResource(R.string.album_delete_title), stringResource(R.string.album_delete_detail), stringResource(R.string.album_delete),
            onYes = {
                deleting = false
                change(Change.AlbumDelete(albumId)) {
                    leaving = true
                    onBack()
                }
            },
            onNo = { deleting = false },
            dangerous = true,
        )
    }
}

@Composable
private fun Photos(
    read: AlbumRead,
    library: Library,
    imageLoader: ImageLoader,
    selection: app.fotela.android.ui.photos.Selection?,
    onOpen: (TimelineItem) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val dates = remember(context) { Dates(context) }
    val span = remember(read.items, dates) { albumSpan(read.items, dates) { a, b -> resources.getString(R.string.album_span, a, b) } }
    val count = pluralStringResource(R.plurals.albums_items, read.items.size, read.items.size)
    val summary = if (span == null) count else stringResource(R.string.album_summary, count, span)
    val head: LazyListScope.() -> Unit = {
        item(key = "head", contentType = "head") { Heading(read.album.title, summary) }
    }
    if (read.items.isEmpty()) {
        Column(Modifier.fillMaxSize()) {
            Heading(read.album.title, summary)
            Box(Modifier.weight(1f)) {
                Explain(stringResource(R.string.album_empty_title), stringResource(R.string.album_empty_detail), Icons.Albums)
            }
        }
    } else {
        val sections = remember(read.items) { listOf(PhotoSection("album", read.items)) }
        PhotoList(sections, library, onOpen, selection = selection, imageLoader = imageLoader, before = head)
    }
}

@Composable
private fun Heading(title: String, summary: String) = Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
    Text(title, Modifier.semantics { heading() }, color = colours.ink, style = MaterialTheme.typography.headlineMedium)
    Text(summary, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
}

/**
 * The months the dated photos of an album are from: `October 2026`, `September – October 2026`
 * (with [range] giving the dash), or `2025 – 2026`. Null when none has a date.
 */
internal fun albumSpan(items: List<TimelineItem>, dates: Dates, range: (String, String) -> String): String? {
    val months = items.mapNotNull { item -> item.takenAt?.let(YearMonth::from) }
    val first = months.minOrNull() ?: return null
    val last = months.max()
    return when {
        first == last -> dates.monthTitle(first)
        first.year == last.year -> range(dates.monthName(first), dates.monthTitle(last))
        else -> range(first.year.toString(), last.year.toString())
    }
}

/** `October 2026`: in full, where [Dates.month] is short. */
internal fun Dates.monthTitle(month: YearMonth): String = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMMy"), locale).format(month)

internal fun Dates.monthName(month: YearMonth): String = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMM"), locale).format(month)
