package app.fotela.android.ui.account

import androidx.compose.runtime.Composable
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** How the server is, for an administrator. */
@Composable
fun ServerScreen(account: ServerAccount, onBack: () -> Unit) = Page("", onBack = onBack) {}
