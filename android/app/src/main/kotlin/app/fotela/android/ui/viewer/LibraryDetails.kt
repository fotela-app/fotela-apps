package app.fotela.android.ui.viewer

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.organise.TagSheet
import app.fotela.android.ui.people.FaceCrop
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.photos.takenAt
import coil3.ImageLoader
import coil3.SingletonImageLoader
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.AssetDetail
import uniffi.fotela_app_core.AssetFace
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.Face
import uniffi.fotela_app_core.FaceState
import uniffi.fotela_app_core.TimelineItem
import uniffi.fotela_app_core.shownFaces

/** Lets the sheet ask the title field to send what was typed when the sheet is closed. */
private class Saver {
    var save: () -> Unit = {}
}

/** What the person is doing in the details, which is still there after turning the phone. */
private class Doing(typed: MutableState<String?>, changingTime: MutableState<Boolean>, tagging: MutableState<Boolean>) {
    /** The title as typed; null: as the server has it. */
    var typed by typed
    var changingTime by changingTime
    var tagging by tagging
}

/** What was read of one photo: itself, the titles of the albums it is in, and the people named on it. */
private class Read(val detail: AssetDetail, val albums: Map<String, String>, val people: List<AssetFace>)

/**
 * What is known of [item], and, for those who may change the library, a way to change its title,
 * its time and its tags. It reads again after each change, and tells [onRead]. [onAlbum] is given
 * the id of an album that was pressed, and [onPerson] that of a person. A title is sent in [scope], which outlives the sheet;
 * [onNotSaved] is told when that failed after the sheet was closed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryDetails(
    library: Library,
    item: TimelineItem,
    scope: CoroutineScope,
    onRead: (AssetDetail) -> Unit,
    onAlbum: (String) -> Unit,
    onNotSaved: (IOException) -> Unit,
    onClose: () -> Unit,
    onPerson: (String) -> Unit = {},
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    var read by remember { mutableStateOf<Read?>(null) }
    var problem by remember { mutableStateOf<IOException?>(null) }
    var again by remember { mutableIntStateOf(0) }
    val saver = remember { Saver() }
    val typed = rememberSaveable { mutableStateOf<String?>(null) }
    val changingTime = rememberSaveable { mutableStateOf(false) }
    val tagging = rememberSaveable { mutableStateOf(false) }
    val doing = remember { Doing(typed, changingTime, tagging) }
    LaunchedEffect(item.id, library.client, library.round, again) {
        try {
            val detail = library.client.asset(item.id)
            val titles = if (detail.albums.isEmpty()) emptyMap() else library.client.albums(library.slug).associate { it.albumId to it.title }
            val named = withContext(Dispatchers.Default) {
                shownFaces(detail.faces.orEmpty(), library.canWrite && detail.trashedAt == null).filter { it.state == FaceState.ASSIGNED && it.personId != null }
            }
            read = Read(detail, titles, named)
            onRead(detail)
            problem = null
        } catch (e: IOException) {
            problem = e
        }
    }
    FotelaTheme(isDark = true) {
        ModalBottomSheet(
            { saver.save(); onClose() },
            sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    stringResource(R.string.library_details_title), Modifier.padding(horizontal = 16.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                val now = read
                val trouble = problem
                when {
                    now != null -> {
                        if (trouble != null) Text(failureText(trouble), Modifier.padding(horizontal = 16.dp), color = colours.danger, style = MaterialTheme.typography.bodyMedium)
                        Rows(
                            library, item.id, now, doing, saver, scope, onNotSaved,
                            onAlbum = { saver.save(); onClose(); onAlbum(it) }, onPerson = { saver.save(); onClose(); onPerson(it) }, imageLoader = imageLoader,
                        )
                    }
                    trouble != null -> {
                        Text(stringResource(R.string.library_details_not_read), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyLarge)
                        Text(failureText(trouble), Modifier.padding(horizontal = 16.dp), color = colours.danger, style = MaterialTheme.typography.bodyMedium)
                        TextButton({ again++ }, Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.try_again)) }
                    }
                    else -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(36.dp)) }
                }
            }
        }
    }
}

@Composable
private fun Rows(
    library: Library,
    id: String,
    read: Read,
    doing: Doing,
    saver: Saver,
    scope: CoroutineScope,
    onNotSaved: (IOException) -> Unit,
    onAlbum: (String) -> Unit,
    onPerson: (String) -> Unit,
    imageLoader: ImageLoader,
) {
    val context = LocalContext.current
    val dates = remember(context) { Dates(context) }
    val detail = read.detail
    val editable = library.canWrite && detail.trashedAt == null

    if (read.people.isNotEmpty()) PeopleGroup(library, id, read.people, onPerson, imageLoader)
    TitleField(library, id, detail.title.orEmpty(), editable, doing, saver, scope, onNotSaved)

    val taken = detail.item.takenAt
    ListRow(
        taken?.let(dates::full) ?: stringResource(R.string.timeline_no_date),
        icon = Icons.Calendar,
        detail = if (taken == null) null else detail.capturedOffsetMin?.let { stringResource(R.string.library_details_offset_taken, utcLabel(it)) }
            ?: stringResource(R.string.library_details_zone_unknown),
    ) {
        if (editable) TextButton({ doing.changingTime = true }) { Text(stringResource(R.string.library_details_change)) }
    }
    val camera = PhoneFacts.camera(detail.cameraMake?.trim()?.takeIf { it.isNotEmpty() }, detail.cameraModel?.trim()?.takeIf { it.isNotEmpty() })
    if (camera.isNotEmpty()) ListRow(camera, icon = Icons.Camera)
    val file = detail.files.firstOrNull { it.role == "original" } ?: detail.files.firstOrNull()
    val name = file?.name ?: detail.item.name
    if (name != null) {
        val parts = buildList {
            if (detail.width != null && detail.height != null) add(stringResource(R.string.viewer_size, detail.width!!.toLong(), detail.height!!.toLong()))
            file?.let { add(Formatter.formatShortFileSize(context, it.size.toLong())) }
        }
        ListRow(name, icon = Icons.File, detail = parts.joinToString(" · ").ifEmpty { null })
    }
    detail.gps?.let { PlaceRow(it.lat, it.lon) }

    val albums = detail.albums.mapNotNull { id -> read.albums[id]?.let { id to it } }
    if (albums.isNotEmpty() || detail.tags.isNotEmpty() || editable) {
        Chips(library, id, albums, detail.tags, editable, onAlbum, onTag = { doing.tagging = true })
    }

    if (doing.changingTime) {
        ChangeTimeDialog(library, id, taken, detail.capturedOffsetMin) { doing.changingTime = false }
    }
    if (doing.tagging) TagSheet(library, listOf(id), onClose = { doing.tagging = false })
}

/** The people named on the photo, each opening the person. A face nobody has named is not here. */
@Composable
private fun PeopleGroup(library: Library, id: String, people: List<AssetFace>, onPerson: (String) -> Unit, imageLoader: ImageLoader) {
    Text(
        stringResource(R.string.people), Modifier.padding(horizontal = 16.dp).semantics { heading() },
        color = colours.muted, style = MaterialTheme.typography.labelMedium,
    )
    for (face in people) {
        val personId = face.personId ?: continue
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { onPerson(personId) }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FaceCrop(library, Face(id, face.faceBox), 40.dp, imageLoader = imageLoader)
            Text(face.name.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Icon(Icons.Next, contentDescription = null, Modifier.size(20.dp), tint = colours.muted)
        }
    }
}

