package app.fotela.android.ui.organise

import androidx.compose.runtime.Composable
import app.fotela.android.data.Library
import uniffi.fotela_app_core.TimelineItem

/** Fetches the originals of [items] from the server and gives them to another app. [onDone] closes it. */
@Composable
fun ShareOriginals(library: Library, items: List<TimelineItem>, onDone: () -> Unit) {
}
