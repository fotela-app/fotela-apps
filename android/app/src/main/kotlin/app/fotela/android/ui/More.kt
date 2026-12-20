package app.fotela.android.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fotela.android.R
import app.fotela.android.app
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
        }
    }
}

/** More, before there is a server. */
@Composable
private fun MoreBefore(onSetUp: () -> Unit) = Page(stringResource(R.string.more)) {
    StatusCard(Icons.CloudUp, stringResource(R.string.no_server_yet), stringResource(R.string.set_up_sync_lead), Modifier.padding(bottom = 16.dp)) {
        FilledTonalButton(onSetUp) { Text(stringResource(R.string.set_up_sync)) }
    }
}
