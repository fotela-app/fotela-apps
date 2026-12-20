package app.fotela.android.ui.people

import android.icu.text.ListFormatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Asked
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.rememberAsking
import app.fotela.android.ui.rememberReading
import app.fotela.library.LibraryClient
import app.fotela.library.changeMember
import app.fotela.library.family
import app.fotela.library.ownMember
import app.fotela.server.ServerException
import coil3.ImageLoader
import coil3.SingletonImageLoader
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.LibraryInfo
import uniffi.fotela_app_core.MemberChange
import uniffi.fotela_app_core.MemberPicture
import uniffi.fotela_app_core.NamedPerson
import uniffi.fotela_app_core.asksWhoYouAre as coreAsks
import uniffi.fotela_app_core.whoYouMightBe

/** A person offered as the account's own, with the library they are in: two libraries may hold equal people. */
internal class Candidate(val library: LibraryInfo, val person: NamedPerson) {
    val id: String get() = "${library.slug}/${person.personId}"
}

/** What is offered, and the names of the libraries the faces come from. */
internal class ThisYouRead(val candidates: List<Candidate>, val names: List<String>)

/** The named people of every library that may be changed; one that cannot be read adds none. */
private suspend fun namedPeopleOfWritable(client: LibraryClient, libraries: List<LibraryInfo>): List<Candidate> =
    libraries.filter(::canChange).flatMap { info ->
        try {
            client.namedPeople(info.slug).map { Candidate(info, it) }
        } catch (e: IOException) {
            emptyList()
        }
    }

private suspend fun readCandidates(client: LibraryClient, libraries: List<LibraryInfo>): ThisYouRead {
    val found = namedPeopleOfWritable(client, libraries)
    val picked = withContext(Dispatchers.Default) { whoYouMightBe(found.map { it.person }, OFFERED) }
    val rest = found.toMutableList()
    val shown = picked.mapNotNull { person -> rest.indexOfFirst { it.person == person }.takeIf { it >= 0 }?.let(rest::removeAt) }
    val names = libraries.filter { info -> shown.any { it.library.slug == info.slug } }.map { it.name }
    return ThisYouRead(shown, names)
}

/** Whether to ask which face is the person's own: faces have names, and none of them is theirs. */
suspend fun asksWhoYouAre(account: ServerAccount): Boolean = try {
    val me = account.client.family().me
    val people = namedPeopleOfWritable(account.client, account.libraries).map { it.person }
    withContext(Dispatchers.Default) { coreAsks(me, people) }
} catch (e: IOException) {
    false
}

private const val OFFERED = 6u
private const val ME = "me"

/** "Is one of these you?", asked once after the first login. */
@Composable
fun IsThisYouScreen(
    account: ServerAccount,
    onDone: () -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    val context = LocalContext.current
    val reading = rememberReading(account, "is-this-you") { client -> readCandidates(client, account.libraries) }
    val asking = rememberAsking("is-this-you")
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    // Once the member is made it is not made again by a second try, whatever was read in between.
    var made by rememberSaveable { mutableStateOf<String?>(null) }
    // What was offered when "That's me" was pressed: the person linked is gone from the next reading, which must not show the faces left while the screen closes.
    var frozen by remember { mutableStateOf<ThisYouRead?>(null) }
    asking.Asked(ME, onDone)
    LaunchedEffect(asking.failed) { if (asking.failed != null) frozen = null }
    BackHandler { if (asking.working == null) onDone() }

    Scaffold(containerColor = colours.bg) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            Read(reading, { context.app.libraries.refresh() }) { read ->
                val shown = frozen ?: read
                val pick = shown.candidates.firstOrNull { it.id == chosen }
                if (shown.candidates.isEmpty()) {
                    NoFaces(onDone)
                } else {
                    Offered(
                        shown, account, chosen, imageLoader, asking.problemOf(ME), asking.working == null, pick != null,
                        onChoose = { chosen = it },
                        onMe = {
                            if (pick != null) {
                                frozen = shown
                                asking.ask(ME) {
                                    account.change { client ->
                                        val me = client.family().me ?: made ?: client.ownMember().me?.also { made = it }
                                            ?: throw ServerException(BAD_REQUEST, null, null)
                                        client.change(pick.library.slug, Change.PersonLink(pick.person.personId, me))
                                        pick.person.cover?.let {
                                            client.changeMember(me, MemberChange.Picture(MemberPicture(pick.library.libraryId, it.asset, it.faceBox)))
                                        }
                                    }
                                }
                            }
                        },
                        onNone = onDone,
                    )
                }
            }
        }
    }
}

private const val BAD_REQUEST = 400

@Composable
private fun NoFaces(onDone: () -> Unit) = Column(
    Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(18.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Text(stringResource(R.string.you_nothing), color = colours.muted, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    Button(onDone, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.close)) }
}

/** The text and the faces scroll; the two buttons stay at the bottom. */
@Composable
private fun Offered(
    read: ThisYouRead,
    account: ServerAccount,
    chosen: String?,
    imageLoader: ImageLoader,
    problem: IOException?,
    idle: Boolean,
    canConfirm: Boolean,
    onChoose: (String) -> Unit,
    onMe: () -> Unit,
    onNone: () -> Unit,
) = Column(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.you_title), Modifier.semantics { heading() }, color = colours.ink, style = MaterialTheme.typography.headlineMedium)
            val names = remember(read) { ListFormatter.getInstance().format(read.names) }
            Text(stringResource(R.string.you_found, names), color = colours.muted, style = MaterialTheme.typography.bodyLarge)
        }
        // One to a row at large text sizes, where three would not hold a name.
        val columns = if (LocalDensity.current.fontScale >= LARGE_TEXT) 1 else 3
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (row in read.candidates.chunked(columns)) {
                Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                    for (c in row) Card(c, account.library(c.library.slug), chosen == c.id, imageLoader, { onChoose(c.id) }, Modifier.weight(1f).fillMaxHeight())
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Text(stringResource(R.string.you_later), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
        problem?.let { Text(whoFailure(it), color = colours.danger, style = MaterialTheme.typography.bodyMedium) }
    }
    Button(onMe, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = canConfirm && idle) {
        Text(stringResource(if (idle) R.string.you_me else R.string.you_saving))
    }
    FilledTonalButton(onNone, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = idle) { Text(stringResource(R.string.you_none)) }
}

/** The chosen one is in the tint with an outline. */
@Composable
private fun Card(c: Candidate, library: Library?, on: Boolean, imageLoader: ImageLoader, onClick: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.clip(shape).background(if (on) colours.tint else colours.field)
            .border(2.dp, if (on) colours.accent else Color.Transparent, shape)
            .selectable(on, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 14.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally,
    ) {
        if (library != null) FaceCrop(library, c.person.cover, 72.dp, Modifier.padding(bottom = 4.dp), imageLoader = imageLoader)
        Text(
            c.person.name.ifEmpty { stringResource(R.string.you_no_name) }, color = colours.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall,
        )
        Text(photosText(c.person.faces), color = colours.muted, style = MaterialTheme.typography.bodySmall)
    }
}
