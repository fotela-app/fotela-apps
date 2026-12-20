package app.fotela.android.ui.family

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Asked
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.rememberAsking
import app.fotela.library.Ends
import app.fotela.library.ownMember
import app.fotela.library.relate
import app.fotela.server.ServerException
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import uniffi.fotela_app_core.EndChoice
import uniffi.fotela_app_core.Family
import uniffi.fotela_app_core.FamilyMember
import uniffi.fotela_app_core.RelateChoice
import uniffi.fotela_app_core.firstChoosableDay
import uniffi.fotela_app_core.memberPicturePath
import uniffi.fotela_app_core.relateChoiceOf
import uniffi.fotela_app_core.relationWord

// What the screens about the people of the server share: family, invitations, accounts, sharing.

/** Somebody's initial in a circle, or the face they chose. The name is beside it, so TalkBack is told nothing. */
@Composable
fun MemberAvatar(
    account: ServerAccount,
    name: String,
    size: Dp,
    modifier: Modifier = Modifier,
    /** Whose picture to show; null for somebody without one. */
    picture: String? = null,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) = Box(modifier.size(size).clip(CircleShape).background(colours.accent).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
    // Sized by the circle, not by the person's text size, which would push it out.
    val letter = with(LocalDensity.current) { (size * 0.42f).toSp() }
    Text(name.trim().take(1).uppercase(), color = colours.onAccent, fontSize = letter, lineHeight = letter, fontWeight = FontWeight.Medium)
    if (picture != null) {
        val context = LocalContext.current
        val pixels = with(LocalDensity.current) { size.roundToPx() }.coerceIn(96, 320)
        val request = remember(account.client, account.round, picture, pixels) {
            val address = account.client.server.url(memberPicturePath(picture, pixels.toUInt())).toString()
            // The address stays the same when another face is chosen.
            ImageRequest.Builder(context).data(address).memoryCacheKey("$address#${account.round}").diskCachePolicy(CachePolicy.DISABLED).build()
        }
        AsyncImage(request, contentDescription = null, imageLoader = imageLoader, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** A choice out of a few, each on a row of its own. The one chosen now is [chosen]; picking one closes nothing by itself. */
@Composable
fun ChoiceDialog(title: String, options: List<String>, chosen: Int?, onPick: (Int) -> Unit, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
            options.forEachIndexed { index, option ->
                Row(
                    Modifier.fillMaxWidth().selectable(index == chosen, role = Role.RadioButton) { onPick(index) }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(index == chosen, onClick = null, Modifier.padding(end = 16.dp))
                    Text(option, color = colours.ink, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    },
    confirmButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
)

/** Keeps a choice of when something ends while the phone is turned. */
val EndSaver: Saver<EndChoice, String> = Saver(
    save = {
        when (it) {
            EndChoice.Never -> "never"
            EndChoice.Tomorrow -> "tomorrow"
            EndChoice.Week -> "week"
            EndChoice.Days30 -> "days30"
            is EndChoice.Date -> it.date
        }
    },
    restore = {
        when (it) {
            "never" -> EndChoice.Never
            "tomorrow" -> EndChoice.Tomorrow
            "week" -> EndChoice.Week
            "days30" -> EndChoice.Days30
            else -> EndChoice.Date(it)
        }
    },
)

/** What an account can be told to end at; "On a date…" is always offered after these. */
val AccountEnds = listOf(EndChoice.Never, EndChoice.Week, EndChoice.Days30)

/** What a link to collect photos can be told to end at. */
val LinkEnds = listOf(EndChoice.Tomorrow, EndChoice.Week, EndChoice.Days30, EndChoice.Never)

@Composable
private fun endText(choice: EndChoice): String = when (choice) {
    EndChoice.Never -> stringResource(R.string.end_never)
    EndChoice.Tomorrow -> stringResource(R.string.end_tomorrow)
    EndChoice.Week -> stringResource(R.string.end_week)
    EndChoice.Days30 -> stringResource(R.string.end_days30)
    is EndChoice.Date -> {
        val dates = remember { Dates() }
        dates.short(LocalDate.parse(choice.date))
    }
}

/** A row that says when something ends, and asks for another time when it is pressed. [onChoose] is given what was picked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EndRow(title: String, offered: List<EndChoice>, choice: EndChoice, onChoose: (EndChoice) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    ListRow(title, modifier, detail = endText(choice), onClick = if (enabled) ({ choosing = true }) else null)
    if (choosing) {
        val options = offered.map { endText(it) } + stringResource(R.string.end_on_date)
        val chosen = if (choice is EndChoice.Date) offered.size else offered.indexOf(choice).takeIf { it >= 0 }
        ChoiceDialog(title, options, chosen, onPick = { index ->
            choosing = false
            if (index == offered.size) picking = true else onChoose(offered[index])
        }, onClose = { choosing = false })
    }
    if (picking) {
        // The picker counts days as midnight UTC, whatever zone the phone is in.
        val first = remember { LocalDate.parse(firstChoosableDay(LocalDate.now().toString())) }
        val start = (choice as? EndChoice.Date)?.let { LocalDate.parse(it.date) }?.takeIf { it >= first } ?: first
        val state = rememberDatePickerState(
            start.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = dayOf(utcTimeMillis) >= first
                override fun isSelectableYear(year: Int) = year >= first.year
            },
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton({
                    picking = false
                    state.selectedDateMillis?.let { onChoose(EndChoice.Date(dayOf(it).toString())) }
                }, enabled = state.selectedDateMillis != null) { Text(stringResource(R.string.end_choose)) }
            },
            dismissButton = { TextButton({ picking = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state) }
    }
}

private fun dayOf(utc: Long): LocalDate = Instant.ofEpochMilli(utc).atZone(ZoneOffset.UTC).toLocalDate()

/** The day an end of the server falls on here, as `12 Jan 2027`; the server's own text when it is no time. */
@Composable
fun endDayText(ends: String): String {
    val dates = remember { Dates() }
    return remember(ends) { Ends.day(ends)?.let(dates::short) ?: ends }
}

/** What [member] is to the person, `Daughter`, or null when that was never said. */
fun relationOf(member: FamilyMember): String? = relationWord(member.relation, member.gender)

private enum class Relation(val choice: RelateChoice, @StringRes val text: Int) {
    Parent(RelateChoice.PARENT, R.string.relation_parent),
    Child(RelateChoice.CHILD, R.string.relation_child),
    Partner(RelateChoice.PARTNER, R.string.relation_partner),
    Sibling(RelateChoice.SIBLING, R.string.relation_sibling),
    Relative(RelateChoice.RELATIVE, R.string.relation_relative),
    Friend(RelateChoice.FRIEND, R.string.relation_friend),
}

/** "Who is A to you?", the present answer ticked. It closes once the server has taken another. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelationSheet(account: ServerAccount, family: Family, member: FamilyMember, onClose: () -> Unit) {
    val asking = rememberAsking("relation/${member.memberId}")
    val now = remember(family, member) { relateChoiceOf(family, member.memberId) }
    asking.Asked(RELATE, onClose)
    fun send(choice: RelateChoice, remove: Boolean) = asking.ask(RELATE) {
        account.change { client ->
            if (family.me == null) client.ownMember()
            client.relate(choice, member.memberId, remove)
        }
    }
    ModalBottomSheet(
        { asking.forget(); onClose() }, containerColor = colours.surface,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp).selectableGroup()) {
            Text(
                stringResource(R.string.relation_question, member.name),
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            )
            asking.problemOf(RELATE)?.let {
                Text(memberFailure(it), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = colours.danger, style = MaterialTheme.typography.bodyMedium)
            }
            for (one in Relation.entries) Answer(stringResource(one.text), now == one.choice, asking.working == null) { send(one.choice, remove = false) }
            Answer(stringResource(R.string.relation_none), now == null, asking.working == null) { if (now == null) onClose() else send(now, remove = true) }
        }
    }
}

private const val RELATE = "relate"

@Composable
private fun Answer(text: String, chosen: Boolean, enabled: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(chosen, enabled, Role.RadioButton, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 24.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f), color = if (enabled) colours.ink else colours.muted, style = MaterialTheme.typography.bodyLarge)
    if (chosen) Icon(Icons.Check, contentDescription = null, tint = colours.accent)
}

/** What a refused change to a member, or to what they are to somebody, says. */
@Composable
fun memberFailure(problem: IOException): String = when ((problem as? ServerException)?.status) {
    403 -> stringResource(R.string.member_not_yours)
    400 -> stringResource(R.string.change_not_accepted)
    else -> failureText(problem)
}
