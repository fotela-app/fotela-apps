package app.fotela.android.ui.family

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Asked
import app.fotela.android.ui.Asking
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.Opens
import app.fotela.android.ui.Read
import app.fotela.android.ui.account.Question
import app.fotela.android.ui.account.rememberOwnPassword
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.rememberAsking
import app.fotela.android.ui.rememberReading
import app.fotela.library.Ends
import app.fotela.library.family
import app.fotela.library.groups
import app.fotela.library.invitation
import app.fotela.library.invite
import app.fotela.library.ownMember
import app.fotela.library.withdrawInvitation
import app.fotela.server.ServerException
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.EndChoice
import uniffi.fotela_app_core.Grant
import uniffi.fotela_app_core.Invitation
import uniffi.fotela_app_core.InvitationMade
import uniffi.fotela_app_core.InvitationRelation
import uniffi.fotela_app_core.InvitationRequest
import uniffi.fotela_app_core.checkName
import uniffi.fotela_app_core.invitationLink
import uniffi.fotela_app_core.relationWord

// The invitation made is held here, in memory, with its token: never in saved state, a route or a file.
internal class MadeInvitation : ViewModel() {
    var value by mutableStateOf<InvitationMade?>(null)

    /** The server gives its link out this once: it asked for a password before it made it. */
    var shownOnce by mutableStateOf(false)
}

/** What a person can be to somebody, as the server's invitation names it. */
private val KINDS = listOf("parent", "partner", "sibling", "relative", "friend")

private const val MAKE = "make"
private const val TAKE_BACK = "take-back"

// Which choice is open; "level:" and a library's name for the level of a library.
private const val NONE = ""
private const val RELATION = "relation"
private const val WHOM = "whom"
private const val WORDS = "words"
private const val ROLE = "role"
private const val LEVEL = "level:"

