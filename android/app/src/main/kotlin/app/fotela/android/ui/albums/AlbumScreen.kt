package app.fotela.android.ui.albums

import androidx.compose.runtime.Composable
import app.fotela.android.data.Library
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.TimelineItem

/** One album with its photos. [onOpen] is given all of them, the one pressed, and the album. */
@Composable
fun AlbumScreen(library: Library, albumId: String, onOpen: (List<TimelineItem>, TimelineItem, Album?) -> Unit, onBack: () -> Unit) {
}
