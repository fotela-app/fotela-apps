package app.fotela.android.ui.family

import androidx.compose.runtime.Composable
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** Inviting somebody: the form, then the invitation made. */
@Composable
fun InviteScreen(account: ServerAccount, onDone: () -> Unit) = Page("", onBack = onDone) {}

/** An invitation shown again, until it is used. */
@Composable
fun InvitationScreen(account: ServerAccount, linkId: String, onDone: () -> Unit) = Page("", onBack = onDone) {}
