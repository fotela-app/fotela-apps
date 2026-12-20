package app.fotela.android.ui.share

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Read
import app.fotela.android.ui.Reading
import app.fotela.android.ui.Tone
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.family.MemberAvatar
import app.fotela.android.ui.family.relationOf
import app.fotela.android.ui.photos.Banner
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.rememberAsking
import app.fotela.android.ui.rememberReading
import app.fotela.library.access
import app.fotela.library.family
import app.fotela.library.groups
import app.fotela.library.people
import app.fotela.library.setAccess
import app.fotela.server.ServerException
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import java.io.IOException
import uniffi.fotela_app_core.AccessAccount
import uniffi.fotela_app_core.AccessGroup
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.FamilyMember
import uniffi.fotela_app_core.Grantee
import uniffi.fotela_app_core.LibraryAccess
import uniffi.fotela_app_core.Person
import uniffi.fotela_app_core.SharingGroup

/** Who has access to a library, and at what level. */
@Composable
fun LibraryAccessScreen(
    account: ServerAccount,
    slug: String,
    onAlbum: (String) -> Unit,
    onBack: () -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    val context = LocalContext.current
    val info = account.libraries.find { it.slug == slug }
    val access = rememberReading(account, "share/access/$slug") { it.access(slug) }
    // What only draws the rows: a failure to read any of these leaves the plain rows.
    val people = rememberReading(account, "share/people") { it.people() }
    val groups = rememberReading(account, "share/groups") { it.groups() }
    val family = rememberReading(account, "share/family") { it.family() }
    val albums = rememberReading(account, "share/albums/$slug") { it.albums(slug) }
    val asking = rememberAsking("share/access/$slug")
    var adding by rememberSaveable { mutableStateOf(false) }
    var fabHeight by remember { mutableIntStateOf(0) }
    val gone = access.problem.isGone
    val read = access.value
    val busy = asking.working != null

    fun send(who: Grantee, level: String?) = asking.ask("access") { account.change { it.setAccess(slug, who, level) } }

    SharePage(
        info?.name.orEmpty(), onBack,
        floating = {
            if (!gone && read != null) {
                ExtendedFloatingActionButton(
                    onClick = { if (!busy) adding = true },
                    icon = { Icon(Icons.Plus, stringResource(R.string.share_add)) }, // TalkBack is not given the text.
                    text = { Text(stringResource(R.string.share_add)) },
                    modifier = Modifier.onSizeChanged { fabHeight = it.height }.alpha(if (busy) 0.38f else 1f).semantics { if (busy) disabled() },
                )
            }
        },
    ) {
        if (gone) {
            Gone(stringResource(R.string.share_library_gone), onBack)
        } else {
            Read(access, { context.app.libraries.refresh() }) { now ->
                val own = account.account?.accountId
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    asking.problemOf("access")?.let { Banner(Icons.Info, shareFailure(it), Tone.Bad) }
                    val photos = ((info?.dated ?: 0uL) + (info?.undated ?: 0uL)).toInt()
                    Text(
                        pluralStringResource(R.plurals.share_access_intro, photos, photos),
                        Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = colours.muted, style = MaterialTheme.typography.bodyMedium,
                    )
                    for (one in now.accounts) {
                        val member = family.value?.members?.find { it.accountId == one.accountId }
                        AccountRow(account, one, one.accountId == own, member, imageLoader, !busy) { send(Grantee.Account(one.accountId), it) }
                    }
                    for (one in now.groups) {
                        val names = groups.value?.find { it.groupId == one.groupId }?.members?.map { it.name }.orEmpty()
                        GroupRow(one, names, !busy) { send(Grantee.Group(one.groupId), it) }
                    }
                    Text(
                        stringResource(R.string.share_access_footer),
                        Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = colours.muted, style = MaterialTheme.typography.bodySmall,
                    )
                    AlbumsToShare(account, slug, info?.name.orEmpty(), albums, imageLoader, onAlbum)
                    Spacer(Modifier.height(with(LocalDensity.current) { fabHeight.toDp() } + 24.dp))
                }
                if (adding) {
                    AddSheet(account, now, people.value.orEmpty(), groups.value.orEmpty(), imageLoader, onClose = { adding = false }) { who, level ->
                        adding = false
                        send(who, level)
                    }
                }
            }
        }
    }
}

