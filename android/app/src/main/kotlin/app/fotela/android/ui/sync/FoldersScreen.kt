package app.fotela.android.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.PhonePhoto
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.Page
import app.fotela.android.ui.colours
import app.fotela.sync.PhotoAccess
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A folder of the phone's photos, as the person sees it. */
data class PhoneFolder(val id: String, val name: String, val count: Int)

/** The fullest first. */
fun foldersOf(photos: List<PhonePhoto>): List<PhoneFolder> = photos.groupBy { it.file.folder }
    .map { (id, inside) -> PhoneFolder(id, inside.first().folderName, inside.size) }
    .sortedWith(compareByDescending<PhoneFolder> { it.count }.thenBy { it.name })

private val USUAL = listOf("Camera", "Screenshots", "100ANDRO", "100MEDIA")

/**
 * Where a phone's own pictures are, by the names Android's camera apps give: a phone has no other
 * way to say which folders are the person's. When none is there, the fullest folder.
 */
fun defaultFolders(folders: List<PhoneFolder>): Set<String> {
    val usual = folders.filter { f -> USUAL.any { it.equals(f.name, ignoreCase = true) } }
    return (usual.ifEmpty { folders.take(1) }).map { it.id }.toSet()
}

/** The phone's folders; null until they are read, and read again when the access changes. */
@Composable
internal fun rememberFolders(): List<PhoneFolder>? {
    val app = LocalContext.current.app
    val state by app.permission.state.collectAsState()
    return produceState<List<PhoneFolder>?>(null, state.access) {
        value = withContext(Dispatchers.Default) {
            try {
                foldersOf(app.photos.photos())
            } catch (_: IOException) {
                emptyList()
            }
        }
    }.value
}

internal fun PhotoAccess.sees() = this == PhotoAccess.All || this == PhotoAccess.Some

/** A row for each folder with a box; [keepOne] stops the last box chosen from being cleared. */
@Composable
internal fun FolderRows(folders: List<PhoneFolder>, chosen: Set<String>, keepOne: Boolean, onToggle: (String) -> Unit) = Column {
    for (folder in folders) {
        val on = folder.id in chosen
        val enabled = !(keepOne && on && chosen.size == 1)
        ListRow(
            folder.name,
            Modifier.toggleable(on, enabled, Role.Checkbox) { onToggle(folder.id) },
            detail = pluralStringResource(R.plurals.folder_count, folder.count, count(folder.count)),
            icon = if (folder.name.equals("Camera", ignoreCase = true)) Icons.Camera else Icons.Folder,
        ) { Checkbox(on, onCheckedChange = null, enabled = enabled) }
    }
}

/** Shown in place of the folders while the app may not see the photos. */
@Composable
internal fun AsksForPhotos(onAllow: () -> Unit) = ListRow(stringResource(R.string.setup_asks_first), icon = Icons.Photos) {
    FilledTonalButton(onAllow, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sync_button_allow)) }
}

/** The folders to send from, each change kept as it is made. */
@Composable
fun FoldersPage(
    folders: List<PhoneFolder>,
    chosen: Set<String>,
    access: PhotoAccess,
    onAllow: () -> Unit,
    onBack: () -> Unit,
    onChoose: (Set<String>) -> Unit,
) = Page(stringResource(R.string.folders_title), onBack = onBack) {
    if (!access.sees()) AsksForPhotos(onAllow) else FolderRows(folders, chosen, keepOne = true) { id ->
        onChoose(if (id in chosen) chosen - id else chosen + id)
    }
    Text(
        stringResource(R.string.folders_keep_one),
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = colours.muted, style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
fun FoldersScreen(onBack: () -> Unit) {
    val app = LocalContext.current.app
    val settings by app.store.settings.collectAsState()
    val permission by app.permission.state.collectAsState()
    val folders = rememberFolders()
    val allow = rememberAllow()
    FoldersPage(
        folders.orEmpty(), settings.choice?.folders.orEmpty(), permission.access, allow, onBack,
        onChoose = { picked ->
            app.scope.launch(Dispatchers.IO) {
                app.store.change { s -> s.choice?.let { s.copy(choice = it.copy(folders = picked)) } ?: s }
            }
        },
    )
}
