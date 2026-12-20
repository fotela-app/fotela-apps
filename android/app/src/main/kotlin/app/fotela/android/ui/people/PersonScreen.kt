package app.fotela.android.ui.people

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.Icons
import app.fotela.android.ui.MenuButton
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.organise.SelectionActions
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.photos.PhotoList
import app.fotela.android.ui.photos.PhotoSection
import app.fotela.android.ui.photos.Selection
import app.fotela.android.ui.photos.SelectionTopBar
import app.fotela.android.ui.rememberReading
import app.fotela.library.LibraryClient
import coil3.ImageLoader
import coil3.SingletonImageLoader
import uniffi.fotela_app_core.Filter
import uniffi.fotela_app_core.NamedPerson
import uniffi.fotela_app_core.TimelineItem

/** The people of the library, and the photos of the one asked for. */
class PersonRead(val people: List<NamedPerson>, val items: List<TimelineItem>) {
    fun person(id: String): NamedPerson? = people.firstOrNull { it.personId == id }
}

private suspend fun readPerson(client: LibraryClient, slug: String, id: String): PersonRead {
    val people = client.namedPeople(slug)
    // A person gone from the list has no photos to ask for.
    val items = if (people.any { it.personId == id }) client.collection(slug, Filter.Person(id)) else emptyList()
    return PersonRead(people, items)
}

