package app.fotela.android.ui.family

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Asked
import app.fotela.android.ui.Asking
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.Opens
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.account.Question
import app.fotela.android.ui.account.OwnPassword
import app.fotela.android.ui.account.rememberOwnPassword
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.rememberAsking
import app.fotela.android.ui.rememberReading
import app.fotela.library.Ends
import app.fotela.library.accountDevices
import app.fotela.library.changeAccount
import app.fotela.library.makeResetLink
import app.fotela.library.removeAccount
import app.fotela.library.removeAccountDevice
import app.fotela.server.ServerException
import java.io.IOException
import java.time.Instant
import uniffi.fotela_app_core.AccountChange
import uniffi.fotela_app_core.Grant
import uniffi.fotela_app_core.ManagedAccount
import uniffi.fotela_app_core.NewOwner

/** One account, for an administrator. */
@Composable
fun AccountScreen(account: ServerAccount, accountId: String, onDevices: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val model = viewModel(key = "account-page/$accountId") { AccountModel() }
    val asking = rememberAsking("account/$accountId")
    val password = rememberOwnPassword("account/$accountId")
    val reading = rememberReading(account, "account/$accountId") { readAccountPage(account, accountId) }
    asking.Asked(REMOVE, onBack)
    AccountPage(reading.value?.account(accountId)?.name.orEmpty(), onBack) {
        Read(reading, { context.app.libraries.refresh() }) { read -> Details(account, accountId, read, model, asking, password, onDevices, onBack) }
    }
}

