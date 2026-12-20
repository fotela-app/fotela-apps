package app.fotela.android.ui.people

import androidx.compose.runtime.Composable
import app.fotela.android.data.Library
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** Which member of the family a person in photos is. */
@Composable
fun WhoIsScreen(library: Library, account: ServerAccount, personId: String, onBack: () -> Unit) = Page("", onBack = onBack) {}
