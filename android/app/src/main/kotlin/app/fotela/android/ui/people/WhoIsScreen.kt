package app.fotela.android.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.Opens
import app.fotela.android.ui.Read
import app.fotela.android.ui.SwitchRow
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.family.MemberAvatar
import app.fotela.android.ui.family.RelationSheet
import app.fotela.android.ui.family.relationOf
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.rememberAsking
import app.fotela.android.ui.rememberReading
import app.fotela.library.LibraryClient
import app.fotela.library.changeMember
import app.fotela.library.family
import app.fotela.server.ServerException
import coil3.ImageLoader
import coil3.SingletonImageLoader
import java.io.IOException
import java.text.Collator
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.Family
import uniffi.fotela_app_core.FamilyMember
import uniffi.fotela_app_core.LibraryInfo
import uniffi.fotela_app_core.MemberChange
import uniffi.fotela_app_core.NamedPerson
import uniffi.fotela_app_core.PersonMember

/** The people of another library of the account, as far as that library could be read. */
internal class OtherLibrary(val info: LibraryInfo, val people: List<NamedPerson>) {
    val writable: Boolean get() = canChange(info)
}

internal fun canChange(info: LibraryInfo): Boolean = info.level == "writer" || info.level == "owner"

internal class WhoRead(val family: Family, val person: NamedPerson?, val others: List<OtherLibrary>)

private suspend fun readWho(client: LibraryClient, libraries: List<LibraryInfo>, slug: String, id: String): WhoRead {
    val family = client.family()
    val person = client.namedPeople(slug).firstOrNull { it.personId == id }
    // A library whose people cannot be read adds none, and nothing is said of it.
    val others = libraries.filter { it.slug != slug }.mapNotNull { info ->
        try {
            OtherLibrary(info, client.namedPeople(info.slug))
        } catch (e: IOException) {
            null
        }
    }
    return WhoRead(family, person, others)
}

/** What a refused link, or a refused change of a member, says. */
@Composable
internal fun whoFailure(problem: IOException): String = when ((problem as? ServerException)?.status) {
    BAD_REQUEST -> stringResource(R.string.who_is_link_refused)
    FORBIDDEN -> stringResource(R.string.who_is_not_yours)
    NOT_FOUND -> stringResource(R.string.person_gone)
    else -> failureText(problem)
}

/** Who the person is of the family: the member's name, what they are to the viewer, and that they have no account. */
@Composable
internal fun MemberLine(member: PersonMember, onClick: (() -> Unit)? = null) {
    val parts = buildList {
        add(member.name)
        uniffi.fotela_app_core.relationWord(member.relation, member.gender)?.let { add(stringResource(R.string.who_is_your, it.lowercase())) }
        if (!member.hasAccount) add(stringResource(R.string.who_is_no_account))
    }
    Text(
        parts.joinToString(stringResource(R.string.who_is_separator)),
        Modifier.then(
            if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically),
        ),
        color = colours.muted, style = MaterialTheme.typography.bodyMedium,
    )
}

