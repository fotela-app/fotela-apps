package app.fotela.android.ui.family

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Asked
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.rememberAsking
import app.fotela.android.ui.rememberReading
import app.fotela.library.accounts
import app.fotela.library.changeGroup
import app.fotela.library.groups
import app.fotela.library.makeGroup
import app.fotela.library.removeGroup
import app.fotela.server.ServerException
import java.io.IOException
import uniffi.fotela_app_core.ManagedAccount
import uniffi.fotela_app_core.SharingGroup
import uniffi.fotela_app_core.checkGroupName

/** What the screen reads: the groups, to find this one in, and the accounts that may be in it. */
private class GroupRead(val groups: List<SharingGroup>, val accounts: List<ManagedAccount>)

/** A group to change, or with no [groupId] a new one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupScreen(account: ServerAccount, groupId: String?, onDone: () -> Unit) {
    val context = LocalContext.current
    val reading = rememberReading(account, "group/${groupId ?: "new"}") { client -> GroupRead(client.groups(), client.accounts()) }
    val asking = rememberAsking("group/${groupId ?: "new"}")
    // What was typed and ticked is the person's once it was filled from the group: a later reading leaves it.
    var name by rememberSaveable { mutableStateOf("") }
    var ticked by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var filled by rememberSaveable { mutableStateOf(groupId == null) }
    var closing by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(false) }
    fun finish() {
        if (!closing) {
            closing = true
            onDone()
        }
    }
    asking.Asked(SAVE) { finish() }
    asking.Asked(REMOVE) { finish() }
    val read = reading.value
    val group = read?.groups?.find { it.groupId == groupId }
    LaunchedEffect(read != null, group?.groupId) {
        if (read == null || groupId == null) return@LaunchedEffect
        if (group == null) {
            finish()
        } else if (!filled) {
            name = group.name
            ticked = group.members.map { it.accountId }
            filled = true
        }
    }
    val taken = checkGroupName(name)
    val busy = asking.working != null
    fun save() {
        val chosen = taken ?: return
        asking.ask(SAVE) {
            account.change { client -> if (group == null) client.makeGroup(chosen, ticked) else client.changeGroup(group, chosen, ticked) }
        }
    }
    Scaffold(
        containerColor = colours.bg,
        topBar = {
            TopAppBar(
                title = { Text(if (groupId == null) stringResource(R.string.family_new_group) else stringResource(R.string.group_edit_title, group?.name.orEmpty()), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onDone) { Icon(Icons.Close, stringResource(R.string.close)) } },
                actions = {
                    TextButton(::save, enabled = taken != null && !busy && filled && (groupId == null || group != null)) {
                        Text(stringResource(if (groupId == null) R.string.group_make else R.string.group_save))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            Read(reading, { context.app.libraries.refresh() }) { found ->
                // A group that is gone closes the screen, after which nothing is shown of it.
                if (filled && (groupId == null || group != null)) {
                    Form(
                        account, found.accounts.filter { !it.removed }, name, { name = it }, ticked, { ticked = it },
                        group, busy, asking.problemOf(SAVE), asking.problemOf(REMOVE),
                        onRemove = { asked = true },
                    )
                }
            }
        }
    }
    if (asked && group != null) {
        Confirm(
            stringResource(R.string.group_remove_title, group.name), stringResource(R.string.group_remove_text), stringResource(R.string.group_remove),
            onYes = {
                asked = false
                asking.ask(REMOVE) { account.change { it.removeGroup(group.groupId) } }
            },
            onNo = { asked = false },
            dangerous = true,
        )
    }
}

@Composable
private fun Form(
    account: ServerAccount,
    people: List<ManagedAccount>,
    name: String,
    onName: (String) -> Unit,
    ticked: List<String>,
    onTicked: (List<String>) -> Unit,
    group: SharingGroup?,
    busy: Boolean,
    problem: IOException?,
    notRemoved: IOException?,
    onRemove: () -> Unit,
) {
    val scroll = rememberScrollState()
    // It is said beside the name, which may be out of sight above a long list.
    LaunchedEffect(problem) { if (problem != null) scroll.animateScrollTo(0) }
    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        // The keyboard comes for a new group, not again when the phone is turned over a name already typed.
        LaunchedEffect(Unit) {
            if (group == null && name.isEmpty()) {
                focus.requestFocus()
                keyboard?.show()
            }
        }
        OutlinedTextField(
            name, { onName(limited(it)) },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(focus),
            label = { Text(stringResource(R.string.group_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }),
        )
        if (problem != null) Text(groupFailure(problem), Modifier.padding(horizontal = 16.dp), color = colours.danger, style = MaterialTheme.typography.bodyMedium)
        val typed = checkGroupName(name)
        if (group == null && typed != null) {
            Text(stringResource(R.string.family_group_hint, typed), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            stringResource(R.string.group_who),
            Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
            color = colours.accent, style = MaterialTheme.typography.titleSmall,
        )
        if (people.isEmpty()) Text(stringResource(R.string.group_no_accounts), Modifier.padding(16.dp), color = colours.muted)
        for (one in people) {
            val on = one.accountId in ticked
            val state = stringResource(if (on) R.string.group_in else R.string.group_not_in)
            Row(
                Modifier.fillMaxWidth()
                    .toggleable(on, !busy, Role.Checkbox) { onTicked(if (it) ticked + one.accountId else ticked - one.accountId) }
                    .semantics { stateDescription = state }
                    .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MemberAvatar(account, one.name, 32.dp)
                Text(one.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Checkbox(on, onCheckedChange = null, enabled = !busy)
            }
        }
        if (group != null) {
            Text(
                stringResource(R.string.group_remove),
                Modifier.fillMaxWidth().clickable(!busy, role = Role.Button, onClick = onRemove).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 16.dp),
                color = if (busy) colours.muted else colours.danger, style = MaterialTheme.typography.bodyLarge,
            )
            if (notRemoved != null) Text(failureText(notRemoved), Modifier.padding(horizontal = 16.dp), color = colours.danger, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** At most 64 characters, as the core counts them: a letter outside the basic plane is one. */
private fun limited(text: String): String =
    if (text.codePointCount(0, text.length) <= MOST) text else text.substring(0, text.offsetByCodePoints(0, MOST))

/** 409 is a name that another group has. */
@Composable
private fun groupFailure(problem: IOException): String =
    if ((problem as? ServerException)?.status == CONFLICT) stringResource(R.string.group_name_taken) else failureText(problem)

private const val SAVE = "save"
private const val REMOVE = "remove"
private const val MOST = 64
private const val CONFLICT = 409