/** Inviting somebody: the form, then the invitation made. */
@Composable
fun InviteScreen(account: ServerAccount, onDone: () -> Unit) {
    val asking = rememberAsking("invite")
    val made = viewModel(key = "invite/made") { MadeInvitation() }
    val password = rememberOwnPassword("invite")
    val family = rememberReading(account, "invite/family") { it.family() }
    val groups = rememberReading(account, "invite/groups") { it.groups() }

    var name by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf<String?>(null) }
    // The member a relation is said to; null for the person inviting.
    var of by rememberSaveable { mutableStateOf<String?>(null) }
    var ticked by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var ownLibrary by rememberSaveable { mutableStateOf(true) }
    var administrator by rememberSaveable { mutableStateOf(false) }
    var levels by rememberSaveable { mutableStateOf(emptyMap<String, String>()) }
    var end by rememberSaveable(stateSaver = EndSaver) { mutableStateOf<EndChoice>(EndChoice.Never) }
    var dialog by rememberSaveable { mutableStateOf(NONE) }
    var target by rememberSaveable { mutableStateOf<String?>(null) }

    asking.Asked(TAKE_BACK, onDone)
    val problem = asking.problemOf(MAKE)
    val acceptable = name.isNotBlank() && checkName(name) == null
    val others = family.value?.let { read -> read.members.filter { it.memberId != read.me } }.orEmpty()
    val ofMember = others.find { it.memberId == of }
    val now = made.value

    fun make() = asking.ask(MAKE) {
        // Worked out now: a day chosen earlier may have gone by.
        val accountEnds = Ends.time(end, Instant.now())
        val relation = kind?.let { word ->
            // The own member is made only where there is none.
            val to = ofMember?.memberId ?: family.value?.me ?: account.change { it.ownMember() }.me
            to?.let { InvitationRelation(word, it) }
        }
        val sent = account.libraries.mapNotNull { library -> levels[library.slug]?.let { Grant(library.slug, it) } }
        val request = InvitationRequest(
            name.trim(), if (administrator) "administrator" else "member", if (administrator) emptyList() else sent,
            groups.value.orEmpty().map { it.groupId }.filter { it in ticked }, ownLibrary, accountEnds, relation,
        )
        made.value = password.with { current ->
            account.change { it.invite(request, current) }.also { made.shownOnce = current != null }
        }
    }

    InviteFrame(if (now == null) stringResource(R.string.invite_title) else "", onDone, if (now == null) colours.bg else colours.surface, bottomBar = {
        if (now == null) Column(
            Modifier.fillMaxWidth().background(colours.bg).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(horizontal = 24.dp, vertical = 12.dp),
        ) {
            if (problem != null) {
                val refused = problem as? ServerException
                val why = when {
                    refused?.status == 400 -> stringResource(R.string.invite_not_accepted)
                    refused?.status == 403 && !refused.signInAgain -> stringResource(R.string.invite_only_administrator)
                    else -> failureText(problem)
                }
                Text(why, Modifier.padding(bottom = 8.dp), color = colours.danger, style = MaterialTheme.typography.bodyMedium)
            }
            Button(::make, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = acceptable && asking.working == null) {
                Text(stringResource(R.string.invite_create))
            }
        }
    }) { inner ->
        if (now != null) {
            InvitationOf(account, now.invitation, now.token, made.shownOnce, asking.working == TAKE_BACK, asking.problemOf(TAKE_BACK), inner) { takeBack(account, asking, now.invitation.linkId) }
        } else Column(Modifier.padding(inner).verticalScroll(rememberScrollState())) {
            OutlinedTextField(
                name, { name = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                label = { Text(stringResource(R.string.invite_name)) },
                supportingText = { if (name.isNotEmpty()) checkName(name)?.let { Text(it, color = colours.danger) } },
                isError = name.isNotEmpty() && checkName(name) != null,
                singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            )
            val words = KINDS.map { relationWord(it, null) ?: it }
            val shown = if (kind == null) stringResource(R.string.invite_not_set) else words[KINDS.indexOf(kind).coerceAtLeast(0)]
            ListRow(
                if (ofMember == null) stringResource(R.string.invite_to_you) else stringResource(R.string.invite_to_them, ofMember.name),
                onClick = { dialog = RELATION },
            ) { Opens(shown) }
            val groupList = groups.value.orEmpty()
            if (groupList.isNotEmpty()) {
                Heading(stringResource(R.string.invite_groups))
                for (group in groupList) {
                    val count = group.members.size
                    TickRow(group.name, pluralStringResource(R.plurals.invite_group_people, count, count), group.groupId in ticked) {
                        ticked = if (group.groupId in ticked) ticked - group.groupId else ticked + group.groupId
                    }
                }
            }
            Heading(stringResource(R.string.invite_account))
            TickRow(stringResource(R.string.invite_own_library), stringResource(R.string.invite_own_library_detail), ownLibrary) { ownLibrary = !ownLibrary }
            ListRow(
                stringResource(R.string.invite_role), onClick = { dialog = ROLE },
            ) { Opens(stringResource(if (administrator) R.string.invite_administrator else R.string.invite_member)) }
            EndRow(stringResource(R.string.invite_account_ends), AccountEnds, end, { end = it })
            if (!administrator && account.libraries.isNotEmpty()) {
                Heading(stringResource(R.string.invite_libraries))
                for (library in account.libraries) {
                    ListRow(library.name, onClick = { dialog = LEVEL + library.slug }) { Opens(levelText(levels[library.slug])) }
                }
            }
        }
    }

    password.Question(
        stringResource(R.string.invite_administrator_title, name.trim()), stringResource(R.string.account_of_administrator_detail), stringResource(R.string.invite_create),
    )

    val wordsFor = KINDS.map { relationWord(it, null) ?: it }
    when {
        dialog == RELATION -> {
            val options = listOf(stringResource(R.string.invite_not_set)) + wordsFor + if (others.isEmpty()) emptyList() else listOf(stringResource(R.string.invite_to_someone_else))
            val chosen = when {
                of != null -> options.lastIndex.takeIf { others.isNotEmpty() }
                kind == null -> 0
                else -> KINDS.indexOf(kind) + 1
            }
            ChoiceDialog(stringResource(R.string.invite_what_to_you), options, chosen, onPick = { index ->
                when {
                    index == 0 -> { kind = null; of = null; dialog = NONE }
                    index <= KINDS.size -> { kind = KINDS[index - 1]; of = null; dialog = NONE }
                    else -> dialog = WHOM
                }
            }, onClose = { dialog = NONE })
        }
        dialog == WHOM -> ChoiceDialog(
            stringResource(R.string.invite_whom), others.map { it.name }, others.indexOfFirst { it.memberId == of }.takeIf { it >= 0 },
            onPick = { target = others[it].memberId; dialog = WORDS }, onClose = { dialog = NONE },
        )
        dialog == WORDS -> {
            val whom = others.find { it.memberId == target }
            ChoiceDialog(
                if (whom == null) stringResource(R.string.invite_what_to_you) else stringResource(R.string.invite_what_to_them, whom.name), wordsFor,
                if (of == target) KINDS.indexOf(kind).takeIf { it >= 0 } else null,
                onPick = { kind = KINDS[it]; of = target; dialog = NONE }, onClose = { dialog = NONE },
            )
        }
        dialog == ROLE -> ChoiceDialog(
            stringResource(R.string.invite_role), listOf(stringResource(R.string.invite_member), stringResource(R.string.invite_administrator)),
            if (administrator) 1 else 0, onPick = { administrator = it == 1; dialog = NONE }, onClose = { dialog = NONE },
        )
        dialog.startsWith(LEVEL) -> {
            val slug = dialog.removePrefix(LEVEL)
            val title = account.libraries.find { it.slug == slug }?.name.orEmpty()
            val choices = listOf(null, "reader", "writer")
            ChoiceDialog(title, choices.map { levelText(it) }, choices.indexOf(levels[slug]), onPick = {
                levels = choices[it]?.let { level -> levels + (slug to level) } ?: (levels - slug)
                dialog = NONE
            }, onClose = { dialog = NONE })
        }
    }
}

