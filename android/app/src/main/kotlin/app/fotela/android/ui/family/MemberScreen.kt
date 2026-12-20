package app.fotela.android.ui.family

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Asked
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.Opens
import app.fotela.android.ui.Read
import app.fotela.android.ui.SwitchRow
import app.fotela.android.ui.colours
import app.fotela.android.ui.rememberAsking
import app.fotela.android.ui.rememberReading
import app.fotela.library.changeMember
import app.fotela.library.family
import app.fotela.library.removeMember
import app.fotela.server.ServerException
import java.io.IOException
import uniffi.fotela_app_core.FamilyMember
import uniffi.fotela_app_core.MemberChange

/** One member of the family, for who is no administrator, and a member without an account for everybody. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemberScreen(account: ServerAccount, memberId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val reading = rememberReading(account, "family-member/$memberId") { client -> client.family() }
    // Beside the member, so that what cannot be read adds none and never keeps the member away.
    val names = rememberReading(account, "family-member-photos/$memberId") { client ->
        buildList {
            for (library in account.libraries) {
                val people = try {
                    client.namedPeople(library.slug)
                } catch (_: IOException) {
                    continue
                }
                for (person in people) if (person.member?.memberId == memberId && person.name !in this) add(person.name)
            }
        }
    }
    val asking = rememberAsking("family-member/$memberId")
    var removedHere by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var relating by rememberSaveable { mutableStateOf(false) }
    asking.Asked(REMOVE) {
        removedHere = true
        onBack()
    }
    val again: suspend () -> Unit = { context.app.libraries.refresh() }
    val member = reading.value?.members?.find { it.memberId == memberId }
    Scaffold(
        containerColor = colours.bg,
        topBar = {
            TopAppBar(
                title = { Text(member?.name.orEmpty(), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            Read(reading, again) { family ->
                val gone = (reading.problem as? ServerException)?.status.let { it == FORBIDDEN || it == NOT_FOUND }
                val present = family.members.find { it.memberId == memberId }
                val removing = asking.working == REMOVE
                when {
                    // What was removed here is on its way out of the screen: nothing is said of it.
                    removedHere || (removing && present == null) -> {}
                    present == null || gone -> Gone(onBack)
                    else -> Member(account, present, family.me == present.memberId, names.value, asking.working == null, asking.problemOf(MEMORIAL) ?: asking.problemOf(REMOVE),
                        onRelation = { relating = true },
                        onMemorial = { value -> asking.ask(MEMORIAL) { account.change { it.changeMember(memberId, MemberChange.Memorial(value)) } } },
                        onRemove = { asked = true })
                }
                if (relating && present != null && !gone) RelationSheet(account, family, present) { relating = false }
                if (asked && present != null) {
                    Confirm(
                        stringResource(R.string.member_remove_title, present.name), stringResource(R.string.member_remove_text), stringResource(R.string.member_remove_yes),
                        onYes = {
                            asked = false
                            asking.ask(REMOVE) { account.change { it.removeMember(memberId) } }
                        },
                        onNo = { asked = false },
                        dangerous = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun Gone(onBack: () -> Unit) = Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.member_gone), color = colours.muted, style = MaterialTheme.typography.bodyLarge)
    TextButton(onBack) { Text(stringResource(R.string.back)) }
}

@Composable
private fun Member(
    account: ServerAccount,
    member: FamilyMember,
    own: Boolean,
    photoNames: List<String>?,
    enabled: Boolean,
    problem: IOException?,
    onRelation: () -> Unit,
    onMemorial: (Boolean) -> Unit,
    onRemove: () -> Unit,
) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        MemberAvatar(account, member.name, 88.dp, picture = member.memberId.takeIf { member.hasPicture })
        Text(member.name, Modifier.padding(top = 8.dp, start = 16.dp, end = 16.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
        if (!member.hasAccount) Text(stringResource(R.string.member_no_account), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }
    if (!own) {
        val word = relationOf(member)
        if (word != null) ListRow(stringResource(R.string.member_is_your, member.name), onClick = onRelation) {
            Opens(word)
        } else ListRow(stringResource(R.string.member_not_related), onClick = onRelation) { Opens() }
    }
    if (photoNames != null) {
        if (photoNames.isEmpty()) ListRow(stringResource(R.string.member_not_linked))
        else ListRow(stringResource(R.string.member_in_photos), detail = photoNames.joinToString(", "))
    }
    if (!member.hasAccount) {
        SwitchRow(stringResource(R.string.member_memorial), member.memorial, onMemorial, stringResource(R.string.member_memorial_detail), enabled)
        Text(
            stringResource(R.string.member_remove, member.name),
            Modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClick = onRemove).padding(horizontal = 16.dp, vertical = 14.dp),
            color = if (enabled) colours.danger else colours.muted, style = MaterialTheme.typography.bodyLarge,
        )
    }
    if (problem != null) Text(memberFailure(problem), Modifier.padding(16.dp), color = colours.danger, style = MaterialTheme.typography.bodyMedium)
}

private const val MEMORIAL = "memorial"
private const val REMOVE = "remove"
private const val FORBIDDEN = 403
private const val NOT_FOUND = 404
