package app.fotela.android.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.rememberReading
import app.fotela.library.LibraryClient
import app.fotela.server.ServerException
import coil3.ImageLoader
import coil3.SingletonImageLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.FacesState
import uniffi.fotela_app_core.NamedPerson

/** What the screen reads: null for [state] when faces are not for this account. */
class PeopleRead(val state: FacesState?, val people: List<NamedPerson>) {
    val enabled: Boolean get() = state?.enabled == true
    val finding: Boolean get() = state?.progress?.running == true

    /** Questions waiting for an answer; those skipped are left for later and not counted. */
    val open: ULong get() = state?.counts?.let { it.suggestions + it.groups + it.few + it.unmatched } ?: 0u
    val anyQuestions: Boolean get() = open > 0u || (state?.counts?.skipped ?: 0u) > 0u
}

internal suspend fun readPeople(client: LibraryClient, slug: String): PeopleRead = try {
    val state = client.facesState(slug)
    PeopleRead(state, if (state.enabled) client.namedPeople(slug) else emptyList())
} catch (e: ServerException) {
    // Faces are not for this account: nothing of them is shown, which is not a failure.
    if (e.status == NOT_FOUND) PeopleRead(null, emptyList()) else throw e
}

/** The named people of a library, and the way into the review. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleScreen(
    library: Library,
    onPerson: (String) -> Unit,
    onReview: () -> Unit,
    onBack: () -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    val context = LocalContext.current
    val reading = rememberReading(library, "people") { client -> readPeople(client, library.slug) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val finding = reading.value?.finding == true
    // The reading that finds it over is the last one: its key changes and this ends.
    LaunchedEffect(finding, library.client, library.slug) {
        if (!finding) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(FINDING_EVERY_MS)
                reading.read { readPeople(library.client, library.slug) }
            }
        }
    }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val again: suspend () -> Unit = { context.app.libraries.refresh() }
    Scaffold(
        containerColor = colours.bg,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.people), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
            )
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
                when {
                    !read.enabled -> Explain(stringResource(R.string.people_no_faces), "")
                    read.people.isEmpty() -> Column(Modifier.fillMaxSize()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Above(read, library, onReview)
                        }
                        val detail = if (library.canWrite && read.open > 0u) R.string.people_none_review else R.string.people_none_wait
                        Box(Modifier.weight(1f)) { Explain(stringResource(R.string.people_none), stringResource(detail)) }
                    }
                    else -> People(read, library, onPerson, onReview, imageLoader)
                }
            }
        }
    }
}

/** How finding is going, and the way into the review. */
@Composable
private fun Above(read: PeopleRead, library: Library, onReview: () -> Unit) {
    val progress = read.state?.progress
    if (progress != null) FindingLine(progress)
    if (library.canWrite && read.anyQuestions) ReviewCard(read.open, onReview)
}

@Composable
private fun People(read: PeopleRead, library: Library, onPerson: (String) -> Unit, onReview: () -> Unit, imageLoader: ImageLoader) {
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    LazyVerticalGrid(
        GridCells.Adaptive(if (large) 150.dp else 104.dp),
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        val progress = read.state?.progress
        if (progress != null && progress.running) item(span = { GridItemSpan(maxLineSpan) }) { FindingLine(progress) }
        if (library.canWrite && read.anyQuestions) item(span = { GridItemSpan(maxLineSpan) }) { ReviewCard(read.open, onReview) }
        items(read.people, key = { it.personId }) { person -> PersonTile(person, library, onClick = { onPerson(person.personId) }, imageLoader) }
    }
}

@Composable
private fun ReviewCard(open: ULong, onReview: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(colours.surface)
        .clickable(role = Role.Button, onClick = onReview)
        .heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.size(44.dp).background(colours.tint, CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.WhoIsThis, contentDescription = null, tint = colours.tintInk)
    }
    Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.review_faces), fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyLarge)
        if (open > 0u) Text(questionsText(open), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }
    Icon(Icons.Next, contentDescription = null, Modifier.size(20.dp), tint = colours.muted)
}

/** One person: their round face, name and count, said as one thing to TalkBack. */
@Composable
private fun PersonTile(person: NamedPerson, library: Library, onClick: () -> Unit, imageLoader: ImageLoader) {
    val words = stringResource(R.string.person_description, person.name, photosText(person.faces))
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).clearAndSetSemantics {
            contentDescription = words
            role = Role.Button
            onClick { onClick(); true }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FaceCrop(library, person.cover, 96.dp, imageLoader = imageLoader)
        Text(
            person.name, color = colours.ink, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge,
        )
        Text(photosText(person.faces), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The text size from which a face stands above a name and a grid's tiles are wider. */
internal const val LARGE_TEXT = 1.5f
private const val FINDING_EVERY_MS = 3_000L
private const val NOT_FOUND = 404