/** Which member of the family a person in photos is. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhoIsScreen(
    library: Library,
    account: ServerAccount,
    personId: String,
    onBack: () -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    val context = LocalContext.current
    val reading = rememberReading(account, "who/${library.slug}/$personId") { client -> readWho(client, account.libraries, library.slug, personId) }
    Scaffold(
        containerColor = colours.bg,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.who_is_title), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner)) {
            Read(reading, { context.app.libraries.refresh() }) { read ->
                val person = read.person
                if (person == null) {
                    Explain(stringResource(R.string.person_gone), "") {
                        FilledTonalButton(onBack) { Text(stringResource(R.string.back)) }
                    }
                } else {
                    Who(read, person, library, account, onBack, imageLoader)
                }
            }
        }
    }
}

private const val CHANGE = "change"
private const val BAD_REQUEST = 400
private const val FORBIDDEN = 403
private const val NOT_FOUND = 404

@Composable
private fun Who(read: WhoRead, person: NamedPerson, library: Library, account: ServerAccount, onBack: () -> Unit, imageLoader: ImageLoader) {
    val asking = rememberAsking("who/${library.slug}/${person.personId}")
    var choosing by rememberSaveable { mutableStateOf(false) }
    var relating by rememberSaveable { mutableStateOf(false) }
    var linking by rememberSaveable { mutableStateOf(false) }
    var linkIn by rememberSaveable { mutableStateOf<String?>(null) }
    val idle = asking.working == null
    val canWrite = library.canWrite
    val family = read.family
    val linked = person.member
    val member = linked?.let { l -> family.members.firstOrNull { it.memberId == l.memberId } }
    val writableOthers = read.others.filter { it.writable }
    val sameElsewhere = if (linked == null) emptyList() else read.others.flatMap { other ->
        other.people.filter { it.member?.memberId == linked.memberId }.map { other to it }
    }

    fun send(change: Change, on: Library?) {
        if (on != null) asking.ask(CHANGE) { on.change(change) }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
            FaceCrop(library, person.cover, 96.dp, Modifier.padding(bottom = 8.dp), imageLoader = imageLoader)
            Text(person.name, color = colours.ink, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(
                stringResource(R.string.who_is_photos_in, photosText(person.faces), library.info.name),
                color = colours.muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            )
        }
        ListRow(
            stringResource(R.string.who_is_account),
            detail = linked?.name ?: stringResource(R.string.who_is_no_one),
            onClick = if (canWrite && idle) ({ choosing = true }) else null,
        ) { if (canWrite) Opens() }
        if (member != null && member.memberId != family.me) {
            ListRow(
                stringResource(R.string.who_is_to_you),
                detail = relationOf(member) ?: stringResource(R.string.who_is_not_set),
                onClick = if (idle) ({ relating = true }) else null,
            ) { Opens() }
        }
        if (member != null && !member.hasAccount && canWrite) {
            SwitchRow(
                stringResource(R.string.who_is_memory), member.memorial,
                { value -> asking.ask(CHANGE) { account.change { it.changeMember(member.memberId, MemberChange.Memorial(value)) } } },
                detail = stringResource(R.string.who_is_memory_detail), enabled = idle,
            )
        }
        Text(
            stringResource(R.string.who_is_note, member?.name ?: person.name),
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = colours.muted, style = MaterialTheme.typography.bodyMedium,
        )
        if (linked != null && (sameElsewhere.isNotEmpty() || (canWrite && writableOthers.isNotEmpty()))) {
            Text(
                stringResource(R.string.who_is_elsewhere),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
                color = colours.muted, style = MaterialTheme.typography.titleMedium,
            )
            for ((other, theirs) in sameElsewhere) {
                val unlink = stringResource(R.string.who_is_unlink_description, theirs.name, other.info.name)
                ListRow(
                    theirs.name,
                    detail = stringResource(R.string.who_is_elsewhere_row, other.info.name, photosText(theirs.faces)),
                ) {
                    if (other.writable) {
                        TextButton(
                            { send(Change.PersonUnlink(theirs.personId), account.library(other.info.slug)) },
                            Modifier.semantics { contentDescription = unlink }, enabled = idle,
                        ) { Text(stringResource(R.string.who_is_unlink)) }
                    }
                }
            }
            if (canWrite && writableOthers.isNotEmpty()) {
                ListRow(stringResource(R.string.who_is_link_elsewhere), onClick = if (idle) ({ linking = true }) else null) { Opens() }
            }
        }
        asking.problemOf(CHANGE)?.let { problem ->
            Text(whoFailure(problem), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.danger, style = MaterialTheme.typography.bodyMedium)
            if ((problem as? ServerException)?.status == NOT_FOUND) {
                TextButton(onBack, Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.back)) }
            }
        }
    }

    if (choosing) {
        MemberChoice(
            account, family.members, linked?.memberId, imageLoader,
            onPick = { memberId ->
                choosing = false
                if (memberId != linked?.memberId) {
                    send(if (memberId == null) Change.PersonUnlink(person.personId) else Change.PersonLink(person.personId, memberId), library)
                }
            },
            onClose = { choosing = false },
        )
    }
    if (relating && member != null) RelationSheet(account, family, member) { relating = false }
    if (linking) {
        val chosen = writableOthers.firstOrNull { it.info.slug == linkIn }
        if (chosen == null) {
            LibraryChoice(writableOthers, onPick = { linkIn = it.info.slug }, onClose = { linking = false })
        } else if (linked != null) {
            PersonChoice(
                chosen, account.library(chosen.info.slug), imageLoader,
                onPick = { theirs ->
                    linking = false
                    linkIn = null
                    send(Change.PersonLink(theirs.personId, linked.memberId), account.library(chosen.info.slug))
                },
                onBack = { linkIn = null },
                onClose = { linking = false; linkIn = null },
            )
        }
    }
}

/** "No one", then the members with an account first, each by name as people sort them; the present one ticked. [onPick] is given null for no one. */
@Composable
private fun MemberChoice(account: ServerAccount, members: List<FamilyMember>, present: String?, imageLoader: ImageLoader, onPick: (String?) -> Unit, onClose: () -> Unit) {
    val ordered = remember(members) {
        val collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
        members.sortedWith(compareByDescending<FamilyMember> { it.hasAccount }.then(compareBy(collator) { it.name }))
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.who_is_account)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Choice(present == null, { onPick(null) }) { Text(stringResource(R.string.who_is_no_one), Modifier.weight(1f), color = colours.ink, style = MaterialTheme.typography.bodyLarge) }
                for (one in ordered) {
                    Choice(present == one.memberId, { onPick(one.memberId) }) {
                        MemberAvatar(account, one.name, 32.dp, picture = one.memberId.takeIf { one.hasPicture }, imageLoader = imageLoader)
                        Text(one.name, Modifier.weight(1f), color = colours.ink, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A row of a choice, with a tick at its end where it is the present one. */
@Composable
private fun Choice(ticked: Boolean, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(ticked, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp).padding(vertical = 4.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    content()
    if (ticked) Icon(Icons.Check, contentDescription = null, tint = colours.accent)
}

@Composable
private fun LibraryChoice(libraries: List<OtherLibrary>, onPick: (OtherLibrary) -> Unit, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(stringResource(R.string.who_is_library)) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (one in libraries) {
                Text(
                    one.info.name,
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(one) }.heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically),
                    color = colours.ink, style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    },
    confirmButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
)

/** The people of [other] linked to no one, with their faces from that library. [library] is null where it has gone since. */
@Composable
private fun PersonChoice(other: OtherLibrary, library: Library?, imageLoader: ImageLoader, onPick: (NamedPerson) -> Unit, onBack: () -> Unit, onClose: () -> Unit) {
    val free = other.people.filter { it.member == null }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(other.info.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (free.isEmpty() || library == null) {
                    Text(stringResource(R.string.who_is_none_left), color = colours.muted, style = MaterialTheme.typography.bodyLarge)
                }
                if (library != null) {
                    for (theirs in free) {
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(theirs) }.heightIn(min = 56.dp).padding(vertical = 8.dp),
                            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                        ) {
                            FaceCrop(library, theirs.cover, 40.dp, imageLoader = imageLoader)
                            Text(theirs.name, Modifier.weight(1f), color = colours.ink, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
        dismissButton = { TextButton(onBack) { Text(stringResource(R.string.back)) } },
    )
}
