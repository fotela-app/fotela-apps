package app.fotela.android.ui.account

import androidx.compose.runtime.Composable
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** The phones and programs logged in to this account. [thisPhone] is the id of this one. */
@Composable
fun DevicesScreen(account: ServerAccount, thisPhone: String, onBack: () -> Unit) = Page("", onBack = onBack) {}
