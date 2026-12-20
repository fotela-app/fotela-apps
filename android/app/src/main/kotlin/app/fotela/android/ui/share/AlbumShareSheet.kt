package app.fotela.android.ui.share

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.Opens
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.organise.ShareOriginals
import app.fotela.android.ui.rememberReading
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
) {
    val reading = rememberReading(library, "share-sheet/$albumId") { it.album(albumId) }
    var copying by rememberSaveable { mutableStateOf(false) }
    val album = reading.value
    val problem = reading.problem
    val shownTo = when {
        album != null -> (album.takeIf { it.shared }?.let { shared -> shared.people.map { it.name } + shared.groups.map { it.name } }.orEmpty())
            .joinToString(", ").ifEmpty { stringResource(R.string.share_not_shown) }
        problem != null -> failureText(problem)
        else -> null
    }
    ModalBottomSheet(
        onClose, containerColor = colours.surface,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                stringResource(R.string.share_album_title),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            )
            ListRow(stringResource(R.string.share_shown_to), detail = shownTo, onClick = onShownTo) { Opens() }
            CollectSection(library, albumId, onWaiting)
            OutlinedButton(
                { copying = true }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp).heightIn(min = 48.dp), enabled = items.isNotEmpty(),
            ) {
                Icon(Icons.Share, contentDescription = null)
                Text(stringResource(R.string.share_copies), Modifier.padding(start = 8.dp))
            }
        }
    }
    if (copying) ShareOriginals(library, items, onDone = { copying = false })
}
