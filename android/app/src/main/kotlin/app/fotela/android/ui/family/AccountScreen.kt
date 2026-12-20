package app.fotela.android.ui.family

import androidx.compose.runtime.Composable
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** One account, for an administrator. */
@Composable
fun AccountScreen(account: ServerAccount, accountId: String, onDevices: () -> Unit, onBack: () -> Unit) = Page("", onBack = onBack) {}

/** The phones and programs logged in to somebody’s account, for an administrator. */
@Composable
fun AccountDevicesScreen(account: ServerAccount, accountId: String, onBack: () -> Unit) = Page("", onBack = onBack) {}
