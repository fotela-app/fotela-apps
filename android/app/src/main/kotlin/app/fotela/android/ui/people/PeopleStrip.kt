package app.fotela.android.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.colours
import coil3.ImageLoader
import coil3.SingletonImageLoader
import java.text.NumberFormat
import uniffi.fotela_app_core.NamedPerson

/** How many people the strip shows. */
private const val MOST = 4

/**
 * Above the albums: "People", which opens them; for those who may change the library the way into
 * the review with the number of open questions; and the first people the library has named.
 */
@Composable
internal fun PeopleStrip(
    read: PeopleRead,
    library: Library,
    onPeople: () -> Unit,
    onPerson: (String) -> Unit,
    onReview: () -> Unit,
    modifier: Modifier = Modifier,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) = Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onPeople),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.people), Modifier.semantics { heading() }, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
            Icon(Icons.Next, contentDescription = null, Modifier.size(20.dp), tint = colours.muted)
        }
        if (library.canWrite && read.anyQuestions) ReviewChip(read.open, onReview)
    }
    if (read.people.isNotEmpty()) {
        val perRow = if (LocalDensity.current.fontScale >= LARGE_TEXT) 2 else MOST
        for (row in read.people.take(MOST).chunked(perRow)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (person in row) Person(person, library, { onPerson(person.personId) }, imageLoader, Modifier.weight(1f))
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ReviewChip(open: ULong, onReview: () -> Unit) {
    val words = if (open > 0u) stringResource(R.string.people_strip_review_description, questionsText(open)) else stringResource(R.string.review_faces)
    Row(
        Modifier.heightIn(min = 48.dp).background(colours.tint, CircleShape).clickable(role = Role.Button, onClick = onReview)
            .padding(horizontal = 16.dp)
            .clearAndSetSemantics {
                contentDescription = words
                role = Role.Button
                onClick { onReview(); true }
            },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.people_strip_review), color = colours.tintInk, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
        if (open > 0u) Text(NumberFormat.getIntegerInstance().format(open.toLong()), color = colours.tintInk, style = MaterialTheme.typography.labelLarge)
    }
}

/** One person: their round face and, under it, their name on one line. */
@Composable
private fun Person(person: NamedPerson, library: Library, onClick: () -> Unit, imageLoader: ImageLoader, modifier: Modifier) = Column(
    modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    FaceCrop(library, person.cover, 64.dp, imageLoader = imageLoader)
    Text(
        person.name, Modifier.fillMaxWidth(), color = colours.ink, textAlign = TextAlign.Center,
        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
    )
}
