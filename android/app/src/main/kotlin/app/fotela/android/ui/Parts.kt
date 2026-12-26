package app.fotela.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.library.NotUnderstood
import app.fotela.server.ServerException
import java.io.IOException

// Buttons, switches, fields, menus and dialogs are Material's own, which take their colours from
// the theme: Button, FilledTonalButton, TextButton, OutlinedButton, OutlinedTextField.

/** A screen with a title at the top, and a way back or a way to close it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        containerColor = colours.bg,
        topBar = {
            TopAppBar(
                title = { Text(title, Modifier.semantics { heading() }) },
                navigationIcon = {
                    if (onBack != null) IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) }
                    if (onClose != null) IconButton(onClose) { Icon(Icons.Close, stringResource(R.string.close)) }
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
            )
        },
    ) { inner -> Column(Modifier.padding(inner).verticalScroll(rememberScrollState()), content = content) }
}

/** The name of a group of rows. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp).semantics { heading() },
    color = colours.accent, style = MaterialTheme.typography.titleSmall,
)

/** A row of a list: what it is, a line on where it stands, and what is at its end. */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    detailColour: Color = colours.muted,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    end: @Composable RowScope.() -> Unit = {},
) = Row(
    modifier.fillMaxWidth()
        .then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
        .heightIn(min = if (detail == null) 56.dp else 72.dp)
        .padding(start = 16.dp, end = 24.dp, top = 8.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) Icon(icon, contentDescription = null, tint = colours.muted)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (detail != null) Text(detail, color = detailColour, style = MaterialTheme.typography.bodyMedium)
    }
    end()
}

/** The end of a row that opens a screen, with a short value before the arrow if there is one. */
@Composable
fun RowScope.Opens(value: String? = null) {
    if (value != null) Text(value, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    Icon(Icons.Next, contentDescription = null, Modifier.size(20.dp), tint = colours.muted)
}

/** A choice that is on or off: the whole row switches it. */
@Composable
fun SwitchRow(title: String, on: Boolean, onChange: (Boolean) -> Unit, detail: String? = null, enabled: Boolean = true) =
    ListRow(title, Modifier.toggleable(on, enabled, Role.Switch, onValueChange = onChange), detail) { Switch(on, onCheckedChange = null, enabled = enabled) }

/** What a card or a banner is about: fine, to be looked at, or wrong. */
enum class Tone { Fine, Warn, Bad }

val Tone.ground: Color
    @Composable get() = when (this) {
        Tone.Fine -> colours.tint
        Tone.Warn -> colours.warn
        Tone.Bad -> colours.bad
    }

val Tone.ink: Color
    @Composable get() = when (this) {
        Tone.Fine -> colours.tintInk
        Tone.Warn -> colours.warnInk
        Tone.Bad -> colours.badInk
    }

/** A card that says where something stands, with one thing to do about it at most in [action]. */
@Composable
fun StatusCard(
    icon: ImageVector,
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    tone: Tone = Tone.Fine,
    action: (@Composable () -> Unit)? = null,
) = Card(modifier.fillMaxWidth().padding(horizontal = 16.dp), colors = CardDefaults.cardColors(containerColor = colours.surface)) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(tone.ground, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = tone.ink)
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyLarge)
                Text(detail, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (action != null) Box(Modifier.align(Alignment.End)) { action() }
    }
}

/** Asks before something is done. [onNo] is also for a press beside the dialog. */
@Composable
fun Confirm(title: String, text: String, yes: String, onYes: () -> Unit, onNo: () -> Unit, dangerous: Boolean = false) = AlertDialog(
    onDismissRequest = onNo,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onYes) { Text(yes, color = if (dangerous) colours.danger else colours.accent) } },
    dismissButton = { TextButton(onNo) { Text(stringResource(R.string.cancel)) } },
)

/** Says something that needs no answer. */
@Composable
fun Note(title: String, text: String, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
)

/** The three dots at the end of a top bar. [items] are [DropdownMenuItem]s, which call `close` when they are pressed. */
@Composable
fun MenuButton(tint: Color = colours.ink, items: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Menu, stringResource(R.string.more_actions), tint = tint) }
        DropdownMenu(open, { open = false }) { items { open = false } }
    }
}

/** What a person is told of a request that failed. */
@Composable
fun failureText(problem: IOException): String = when {
    problem is ServerException && problem.needsLogin -> stringResource(R.string.server_log_in_again)
    problem is ServerException && problem.signInAgain -> stringResource(R.string.server_sign_in_again)
    problem is ServerException -> stringResource(R.string.server_refused, problem.error ?: problem.status.toString())
    // The core's own sentence: what was typed cannot be sent.
    problem is NotUnderstood -> problem.message ?: stringResource(R.string.server_unreachable)
    else -> stringResource(R.string.server_unreachable)
}