/** One person: their photos, and for who may change the library renaming, merging and removing them. */
@Composable
fun PersonScreen(
    library: Library,
    personId: String,
    onOpen: (List<TimelineItem>, TimelineItem) -> Unit,
    onBack: () -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
    /** To the screen that says who of the family this is: after a merge, the person kept. */
    onWho: (String) -> Unit = {},
) {
    val model = viewModel(key = "person/${library.slug}/$personId") { PersonChanges(personId) }
    // A new reading begins with the person kept after a merge: a reading's own effect would not.
    key(model.shown) { Person(library, model, onOpen, onBack, imageLoader, onWho) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Person(
    library: Library,
    model: PersonChanges,
    onOpen: (List<TimelineItem>, TimelineItem) -> Unit,
    onBack: () -> Unit,
    imageLoader: ImageLoader,
    onWho: (String) -> Unit,
) {
    val context = LocalContext.current
    val id = model.shown
    // While a removal is on its way nothing is asked of the server again: what was read stays.
    val reading = rememberReading(library, "person/$id") { client -> model.frozen ?: readPerson(client, library.slug, id) }
    val selection = reading.selection
    val canWrite = library.canWrite
    val again: suspend () -> Unit = { context.app.libraries.refresh() }
    val value = model.frozen ?: reading.value
    val person = value?.person(id)

    BackHandler(selection.on) { selection.end() }
    LaunchedEffect(model.removed) {
        if (model.removed) {
            model.removed = false
            onBack()
        }
    }

    Scaffold(
        containerColor = colours.bg,
        topBar = {
            if (selection.on) {
                Box(Modifier.windowInsetsPadding(WindowInsets.statusBars)) { SelectionTopBar(selection) }
            } else {
                TopAppBar(
                    title = {},
                    navigationIcon = { IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
                    actions = {
                        if (canWrite && value != null && person != null && model.frozen == null) {
                            if (value.items.isNotEmpty()) {
                                IconButton({ selection.start() }) { Icon(Icons.Select, stringResource(R.string.select), tint = colours.ink) }
                            }
                            MenuButton { close ->
                                DropdownMenuItem(
                                    { Text(stringResource(R.string.who_is_title)) },
                                    { close(); onWho(id) },
                                    leadingIcon = { Icon(Icons.WhoIsThis, contentDescription = null) },
                                )
                                DropdownMenuItem(
                                    { Text(stringResource(R.string.person_rename)) },
                                    { close(); model.startRename(person.name) },
                                    leadingIcon = { Icon(Icons.Pencil, contentDescription = null) },
                                )
                                if (value.people.size >= 2) {
                                    DropdownMenuItem(
                                        { Text(stringResource(R.string.person_merge_into)) },
                                        { close(); model.startMerge() },
                                        leadingIcon = { Icon(Icons.Merge, contentDescription = null) },
                                    )
                                }
                                DropdownMenuItem(
                                    { Text(stringResource(R.string.person_remove), color = colours.danger) },
                                    { close(); model.removing = true },
                                    leadingIcon = { Icon(Icons.Trash, contentDescription = null, tint = colours.danger) },
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
                )
            }
        },
        bottomBar = {
            if (selection.on) SelectionActions(library, selection.picked, onDone = selection::end)
        },
    ) { inner ->
        Box(Modifier.padding(inner)) {
            Read(reading, again) { read ->
                // A reader has no menu: the line that says who the person is opens the screen instead.
                val opensWho = if (canWrite) null else ({ onWho(id) })
                Photos(model.frozen ?: read, id, library, selection = if (canWrite) selection else null, onOpen, onBack, imageLoader, opensWho)
            }
        }
    }

    if (model.renaming && person != null) RenameDialog(library, person, model)
    if (model.merging && person != null) {
        MergeSheet(library, person, value.people.filter { it.personId != id }, model, onMerged = selection::end, imageLoader = imageLoader)
    }
    if (model.removing && person != null) {
        Confirm(
            title = stringResource(R.string.person_remove_question, person.name),
            text = stringResource(R.string.person_remove_detail),
            yes = stringResource(R.string.person_remove_action),
            onYes = {
                model.removing = false
                model.remove(library, value)
            },
            onNo = { model.removing = false },
            dangerous = true,
        )
    }
    model.removeProblem?.let { problem ->
        AlertDialog(
            onDismissRequest = { model.removeProblem = null },
            title = { Text(stringResource(R.string.person_could_not_remove)) },
            text = { Text(failureText(problem)) },
            confirmButton = { TextButton({ model.removeProblem = null }) { Text(stringResource(R.string.people_ok)) } },
        )
    }
}

@Composable
private fun Photos(
    value: PersonRead,
    id: String,
    library: Library,
    selection: Selection?,
    onOpen: (List<TimelineItem>, TimelineItem) -> Unit,
    onBack: () -> Unit,
    imageLoader: ImageLoader,
    opensWho: (() -> Unit)?,
) {
    val person = value.person(id)
    if (person == null) {
        Explain(stringResource(R.string.person_gone), "") {
            FilledTonalButton(onBack) { Text(stringResource(R.string.back)) }
        }
        return
    }
    PhotoList(
        if (value.items.isEmpty()) emptyList() else listOf(PhotoSection("person", value.items)),
        library,
        onOpen = { onOpen(value.items, it) },
        selection = selection,
        imageLoader = imageLoader,
        before = {
            item("header") { Header(person, library, imageLoader, opensWho) }
            if (value.items.isEmpty()) {
                item("none") {
                    Text(
                        stringResource(R.string.person_no_photos), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        color = colours.muted, style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        },
    )
}

/** The face, the whole name however long, how many photos, and who they are of the family. The face stands above the name at large text sizes. */
@Composable
private fun Header(person: NamedPerson, library: Library, imageLoader: ImageLoader, opensWho: (() -> Unit)?) {
    val face = @Composable { FaceCrop(library, person.cover, 72.dp, imageLoader = imageLoader) }
    val words = @Composable { modifier: Modifier ->
        Column(modifier) {
            Text(person.name, color = colours.ink, style = MaterialTheme.typography.headlineMedium)
            Text(photosText(person.faces), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
            person.member?.let { MemberLine(it, opensWho) }
        }
    }
    val margins = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)
    if (LocalDensity.current.fontScale >= LARGE_TEXT) {
        Column(margins, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            face()
            words(Modifier)
        }
    } else {
        Row(margins, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            face()
            words(Modifier.weight(1f))
        }
    }
}
