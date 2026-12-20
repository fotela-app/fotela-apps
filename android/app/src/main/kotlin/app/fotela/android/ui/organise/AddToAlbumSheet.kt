package app.fotela.android.ui.organise

import androidx.compose.runtime.Composable
import app.fotela.android.data.Library

/** Puts the photos with the ids [assets] into an album, or a new one. */
@Composable
fun AddToAlbumSheet(library: Library, assets: List<String>, onClose: () -> Unit, onAdded: () -> Unit = onClose) {
}
