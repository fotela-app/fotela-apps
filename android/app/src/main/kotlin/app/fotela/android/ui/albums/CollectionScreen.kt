package app.fotela.android.ui.albums

import androidx.compose.runtime.Composable
import app.fotela.android.data.Library
import uniffi.fotela_app_core.TimelineItem

/** The favourites, the photos of a tag or a month, or those without a date. */
@Composable
fun CollectionScreen(library: Library, of: Collected, onOpen: (List<TimelineItem>, TimelineItem) -> Unit, onBack: () -> Unit) {
}

/** The library's tags. */
@Composable
fun TagsScreen(library: Library, onTag: (String) -> Unit, onBack: () -> Unit) {
}
