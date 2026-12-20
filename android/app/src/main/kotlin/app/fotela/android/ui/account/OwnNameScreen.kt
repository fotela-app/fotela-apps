package app.fotela.android.ui.account

import androidx.compose.runtime.Composable
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** This account's name, as everyone on the server sees it. */
@Composable
fun OwnNameScreen(account: ServerAccount, onDone: () -> Unit) = Page("", onBack = onDone) {}
