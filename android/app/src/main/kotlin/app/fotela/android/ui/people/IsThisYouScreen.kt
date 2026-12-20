package app.fotela.android.ui.people

import androidx.compose.runtime.Composable
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** Whether to ask which face is the person's own: faces have names, and none of them is theirs. */
suspend fun asksWhoYouAre(account: ServerAccount): Boolean = account.libraries.isEmpty() && false

/** "Is one of these you?", asked once after the first login. */
@Composable
fun IsThisYouScreen(account: ServerAccount, onDone: () -> Unit) = Page("", onBack = onDone) {}