/** A screen with a back arrow and a title, whose content scrolls by itself so that it can hold a spinner or a failure. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SharePage(title: String, onBack: () -> Unit, floating: @Composable () -> Unit = {}, content: @Composable () -> Unit) = Scaffold(
    containerColor = colours.bg,
    topBar = {
        TopAppBar(
            title = { Text(title, Modifier.semantics { heading() }) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
        )
    },
    floatingActionButton = floating,
) { inner -> Box(Modifier.padding(inner).fillMaxSize()) { content() } }

/** What stands where a thing is, when the server says there is none: [text], and the way back. */
@Composable
internal fun Gone(text: String, onBack: () -> Unit) =
    Explain(text, "", Icons.Info) { FilledTonalButton(onBack) { Text(stringResource(R.string.back)) } }

/** The server answered that there is no such thing. */
internal val IOException?.isGone: Boolean get() = (this as? ServerException)?.status == 404

/** What a refused change says. */
@Composable
internal fun shareFailure(problem: IOException): String = when ((problem as? ServerException)?.status) {
    400, 403 -> stringResource(R.string.share_not_made)
    else -> failureText(problem)
}

@Composable
private fun levelText(level: String) = stringResource(if (level == "writer") R.string.share_can_add else R.string.share_can_view)

@Composable
private fun AccountRow(
    account: ServerAccount,
    row: AccessAccount,
    own: Boolean,
    member: FamilyMember?,
    imageLoader: ImageLoader,
    enabled: Boolean,
    onLevel: (String?) -> Unit,
) = Row(
    Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    MemberAvatar(account, row.name, 40.dp, picture = member?.takeIf { it.hasPicture }?.memberId, imageLoader = imageLoader)
    Column(Modifier.weight(1f)) {
        Text(if (own) stringResource(R.string.share_you, row.name) else row.name, style = MaterialTheme.typography.bodyLarge)
        val word = member?.let(::relationOf)
        val note = when {
            row.level == "owner" && (own || word == null) -> stringResource(R.string.share_made_library)
            word != null -> stringResource(R.string.share_your_relation, word.lowercase())
            else -> null
        }
        if (note != null) Text(note, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }
    if (row.level == "owner") {
        Text(stringResource(R.string.share_owner), Modifier.padding(end = 8.dp), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    } else {
        LevelMenu(row.level, row.name, enabled, onLevel)
    }
}

@Composable
private fun GroupRow(row: AccessGroup, names: List<String>, enabled: Boolean, onLevel: (String?) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    GroupMark(40.dp)
    Column(Modifier.weight(1f)) {
        Text(row.name, style = MaterialTheme.typography.bodyLarge)
        if (names.isNotEmpty()) Text(groupLine(names), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }
    LevelMenu(row.level, row.name, enabled, onLevel)
}

/** The picture of a group: two people in a circle. */
@Composable
internal fun GroupMark(size: Dp) = Box(
    Modifier.size(size).background(colours.field, CircleShape),
    contentAlignment = Alignment.Center,
) { Icon(Icons.People, contentDescription = null, tint = colours.muted) }

/** "Group · Ada, Noor and Cleo", or the first two and how many others when there are more than three. */
@Composable
private fun groupLine(names: List<String>): String {
    val text = when {
        names.size == 1 -> names[0]
        names.size == 2 -> stringResource(R.string.share_names_two, names[0], names[1])
        names.size == 3 -> stringResource(R.string.share_names_three, names[0], names[1], names[2])
        else -> pluralStringResource(R.plurals.share_names_more, names.size - 2, names[0], names[1], names.size - 2)
    }
    return stringResource(R.string.share_group_line, text)
}

/** The level, pressed for the levels to change it to, and for stopping. [onChoose] is given `reader`, `writer`, or null to stop. */
@Composable
private fun LevelMenu(current: String, name: String, enabled: Boolean, onChoose: (String?) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(R.string.share_access_for, name)
    val level = levelText(current)
    Box {
        Row(
            Modifier.heightIn(min = 48.dp).clickable(enabled, role = Role.Button) { open = true }
                .semantics { contentDescription = label; stateDescription = level }.padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(level, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
            Icon(Icons.Down, contentDescription = null, Modifier.size(20.dp), tint = colours.muted)
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.share_can_view)) }, { open = false; onChoose("reader") })
            DropdownMenuItem({ Text(stringResource(R.string.share_can_add)) }, { open = false; onChoose("writer") })
            DropdownMenuItem({ Text(stringResource(R.string.share_stop), color = colours.danger) }, { open = false; onChoose(null) })
        }
    }
}

