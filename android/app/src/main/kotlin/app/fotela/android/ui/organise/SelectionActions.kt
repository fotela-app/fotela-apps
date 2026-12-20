package app.fotela.android.ui.organise

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.Icons
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import java.io.IOException
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.TimelineItem

/** What a sheet or a question is about, fixed when it opens: the photos picked may change under it. */
private sealed interface Open {
    data class Share(val items: List<TimelineItem>) : Open
    data class Album(val ids: List<String>) : Open
    data class Tag(val ids: List<String>) : Open
    data class Trash(val ids: List<String>) : Open
}

/** Outlives the turning of the phone, as the photos picked do. */
private class ActionsModel : ViewModel() {
    var open by mutableStateOf<Open?>(null)
    var failure by mutableStateOf<IOException?>(null)
    var busy by mutableStateOf(false)
        private set

    fun run(library: Library, change: Change, onDone: () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                library.change(change)
                onDone()
            } catch (e: IOException) {
                failure = e
            } finally {
                busy = false
            }
        }
    }
}

/**
 * What can be done with the photos [picked], in place of the tabs. [onDone] ends the selecting: it
 * is called once something was done with them, not when the person changes their mind.
 */
@Composable
fun SelectionActions(library: Library, picked: List<TimelineItem>, onDone: () -> Unit) {
    val model = viewModel(key = "actions/${library.slug}") { ActionsModel() }
    val none = picked.isEmpty()
    val unmark = !none && picked.all { it.favorite }

    fun run(change: Change) = model.run(library, change, onDone)

    val can = !none && !model.busy
    Bar(if (library.canWrite) 5 else 1) { width ->
        Action(Icons.Share, stringResource(R.string.organise_share), width, enabled = can) { model.open = Open.Share(picked) }
        if (library.canWrite) {
            Action(Icons.AddToAlbum, stringResource(R.string.organise_album), width, enabled = can) { model.open = Open.Album(picked.map { it.id }) }
            Action(
                if (unmark) Icons.HeartFull else Icons.Heart,
                stringResource(if (unmark) R.string.organise_unfavourite else R.string.organise_favourite),
                width,
                enabled = can,
            ) { run(Change.FavoriteSet(picked.map { it.id }, !unmark)) }
            Action(Icons.Tag, stringResource(R.string.organise_tag), width, enabled = can) { model.open = Open.Tag(picked.map { it.id }) }
            Action(Icons.Trash, stringResource(R.string.organise_trash), width, enabled = can, colour = colours.danger) {
                model.open = Open.Trash(picked.map { it.id })
            }
        }
    }

    val shown = model.open
    val close = { model.open = null }
    when (shown) {
        null -> {}
        is Open.Share -> ShareOriginals(library, shown.items, onDone = close)
        is Open.Album -> AddToAlbumSheet(library, shown.ids, onClose = close, onAdded = { model.open = null; onDone() })
        is Open.Tag -> TagSheet(library, shown.ids, onClose = close, onAdded = { model.open = null; onDone() })
        is Open.Trash -> Confirm(
            pluralStringResource(R.plurals.organise_trash_title, shown.ids.size, shown.ids.size),
            pluralStringResource(R.plurals.organise_trash_text, shown.ids.size),
            stringResource(R.string.organise_trash_yes),
            onYes = { model.open = null; run(Change.Trash(shown.ids)) },
            onNo = close,
            dangerous = true,
        )
    }

    model.failure?.let { problem ->
        AlertDialog(
            onDismissRequest = { model.failure = null },
            title = { Text(stringResource(R.string.organise_went_wrong)) },
            text = { Text(failureText(problem)) },
            confirmButton = { TextButton({ model.failure = null }) { Text(stringResource(R.string.organise_ok)) } },
        )
    }
}

/**
 * Where the tabs' bar stands: its ground, insets and least height. [content] is given the width of
 * one button when all are of one width; at large text the buttons grow to their words and the bar
 * scrolls, as five labels do not fit side by side.
 */
@Composable
private fun Bar(count: Int, content: @Composable (Dp) -> Unit) = Surface(color = colours.nav, tonalElevation = NavigationBarDefaults.Elevation) {
    BoxWithConstraints(Modifier.windowInsetsPadding(NavigationBarDefaults.windowInsets)) {
        val each = maxWidth / count
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            content(each)
        }
    }
}

/** A button of the bar: its icon over its words. */
@Composable
private fun Action(icon: ImageVector, label: String, width: Dp, enabled: Boolean, colour: Color = colours.ink, onClick: () -> Unit) {
    val shown = if (enabled) colour else colour.copy(alpha = DISABLED)
    Column(
        Modifier.widthIn(min = width).heightIn(min = 80.dp).clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, tint = shown)
        Text(label, color = shown, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}

private const val DISABLED = 0.38f