/** An invitation shown again, until it is used. */
@Composable
fun InvitationScreen(account: ServerAccount, linkId: String, onDone: () -> Unit) {
    val reading = rememberReading(account, "invitation/$linkId") { it.invitation(linkId) }
    val asking = rememberAsking("invitation/$linkId")
    val scope = rememberCoroutineScope()
    asking.Asked(TAKE_BACK, onDone)
    // Whoever has the link may have used it while the app was away.
    var seen by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (seen) scope.launch { reading.read { account.client.invitation(linkId) } }
        seen = true
    }
    val gone = (reading.problem as? ServerException)?.status == 404
    val refresh = LocalContext.current.app.libraries
    InviteFrame("", onDone, colours.surface) { inner ->
        if (gone) Note(R.string.invitation_gone, inner) else Read(reading, { refresh.refresh() }) { found ->
            val token = found.token
            if (token != null) {
                InvitationOf(account, found.invitation, token, false, asking.working == TAKE_BACK, asking.problemOf(TAKE_BACK), inner) { takeBack(account, asking, linkId) }
            } else if (found.invitation.state == "live") {
                InvitationHeld(found.invitation, asking.working == TAKE_BACK, asking.problemOf(TAKE_BACK), { takeBack(account, asking, linkId) }, Modifier.padding(inner))
            } else {
                val words = when (found.invitation.state) {
                    "used" -> R.string.invitation_used
                    "ended" -> R.string.invitation_ended
                    else -> R.string.invitation_withdrawn
                }
                Note(words, inner, found.invitation.name)
            }
        }
    }
}

private fun takeBack(account: ServerAccount, asking: Asking, linkId: String) =
    asking.ask(TAKE_BACK) { account.change { it.withdrawInvitation(linkId) } }

@Composable
private fun InvitationOf(
    account: ServerAccount,
    invitation: Invitation,
    token: String,
    shownOnce: Boolean,
    working: Boolean,
    problem: IOException?,
    inner: PaddingValues,
    onTakeBack: () -> Unit,
) {
    val link = remember(account.client, token) { invitationLink(account.client.server.base.toString(), token) }
    Column(Modifier.padding(inner).verticalScroll(rememberScrollState())) { InvitationCard(invitation, link, working, problem, onTakeBack, shownOnce = shownOnce) }
}

@Composable
private fun Note(text: Int, inner: PaddingValues, name: String = "") {
    Text(
        stringResource(text, name), Modifier.padding(inner).padding(24.dp), color = colours.muted, style = MaterialTheme.typography.bodyLarge,
    )
}

@Composable
private fun levelText(level: String?): String = stringResource(
    when (level) {
        "reader" -> R.string.invite_level_reader
        "writer" -> R.string.invite_level_writer
        else -> R.string.invite_level_none
    },
)

@Composable
private fun TickRow(title: String, detail: String, on: Boolean, onChange: () -> Unit) = ListRow(
    title, Modifier.toggleable(on, role = Role.Checkbox) { onChange() }, detail,
) { Checkbox(on, onCheckedChange = null) }

/** A whole screen with a close button; [bottomBar] stays above the keyboard. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InviteFrame(title: String, onClose: () -> Unit, ground: Color, bottomBar: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    Scaffold(
        Modifier.fillMaxSize(), containerColor = ground, bottomBar = bottomBar,
        topBar = {
            TopAppBar(
                title = { Text(title, Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onClose) { Icon(Icons.Close, stringResource(R.string.close)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ground),
            )
        },
        content = content,
    )
}