/** The title: a field for those who may change it, which sends it once when it was changed and the person is done. */
@Composable
private fun TitleField(
    library: Library, id: String, saved: String, editable: Boolean, doing: Doing, saver: Saver, scope: CoroutineScope, onNotSaved: (IOException) -> Unit,
) {
    if (!editable) {
        if (saved.isNotEmpty()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.library_details_title_label), color = colours.muted, style = MaterialTheme.typography.labelMedium)
                Text(saved, style = MaterialTheme.typography.bodyLarge)
            }
        }
        return
    }
    val focus = LocalFocusManager.current
    val text = doing.typed ?: saved
    // What the server has, or is being given; and what was refused, which is not asked again by a mere loss of focus.
    var known by remember(id) { mutableStateOf(saved) }
    var refused by remember(id) { mutableStateOf<String?>(null) }
    var problem by remember(id) { mutableStateOf<IOException?>(null) }
    var hadFocus by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var closed by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            closed = true
            // Refused while the sheet was closing, or before: nobody sees the field any more.
            problem?.let(onNotSaved)
        }
    }
    // The server has it now: from here on its own is shown.
    LaunchedEffect(saved) { if (doing.typed?.trim() == saved) doing.typed = null }

    fun save(retry: Boolean) {
        val wanted = (doing.typed ?: return).trim()
        if (wanted == known || running || (!retry && wanted == refused)) return
        val before = known
        known = wanted
        running = true
        problem = null
        scope.launch {
            try {
                library.change(if (wanted.isEmpty()) Change.ClearTitle(id) else Change.SetTitle(id, wanted))
                refused = null
            } catch (e: IOException) {
                known = before
                refused = wanted
                problem = e
                if (closed) onNotSaved(e)
            } finally {
                running = false
            }
        }
    }
    saver.save = { save(retry = false) }
    OutlinedTextField(
        text, { doing.typed = it },
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).onFocusChanged {
            if (hadFocus && !it.isFocused) save(retry = false)
            hadFocus = it.isFocused
        },
        singleLine = true,
        label = { Text(stringResource(R.string.library_details_title_label)) },
        placeholder = { Text(stringResource(R.string.library_details_title_hint)) },
        isError = problem != null,
        supportingText = problem?.let { { Text(failureText(it)) } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = {
            save(retry = true)
            focus.clearFocus()
        }),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(
    library: Library,
    id: String,
    albums: List<Pair<String, String>>,
    tags: List<String>,
    editable: Boolean,
    onAlbum: (String) -> Unit,
    onTag: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<IOException?>(null) }
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((albumId, title) in albums) {
            AssistChip(
                { onAlbum(albumId) }, { Text(title) },
                Modifier.minimumInteractiveComponentSize(),
                leadingIcon = { Icon(Icons.Albums, contentDescription = null, Modifier.size(AssistChipDefaults.IconSize)) },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = colours.tint, labelColor = colours.tintInk, leadingIconContentColor = colours.tintInk,
                ),
                border = null,
            )
        }
        for (tag in tags) {
            Row(
                Modifier.background(colours.field, CircleShape).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tag, Modifier.padding(vertical = 6.dp), color = colours.ink, style = MaterialTheme.typography.labelLarge)
                if (editable) {
                    val said = stringResource(R.string.library_details_remove_tag, tag)
                    Box(
                        Modifier.minimumInteractiveComponentSize()
                            .clickable(role = Role.Button, enabled = !running) {
                                running = true
                                problem = null
                                scope.launch {
                                    try {
                                        library.change(Change.TagRemove(listOf(id), tag))
                                    } catch (e: IOException) {
                                        problem = e
                                    } finally {
                                        running = false
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Close, said, Modifier.size(16.dp), tint = colours.muted) }
                } else {
                    Box(Modifier.size(12.dp))
                }
            }
        }
        if (editable) {
            AssistChip(
                onTag, { Text(stringResource(R.string.library_details_add_tag)) },
                Modifier.minimumInteractiveComponentSize(),
                leadingIcon = { Icon(Icons.Plus, contentDescription = null, Modifier.size(AssistChipDefaults.IconSize)) },
            )
        }
    }
    problem?.let { Text(failureText(it), Modifier.padding(horizontal = 16.dp), color = colours.danger, style = MaterialTheme.typography.bodyMedium) }
}