/** For the library's albums: sharing one shows it, and nothing else of the library, to somebody. */
@Composable
private fun AlbumsToShare(
    account: ServerAccount,
    slug: String,
    library: String,
    albums: Reading<List<Album>>,
    imageLoader: ImageLoader,
    onAlbum: (String) -> Unit,
) {
    val own = account.library(slug)
    Heading(stringResource(R.string.share_only_some))
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.share_an_album), color = colours.accent, style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(R.string.share_an_album_detail), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }
    val list = albums.value
    when {
        list == null -> albums.problem?.let { Text(failureText(it), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.danger) }
        list.isEmpty() -> Text(
            stringResource(R.string.share_no_albums, library),
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.muted,
        )
        else -> for (album in list) {
            val cover = album.cover?.let { own?.picture(it, 256u) }
            AlbumLine(album.title, album.count.toInt(), cover, imageLoader, onClick = { onAlbum(album.albumId) })
        }
    }
}

/** A cover, a title and how many photos, the whole row pressed. [end] is at its end. */
@Composable
internal fun AlbumLine(
    title: String,
    count: Int,
    cover: String?,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    end: @Composable () -> Unit = {},
) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 72.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Cover(cover, imageLoader)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(pluralStringResource(R.plurals.albums_items, count, count), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }
    end()
}

/** [address] of an album's cover, in a rounded square; plain where it has none. */
@Composable
internal fun Cover(address: String?, imageLoader: ImageLoader) {
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(colours.tile)) {
        if (address != null) AsyncImage(address, contentDescription = null, imageLoader = imageLoader, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** Chooses whom to share with, among those not here yet, and then at what level. Asks nothing itself. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddSheet(
    account: ServerAccount,
    access: LibraryAccess,
    people: List<Person>,
    groups: List<SharingGroup>,
    imageLoader: ImageLoader,
    onClose: () -> Unit,
    onChoose: (Grantee, String) -> Unit,
) {
    // `a:` or `g:` and the id, so that the choice survives turning the phone.
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val newPeople = people.filter { person -> access.accounts.none { it.accountId == person.accountId } }
    val newGroups = groups.filter { group -> access.groups.none { it.groupId == group.groupId } }
    val who: Pair<Grantee, String>? = picked?.let { key ->
        when {
            key.startsWith("a:") -> newPeople.find { it.accountId == key.drop(2) }?.let { Grantee.Account(it.accountId) to it.name }
            else -> newGroups.find { it.groupId == key.drop(2) }?.let { Grantee.Group(it.groupId) to it.name }
        }
    }
    ModalBottomSheet(
        onClose, containerColor = colours.surface,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(
                who?.second ?: stringResource(R.string.share_with),
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            )
            if (who != null) {
                LevelChoice(stringResource(R.string.share_can_view)) { onChoose(who.first, "reader") }
                LevelChoice(stringResource(R.string.share_can_add)) { onChoose(who.first, "writer") }
                TextButton({ picked = null }, Modifier.padding(horizontal = 16.dp)) { Text(stringResource(R.string.cancel)) }
            } else if (newPeople.isEmpty() && newGroups.isEmpty()) {
                Text(stringResource(R.string.share_nobody_else), Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = colours.muted)
            } else {
                if (newPeople.isNotEmpty()) Heading(stringResource(R.string.share_people))
                for (person in newPeople) {
                    PickRow(person.name, { picked = "a:${person.accountId}" }) { MemberAvatar(account, person.name, 32.dp, imageLoader = imageLoader) }
                }
                if (newGroups.isNotEmpty()) Heading(stringResource(R.string.share_groups))
                for (group in newGroups) PickRow(group.name, { picked = "g:${group.groupId}" }) { GroupMark(32.dp) }
            }
        }
    }
}

@Composable
private fun PickRow(text: String, onClick: () -> Unit, lead: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 24.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    lead()
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun LevelChoice(text: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 24.dp),
    verticalAlignment = Alignment.CenterVertically,
) { Text(text, style = MaterialTheme.typography.bodyLarge) }
