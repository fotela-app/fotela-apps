package app.fotela.android.ui.organise

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.rememberReading
import java.io.IOException
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.Candidate
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.Kind
import uniffi.fotela_app_core.TagCount
import uniffi.fotela_app_core.search

/** How many of the tags most used are offered while nothing is typed. */
private const val OFTEN = 20

/** Puts a tag on the photos with the ids [assets]. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TagSheet(library: Library, assets: List<String>, onClose: () -> Unit, onAdded: () -> Unit = onClose) {
    val tags = rememberReading(library, "organise/tags") { it.tags(library.slug) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var typed by rememberSaveable { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<IOException?>(null) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    fun add(tag: String) {
        val trimmed = tag.trim()
        if (trimmed.isEmpty() || sending) return
        sending = true
        problem = null
        scope.launch {
            try {
                library.change(Change.TagAdd(assets, trimmed))
                onAdded()
            } catch (e: IOException) {
                problem = e
            } finally {
                sending = false
            }
        }
    }

    ModalBottomSheet(onClose, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Column(Modifier.imePadding()) {
            Text(
                stringResource(R.string.organise_add_a_tag),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    typed, { typed = it }, Modifier.weight(1f).focusRequester(focus), label = { Text(stringResource(R.string.organise_tag_field)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add(typed) }),
                )
                Button({ add(typed) }, enabled = typed.isNotBlank() && !sending) { Text(stringResource(R.string.organise_tag_add)) }
            }
            problem?.let { Text(failureText(it), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.danger) }
            Read(tags, again = { context.app.libraries.refresh() }) { all ->
                val shown by produceState(emptyList(), all, typed) { value = offered(all, typed.trim()) }
                if (typed.isBlank() && shown.isNotEmpty()) Heading(stringResource(R.string.organise_used_often))
                FlowRow(
                    Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (tag in shown) {
                        SuggestionChip(
                            { add(tag.name) },
                            label = {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(tag.name)
                                    Text(NumberFormat.getIntegerInstance().format(tag.count.toLong()), color = colours.muted)
                                }
                            },
                            Modifier.heightIn(min = 48.dp),
                            enabled = !sending,
                        )
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
}

/** The 20 most used when nothing is typed; otherwise what the core finds for [query]. */
private suspend fun offered(all: List<TagCount>, query: String): List<TagCount> = withContext(Dispatchers.Default) {
    if (query.isEmpty()) return@withContext all.sortedByDescending { it.count }.take(OFTEN)
    val found = search(query, all.map { Candidate(Kind.TAG, it.name, it.name, it.count) })
    found.tags.map { TagCount(it.candidate.key, it.candidate.count) }
}
