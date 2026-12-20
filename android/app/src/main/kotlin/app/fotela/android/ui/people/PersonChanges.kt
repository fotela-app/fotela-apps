package app.fotela.android.ui.people

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.faces.PersonPick
import app.fotela.server.ServerException
import coil3.ImageLoader
import coil3.SingletonImageLoader
import java.io.IOException
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.NamedPerson
import uniffi.fotela_app_core.checkPersonName

/**
 * What a person's screen holds besides what it read: the dialogs and what was typed in them, and
 * the changes on their way. It outlives turning the phone. [first] is the person the screen was
 * opened for; [shown] is the one it shows, which after a merge is the one kept.
 */
internal class PersonChanges(first: String) : ViewModel() {
    var shown by mutableStateOf(first)
        private set

    var renaming by mutableStateOf(false)
        private set
    var typed by mutableStateOf(TextFieldValue())
    var merging by mutableStateOf(false)
        private set
    var mergeTyped by mutableStateOf("")
    var picked by mutableStateOf<String?>(null)
    var removing by mutableStateOf(false)

    /** Set before a change starts, so that a second press in the same frame sends nothing. */
    var busy by mutableStateOf(false)
        private set

    /** Why the latest rename, or merge, was refused; it is said where it was asked. */
    var renameProblem by mutableStateOf<IOException?>(null)
        private set
    var mergeProblem by mutableStateOf<IOException?>(null)
        private set
    var removeProblem by mutableStateOf<IOException?>(null)

    /**
     * What was read when the removal was asked for. From then on it is what the screen shows: the
     * person is gone from the server before the screen is left, which must not read as a loss.
     */
    var frozen by mutableStateOf<PersonRead?>(null)
        private set

    /** The removal went through; the screen goes back once. */
    var removed by mutableStateOf(false)

    fun startRename(name: String) {
        typed = TextFieldValue(name, TextRange(0, name.length))
        renameProblem = null
        renaming = true
    }

    fun stopRename() {
        if (!busy) renaming = false
    }

    fun startMerge() {
        mergeTyped = ""
        picked = null
        mergeProblem = null
        merging = true
    }

    fun stopMerge() {
        if (!busy) merging = false
    }

    fun rename(library: Library) {
        val name = checkPersonName(typed.text) ?: return
        if (busy) return
        busy = true
        renameProblem = null
        viewModelScope.launch {
            try {
                library.change(Change.PersonRename(shown, name))
                renaming = false
            } catch (e: IOException) {
                renameProblem = e
            } finally {
                busy = false
            }
        }
    }

    fun merge(library: Library, into: String, onMerged: () -> Unit) {
        if (busy) return
        busy = true
        mergeProblem = null
        val from = shown
        viewModelScope.launch {
            try {
                library.change(Change.PersonMerge(from, into))
                shown = into
                merging = false
                picked = null
                onMerged()
            } catch (e: IOException) {
                mergeProblem = e
                picked = null
            } finally {
                busy = false
            }
        }
    }

    fun remove(library: Library, now: PersonRead) {
        if (busy) return
        busy = true
        removeProblem = null
        frozen = now
        val id = shown
        viewModelScope.launch {
            try {
                library.change(Change.PersonDelete(id))
                removed = true
            } catch (e: IOException) {
                frozen = null
                removeProblem = e
            } finally {
                busy = false
            }
        }
    }
}

/** The name field, all of it selected and the keyboard up. A refusal is said under the field. */
@Composable
internal fun RenameDialog(library: Library, person: NamedPerson?, model: PersonChanges) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val valid = checkPersonName(model.typed.text) != null
    // Counted as the core does: an emoji is one character, not two.
    val tooLong = !valid && model.typed.text.isNotBlank()
    AlertDialog(
        onDismissRequest = model::stopRename,
        title = { Text(stringResource(R.string.person_rename_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    model.typed, { model.typed = it }, Modifier.fillMaxWidth().focusRequester(focus),
                    enabled = !model.busy, label = { Text(stringResource(R.string.person_name)) }, singleLine = true,
                    isError = tooLong,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { model.rename(library) }),
                )
                if (tooLong) Text(stringResource(R.string.person_name_too_long), color = colours.danger, style = MaterialTheme.typography.bodyMedium)
                model.renameProblem?.let { Text(renameText(it, person), color = colours.danger, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = { TextButton({ model.rename(library) }, enabled = valid && !model.busy) { Text(stringResource(R.string.person_rename_action)) } },
        dismissButton = { TextButton(model::stopRename, enabled = !model.busy) { Text(stringResource(R.string.cancel)) } },
    )
    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
}

/** Another person may be the only one who can rename this one, when they are linked to an account. */
@Composable
private fun renameText(problem: IOException, person: NamedPerson?): String {
    val member = person?.member
    return if (problem is ServerException && problem.status == FORBIDDEN && member != null) {
        stringResource(R.string.person_only_can_rename, member.name)
    } else {
        failureText(problem)
    }
}

/** Whom this person is the same as: pick them, and say yes. [others] are everyone else. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MergeSheet(
    library: Library,
    person: NamedPerson,
    others: List<NamedPerson>,
    model: PersonChanges,
    onMerged: () -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    ModalBottomSheet(model::stopMerge, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState())) {
            Text(
                stringResource(R.string.person_merge_title, person.name),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            model.mergeProblem?.let { Text(failureText(it), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.danger) }
            PersonPicker(
                library, others, model.mergeTyped, { model.mergeTyped = it },
                onPick = { pick -> if (pick is PersonPick.Known) model.picked = pick.person.personId },
                label = stringResource(R.string.person_merge_field), allowNew = false, enabled = !model.busy, imageLoader = imageLoader,
            )
        }
    }
    val into = others.firstOrNull { it.personId == model.picked }
    if (into != null) {
        AlertDialog(
            onDismissRequest = { if (!model.busy) model.picked = null },
            title = { Text(stringResource(R.string.person_merge_question, person.name, into.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                        FaceCrop(library, person.cover, 48.dp, imageLoader = imageLoader)
                        Icon(Icons.Next, contentDescription = null, Modifier.size(20.dp), tint = colours.muted)
                        FaceCrop(library, into.cover, 48.dp, imageLoader = imageLoader)
                    }
                    Text(stringResource(R.string.person_merge_detail, person.name, into.name))
                }
            },
            confirmButton = {
                TextButton({ model.merge(library, into.personId, onMerged) }, enabled = !model.busy) {
                    Text(stringResource(R.string.person_merge_action), color = colours.accent)
                }
            },
            dismissButton = { TextButton({ model.picked = null }, enabled = !model.busy) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private const val FORBIDDEN = 403
