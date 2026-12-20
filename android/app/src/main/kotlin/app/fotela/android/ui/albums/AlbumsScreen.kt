package app.fotela.android.ui.albums

import androidx.compose.runtime.Composable
import app.fotela.android.data.Library

/** The Albums tab. [library] is null before there is a server. */
@Composable
fun AlbumsScreen(library: Library?, onSetUp: () -> Unit, onAlbum: (String) -> Unit, onCollection: (Collected) -> Unit) {
}
