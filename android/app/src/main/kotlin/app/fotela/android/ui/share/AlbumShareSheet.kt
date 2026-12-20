package app.fotela.android.ui.share

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import app.fotela.android.data.Library
import uniffi.fotela_app_core.TimelineItem

/** Everything about sharing one album: who it is shown to, the link to collect photos, and sending copies. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumShareSheet(
    library: Library,
    albumId: String,
    items: List<TimelineItem>,
    onShownTo: () -> Unit,
    onWaiting: () -> Unit,
    onClose: () -> Unit,
) = ModalBottomSheet(onClose) { CollectSection(library, albumId, onWaiting) }
