package app.fotela.android.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.colours
import app.fotela.android.ui.people.FaceCrop
import app.fotela.android.ui.people.PersonPicker
import app.fotela.android.ui.people.TickableFace
import app.fotela.android.ui.people.questionsText
import app.fotela.faces.PersonPick
import coil3.ImageLoader
import uniffi.fotela_app_core.NamedPerson
import uniffi.fotela_app_core.Question
import uniffi.fotela_app_core.QuestionsElsewhere
import uniffi.fotela_app_core.ReviewStatus
import uniffi.fotela_app_core.ReviewTab
import uniffi.fotela_app_core.UnmatchedQuestion

/** The name of a list of questions, as its chip says it. */
@Composable
fun listName(tab: ReviewTab): String = stringResource(
    when (tab) {
        ReviewTab.SUGGESTIONS -> R.string.review_list_suggestions
        ReviewTab.GROUPS -> R.string.review_list_groups
        ReviewTab.FEW -> R.string.review_list_few
        ReviewTab.UNMATCHED -> R.string.review_list_unmatched
        ReviewTab.SKIPPED -> R.string.review_list_skipped
    },
)

/** At most five to a row: a question lists at most eight faces alike. */
private const val ALIKE_ACROSS = 5

/** "Is this A?": the person's face beside the question, the face asked about large, and those alike it, which the answer is for too. */
@Composable
internal fun SuggestionQuestion(
    library: Library,
    question: Question.Suggestion,
    person: NamedPerson?,
    faces: List<ShownFace>,
    unticked: Set<String>,
    opening: Boolean,
    onToggle: (String) -> Unit,
    onOpenPhoto: () -> Unit,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
) = Column(modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
    Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        FaceCrop(library, person?.cover, 40.dp, imageLoader = imageLoader)
        Text(
            stringResource(R.string.is_this, question.name), Modifier.weight(1f, fill = false).semantics { heading() },
            color = colours.ink, style = MaterialTheme.typography.headlineMedium,
        )
    }
    FaceCrop(library, question.face, 232.dp, corner = 32.dp, label = stringResource(R.string.review_face_asked_about), imageLoader = imageLoader)
    TextButton(onOpenPhoto, Modifier.heightIn(min = 48.dp), enabled = !opening) { Text(stringResource(R.string.review_open_photo)) }
    val alike = faces.drop(1)
    if (alike.isNotEmpty()) {
        Text(
            pluralStringResource(R.plurals.review_more_like_it, alike.size, alike.size), color = colours.ink,
            fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
        )
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(10.dp), maxItemsInEachRow = ALIKE_ACROSS) {
            alike.forEachIndexed { index, one ->
                TickableFace(library, one.face, index + 1, one.key !in unticked, { onToggle(one.key) }, 56.dp, 14.dp, imageLoader = imageLoader)
            }
        }
        Text(stringResource(R.string.review_answer_goes_for_ticked), color = colours.muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    }
}

/** "Who is this?" about the faces of one person nobody has named: each ticked until it is unticked, and a name for them. */
@Composable
internal fun GroupQuestion(
    library: Library,
    question: Question.Group,
    faces: List<ShownFace>,
    people: List<NamedPerson>,
    unticked: Set<String>,
    typed: String,
    onType: (String) -> Unit,
    onToggle: (String) -> Unit,
    onPick: (PersonPick) -> Unit,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
) = Column(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(stringResource(R.string.who_is_this), Modifier.semantics { heading() }, color = colours.ink, style = MaterialTheme.typography.headlineMedium)
        val size = question.size.toLong()
        Text(
            if (size > faces.size) pluralStringResource(R.plurals.review_faces_of, size.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), faces.size.toLong(), size)
            else pluralStringResource(R.plurals.review_faces, faces.size, faces.size.toLong()),
            color = colours.muted, style = MaterialTheme.typography.bodyMedium,
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val across = 4
        val gap = 12.dp
        val side: Dp = ((maxWidth - gap * (across - 1)) / across).coerceIn(56.dp, 92.dp)
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(gap), Arrangement.spacedBy(gap), maxItemsInEachRow = across) {
            faces.forEachIndexed { index, one ->
                TickableFace(library, one.face, index + 1, one.key !in unticked, { onToggle(one.key) }, side, 16.dp, imageLoader = imageLoader)
            }
        }
    }
    Text(
        stringResource(R.string.review_untick_any), Modifier.padding(horizontal = 16.dp),
        color = colours.muted, style = MaterialTheme.typography.bodyMedium,
    )
    PersonPicker(library, people, typed, onType, onPick, imageLoader = imageLoader)
}

