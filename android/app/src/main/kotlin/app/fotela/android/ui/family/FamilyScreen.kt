package app.fotela.android.ui.family

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.rememberReading
import app.fotela.library.LibraryClient
import app.fotela.library.accounts
import app.fotela.library.family
import app.fotela.library.groups
import app.fotela.library.invitations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.Family
import uniffi.fotela_app_core.FamilyList
import uniffi.fotela_app_core.FamilyRow
import uniffi.fotela_app_core.Invitation
import uniffi.fotela_app_core.ManagedAccount
import uniffi.fotela_app_core.RowKind
import uniffi.fotela_app_core.RowState
import uniffi.fotela_app_core.Sees
import uniffi.fotela_app_core.SharingGroup
import uniffi.fotela_app_core.Viewer
import uniffi.fotela_app_core.familyList
import uniffi.fotela_app_core.relationWord

/** What the list is made of. Accounts and invitations are for an administrator and are empty for others. */
class FamilyRead(
    val family: Family,
    val groups: List<SharingGroup>,
    val accounts: List<ManagedAccount>,
    val invitations: List<Invitation>,
)

private suspend fun readFamily(client: LibraryClient, administrator: Boolean): FamilyRead {
    val family = client.family()
    val groups = client.groups()
    return if (administrator) FamilyRead(family, groups, client.accounts(), client.invitations()) else FamilyRead(family, groups, emptyList(), emptyList())
}

/** Who the others are to this account; for an administrator also every account, invitation and group. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyScreen(
    account: ServerAccount,
    onAccount: (String) -> Unit,
    onMember: (String) -> Unit,
    onInvite: () -> Unit,
    onInvitation: (String) -> Unit,
    /** Null for a new group. */
    onGroup: (String?) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val administrator = account.administrator
    // The role is known only once the account was read, and what that reading holds depends on it.
    val reading = rememberReading(account, "family/$administrator") { client -> readFamily(client, administrator) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val again: suspend () -> Unit = { context.app.libraries.refresh() }
    Scaffold(
        containerColor = colours.bg,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.family_friends), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
            )
        },
        floatingActionButton = {
            if (administrator) {
                ExtendedFloatingActionButton(
                    onClick = onInvite,
                    icon = { Icon(Icons.Plus, stringResource(R.string.family_invite)) }, // TalkBack is not given the text.
                    text = { Text(stringResource(R.string.family_invite)) },
                )
            }
        },
    ) { inner ->
        PullToRefreshBox(
            refreshing,
            {
                scope.launch {
                    refreshing = true
                    try {
                        again()
                    } finally {
                        refreshing = false
                    }
                }
            },
            Modifier.padding(inner).fillMaxSize(),
        ) {
            Read(reading, again) { read ->
                // A group that went away shows everyone.
                val group = read.groups.find { it.groupId == chosen }
                Rows(account, read, group, onChoose = { chosen = it }, onAccount, onMember, onInvitation, onGroup)
            }
        }
    }
}

@Composable
private fun Rows(
    account: ServerAccount,
    read: FamilyRead,
    group: SharingGroup?,
    onChoose: (String?) -> Unit,
    onAccount: (String) -> Unit,
    onMember: (String) -> Unit,
    onInvitation: (String) -> Unit,
    onGroup: (String?) -> Unit,
) {
    val administrator = account.administrator
    val members = group?.members?.map { it.accountId }
    val list by produceState<FamilyList?>(null, read, members, account.account, account.libraries) {
        val viewer = Viewer(account.account?.accountId, administrator)
        value = withContext(Dispatchers.Default) {
            familyList(viewer, read.accounts, read.invitations, read.family, members, account.libraries, System.currentTimeMillis() / 1000)
        }
    }
    val shown = list ?: return
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = if (administrator) 96.dp else 16.dp)) {
        if (read.groups.isNotEmpty() || administrator) {
            item(key = "chips") { Chips(read.groups, group, shown.total, administrator, onChoose, onNew = { onGroup(null) }) }
        }
        if (group != null) {
            item(key = "group") {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text(stringResource(R.string.family_group_hint, group.name), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
                    if (administrator) TextButton({ onGroup(group.groupId) }) { Text(stringResource(R.string.family_group_edit)) }
                }
            }
        }
        if (shown.rows.isEmpty() && shown.withoutAccount.isEmpty() && !administrator) {
            item(key = "nobody") {
                Text(stringResource(R.string.family_nobody), Modifier.padding(16.dp), color = colours.muted, style = MaterialTheme.typography.bodyLarge)
            }
        }
        items(shown.rows, key = { "row/${it.kind}/${it.id}" }) { row -> Person(account, row, administrator, onAccount, onMember, onInvitation) }
        if (shown.withoutAccount.isNotEmpty()) {
            item(key = "heading") { Heading(stringResource(R.string.family_without_account)) }
            items(shown.withoutAccount, key = { "none/${it.id}" }) { row -> Person(account, row, administrator, onAccount, onMember, onInvitation) }
        }
    }
}

