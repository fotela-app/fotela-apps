package app.fotela.android.ui.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Asked
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.photos.PhotoList
import app.fotela.android.ui.photos.PhotoSection
import app.fotela.android.ui.rememberAsking
import app.fotela.android.ui.rememberReading
import app.fotela.library.LibraryClient
import app.fotela.library.leaveOut
import app.fotela.library.letIn
import app.fotela.library.waiting
import app.fotela.server.ServerException
import coil3.ImageLoader
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.TimelineItem
import uniffi.fotela_app_core.waitingItems

/** What waits, by the guest who added it, guests in the order the server first named them. */
@Immutable
class WaitingGroups(val ids: Set<String>, val guests: List<Guest>) {
    @Immutable
    class Guest(val name: String, val items: List<TimelineItem>)
}

private suspend fun readWaiting(client: LibraryClient, album: String): WaitingGroups {
    val assets = client.waiting(album)
    return withContext(Dispatchers.Default) {
        WaitingGroups(
            assets.map { it.id }.toSet(),
            assets.groupBy { it.guestName }.map { (name, some) -> WaitingGroups.Guest(name, waitingItems(some)) },
        )
    }
}

/** The photos guests added to an album, which wait to be let in; every one is picked by pressing it. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WaitingScreen(
    library: Library,
    albumId: String,
    onBack: () -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    val context = LocalContext.current
    val reading = rememberReading(library, "waiting/$albumId") { client -> readWaiting(client, albumId) }
    val asking = rememberAsking("waiting/${library.slug}/$albumId")
    val selection = reading.selection
    var leaving by rememberSaveable { mutableStateOf(false) }
    val waiting = reading.value
    val refusal = asking.problem
    // The link, or the right to add here, is gone: nothing is left to press.
    val gone = listOf(refusal, reading.problem).firstOrNull { (it as? ServerException)?.status.let { s -> s == 403 || s == 404 } }

    LaunchedEffect(Unit) { if (!selection.on) selection.start() }
    // What was picked and is no longer waiting drops out; the rest stays picked.
    LaunchedEffect(waiting) {
        if (waiting != null) {
            val keep = selection.picked.filter { it.id in waiting.ids }
            if (keep.size != selection.count) {
                selection.start()
                selection.add(keep)
            }
        }
    }
    asking.Asked(SETTLE) { if (reading.value?.ids?.isEmpty() == true) onBack() }

    // The request that was made: the reading after it shows what the server holds now, also after a refusal.
    fun settle(ids: List<String>, letIn: Boolean) {
        if (ids.isEmpty()) return
        asking.ask(SETTLE) {
            try {
                library.toTheEnd {
                    try {
                        if (letIn) library.client.letIn(albumId, ids) else library.client.leaveOut(albumId, ids)
                    } finally {
                        context.app.libraries.refresh()
                    }
                }
            } finally {
                reading.read { readWaiting(library.client, albumId) }
            }
        }
    }

    val free = asking.working == null
    val picked = selection.count
    Scaffold(
        containerColor = colours.bg,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.waiting_title), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
                actions = {
                    if (gone == null && waiting != null && waiting.ids.isNotEmpty()) {
                        TextButton({ settle(waiting.ids.toList(), letIn = true) }, enabled = free, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.collect_add_all))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
            )
        },
        bottomBar = {
            if (gone == null && waiting != null && waiting.ids.isNotEmpty()) {
                Surface(color = colours.nav) {
                    FlowRow(
                        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 16.dp, vertical = 8.dp),
                        Arrangement.spacedBy(10.dp, Alignment.End), Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton({ leaving = true }, Modifier.heightIn(min = 48.dp), enabled = free && picked > 0) {
                            Text(stringResource(R.string.collect_leave_out), maxLines = 1)
                        }
                        Button(
                            { settle(selection.picked.map { it.id }, letIn = true) }, Modifier.heightIn(min = 48.dp), enabled = free && picked > 0,
                        ) { Text(stringResource(R.string.waiting_let_in, picked), maxLines = 1) }
                    }
                }
            }
        },
    ) { inner ->
        Box(Modifier.padding(inner)) {
            if (gone != null) {
                Explain(collectFailure(gone), "", Icons.Photos) { BackButton(onBack) }
            } else {
                Read(reading, { context.app.libraries.refresh() }) { list ->
                    if (list.ids.isEmpty()) {
                        Explain(stringResource(R.string.waiting_none), "", Icons.Photos) { BackButton(onBack) }
                    } else {
                        val sections = remember(list) {
                            list.guests.map { guest -> PhotoSection(guest.name, guest.items, heading = { GuestHeading(guest) }) }
                        }
                        PhotoList(
                            sections, library, onOpen = {}, selection = selection, imageLoader = imageLoader,
                            before = {
                                if (refusal != null) {
                                    item("problem") {
                                        Text(
                                            collectFailure(refusal), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                            color = colours.danger, style = MaterialTheme.typography.bodyMedium,
                                        )
                                    }
                                }
                            },
                            after = {
                                item("note") {
                                    Text(
                                        stringResource(R.string.waiting_note), Modifier.padding(16.dp),
                                        color = colours.muted, style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
    if (leaving) {
        Confirm(
            title = pluralStringResource(R.plurals.collect_leave_out_question, picked, picked),
            text = pluralStringResource(R.plurals.collect_leave_out_detail, picked),
            yes = stringResource(R.string.collect_leave_out),
            onYes = {
                leaving = false
                settle(selection.picked.map { it.id }, letIn = false)
            },
            onNo = { leaving = false },
            dangerous = true,
        )
    }
}

private const val SETTLE = "settle"

@Composable
private fun BackButton(onBack: () -> Unit) = FilledTonalButton(onBack) { Text(stringResource(R.string.back)) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuestHeading(guest: WaitingGroups.Guest) = FlowRow(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp).semantics(mergeDescendants = true) { heading() },
    Arrangement.SpaceBetween, Arrangement.Center,
) {
    Text(stringResource(R.string.waiting_from, guest.name), color = colours.ink, style = MaterialTheme.typography.titleSmall)
    Text(pluralStringResource(R.plurals.collect_photos, guest.items.size, guest.items.size), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
}
