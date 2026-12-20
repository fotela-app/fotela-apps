package app.fotela.android.ui.trash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.photos.PhotoList
import app.fotela.android.ui.photos.PhotoSection
import app.fotela.android.ui.photos.SelectionTopBar
import app.fotela.android.ui.rememberReading
import app.fotela.library.LibraryClient
import coil3.ImageLoader
import coil3.SingletonImageLoader
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.TrashItem

/**
 * The library's trash: what is in it by the day it was moved, when each day's photos are removed for
 * good, and restoring. Nothing is deleted for good from here. [now] is today, for a test to set.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(
    library: Library,
    onBack: () -> Unit,
    now: Instant = remember { Instant.now() },
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    val context = LocalContext.current
    val dates = remember(context) { Dates(context) }
    val trashDates = remember(dates, now) { TrashDates(dates.zone, dates.locale, now) }
    val reading = rememberReading(library, "trash") { client -> readAllTrash(client, library.slug) }
    val trash = reading.value.orEmpty()
    val selection = reading.selection
    val scope = rememberCoroutineScope()
    val state = rememberLazyListState()
    val again: suspend () -> Unit = { context.app.libraries.refresh() }
    val canWrite = library.canWrite
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var refusal by remember { mutableStateOf<IOException?>(null) }
    var fabHeight by remember { mutableIntStateOf(0) }

    // Set before the change starts, so that a second press in the same frame sends nothing.
    fun restore(ids: List<String>) {
        if (busy || ids.isEmpty()) return
        busy = true
        scope.launch {
            try {
                library.change(Change.Restore(ids))
                selection.end()
                opened = null
            } catch (e: IOException) {
                refusal = e
            } finally {
                busy = false
            }
        }
    }

    BackHandler(selection.on) { selection.end() }
    val shown = opened?.let { id -> trash.firstOrNull { it.item.id == id } }
    if (shown != null) {
        TrashPhoto(
            shown, library, dates, trashDates, imageLoader, busy,
            onRestore = { restore(listOf(shown.item.id)) },
            onBack = { opened = null },
        )
    } else {
        val count = if (selection.on) selection.count else trash.size
        val enabled = !busy && (!selection.on || selection.count > 0)
        Scaffold(
            containerColor = colours.bg,
            topBar = {
                if (selection.on) {
                    Box(Modifier.windowInsetsPadding(WindowInsets.statusBars)) { SelectionTopBar(selection) }
                } else {
                    TopAppBar(
                        title = { Text(stringResource(R.string.trash), Modifier.semantics { heading() }) },
                        navigationIcon = { IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
                        actions = {
                            if (canWrite && trash.isNotEmpty()) {
                                IconButton({ selection.start() }) { Icon(Icons.Select, stringResource(R.string.select), tint = colours.ink) }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
                    )
                }
            },
            floatingActionButton = {
                if (canWrite && trash.isNotEmpty()) {
                    ExtendedFloatingActionButton(
                        onClick = {
                            if (enabled) {
                                if (selection.on) restore(selection.picked.map { it.id }) else asking = true
                            }
                        },
                        icon = { Icon(Icons.Restore, pluralStringResource(R.plurals.trash_restore, count, count)) }, // TalkBack is not given the text.
                        text = { Text(pluralStringResource(R.plurals.trash_restore, count, count)) },
                        modifier = Modifier
                            .onSizeChanged { fabHeight = it.height }
                            .alpha(if (enabled) 1f else 0.38f)
                            .semantics { if (!enabled) disabled() },
                    )
                }
            },
        ) { inner ->
            Box(Modifier.padding(inner).fillMaxSize()) {
                Read(reading, again) { list ->
                    if (list.isEmpty()) {
                        Explain(stringResource(R.string.trash_empty), "", Icons.Trash)
                    } else {
                        val sections = remember(list, trashDates) {
                            trashDays(list, trashDates.zone).map { day ->
                                PhotoSection(day.key, day.items.map { it.item }, heading = { TrashHeading(day, trashDates) })
                            }
                        }
                        PhotoList(
                            sections, library,
                            onOpen = { item -> opened = item.id },
                            // Readers cannot select, so a long press does nothing for them.
                            selection = if (canWrite) selection else null,
                            inTrash = true,
                            state = state,
                            imageLoader = imageLoader,
                            before = {
                                item("intro") {
                                    Text(
                                        pluralStringResource(R.plurals.trash_intro, list.size, list.size),
                                        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                        color = colours.muted, style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            },
                            // The last row scrolls clear of the button, whatever its height at this text size.
                            after = {
                                if (canWrite) item("end") { Spacer(Modifier.height(with(LocalDensity.current) { fabHeight.toDp() } + 24.dp)) }
                            },
                        )
                    }
                }
            }
        }
        if (asking) {
            Confirm(
                title = pluralStringResource(R.plurals.trash_restore_question, trash.size, trash.size),
                text = pluralStringResource(R.plurals.trash_restore_detail, trash.size),
                yes = stringResource(R.string.trash_restore_action),
                onYes = {
                    asking = false
                    restore(trash.map { it.item.id })
                },
                onNo = { asking = false },
            )
        }
    }
    refusal?.let { problem ->
        AlertDialog(
            onDismissRequest = { refusal = null },
            title = { Text(stringResource(R.string.trash_could_not_restore)) },
            text = { Text(failureText(problem)) },
            confirmButton = { TextButton({ refusal = null }) { Text(stringResource(R.string.trash_ok)) } },
        )
    }
}

/** A day's heading: when its photos were moved, and the earliest day they are kept until at its end. */
@Composable
private fun TrashHeading(day: TrashDay, dates: TrashDates) {
    val title = when {
        day.date == null -> stringResource(R.string.trash_moved_on, day.raw)
        day.date == dates.today -> stringResource(R.string.trash_moved_today)
        day.date == dates.today.minusDays(1) -> stringResource(R.string.trash_moved_yesterday)
        else -> stringResource(R.string.trash_moved_on, dates.name(day.date))
    }
    // A flow, not a row: at a large text size the note goes under the day instead of breaking the day's name.
    FlowRow(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp).semantics(mergeDescendants = true) { heading() },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, color = colours.ink, style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.trash_kept_until, dates.keptUntil(day.items)), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Every page of the trash, in the order the server gives them. */
private suspend fun readAllTrash(client: LibraryClient, slug: String): List<TrashItem> {
    val all = ArrayList<TrashItem>()
    var after: String? = null
    do {
        val page = client.trash(slug, after)
        all += page.items
        after = page.next.takeIf { page.more }
    } while (after != null)
    return all
}