@Composable
private fun Chips(groups: List<SharingGroup>, chosen: SharingGroup?, everyone: UInt, administrator: Boolean, onChoose: (String?) -> Unit, onNew: () -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    GroupChip(stringResource(R.string.family_everyone), everyone.toLong(), chosen == null) { onChoose(null) }
    for (group in groups) GroupChip(group.name, group.members.size.toLong(), chosen?.groupId == group.groupId) { onChoose(group.groupId) }
    if (administrator) {
        AssistChip(
            onClick = onNew,
            label = { Text(stringResource(R.string.family_new_group)) },
            leadingIcon = { Icon(Icons.Plus, contentDescription = null, tint = colours.accent) },
            colors = AssistChipDefaults.assistChipColors(labelColor = colours.accent),
        )
    }
}

@Composable
private fun GroupChip(name: String, count: Long, on: Boolean, onClick: () -> Unit) = FilterChip(
    selected = on,
    onClick = onClick,
    label = {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            Text(count.toString(), color = if (on) colours.tintInk else colours.muted)
        }
    },
    colors = FilterChipDefaults.filterChipColors(
        containerColor = colours.field, labelColor = colours.ink,
        selectedContainerColor = colours.tint, selectedLabelColor = colours.tintInk,
    ),
    border = null,
)

/** One row, and where pressing it goes. A row that goes nowhere is no button. */
@Composable
private fun Person(
    account: ServerAccount,
    row: FamilyRow,
    administrator: Boolean,
    onAccount: (String) -> Unit,
    onMember: (String) -> Unit,
    onInvitation: (String) -> Unit,
) {
    val open: (() -> Unit)? = when (row.kind) {
        RowKind.INVITATION -> ({ onInvitation(row.id) })
        RowKind.ACCOUNT -> if (administrator) ({ onAccount(row.id) }) else row.memberId?.let { id -> { onMember(id) } }
        RowKind.MEMBER -> ({ onMember(row.memberId ?: row.id) })
    }
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    val modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClick = open))
        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp)
    val avatar = @Composable { MemberAvatar(account, row.name, 40.dp, picture = row.memberId.takeIf { row.hasPicture }) }
    if (large) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            avatar()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Words(row)
                Pill(row.state)
            }
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            avatar()
            Column(Modifier.weight(1f)) { Words(row) }
            Pill(row.state)
        }
    }
}

@Composable
private fun Words(row: FamilyRow) {
    Text(if (row.own) stringResource(R.string.family_you, row.name) else row.name, color = colours.ink, style = MaterialTheme.typography.bodyLarge)
    val parts = details(row)
    if (parts.isNotEmpty()) Text(parts.joinToString(" · "), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
}

/** What they are to the person, then what they see, then "in memory". */
@Composable
private fun details(row: FamilyRow): List<String> = buildList {
    relationWord(row.relation, row.gender)?.let { add(stringResource(R.string.family_your, it.lowercase())) }
    when (val sees = row.sees) {
        Sees.Nothing -> {}
        Sees.Everything -> add(stringResource(R.string.family_administrator))
        Sees.NoLibrary -> add(stringResource(R.string.family_no_library))
        is Sees.Libraries -> add(pluralStringResource(R.plurals.family_libraries, sees.count.toInt(), sees.count.toInt()))
        is Sees.Library -> add(
            when (sees.level) {
                "owner" -> sees.name
                "writer" -> stringResource(R.string.family_can_add)
                else -> stringResource(R.string.family_can_view)
            },
        )
    }
    if (row.kind == RowKind.MEMBER && row.memorial) add(stringResource(R.string.family_in_memory))
}

@Composable
private fun Pill(state: RowState) {
    val invited = state is RowState.Invited
    val text = when (state) {
        RowState.Ordinary -> return
        is RowState.Invited -> state.ends?.let { stringResource(R.string.family_invited_until, endDayText(it)) } ?: stringResource(R.string.family_invited)
        is RowState.Ends -> stringResource(R.string.family_until, endDayText(state.ends))
        RowState.Off -> stringResource(R.string.family_off)
        RowState.Removed -> stringResource(R.string.family_removed)
    }
    // An invitation waits on somebody, so it is the one drawn as a warning.
    Text(
        text,
        Modifier.clip(CircleShape).background(if (invited) colours.warn else colours.tint).heightIn(min = 26.dp).padding(horizontal = 10.dp, vertical = 4.dp),
        color = if (invited) colours.warnInk else colours.tintInk,
        fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.labelMedium,
    )
}

/** The text size from which a pill stands under the words. */
private const val LARGE_TEXT = 1.5f
