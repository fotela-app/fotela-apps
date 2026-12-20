package app.fotela.android.ui.share

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.Tone
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.photos.Banner
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.rememberAsking
import app.fotela.android.ui.rememberReading
import app.fotela.library.leaveAlbum
import app.fotela.library.leaveLibrary
import app.fotela.library.sharedSeen
import app.fotela.library.sharedWithMe
import coil3.ImageLoader
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.SharedLibrary
import uniffi.fotela_app_core.anyNew
import uniffi.fotela_app_core.mayLeaveLibrary
import uniffi.fotela_app_core.thumbnailPath

/** What was new when the list was first shown: the dots stay for the visit, though the server is told at once. */
private class Visit : ViewModel() {
    var told = false
    var fresh by mutableStateOf(emptySet<String>())
}

/**
 * The libraries and albums others share with this account. [syncedTo] is the library this phone
 * sends its photos to, which cannot be left.
 */
@Composable
fun SharedScreen(
    account: ServerAccount,
    onLibrary: (String) -> Unit,
    onAlbum: (String) -> Unit,
    onBack: () -> Unit,
    syncedTo: String? = LocalContext.current.app.libraries.state.collectAsStateWithLifecycle().value.syncedTo,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    val context = LocalContext.current
    val reading = rememberReading(account, "shared") { it.sharedWithMe() }
    val visit = viewModel(key = "shared/visit") { Visit() }
    val seen = rememberAsking("shared/seen")
    val leave = rememberAsking("shared/leave")
    // `L:` or `A:` and the slug or the id, so that what is asked survives turning the phone.
    var leaving by rememberSaveable { mutableStateOf<String?>(null) }
    var cannot by rememberSaveable { mutableStateOf<String?>(null) }
    val list = reading.value

    // Not through `account.change`, which would have every screen read again and the dots gone.
    LaunchedEffect(list) {
        if (list != null && !visit.told && withContext(Dispatchers.Default) { anyNew(list) }) {
            visit.told = true
            visit.fresh = list.libraries.filter { it.new }.map { "L:${it.slug}" }.toSet() + list.albums.filter { it.new }.map { "A:${it.albumId}" }
            seen.ask("seen") { account.client.sharedSeen() }
        }
    }

    SharePage(stringResource(R.string.shared_with_you), onBack) {
        Read(reading, { context.app.libraries.refresh() }) { now ->
            if (now.libraries.isEmpty() && now.albums.isEmpty()) {
                Explain(stringResource(if (account.administrator) R.string.share_administrator else R.string.share_nothing), "", Icons.People)
            } else {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    leave.problemOf("leave")?.let { Banner(Icons.Info, shareFailure(it), Tone.Bad) }
                    if (now.libraries.isNotEmpty()) {
                        Heading(stringResource(R.string.share_libraries))
                        for (one in now.libraries) {
                            val key = "L:${one.slug}"
                            ListRow(
                                one.name, detail = levelOf(one),
                                onClick = { onLibrary(one.slug) },
                            ) {
                                if (one.new || key in visit.fresh) NewDot()
                                LeaveButton(one.name, leave.working == null) {
                                    if (mayLeaveLibrary(one.slug, syncedTo)) leaving = key else cannot = key
                                }
                            }
                        }
                    }
                    if (now.albums.isNotEmpty()) {
                        Heading(stringResource(R.string.albums))
                        for (one in now.albums) {
                            val key = "A:${one.albumId}"
                            val cover = one.cover?.takeIf { it.thumb }?.let { account.client.server.url(thumbnailPath(it.id, 256u, it.version)).toString() }
                            AlbumLine(one.title, one.count.toInt(), cover, imageLoader, onClick = { onAlbum(one.albumId) }) {
                                if (one.new || key in visit.fresh) NewDot()
                                LeaveButton(one.title, leave.working == null) { leaving = key }
                            }
                        }
                    }
                }
            }
        }
    }

    val asked = leaving
    val askedName = asked?.let { key ->
        val id = key.drop(2)
        if (key.startsWith("L:")) list?.libraries?.find { it.slug == id }?.name else list?.albums?.find { it.albumId == id }?.title
    }
    if (asked != null && askedName != null) {
        Confirm(
            stringResource(R.string.share_leave_title, askedName), stringResource(R.string.share_leave_text), stringResource(R.string.share_leave),
            onYes = {
                leaving = null
                val id = asked.drop(2)
                leave.ask("leave") {
                    account.change { client -> if (asked.startsWith("L:")) client.leaveLibrary(id) else client.leaveAlbum(id) }
                }
            },
            onNo = { leaving = null },
            dangerous = true,
        )
    }
    val stays = cannot?.let { key -> list?.libraries?.find { "L:${it.slug}" == key }?.name }
    if (stays != null) {
        AlertDialog(
            onDismissRequest = { cannot = null },
            title = { Text(stringResource(R.string.share_syncs_title, stays)) },
            text = { Text(stringResource(R.string.share_syncs_text)) },
            confirmButton = { TextButton({ cannot = null }) { Text(stringResource(R.string.share_ok)) } },
        )
    }
}

@Composable
private fun levelOf(one: SharedLibrary) = stringResource(if (one.level == "writer") R.string.share_can_add else R.string.share_can_view)

@Composable
private fun LeaveButton(name: String, enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.share_leave_named, name)
    TextButton(onClick, Modifier.semantics { contentDescription = label }, enabled = enabled) {
        Text(stringResource(R.string.share_leave), color = if (enabled) colours.danger else colours.muted)
    }
}

/** The small mark on what is new. */
@Composable
private fun NewDot() {
    val new = stringResource(R.string.shared_new)
    Box(Modifier.size(8.dp).clip(CircleShape).background(colours.accent).semantics { contentDescription = new })
}
