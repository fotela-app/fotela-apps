package app.fotela.android.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.albums.Collected
import app.fotela.android.ui.sync.SyncCardView
import app.fotela.android.ui.sync.rememberCardActions
import app.fotela.android.ui.sync.rememberSyncCard
import app.fotela.library.sharedWithMe
import java.text.NumberFormat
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
        account == null -> MoreBefore(onSetUp = { open(Full.LOGIN) })
        else -> Page(stringResource(R.string.more)) {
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
            rememberServerAccount()?.let { PeopleAndSharing(it, library, open) }
        }
    }
}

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
        Opens(if (count > 0) NumberFormat.getIntegerInstance().format(count) else null)
    }
    if (library != null && mayShareLibrary(library.info.level, account.administrator)) {
        Heading(stringResource(R.string.library_heading))
        ListRow(stringResource(R.string.share_library, library.info.name), icon = Icons.Share, onClick = { open(Full.access(library.slug)) }) { Opens() }
    }
}

@Composable
private fun LibraryRow(@StringRes name: Int, icon: ImageVector, count: Int?, onClick: () -> Unit) =
    ListRow(stringResource(name), icon = icon, onClick = onClick) {
        if (count != null) Text(NumberFormat.getIntegerInstance().format(count), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }

/** More, before there is a server. */
@Composable
private fun MoreBefore(onSetUp: () -> Unit) = Page(stringResource(R.string.more)) {
    StatusCard(Icons.CloudUp, stringResource(R.string.no_server_yet), stringResource(R.string.set_up_sync_lead), Modifier.padding(bottom = 16.dp)) {
        FilledTonalButton(onSetUp) { Text(stringResource(R.string.set_up_sync)) }
    }
}
