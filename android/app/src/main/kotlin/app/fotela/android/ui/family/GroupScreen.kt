package app.fotela.android.ui.family

import androidx.compose.runtime.Composable
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** A group to change, or with no [groupId] a new one. */
@Composable
fun GroupScreen(account: ServerAccount, groupId: String?, onDone: () -> Unit) = Page("", onBack = onDone) {}
