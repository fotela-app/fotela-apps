package app.fotela.android.ui.share

import androidx.compose.runtime.Composable
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** Who has access to a library, and at what level. */
@Composable
fun LibraryAccessScreen(account: ServerAccount, slug: String, onAlbum: (String) -> Unit, onBack: () -> Unit) = Page("", onBack = onBack) {}
