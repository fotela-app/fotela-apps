package app.fotela.android.ui.share

import androidx.compose.runtime.Composable
import app.fotela.android.data.Library
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page

/** The people and groups an album is shown to. */
@Composable
fun AlbumShownToScreen(library: Library, account: ServerAccount, albumId: String, onBack: () -> Unit) = Page("", onBack = onBack) {}
