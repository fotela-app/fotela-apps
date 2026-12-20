package app.fotela.android.ui.account

import androidx.compose.runtime.Composable
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** A new password, without the one before: for who forgot it. The screen lock comes first. */
@Composable
fun NewPasswordScreen(account: ServerAccount, login: String, onDone: () -> Unit, ownerCheck: OwnerCheck = ScreenLock) = Page("", onBack = onDone) {}
