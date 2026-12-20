package app.fotela.android.ui.viewer

import androidx.compose.runtime.Composable
import app.fotela.android.data.Library
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.TimelineItem

/** Photos of the server full screen, beginning with the one with the id [start]. [album]: they were opened from it. */
@Composable
fun LibraryViewerScreen(
    library: Library, items: List<TimelineItem>, start: String, album: Album?, onAlbum: (String) -> Unit, onClose: () -> Unit,
) {
}
