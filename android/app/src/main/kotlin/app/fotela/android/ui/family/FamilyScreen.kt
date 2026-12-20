package app.fotela.android.ui.family

import androidx.compose.runtime.Composable
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** Who the others are to this account; for an administrator also every account, invitation and group. */
@Composable
fun FamilyScreen(
    account: ServerAccount,
    onAccount: (String) -> Unit,
    onMember: (String) -> Unit,
    onInvite: () -> Unit,
    onInvitation: (String) -> Unit,
    /** Null for a new group. */
    onGroup: (String?) -> Unit,
    onBack: () -> Unit,
) = Page("", onBack = onBack) {}