/** "To look at": answers given before the face model changed that match no face it finds now. */
@Composable
internal fun UnmatchedList(
    library: Library,
    entries: List<UnmatchedQuestion>,
    people: List<NamedPerson>,
    onOpenPhoto: (String) -> Unit,
    onForget: (UnmatchedQuestion) -> Unit,
    opening: Boolean,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
) = Column(modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
    if (entries.isEmpty()) {
        Text(stringResource(R.string.review_nothing_to_look_at), color = colours.muted, style = MaterialTheme.typography.bodyLarge)
        return@Column
    }
    Text(stringResource(R.string.review_unmatched_lead), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    for (entry in entries) {
        val who = people.find { it.personId == entry.personId }?.name ?: stringResource(R.string.review_removed_person)
        Column(
            Modifier.fillMaxWidth().background(colours.surface, RoundedCornerShape(16.dp)).padding(12.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                FaceCrop(library, entry.face, 56.dp, corner = 12.dp, imageLoader = imageLoader)
                Text(
                    stringResource(
                        when (entry.verdict) {
                            "assign" -> R.string.review_unmatched_named
                            "reject" -> R.string.review_unmatched_not
                            else -> R.string.review_unmatched_about
                        },
                        who,
                    ),
                    Modifier.weight(1f), color = colours.ink, style = MaterialTheme.typography.bodyLarge,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ onOpenPhoto(entry.face.asset) }, Modifier.heightIn(min = 48.dp), enabled = !opening) { Text(stringResource(R.string.review_open_photo)) }
                TextButton({ onForget(entry) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.review_forget)) }
            }
        }
    }
}

/** What the review is doing while the open list has nothing to ask: still checking, or finished; then the first other list that has questions. */
@Composable
internal fun NothingToAsk(
    status: ReviewStatus?,
    elsewhere: QuestionsElsewhere?,
    canUndo: Boolean,
    onGoTo: (ReviewTab) -> Unit,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) = Column(
    modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 32.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
) {
    if (status is ReviewStatus.Finished) {
        Box(Modifier.size(64.dp).background(colours.tint, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Check, contentDescription = null, tint = colours.tintInk)
        }
    } else {
        CircularProgressIndicator(Modifier.size(56.dp))
    }
    when (status) {
        is ReviewStatus.Finding -> {
            Text(stringResource(R.string.review_finding_title), color = colours.ink, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(
                pluralStringResource(R.plurals.review_finding_progress, status.total.toInt(), status.done.toLong(), status.total.toLong()),
                color = colours.muted, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
            )
        }
        is ReviewStatus.Finished -> {
            Text(stringResource(R.string.review_no_more), color = colours.ink, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            status.checked?.let {
                Text(pluralStringResource(R.plurals.review_all_checked, it.toInt(), it.toLong()), color = colours.muted, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            }
        }
        else -> Text(stringResource(R.string.review_updating), color = colours.ink, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    }
    if (elsewhere != null) {
        val name = listName(elsewhere.tab)
        val described = stringResource(R.string.review_go_to_described, name, questionsText(elsewhere.count))
        FilledTonalButton({ onGoTo(elsewhere.tab) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = described }) {
            Text(stringResource(R.string.review_go_to, name, elsewhere.count.toLong()))
        }
    }
    if (canUndo) TextButton(onUndo, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.review_undo)) }
}
