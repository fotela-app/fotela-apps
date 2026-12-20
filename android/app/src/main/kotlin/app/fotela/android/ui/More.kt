package app.fotela.android.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.fotela.android.R

/** More, before there is a server. */
@Composable
fun MoreBefore(onSetUp: () -> Unit) = Page(stringResource(R.string.more)) {
    StatusCard(Icons.CloudUp, stringResource(R.string.no_server_yet), stringResource(R.string.set_up_sync_lead), Modifier.padding(bottom = 16.dp)) {
        FilledTonalButton(onSetUp) { Text(stringResource(R.string.set_up_sync)) }
    }
}