/** The bar and the body. The body scrolls itself: a message in it is a screen of its own. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountPage(title: String, onBack: () -> Unit, content: @Composable () -> Unit) = Scaffold(
    containerColor = colours.bg,
    topBar = {
        TopAppBar(
            title = { Text(title, Modifier.semantics { heading() }) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
        )
    },
) { inner -> Box(Modifier.padding(inner).fillMaxSize()) { content() } }

@Composable
private fun Gone(onBack: () -> Unit) = Explain(stringResource(R.string.account_of_gone), "", Icons.Info) {
    FilledTonalButton(onBack) { Text(stringResource(R.string.back)) }
}

@Composable
private fun Details(
    account: ServerAccount,
    id: String,
    read: AccountRead,
    model: AccountModel,
    asking: Asking,
    password: OwnPassword,
    onDevices: () -> Unit,
    onBack: () -> Unit,
) {
    val person = read.account(id)
    val memberId = read.member(id)?.memberId
    // Apart from the page: libraries that are slow or do not answer must not hold the rows back.
    val names = rememberReading(account, "account-photos/$id") { if (memberId == null) emptyList() else photoNames(account, memberId) }.value.orEmpty()
    val refusedAsGone = (asking.problem as? ServerException)?.status == NOT_FOUND
    if (person == null || read.gone || refusedAsGone) {
        // After a removal made here the screen is only on its way out: it says nothing.
        if (!model.leaving) Gone(onBack)
        return
    }
    val controls = read.controls
    val member = read.member(id)
    val own = id == read.ownId
    val free = asking.working == null
    val dates = remember { Dates() }

    fun change(name: String, what: AccountChange) = asking.ask(name) {
        if (what is AccountChange.Role) password.with { current -> account.change { it.changeAccount(id, what, current) } }
        else account.change { it.changeAccount(id, what) }
    }
    fun setGrant(slug: String, level: String?) {
        val grants = if (level == null) person.grants.filter { it.library != slug } else if (person.grants.any { it.library == slug }) {
            person.grants.map { if (it.library == slug) Grant(slug, level) else it }
        } else {
            person.grants + Grant(slug, level)
        }
        change(GRANTS, AccountChange.Grants(grants))
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        AccountHead(account, person, member?.takeIf { it.hasPicture }?.memberId, dates)

        // Nobody is related to themselves: on their own page only "In photos" shows.
        if (!own) {
            if (member != null) {
                val word = relationOf(member)
                ListRow(
                    if (word == null) stringResource(R.string.account_of_not_related) else stringResource(R.string.account_of_relation, person.name),
                    onClick = { model.relating = true },
                ) { Opens(word) }
            } else {
                ListRow(stringResource(R.string.account_of_not_related))
            }
        }
        if (names.isEmpty()) {
            ListRow(stringResource(R.string.account_of_not_in_photos))
        } else {
            ListRow(stringResource(R.string.account_of_in_photos), detail = names.joinToString(", "))
        }

        Heading(stringResource(R.string.account_of_can_see))
        if (person.role == "administrator") {
            ListRow(stringResource(R.string.account_of_sees_all))
        } else {
            for (grant in person.grants) {
                val name = account.libraries.find { it.slug == grant.library }?.name ?: grant.library
                GrantRow(grant.library, name, grant.level, controls.administer && grant.level != "owner", free) { setGrant(grant.library, it) }
            }
            val others = account.libraries.filter { library -> person.grants.none { it.library == library.slug } }
            if (controls.administer && others.isNotEmpty()) AddLibraryRow(others, free) { setGrant(it, "reader") }
        }
        asking.problemOf(GRANTS)?.let { Problem(refusalText(it, removing = false)) }

        Heading(stringResource(R.string.account_of_account))
        if (controls.administer) {
            val role = stringResource(if (person.role == "administrator") R.string.account_of_administrator else R.string.account_of_member)
            Dimmed(controls.locked) {
                ListRow(
                    stringResource(R.string.account_of_role),
                    onClick = if (controls.locked || !free) null else ({ model.question = AccountQuestion.Role }),
                ) { ChoiceEnd(role, !controls.locked) }
            }
            Dimmed(controls.locked) {
                EndRow(
                    stringResource(R.string.account_of_ends), AccountEnds, Ends.choice(person.ends),
                    { choice -> asking.ask(ENDS) { account.change { it.changeAccount(id, AccountChange.Ends(Ends.time(choice, Instant.now()))) } } },
                    enabled = !controls.locked && free,
                )
            }
            if (controls.locked) {
                Text(
                    stringResource(R.string.account_of_locked), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = colours.muted, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        ListRow(stringResource(R.string.account_of_devices), onClick = onDevices) { Opens(read.devices?.size?.toString()) }
        if (controls.administer) {
            if (controls.canReset) ActionRow(stringResource(R.string.account_of_reset), colours.accent, free) { model.question = AccountQuestion.Reset }
            ActionRow(
                stringResource(if (person.disabled) R.string.account_of_turn_on else R.string.account_of_turn_off), colours.ink, free && !controls.locked,
            ) { if (person.disabled) change(DISABLED, AccountChange.Disabled(false)) else model.question = AccountQuestion.Off }
            if (controls.canRemove) {
                ActionRow(stringResource(R.string.account_of_remove, person.name), colours.danger, free) {
                    asking.forget()
                    if (read.orphans.isEmpty()) {
                        model.question = AccountQuestion.Remove
                    } else {
                        model.owners = emptyMap()
                        model.choosingOwners = true
                    }
                }
            }
        }
        for (name in ACCOUNT_REQUESTS) asking.problemOf(name)?.let { Problem(refusalText(it, removing = name == REMOVE)) }
    }

    Questions(account, id, person, read, model, asking, password, onChange = ::change)
    if (asking.working == RESET) password.Question(
        stringResource(R.string.account_of_reset_title, person.name), stringResource(R.string.account_of_password_first), stringResource(R.string.account_of_reset),
    )
    if (asking.working == ROLE) password.Question(
        stringResource(R.string.account_of_administrator_title, person.name), stringResource(R.string.account_of_administrator_detail),
        stringResource(R.string.account_of_administrator_yes),
    )
}

@Composable
private fun AccountHead(account: ServerAccount, person: ManagedAccount, picture: String?, dates: Dates) {
    val role = stringResource(if (person.role == "administrator") R.string.account_of_administrator else R.string.account_of_member)
    val joined = remember(person.created) { runCatching { dates.short(dates.dayOf(Instant.parse(person.created))) }.getOrNull() }
    val line = listOfNotNull(person.login, role, joined?.let { stringResource(R.string.account_of_joined, it) }).joinToString(" · ")
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
        MemberAvatar(account, person.name, 64.dp, picture = picture)
        Text(person.name, Modifier.padding(top = 8.dp), color = colours.ink, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Text(line, color = colours.muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    }
}

/** The questions, the sheets and the choices that lie over the page. */
@Composable
private fun Questions(
    account: ServerAccount,
    id: String,
    person: ManagedAccount,
    read: AccountRead,
    model: AccountModel,
    asking: Asking,
    password: OwnPassword,
    onChange: (String, AccountChange) -> Unit,
) {
    val no = { model.question = null }
    when (model.question) {
        AccountQuestion.Off -> Confirm(
            stringResource(R.string.account_of_off_title, person.name), stringResource(R.string.account_of_off_detail),
            stringResource(R.string.account_of_turn_off), { model.question = null; onChange(DISABLED, AccountChange.Disabled(true)) }, no, dangerous = true,
        )
        AccountQuestion.Reset -> Confirm(
            stringResource(R.string.account_of_reset_title, person.name), stringResource(R.string.account_of_reset_detail),
            stringResource(R.string.account_of_reset), {
                model.question = null
                asking.ask(RESET) { model.reset = password.with { current -> account.change { it.makeResetLink(id, current) } } }
            }, no,
        )
        AccountQuestion.Remove -> Confirm(
            stringResource(R.string.account_of_remove_title, person.name), stringResource(R.string.account_of_remove_detail),
            stringResource(R.string.account_of_remove_yes), {
                model.question = null
                val owners = read.orphans.mapNotNull { slug ->
                    (model.owners[slug] ?: read.candidates.firstOrNull()?.accountId)?.let { NewOwner(slug, it) }
                }
                asking.ask(REMOVE) {
                    model.leaving = true
                    try {
                        account.change { it.removeAccount(id, owners) }
                    } catch (e: IOException) {
                        model.leaving = false
                        throw e
                    }
                }
            }, no, dangerous = true,
        )
        AccountQuestion.Role -> {
            val roles = listOf("member", "administrator")
            ChoiceDialog(
                stringResource(R.string.account_of_role),
                listOf(stringResource(R.string.account_of_member), stringResource(R.string.account_of_administrator)),
                roles.indexOf(person.role).takeIf { it >= 0 },
                onPick = { model.question = null; if (roles[it] != person.role) onChange(ROLE, AccountChange.Role(roles[it])) },
                onClose = { model.question = null },
            )
        }
        null -> Unit
    }
    if (model.choosingOwners) {
        OwnersSheet(
            read.orphans, { slug -> account.libraries.find { it.slug == slug }?.name ?: slug }, read.candidates, read.ownId, model.owners,
            onChoose = { library, who -> model.owners += (library to who) },
            onContinue = { model.choosingOwners = false; model.question = AccountQuestion.Remove },
            onClose = { model.choosingOwners = false },
        )
    }
    model.reset?.let { link -> ResetSheet(account, person.name, link) { model.reset = null } }
    val member = read.member(id)
    if (model.relating && member != null) RelationSheet(account, read.family, member) { model.relating = false }
}

