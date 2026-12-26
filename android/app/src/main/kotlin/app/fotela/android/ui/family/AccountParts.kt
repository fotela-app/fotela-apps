package app.fotela.android.ui.family

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import app.fotela.android.R
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.photos.Dates
import app.fotela.library.accountDevices
import app.fotela.library.accounts
import app.fotela.library.family
import app.fotela.server.ServerException
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.DeviceInfo
import uniffi.fotela_app_core.Family
import uniffi.fotela_app_core.FamilyMember
import uniffi.fotela_app_core.LibraryInfo
import uniffi.fotela_app_core.ManagedAccount
import uniffi.fotela_app_core.PersonControls
import uniffi.fotela_app_core.ResetLink
import uniffi.fotela_app_core.Viewer
import uniffi.fotela_app_core.newOwnerCandidates
import uniffi.fotela_app_core.orphanedLibraries
import uniffi.fotela_app_core.personControls
import uniffi.fotela_app_core.resetLink

/** Everything the page of one account is drawn from, read together. */
internal class AccountRead(
    val accounts: List<ManagedAccount>,
    val family: Family,
    /** Null where they could not be read: the page stands without the count. */
    val devices: List<DeviceInfo>?,
    val controls: PersonControls,
    /** The libraries only this account owns. */
    val orphans: List<String>,
    val candidates: List<ManagedAccount>,
    val ownId: String?,
    /** The server says there is no such account, though the list had it. */
    val gone: Boolean,
) {
    fun account(id: String): ManagedAccount? = accounts.find { it.accountId == id }
    fun member(id: String): FamilyMember? = family.members.find { it.accountId == id }
}

internal suspend fun readAccountPage(account: ServerAccount, id: String): AccountRead {
    val client = account.client
    val accounts = client.accounts()
    val family = client.family()
    val person = accounts.find { it.accountId == id }
    var devices: List<DeviceInfo>? = null
    var gone = person == null
    if (person != null) {
        // The devices only add a number to a row: a failure of theirs does not take the page away.
        try {
            devices = client.accountDevices(id)
        } catch (e: IOException) {
            gone = (e as? ServerException)?.status == NOT_FOUND
        }
    }
    val viewer = Viewer(account.account?.accountId, account.administrator)
    val now = Instant.now().epochSecond
    return withContext(Dispatchers.Default) {
        AccountRead(
            accounts, family, devices, personControls(viewer, id, accounts, now), orphanedLibraries(id, accounts),
            newOwnerCandidates(id, accounts, now, viewer.accountId), viewer.accountId, gone,
        )
    }
}

/** The people in photos linked to the member, in every library. A library that does not answer adds none. */
internal suspend fun photoNames(account: ServerAccount, memberId: String): List<String> = account.libraries.flatMap { library ->
    try {
        account.client.namedPeople(library.slug).filter { it.member?.memberId == memberId }.map { it.name }
    } catch (_: IOException) {
        emptyList()
    }
}.distinct()

internal const val NOT_FOUND = 404

/** What the page asks before it does it. */
internal enum class AccountQuestion { Off, Reset, Remove, Role }

/**
 * What the page holds besides what it read. It outlives turning the phone. The reset link's token
 * is only here, never in saved state: it lets somebody in.
 */
internal class AccountModel : ViewModel() {
    var question by mutableStateOf<AccountQuestion?>(null)
    var relating by mutableStateOf(false)
    var choosingOwners by mutableStateOf(false)

    /** Library to the account that gets it; a library not in here goes to the first candidate. */
    var owners by mutableStateOf<Map<String, String>>(emptyMap())
    var reset by mutableStateOf<ResetLink?>(null)

    /** The removal is on its way or done: the page must not say the account is gone. */
    var leaving by mutableStateOf(false)
}

/** What a refusal of a change to the account says. */
@Composable
internal fun refusalText(problem: IOException, removing: Boolean): String = when ((problem as? ServerException)?.status) {
    CONFLICT -> stringResource(if (removing) R.string.account_of_refused_owner else R.string.account_of_refused_last)
    BAD_REQUEST -> stringResource(R.string.change_not_accepted)
    else -> failureText(problem)
}

private const val CONFLICT = 409
private const val BAD_REQUEST = 400

/** Says [text] and brings it into view: it can stand under the last button, below the screen. */
@Composable
internal fun Problem(text: String) {
    val seen = remember { BringIntoViewRequester() }
    LaunchedEffect(text) { seen.bringIntoView() }
    Text(
        text,
        Modifier.fillMaxWidth().bringIntoViewRequester(seen).padding(horizontal = 16.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = colours.danger, style = MaterialTheme.typography.bodyMedium,
    )
}

/** Greys out, and tells TalkBack so, what cannot be changed. */
@Composable
internal fun Dimmed(dim: Boolean, content: @Composable () -> Unit) {
    if (dim) Box(Modifier.alpha(0.5f).semantics(mergeDescendants = true) { disabled() }) { content() } else content()
}

/** A row that is only a word, which does something when it is pressed. */
@Composable
internal fun ActionRow(text: String, colour: Color, enabled: Boolean, onClick: () -> Unit) = Box(
    Modifier.fillMaxWidth()
        .then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.alpha(0.5f).semantics(mergeDescendants = true) { disabled() })
        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    contentAlignment = Alignment.CenterStart,
) { Text(text, color = colour, style = MaterialTheme.typography.bodyLarge) }

