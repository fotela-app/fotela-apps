package app.fotela.android.ui.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Read
import app.fotela.android.ui.SwitchRow
import app.fotela.android.ui.Tone
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.family.MemberAvatar
import app.fotela.android.ui.family.relationOf
import app.fotela.android.ui.photos.Banner
import app.fotela.android.ui.rememberAsking
import app.fotela.android.ui.rememberReading
import app.fotela.library.family
import app.fotela.library.groups
import app.fotela.library.people
import coil3.ImageLoader
import coil3.SingletonImageLoader
import java.io.IOException
import uniffi.fotela_app_core.Change

/** The people and groups an album is shown to. */
@Composable
fun AlbumShownToScreen(
    library: Library,
    account: ServerAccount,
    albumId: String,
    onBack: () -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    val context = LocalContext.current
    val reading = rememberReading(library, "shown-to/$albumId") { it.album(albumId) }
    val people = rememberReading(account, "share/people") { it.people() }
    val groups = rememberReading(account, "share/groups") { it.groups() }
    // Only draws the rows: without it they have no relation under the name.
    val family = rememberReading(account, "share/family") { it.family() }
    val asking = rememberAsking("shown-to/$albumId")
    val free = asking.working == null

    fun send(change: Change) = asking.ask("change") { library.change(change) }

    SharePage(stringResource(R.string.share_shown_to), onBack) {
        if (reading.problem.isGone) {
            Gone(stringResource(R.string.album_gone), onBack)
        } else {
            Read(reading, { context.app.libraries.refresh() }) { album ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    asking.problemOf("change")?.let { Banner(Icons.Info, shareFailure(it), Tone.Bad) }
                    SwitchRow(
                        stringResource(R.string.share_shown_switch), album.shared, { send(Change.AlbumShare(albumId, it)) },
                        detail = stringResource(R.string.share_shown_switch_detail), enabled = free,
                    )
                    Heading(stringResource(R.string.share_people))
                    val accounts = people.value
                    when {
                        accounts == null -> Waiting(people.problem)
                        accounts.isEmpty() -> Text(
                            stringResource(R.string.share_no_accounts),
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.muted,
                        )
                        else -> for (person in accounts) {
                            val member = family.value?.members?.find { it.accountId == person.accountId }
                            val on = album.people.any { it.accountId == person.accountId }
                            TickRow(
                                person.name, member?.let(::relationOf)?.let { stringResource(R.string.share_your_relation, it.lowercase()) }, on, free,
                                { MemberAvatar(account, person.name, 40.dp, picture = member?.takeIf { it.hasPicture }?.memberId, imageLoader = imageLoader) },
                            ) { send(if (on) Change.AlbumRevoke(albumId, person.accountId) else Change.AlbumGrant(albumId, person.accountId)) }
                        }
                    }
                    val sharing = groups.value.orEmpty()
                    if (sharing.isNotEmpty()) Heading(stringResource(R.string.share_groups))
                    for (group in sharing) {
                        val on = album.groups.any { it.groupId == group.groupId }
                        TickRow(
                            group.name, pluralStringResource(R.plurals.share_group_size, group.members.size, group.members.size), on, free,
                            { GroupMark(40.dp) },
                        ) { send(if (on) Change.AlbumRevokeGroup(albumId, group.groupId) else Change.AlbumGrantGroup(albumId, group.groupId)) }
                    }
                }
            }
        }
    }
}

/** Where the list of people is not there yet: a spinner, or why it cannot be read. */
@Composable
private fun Waiting(problem: IOException?) {
    if (problem != null) {
        Text(failureText(problem), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.danger)
    } else {
        CircularProgressIndicator(Modifier.padding(16.dp).size(28.dp))
    }
}

/** A row the whole of which ticks and unticks its box. The box shows [on], which is what the server holds. */
@Composable
private fun TickRow(title: String, detail: String?, on: Boolean, enabled: Boolean, lead: @Composable () -> Unit, onChange: () -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, enabled, Role.Checkbox) { onChange() }.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    lead()
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (detail != null) Text(detail, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }
    Checkbox(on, onCheckedChange = null, enabled = enabled)
}
