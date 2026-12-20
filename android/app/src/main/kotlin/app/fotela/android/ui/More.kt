package app.fotela.android.ui

import androidx.compose.foundation.layout.padding
import androidx.annotation.StringRes
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.albums.Collected
import java.text.NumberFormat
import uniffi.fotela_app_core.Filter
import app.fotela.android.ui.sync.SyncCardView
import app.fotela.android.ui.sync.rememberCardActions
import app.fotela.android.ui.sync.rememberSyncCard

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
            rememberLibrary()?.let { InThisLibrary(it, open) }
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