@Composable
internal fun levelText(level: String): String = stringResource(
    when (level) {
        "owner" -> R.string.account_of_owner
        "writer" -> R.string.account_of_writer
        else -> R.string.account_of_reader
    },
)

/** A library and how far this account may use it. [onSet] is given `reader`, `writer`, or null to stop sharing. */
@Composable
internal fun GrantRow(slug: String, name: String, level: String, changeable: Boolean, enabled: Boolean, onSet: (String?) -> Unit) {
    var open by rememberSaveable(slug) { mutableStateOf(false) }
    Box {
        ListRow(name, onClick = if (changeable && enabled) ({ open = true }) else null) { ChoiceEnd(levelText(level), changeable) }
        DropdownMenu(open, { open = false }) {
            for ((value, text) in listOf("reader" to R.string.account_of_reader, "writer" to R.string.account_of_writer)) {
                DropdownMenuItem(
                    { Text(stringResource(text)) },
                    { open = false; onSet(value) },
                    trailingIcon = { if (level == value) Icon(Icons.Check, contentDescription = null, tint = colours.accent) },
                )
            }
            DropdownMenuItem({ Text(stringResource(R.string.account_of_stop_sharing), color = colours.danger) }, { open = false; onSet(null) })
        }
    }
}

/** "Add a library…": the libraries this account has no grant for, each given as `Can view`. */
@Composable
internal fun AddLibraryRow(others: List<LibraryInfo>, enabled: Boolean, onAdd: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        ActionRow(stringResource(R.string.account_of_add_library), colours.accent, enabled) { open = true }
        DropdownMenu(open, { open = false }) {
            for (library in others) DropdownMenuItem({ Text(library.name) }, { open = false; onAdd(library.slug) })
        }
    }
}

/** Who gets each library the removed account alone owns. Without anyone to give them to there is no way on. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OwnersSheet(
    orphans: List<String>,
    libraryName: (String) -> String,
    candidates: List<ManagedAccount>,
    ownId: String?,
    chosen: Map<String, String>,
    onChoose: (library: String, account: String) -> Unit,
    onContinue: () -> Unit,
    onClose: () -> Unit,
) = ModalBottomSheet(
    onClose, containerColor = colours.surface,
    sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Text(
            stringResource(R.string.account_of_owners_title),
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
        )
        for (library in orphans) {
            Text(
                stringResource(R.string.account_of_owners_who, libraryName(library)),
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
                color = colours.accent, style = MaterialTheme.typography.titleSmall,
            )
            if (candidates.isEmpty()) {
                Text(stringResource(R.string.account_of_owners_nobody), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = colours.muted)
            } else {
                val now = chosen[library] ?: candidates.first().accountId
                Column(Modifier.selectableGroup()) {
                    for (candidate in candidates) {
                        Row(
                            Modifier.fillMaxWidth().selectable(candidate.accountId == now, role = Role.RadioButton) { onChoose(library, candidate.accountId) }
                                .heightIn(min = 56.dp).padding(horizontal = 24.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(candidate.accountId == now, onClick = null, Modifier.padding(end = 16.dp))
                            val name = if (candidate.accountId == ownId) stringResource(R.string.account_of_owners_you, candidate.name) else candidate.name
                            Text(name, color = colours.ink, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.End) {
            TextButton(onClose) { Text(stringResource(R.string.cancel)) }
            TextButton(onContinue, enabled = candidates.isNotEmpty()) { Text(stringResource(R.string.account_of_owners_continue)) }
        }
    }
}

/** The reset link of [name], with the code to scan and the ways to send it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ResetSheet(account: ServerAccount, name: String, link: ResetLink, onClose: () -> Unit) = ModalBottomSheet(
    onClose, containerColor = colours.surface,
    sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
) {
    val context = LocalContext.current
    val address = remember(link.token, account.client) { resetLink(account.client.server.base.toString(), link.token) }
    val until = remember(link.ends) {
        runCatching {
            val dates = Dates(context)
            val at = Instant.parse(link.ends)
            "${dates.short(dates.dayOf(at))}, ${dates.time(at.atZone(dates.zone))}"
        }.getOrNull()
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.account_of_reset_sheet), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(R.string.account_of_reset_for, name), color = colours.muted, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge,
        )
        LinkCode(address, 220.dp)
        LinkButtons(address)
        Text(
            if (until == null) stringResource(R.string.account_of_reset_once) else stringResource(R.string.account_of_reset_until, until),
            color = colours.muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
        )
        FilledTonalButton(onClose, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.account_of_reset_done)) }
    }
}

/** The end of a row: its value, and an arrow where pressing it offers a choice. */
@Composable
internal fun ChoiceEnd(value: String, changeable: Boolean) {
    Text(value, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    if (changeable) Icon(Icons.Down, contentDescription = null, Modifier.size(20.dp), tint = colours.muted)
}
