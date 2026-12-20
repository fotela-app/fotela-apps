package app.fotela.android.ui.share

import androidx.compose.runtime.Composable
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** The libraries and albums others share with this account. */
@Composable
fun SharedScreen(account: ServerAccount, onLibrary: (String) -> Unit, onAlbum: (String) -> Unit, onBack: () -> Unit) = Page("", onBack = onBack) {}
