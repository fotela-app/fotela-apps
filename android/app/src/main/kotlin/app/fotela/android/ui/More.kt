package app.fotela.android.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.albums.Collected
import app.fotela.android.ui.account.appVersion
import app.fotela.android.ui.family.ChoiceDialog
import app.fotela.android.ui.family.MemberAvatar
import app.fotela.android.ui.sync.SyncCardView
import app.fotela.android.ui.sync.rememberCardActions
import app.fotela.android.ui.sync.rememberSyncCard
import app.fotela.library.devices
import app.fotela.library.sharedWithMe
import java.text.NumberFormat
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.Filter
import uniffi.fotela_app_core.anyNew
import uniffi.fotela_app_core.mayShareLibrary

@Composable
fun More(open: (String) -> Unit) {
    val app = LocalContext.current.app
    val who by app.session.who.collectAsStateWithLifecycle()
    val account = who?.account
    when {
        // Read from the phone in a moment; "No server yet" would be wrong until then.
        who == null -> Page(stringResource(R.string.more)) {}
        account == null -> MoreBefore(open)
        else -> Page(stringResource(R.string.more)) {
            val server = rememberServerAccount()
            Profile(server, account.login, open)
            SyncCardView(
                rememberSyncCard(), account.libraryName,
                rememberCardActions({ open(Full.LOGIN_AGAIN) }, { open(Full.SETUP) }, { open(Full.NOT_SENT) }),
                Modifier.padding(bottom = 16.dp),
            )
            val settings by app.store.settings.collectAsStateWithLifecycle()
            val detail = settings.choice?.let {
                stringResource(if (it.everything) R.string.sync_everything_into else R.string.sync_new_into, account.libraryName)
            }
            ListRow(stringResource(R.string.sync_title), icon = Icons.CloudUp, detail = detail, onClick = { open(Full.SYNC) }) { Opens() }
            val library = rememberLibrary()
            library?.let { InThisLibrary(it, open) }
            server?.let { PeopleAndSharing(it, library, open) }
            OnTheServer(server, account.server, open)
            About(open)
            LogOut { app.scope.launch { app.session.logOut() } }
        }
    }
}

/** Who is logged in. It opens their name, where that may be changed. */
@Composable
private fun Profile(server: ServerAccount?, login: String, open: (String) -> Unit) {
    val name = server?.account?.name ?: login
    val role = server?.account?.role?.let { stringResource(if (server.administrator) R.string.administrator else R.string.member) }
    Row(
        Modifier.fillMaxWidth()
            .then(if (server == null) Modifier else Modifier.clickable(onClickLabel = stringResource(R.string.change_your_name), role = Role.Button) { open(Full.OWN_NAME) })
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        if (server != null) MemberAvatar(server, name, 56.dp)
        Column(Modifier.weight(1f)) {
            Text(name, color = colours.ink, style = MaterialTheme.typography.titleLarge)
            Text(listOfNotNull(login, role).joinToString(" · "), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
        }
        if (server != null) Opens()
    }
}

@Composable
private fun OnTheServer(server: ServerAccount?, address: String, open: (String) -> Unit) {
    Heading(stringResource(R.string.account))
    val host = address.toUri().host ?: address
    // Only an administrator is told how the server is.
    if (server?.administrator == true) {
        ListRow(stringResource(R.string.server), icon = Icons.Server, detail = host, onClick = { open(Full.SERVER) }) { Opens() }
    } else {
        ListRow(stringResource(R.string.server), icon = Icons.Server, detail = host)
    }
    if (server == null) return
    val devices = rememberReading(server, "more/devices") { it.devices() }.value
    ListRow(stringResource(R.string.devices), icon = Icons.Devices, onClick = { open(Full.DEVICES) }) { Opens(devices?.let { number(it.size) }) }
    PasswordRow(server.account?.outside == true) { open(Full.PASSWORD) }
}

/** The way to a new password, or [elsewhere] where it is changed: the server has none of that person's. */
@Composable
internal fun PasswordRow(elsewhere: Boolean, onOpen: () -> Unit) =
    if (elsewhere) ListRow(stringResource(R.string.password), icon = Icons.Key, detail = stringResource(R.string.password_elsewhere))
    else ListRow(stringResource(R.string.new_password), icon = Icons.Key, onClick = onOpen) { Opens() }

@Composable
private fun About(open: (String) -> Unit) {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.line)
    ListRow(stringResource(R.string.about), icon = Icons.Info, onClick = { open(Full.ABOUT) }) { Opens(appVersion(LocalContext.current)) }
}

