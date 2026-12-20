package app.fotela.android.ui.search

import androidx.compose.runtime.Composable
import app.fotela.android.data.Library
import app.fotela.android.ui.albums.Collected
import uniffi.fotela_app_core.TimelineItem

/** The Search tab. [library] is null before there is a server. */
@Composable
fun SearchScreen(
    library: Library?, onSetUp: () -> Unit, onOpen: (List<TimelineItem>, TimelineItem) -> Unit, onAlbum: (String) -> Unit, onCollection: (Collected) -> Unit,
) {
}