private const val GRANTS = "grants"
private const val ENDS = "ends"
private const val ROLE = "role"
private const val DISABLED = "disabled"
private const val RESET = "reset"
private const val REMOVE = "remove"

/** The requests that stand under "Account". */
private val ACCOUNT_REQUESTS = listOf(ROLE, ENDS, DISABLED, RESET, REMOVE)

/** The phones and programs logged in to somebody’s account, for an administrator. */
@Composable
fun AccountDevicesScreen(account: ServerAccount, accountId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val asking = rememberAsking("account-devices/$accountId")
    val reading = rememberReading(account, "account-devices/$accountId") { it.accountDevices(accountId) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val gone = (reading.problem as? ServerException)?.status == NOT_FOUND || (asking.problem as? ServerException)?.status == NOT_FOUND
    AccountPage(stringResource(R.string.account_of_devices_title), onBack) {
        if (gone) {
            Gone(onBack)
        } else {
            Read(reading, { context.app.libraries.refresh() }) { devices ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    if (devices.isEmpty()) {
                        Text(
                            stringResource(R.string.account_of_devices_none), Modifier.padding(16.dp),
                            color = colours.muted, style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    for (device in devices) {
                        ListRow(device.name, detail = lastUsedText(device.lastUsed)) {
                            val label = stringResource(R.string.account_of_devices_remove_named, device.name)
                            TextButton(
                                { removing = device.deviceId }, Modifier.semantics { contentDescription = label }, enabled = asking.working == null,
                            ) { Text(stringResource(R.string.account_of_devices_remove), color = colours.danger) }
                        }
                    }
                    asking.problemOf(DEVICE)?.let { Problem(refusalText(it, removing = false)) }
                }
                val device = devices.find { it.deviceId == removing }
                if (device != null) {
                    Confirm(
                        stringResource(R.string.account_of_devices_remove_title, device.name), stringResource(R.string.account_of_devices_remove_detail),
                        stringResource(R.string.account_of_devices_remove), {
                            removing = null
                            asking.ask(DEVICE) { account.change { it.removeAccountDevice(accountId, device.deviceId) } }
                        }, { removing = null }, dangerous = true,
                    )
                }
            }
        }
    }
}

private const val DEVICE = "device"

@Composable
private fun lastUsedText(lastUsed: String?): String {
    val at = lastUsed?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return stringResource(R.string.account_of_devices_never)
    val now = Instant.now()
    val moment = if (now.epochSecond - at.epochSecond < 60) {
        stringResource(R.string.account_of_devices_just_now)
    } else {
        DateUtils.getRelativeTimeSpanString(at.toEpochMilli(), now.toEpochMilli(), DateUtils.MINUTE_IN_MILLIS).toString()
    }
    return stringResource(R.string.account_of_devices_used, moment)
}