@Composable
private fun LogOut(onLogOut: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { asking = true }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Icon(Icons.LogOut, contentDescription = null, tint = colours.danger)
        Text(stringResource(R.string.log_out), color = colours.danger, style = MaterialTheme.typography.bodyLarge)
    }
    if (asking) {
        Confirm(
            stringResource(R.string.log_out_question), stringResource(R.string.log_out_detail), stringResource(R.string.log_out_yes),
            onYes = { asking = false; onLogOut() }, onNo = { asking = false }, dangerous = true,
        )
    }
}

private fun number(count: Int): String = NumberFormat.getIntegerInstance().format(count)

private class Counts(val favourites: Int, val tags: Int)

@Composable
private fun InThisLibrary(library: Library, open: (String) -> Unit) {
    val counts = rememberReading(library, "more") { Counts(it.count(library.slug, Filter.Favorite), it.tags(library.slug).size) }.value
    Heading(stringResource(R.string.in_this_library))
    LibraryRow(R.string.favourites, Icons.Heart, counts?.favourites) { open(Full.collection(Collected.Favourites)) }
    LibraryRow(R.string.tags, Icons.Tag, counts?.tags) { open(Full.TAGS) }
    LibraryRow(R.string.no_date, Icons.NoDate, library.info.undated.toInt()) { open(Full.collection(Collected.Undated)) }
    // Only those who may put photos there see what is in it.
    if (library.canWrite) LibraryRow(R.string.trash, Icons.Trash, library.info.trashed.toInt()) { open(Full.TRASH) }
}

@Composable
private fun PeopleAndSharing(account: ServerAccount, library: Library?, open: (String) -> Unit) {
    val shared = rememberReading(account, "more/shared") { it.sharedWithMe() }.value
    val count = shared?.let { it.libraries.size + it.albums.size } ?: 0
    Heading(stringResource(R.string.people))
    ListRow(stringResource(R.string.family_friends), icon = Icons.People, onClick = { open(Full.FAMILY) }) { Opens() }
    ListRow(stringResource(R.string.shared_with_you), icon = Icons.Albums, onClick = { open(Full.SHARED) }) {
        if (shared != null && anyNew(shared)) {
            val new = stringResource(R.string.shared_new)
            Box(Modifier.size(8.dp).background(colours.accent, CircleShape).semantics { contentDescription = new })
        }
        Opens(if (count > 0) number(count) else null)
    }
    if (library == null) return
    Heading(stringResource(R.string.library_heading))
    Showing(account, library)
    if (mayShareLibrary(library.info.level, account.administrator)) {
        ListRow(stringResource(R.string.share_library, library.info.name), icon = Icons.Share, onClick = { open(Full.access(library.slug)) }) { Opens() }
    }
}

/** Which library the app shows. With others it can be changed here; sync goes on into its own. */
@Composable
private fun Showing(account: ServerAccount, library: Library) {
    val libraries = LocalContext.current.app.libraries
    var choosing by rememberSaveable { mutableStateOf(false) }
    val items = (library.info.dated + library.info.undated).toInt()
    val detail = "${library.info.name} · ${pluralStringResource(R.plurals.timeline_items, items, items)}"
    val title = stringResource(R.string.showing)
    if (account.libraries.size < 2) ListRow(title, icon = Icons.Photos, detail = detail)
    else ListRow(title, icon = Icons.Photos, detail = detail, onClick = { choosing = true }) { Opens() }
    if (choosing) {
        ChoiceDialog(
            title, account.libraries.map { it.name }, account.libraries.indexOfFirst { it.slug == library.slug },
            onPick = { choosing = false; libraries.show(account.libraries[it].slug) }, onClose = { choosing = false },
        )
    }
}

@Composable
private fun LibraryRow(@StringRes name: Int, icon: ImageVector, count: Int?, onClick: () -> Unit) =
    ListRow(stringResource(name), icon = icon, onClick = onClick) {
        if (count != null) Text(NumberFormat.getIntegerInstance().format(count), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }

/** More, before there is a server. */
@Composable
private fun MoreBefore(open: (String) -> Unit) = Page(stringResource(R.string.more)) {
    StatusCard(Icons.CloudUp, stringResource(R.string.no_server_yet), stringResource(R.string.set_up_sync_lead), Modifier.padding(bottom = 16.dp)) {
        FilledTonalButton({ open(Full.LOGIN) }) { Text(stringResource(R.string.set_up_sync)) }
    }
    About(open)
}
