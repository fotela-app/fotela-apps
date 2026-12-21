package app.fotela.android.ui.sync

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.colours
import app.fotela.sync.PhotoAccess
import app.fotela.sync.SyncChoice
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.serverName

/**
 * What to sync, after the first login. [onStart] is given what was chosen; it is not called while
 * the photos cannot be seen or no folder is chosen.
 */
@Composable
fun SetupPage(
    login: String,
    server: String,
    library: String,
    folders: List<PhoneFolder>?,
    access: PhotoAccess,
    /** Whether Android asks about notifications after "Start sync". */
    asksForNotices: Boolean,
    onAllow: () -> Unit,
    onNotNow: () -> Unit,
    onStart: (everything: Boolean, folders: Set<String>) -> Unit,
) {
    val all = folders.orEmpty()
    var everything by rememberSaveable { mutableStateOf(true) }
    // Null until the person changes it, so that folders read later still get their first choice.
    var changed by rememberSaveable { mutableStateOf<Set<String>?>(null) }
    val picked = changed ?: defaultFolders(all)
    val ready = access.sees() && picked.isNotEmpty()
    Scaffold(
        containerColor = colours.bg,
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().background(colours.bg).navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onNotNow, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.setup_not_now)) }
                Spacer(Modifier.width(8.dp))
                Button({ onStart(everything, picked) }, Modifier.heightIn(min = 48.dp), enabled = ready) { Text(stringResource(R.string.setup_start)) }
            }
        },
    ) { inner ->
        Column(Modifier.padding(inner).verticalScroll(rememberScrollState()).padding(top = 32.dp)) {
            Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.size(56.dp).background(colours.tint, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.CloudUp, contentDescription = null, tint = colours.tintInk)
                }
                Text(
                    stringResource(R.string.setup_mark_title),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium,
                )
                // Nothing was sent yet: here a person sees whose account it is before anything is.
                Text(stringResource(R.string.setup_logged_in, login, server), color = colours.ink, style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.setup_lead, library), color = colours.muted, style = MaterialTheme.typography.bodyLarge)
            }
            Heading(stringResource(R.string.setup_which_photos))
            val total = all.filter { it.id in picked }.sumOf { it.count }
            ListRow(
                stringResource(R.string.setup_everything),
                Modifier.selectable(everything, role = Role.RadioButton) { everything = true },
                detail = if (total == 0) stringResource(R.string.setup_everything_checked)
                else pluralStringResource(R.plurals.setup_everything_detail, total, count(total)),
            ) { RadioButton(everything, onClick = null) }
            ListRow(
                stringResource(R.string.setup_from_now_on),
                Modifier.selectable(!everything, role = Role.RadioButton) { everything = false },
                detail = stringResource(R.string.setup_from_now_on_detail),
            ) { RadioButton(!everything, onClick = null) }
            Heading(stringResource(R.string.setup_folders))
            if (folders?.isEmpty() == true && access.sees()) ListRow(stringResource(R.string.setup_no_folders), icon = Icons.Folder)
            if (!access.sees()) AsksForPhotos(onAllow) else FolderRows(all, picked, keepOne = false) { id ->
                changed = if (id in picked) picked - id else picked + id
            }
            if (asksForNotices) Text(
                stringResource(R.string.setup_asks_notices), Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                color = colours.muted, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** After the first login: what to sync, kept when the person starts. */
@Composable
fun SetupScreen(onDone: () -> Unit, onNotNow: () -> Unit) {
    val app = LocalContext.current.app
    val who by app.session.who.collectAsState()
    val permission by app.permission.state.collectAsState()
    val folders = rememberFolders()
    val allow = rememberAllow()
    val scope = rememberCoroutineScope()
    // Without notifications all of it works as well; Sync says that they are off.
    val asks = remember { app.says.asksForNotices() }
    val ask = rememberAskForNotices(orSettings = false, onDone)
    val account = who?.account
    SetupPage(
        login = account?.login.orEmpty(),
        server = account?.server?.let(::serverName).orEmpty(),
        library = account?.libraryName.orEmpty(),
        folders = folders, access = permission.access, asksForNotices = asks, onAllow = allow, onNotNow = onNotNow,
        onStart = { everything, picked ->
            val slug = account?.library ?: return@SetupPage
            scope.launch {
                withContext(Dispatchers.IO) {
                    app.store.change { it.copy(choice = SyncChoice(slug, Instant.now(), everything, picked)) }
                }
                ask()
            }
        },
    )
}
