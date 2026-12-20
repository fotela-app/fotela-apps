package app.fotela.android.ui.family

import androidx.compose.runtime.Composable
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** One member of the family, for who is no administrator, and a member without an account for everybody. */
@Composable
fun MemberScreen(account: ServerAccount, memberId: String, onBack: () -> Unit) = Page("", onBack = onBack) {}
