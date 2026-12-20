package app.fotela.android.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.faces.Outgoing
import app.fotela.faces.PersonPick
import app.fotela.faces.offered
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import uniffi.fotela_app_core.Face
import uniffi.fotela_app_core.FaceProgress
import uniffi.fotela_app_core.NamedPerson

// What the screens about people, the review and the viewer share.

/** One face cut from its photo, round, or with [corner]. The tile's colour while it comes, and when there is none. */
@Composable
fun FaceCrop(
    library: Library,
    face: Face?,
    size: Dp,
    modifier: Modifier = Modifier,
    corner: Dp? = null,
    /** What TalkBack says of it; null when the words beside it say it already. */
    label: String? = null,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    val shape = if (corner == null) CircleShape else RoundedCornerShape(corner)
    Box(modifier.size(size).clip(shape).background(colours.tile)) {
        if (face != null) {
            val pixels = with(LocalDensity.current) { size.roundToPx() }
            AsyncImage(library.face(face, pixels), contentDescription = label, imageLoader = imageLoader, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

/** A face with a tick that can be taken off: the answer is for the ticked ones only. [number] is its place, from 1. */
@Composable
fun TickableFace(
    library: Library,
    face: Face,
    number: Int,
    ticked: Boolean,
    onToggle: () -> Unit,
    size: Dp,
    corner: Dp,
    modifier: Modifier = Modifier,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    val name = stringResource(R.string.face_number, number)
    Box(modifier.toggleable(ticked, role = Role.Checkbox) { onToggle() }.semantics { contentDescription = name }) {
        FaceCrop(library, face, size, Modifier.alpha(if (ticked) 1f else 0.35f), corner, imageLoader = imageLoader)
        Box(
            Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(22.dp)
                .background(if (ticked) colours.accent else Color.Black.copy(alpha = 0.35f), CircleShape).border(2.dp, colours.bg, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (ticked) Icon(Icons.Check, contentDescription = null, Modifier.size(12.dp), tint = colours.onAccent)
        }
    }
}

/**
 * A field for a name, and under it whom it may mean: people of the library, and a new one where
 * [allowNew]. [typed] belongs to the screen, so that the next question begins with an empty field.
 */
@Composable
fun PersonPicker(
    library: Library,
    people: List<NamedPerson>,
    typed: String,
    onType: (String) -> Unit,
    onPick: (PersonPick) -> Unit,
    modifier: Modifier = Modifier,
    label: String = stringResource(R.string.person_name),
    allowNew: Boolean = true,
    enabled: Boolean = true,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) = Column(modifier.fillMaxWidth()) {
    val offers = remember(people, typed, allowNew) { offered(people, typed, allowNew) }
    OutlinedTextField(
        typed, onType, Modifier.fillMaxWidth().padding(horizontal = 16.dp), enabled, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        // With nothing typed the first one offered is only the one with the most photos.
        keyboardActions = KeyboardActions(onDone = { if (typed.isNotBlank()) offers.firstOrNull()?.let(onPick) }),
    )
    Spacer(Modifier.height(8.dp))
    for (pick in offers) {
        Row(
            Modifier.fillMaxWidth().clickable(enabled, role = Role.Button) { onPick(pick) }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (pick) {
                is PersonPick.Known -> {
                    FaceCrop(library, pick.person.cover, 40.dp, imageLoader = imageLoader)
                    Text(pick.person.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Text(photosText(pick.person.faces), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
                }
                is PersonPick.New -> {
                    Box(Modifier.size(40.dp).background(colours.tint, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Plus, contentDescription = null, tint = colours.tintInk)
                    }
                    Text(stringResource(R.string.new_person, pick.name), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/** How far finding faces has come, while it runs. */
@Composable
fun FindingLine(progress: FaceProgress, modifier: Modifier = Modifier) {
    if (!progress.running) return
    Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(findingText(progress.done, progress.total), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator({ (progress.done.toFloat() / progress.total.toLong().coerceAtLeast(1)).coerceAtMost(1f) }, Modifier.fillMaxWidth())
    }
}

/**
 * What became of the answers given: nothing while they go through, how many are not saved when
 * sending stopped, and why the server refused one.
 */
@Composable
fun UnsavedBanner(outgoing: Outgoing, onTryAgain: () -> Unit, modifier: Modifier = Modifier) {
    val stopped = outgoing.stopped
    val refused = outgoing.refused
    val title = when {
        stopped != null -> pluralStringResource(R.plurals.answers_not_saved, outgoing.waiting, outgoing.waiting)
        refused != null -> stringResource(R.string.answer_refused)
        else -> return
    }
    // The button goes under the words when both do not fit in a row.
    FlowRow(
        modifier.fillMaxWidth().background(colours.warn, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(title, color = colours.warnInk, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
            Text(
                if (outgoing.loggedOut) stringResource(R.string.server_log_in_again) else failureText(checkNotNull(stopped ?: refused)),
                color = colours.warnInk, style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (stopped != null && !outgoing.loggedOut) TextButton(onTryAgain) { Text(stringResource(R.string.try_again)) }
    }
}

@Composable
fun photosText(count: ULong): String = pluralStringResource(R.plurals.face_photos, count.toInt(), count.toInt())

@Composable
fun questionsText(count: ULong): String = pluralStringResource(R.plurals.face_questions, count.toInt(), count.toInt())

@Composable
fun findingText(done: ULong, total: ULong): String = pluralStringResource(R.plurals.finding_faces, total.toInt(), done.toLong(), total.toLong())

/** What is asked about a face: whether it is the person suggested for it, or who it is. */
@Composable
fun questionText(suggested: String?): String =
    if (suggested == null) stringResource(R.string.who_is_this) else stringResource(R.string.is_this, suggested)
