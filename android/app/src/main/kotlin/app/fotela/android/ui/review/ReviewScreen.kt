package app.fotela.android.ui.review

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Page
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.people.FindingLine
import app.fotela.android.ui.people.UnsavedBanner
import app.fotela.android.ui.people.questionsText
import app.fotela.android.ui.photos.Explain
import app.fotela.faces.FaceOutbox
import app.fotela.faces.PersonPick
import coil3.ImageLoader
import coil3.SingletonImageLoader
import uniffi.fotela_app_core.Question
import uniffi.fotela_app_core.ReviewTab
import uniffi.fotela_app_core.TimelineItem

/**
 * Naming the people of a library by answering one question after another. An answer shows the next
 * question at once and goes to the server through [outbox], which no screen waits for.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(
    library: Library,
    onPhoto: (TimelineItem) -> Unit,
    onBack: () -> Unit,
    outbox: FaceOutbox = LocalContext.current.app.faceAnswers,
    clock: () -> Long = LocalContext.current.app.clock,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    if (!library.canWrite) {
        Page(stringResource(R.string.review_faces), onBack) {
            Text(stringResource(R.string.review_no_faces), Modifier.padding(16.dp), color = colours.muted, style = MaterialTheme.typography.bodyLarge)
        }
        return
    }
    val model = viewModel(key = "review/${library.slug}") { ReviewModel(library.slug, library.client, outbox, clock) }
    // Keyed on the client, not the library: that is made again at every round.
    model.use(library.client)
    ReadsWhileStarted(model)
    val view = model.shown
    val onPhotoNow by rememberUpdatedState(onPhoto)
    val opened = model.opened
    LaunchedEffect(opened) {
        if (opened != null) {
            model.opened = null
            onPhotoNow(opened)
        }
    }
    Scaffold(
        containerColor = colours.bg,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.review_faces), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
                actions = {
                    IconButton(model::undo, enabled = view?.canUndo == true) { Icon(Icons.Undo, stringResource(R.string.review_undo_last)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
            )
        },
        bottomBar = {
            val question = view?.question
            if (view != null && question != null) AnswerBar(view, question, model)
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            val reviewed = view?.reviewed
            when {
                reviewed?.off == true -> Text(stringResource(R.string.review_no_faces), Modifier.padding(16.dp), color = colours.muted, style = MaterialTheme.typography.bodyLarge)
                reviewed?.queue == null && reviewed?.problem != null -> Explain(
                    stringResource(R.string.not_read_title), failureText(checkNotNull(reviewed.problem)), Icons.NoNetwork,
                ) {
                    FilledTonalButton(model::tryAgain, Modifier.heightIn(min = 48.dp), enabled = !model.retrying) { Text(stringResource(R.string.try_again)) }
                }
                view == null || reviewed?.queue == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(36.dp)) }
                else -> Questions(library, model, view, outbox, imageLoader)
            }
        }
    }
}

/** The questions are read while the screen is started and not otherwise. */
@Composable
private fun ReadsWhileStarted(model: ReviewModel) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, model) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> model.start()
                Lifecycle.Event.ON_STOP -> model.stop()
                else -> {}
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            model.stop()
        }
    }
}

