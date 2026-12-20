package app.fotela.android.ui.share

import androidx.compose.runtime.Composable
import app.fotela.android.data.Library
import app.fotela.android.ui.Page

/** The photos guests added to an album, which wait to be let in. */
@Composable
fun WaitingScreen(library: Library, albumId: String, onBack: () -> Unit) = Page("", onBack = onBack) {}