@Composable
private fun ColumnScope.Questions(library: Library, model: ReviewModel, view: ReviewShown, outbox: FaceOutbox, imageLoader: ImageLoader) {
    val outgoing by outbox.state.collectAsStateWithLifecycle()
    Chips(view, model::choose)
    UnsavedBanner(outgoing, onTryAgain = outbox::tryAgain, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    if (view.question != null || view.tab == ReviewTab.UNMATCHED) {
        FindingLine(view.reviewed.progress, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
    val place = "${view.tab}|${view.questionKey}"
    val scroll = rememberSaveable(place, saver = ScrollState.Saver) { ScrollState(0) }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(top = 8.dp, bottom = 16.dp)) {
        val question = view.question
        val unticked = model.untickedAt(view.questionKey)
        val people = view.reviewed.people
        when {
            view.tab == ReviewTab.UNMATCHED -> {
                SaidLine(model.said, Modifier.padding(bottom = 8.dp))
                UnmatchedList(library, view.unmatched, people, model::openPhoto, model::forget, model.opening, imageLoader)
            }
            question is Question.Suggestion -> SuggestionQuestion(
                library, question, people.find { it.personId == question.personId }, view.faces, unticked, model.opening,
                { model.toggle(view.questionKey, it) }, { model.openPhoto(question.face.asset) }, imageLoader,
            )
            question is Question.Group -> GroupQuestion(
                library, question, view.faces, people, unticked, model.name, { model.name = it },
                { model.toggle(view.questionKey, it) }, { model.name(question, it) }, imageLoader,
            )
            else -> NothingToAsk(view.status, view.elsewhere, view.canUndo, model::choose, model::undo)
        }
    }
}

/** The lists as chips side by side, the open one brought into view: an answer can move the review to another list by itself. */
@Composable
private fun Chips(view: ReviewShown, onChoose: (ReviewTab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        Arrangement.spacedBy(8.dp),
    ) {
        for (tab in view.tabs) {
            key(tab) {
                val requester = remember { BringIntoViewRequester() }
                val current = tab == view.tab
                LaunchedEffect(current) { if (current) requester.bringIntoView() }
                val count = view.counts.getValue(tab)
                val name = listName(tab)
                val described = stringResource(R.string.review_chip_described, name, questionsText(count))
                FilterChip(
                    selected = current, onClick = { onChoose(tab) },
                    label = {
                        Row {
                            Text(name)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.review_count, count.toLong()), color = colours.muted)
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).bringIntoViewRequester(requester).semantics { contentDescription = described },
                )
            }
        }
    }
}

/** Skip and Not a face, then the answers: No and Yes for a suggestion, Name them for a group. */
@Composable
private fun AnswerBar(view: ReviewShown, question: Question, model: ReviewModel) {
    val said = model.said
    // A bar taller than most of the screen scrolls, so that the question and the keyboard still fit.
    BoxWithConstraints {
        Column(
            Modifier.fillMaxWidth().background(colours.nav).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .heightIn(max = maxHeight * 0.6f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            SaidLine(said)
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                TextButton({ model.skip(question, view.tab) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.review_skip)) }
                TextButton({ model.notFace(question) }, Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(if (question is Question.Group) R.string.review_not_a_face_group else R.string.review_not_a_face))
                }
            }
            when (question) {
                is Question.Suggestion -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton({ model.no(question) }, Modifier.weight(1f).height(56.dp)) { Text(stringResource(R.string.review_no)) }
                    Button({ model.yes(question) }, Modifier.weight(1f).height(56.dp)) { Text(stringResource(R.string.review_yes)) }
                }
                is Question.Group -> {
                    // Whom it names is said on it: the keyboard may cover the names offered, and the first one is taken.
                    val people = view.reviewed.people
                    val named = remember(model.name, people) { firstOffered(people, model.name) }
                    Button({ model.nameTyped(question) }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = named != null) {
                        Text(
                            when (named) {
                                null -> stringResource(R.string.review_name_them)
                                is PersonPick.Known -> stringResource(R.string.review_name_them_as, named.person.name)
                                is PersonPick.New -> stringResource(R.string.review_name_them_as, named.name)
                            },
                            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

/** What is said under the question besides the question: what is missing, or why a photo did not open. */
@Composable
private fun SaidLine(said: Said?, modifier: Modifier = Modifier) {
    if (said == null) return
    Text(
        when (said) {
            Said.TickOne -> stringResource(R.string.review_tick_one)
            Said.TypeName -> stringResource(R.string.review_type_name)
            is Said.Failed -> failureText(said.problem)
        },
        modifier.fillMaxWidth().padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = colours.danger, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
    )
}
