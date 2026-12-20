package app.fotela.android.ui.review

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.fotela.faces.FaceOutbox
import app.fotela.faces.PersonPick
import app.fotela.faces.ReviewFeed
import app.fotela.faces.Reviewed
import app.fotela.faces.offered
import app.fotela.library.LibraryClient
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.Answer
import uniffi.fotela_app_core.Face
import uniffi.fotela_app_core.Question
import uniffi.fotela_app_core.QuestionsElsewhere
import uniffi.fotela_app_core.Review
import uniffi.fotela_app_core.ReviewStatus
import uniffi.fotela_app_core.ReviewTab
import uniffi.fotela_app_core.TimelineItem
import uniffi.fotela_app_core.UnmatchedQuestion
import uniffi.fotela_app_core.answerChanges
import uniffi.fotela_app_core.answered
import uniffi.fotela_app_core.NamedPerson
import uniffi.fotela_app_core.checkPersonName
import uniffi.fotela_app_core.countOf
import uniffi.fotela_app_core.dismissed
import uniffi.fotela_app_core.elsewhereOf
import uniffi.fotela_app_core.faceKey
import uniffi.fotela_app_core.forgetChanges
import uniffi.fotela_app_core.passed
import uniffi.fotela_app_core.pinned
import uniffi.fotela_app_core.questionFaces
import uniffi.fotela_app_core.questionList
import uniffi.fotela_app_core.questionShown
import uniffi.fotela_app_core.questionsOf
import uniffi.fotela_app_core.startReview
import uniffi.fotela_app_core.statusOf
import uniffi.fotela_app_core.tabOfList
import uniffi.fotela_app_core.tabShown
import uniffi.fotela_app_core.undoOfLast
import uniffi.fotela_app_core.undone
import uniffi.fotela_app_core.unmatchedOf

/** What is said under the question, besides the question. */
sealed interface Said {
    data object TickOne : Said
    data object TypeName : Said
    class Failed(val problem: IOException) : Said
}

/** A face of the question on screen, with the key the core knows it by. */
@Immutable
class ShownFace(val face: Face, val key: String)

/** Everything the screen draws, worked out together from one state of the review. */
@Immutable
class ReviewShown(
    val reviewed: Reviewed,
    val tab: ReviewTab,
    val tabs: List<ReviewTab>,
    val counts: Map<ReviewTab, ULong>,
    val question: Question?,
    /** The face asked about first, then those alike it; or a group's faces. */
    val faces: List<ShownFace>,
    val unmatched: List<UnmatchedQuestion>,
    /** Only while nothing is asked in the open list. */
    val status: ReviewStatus?,
    val elsewhere: QuestionsElsewhere?,
    val canUndo: Boolean,
) {
    val questionKey: String get() = question?.let(::keyOf).orEmpty()
}

internal fun keyOf(question: Question): String = when (question) {
    is Question.Suggestion -> question.key
    is Question.Group -> question.key
}

/** Whom "Name them" and the keyboard's Done take for what was [typed]; nobody when nothing was. */
internal fun firstOffered(people: List<NamedPerson>, typed: String): PersonPick? =
    checkPersonName(typed)?.let { offered(people, typed, allowNew = true).firstOrNull() }

private class Unticked(val key: String = "", val faces: Set<String> = emptySet())

private class Source(val client: LibraryClient, val feed: ReviewFeed)

/**
 * One visit to the review: the core's [Review], the questions read, the ticks and the typed name.
 * Every step of the review is made by the core, on one thread of its own and in the order the
 * person gave them, so that an answer is always sent before its undo and a second press on a
 * question answered already finds it hidden. The screen draws [shown], which is replaced whole and
 * never emptied between two states.
 */
class ReviewModel(
    private val slug: String,
    client: LibraryClient,
    private val outbox: FaceOutbox,
    private val clock: () -> Long,
) : ViewModel() {
    /** The name typed for the group shown. */
    var name by mutableStateOf("")

    var said by mutableStateOf<Said?>(null)
        private set
    var shown by mutableStateOf<ReviewShown?>(null)
        private set

    /** A photo is being asked for to open. */
    var opening by mutableStateOf(false)
        private set

    /** The photo asked for, to be taken by the screen. */
    var opened by mutableStateOf<TimelineItem?>(null)

    /** The answer to "Try again" is being asked for. */
    var retrying by mutableStateOf(false)
        private set

    private var unticked by mutableStateOf(Unticked())

    private val source = MutableStateFlow(sourceOf(client))
    private val steps = Channel<() -> Unit>(Channel.UNLIMITED)

    // Touched by the steps only.
    private var review: Review = startReview()
    private var read = Reviewed()
    private var shownKey: String? = null

    private var running = false
    private var loop: Job? = null

    init {
        viewModelScope.launch(Dispatchers.Default) { for (step in steps) step() }
        viewModelScope.launch {
            source.collectLatest { now ->
                combine(now.feed.state, outbox.state) { reviewed, outgoing -> reviewed to outgoing }.collect { (reviewed, outgoing) ->
                    steps.trySend {
                        read = reviewed
                        derive(outgoing.sending, outgoing.sentAt)
                    }
                }
            }
        }
    }

    private fun sourceOf(client: LibraryClient) = Source(
        client,
        ReviewFeed({ client.facesState(slug) }, { client.namedPeople(slug) }, { client.faceQueue(slug) }, outbox.state, clock),
    )

    val feed: ReviewFeed get() = source.value.feed

    /**
     * After a new login the client is another one: nothing is read through the old one again. What
     * was answered here stays answered, and the question on screen stays, as the core holds it.
     */
    fun use(client: LibraryClient) {
        if (source.value.client !== client) source.value = sourceOf(client)
    }

    /** Reads the questions for as long as the screen is started. */
    fun start() {
        running = true
        if (loop?.isActive != true && !retrying) startLoop()
    }

    fun stop() {
        running = false
        loop?.cancel()
    }

    private fun startLoop() {
        loop = viewModelScope.launch { source.collectLatest { it.feed.run() } }
    }

    /**
     * Reads again after the first reading failed. The loop is started over after it: it does not
     * look at the progress again by itself once the first reading has failed.
     */
    fun tryAgain() {
        if (retrying) return
        retrying = true
        viewModelScope.launch {
            try {
                loop?.cancel()
                feed.tryAgain()
            } finally {
                retrying = false
                if (running) startLoop()
            }
        }
    }

    fun choose(tab: ReviewTab) = step {
        review = review.copy(tab = tab)
        said = null
        derive()
    }

    fun untickedAt(questionKey: String): Set<String> = if (unticked.key == questionKey) unticked.faces else emptySet()

    fun toggle(questionKey: String, face: String) {
        val now = untickedAt(questionKey)
        unticked = Unticked(questionKey, if (face in now) now - face else now + face)
        if (said == Said.TickOne) said = null
    }

    fun yes(question: Question.Suggestion) = answer(question) { Answer.Yes(question.personId, it) }

    fun no(question: Question.Suggestion) = answer(question) { Answer.No(question.personId, it) }

    fun notFace(question: Question) = answer(question) { Answer.NotFace(it) }

    /** Among the questions skipped it records nothing and shows the next. */
    fun skip(question: Question, tab: ReviewTab) {
        if (tab != ReviewTab.SKIPPED) return answer(question) { Answer.Skip(it) }
        step {
            val questions = questionsOf(read.queue, tab, review)
            // Passed already: a second press before the next question was drawn.
            val now = questionShown(review, questions, tab)
            if (now == null || keyOf(now) != keyOf(question)) return@step
            review = passed(review, questions, tab)
            derive()
        }
    }

    /** A new name makes the person first, with an id made once here. */
    fun name(question: Question.Group, pick: PersonPick) = answer(question) { faces ->
        when (pick) {
            is PersonPick.Known -> Answer.Name(pick.person.personId, pick.person.name, false, faces)
            is PersonPick.New -> Answer.Name(LibraryClient.newId(), pick.name, true, faces)
        }
    }

    /** What Done on the keyboard does: the first one offered for what was typed. */
    fun nameTyped(question: Question.Group) {
        val typed = name
        answer(question) { faces ->
            val first = firstOffered(read.people, typed)
            if (first == null) {
                said = Said.TypeName
                null
            } else when (first) {
                is PersonPick.Known -> Answer.Name(first.person.personId, first.person.name, false, faces)
                is PersonPick.New -> Answer.Name(LibraryClient.newId(), first.name, true, faces)
            }
        }
    }

    fun undo() = step {
        if (review.done.isEmpty()) return@step
        said = null
        // What takes the answer back is read before it is dropped.
        outbox.send(slug, undoOfLast(review))
        review = undone(review)
        derive()
    }

    fun forget(entry: UnmatchedQuestion) = step {
        if (entry.key in review.hidden) return@step
        outbox.send(slug, forgetChanges(entry.personId, entry.face))
        review = dismissed(review, entry.key)
        derive()
    }

    fun openPhoto(asset: String) {
        if (opening) return
        opening = true
        said = null
        val client = source.value.client
        viewModelScope.launch {
            try {
                opened = client.asset(asset).item
            } catch (e: IOException) {
                said = Said.Failed(e)
            } finally {
                opening = false
            }
        }
    }

    private fun step(work: () -> Unit) {
        steps.trySend(work)
    }

    /** [make] gives null when it has said why it cannot. */
    private fun answer(question: Question, make: (List<Face>) -> Answer?) = step {
        // Answered already: a second press before the next question was drawn.
        if (keyOf(question) in review.hidden) return@step
        val out = untickedAt(keyOf(question))
        val faces = questionFaces(question).filter { faceKey(it) !in out }
        if (faces.isEmpty()) {
            said = Said.TickOne
            return@step
        }
        val given = make(faces) ?: return@step
        said = null
        outbox.send(slug, answerChanges(given))
        val questions = questionsOf(read.queue, tabOfList(questionList(question)), review)
        review = answered(review, questions, question, given)
        derive()
    }

    private fun derive(sending: Boolean = outbox.state.value.sending, sentAt: Long = outbox.state.value.sentAt) {
        val queue = read.queue
        val tab = tabShown(queue, review)
        val questions = questionsOf(queue, tab, review)
        val question = questionShown(review, questions, tab)
        // Held as first shown: a reading that comes back different neither moves nor changes it.
        if (question != null) review = pinned(review, question)
        val unmatched = unmatchedOf(queue, review)
        val counts = ALL.associateWith { countOf(queue, it, review, read.counts) }
        val skipped = questionsOf(queue, ReviewTab.SKIPPED, review)
        val tabs = buildList {
            add(ReviewTab.SUGGESTIONS)
            add(ReviewTab.GROUPS)
            add(ReviewTab.FEW)
            if (counts.getValue(ReviewTab.UNMATCHED) > 0uL || unmatched.isNotEmpty() || tab == ReviewTab.UNMATCHED) add(ReviewTab.UNMATCHED)
            if (counts.getValue(ReviewTab.SKIPPED) > 0uL || skipped.isNotEmpty() || tab == ReviewTab.SKIPPED) add(ReviewTab.SKIPPED)
        }
        val idle = question == null && tab != ReviewTab.UNMATCHED && queue != null
        val key = "$tab|${question?.let(::keyOf).orEmpty()}"
        if (key != shownKey) {
            shownKey = key
            name = ""
            said = null
        }
        shown = ReviewShown(
            reviewed = read,
            tab = tab,
            tabs = tabs,
            counts = counts,
            question = question,
            faces = question?.let { questionFaces(it).map { face -> ShownFace(face, faceKey(face)) } }.orEmpty(),
            unmatched = unmatched,
            status = if (idle && queue != null) statusOf(read.progress, queue.current, sending, sentAt.toULong(), read.readAt.toULong()) else null,
            elsewhere = if (idle) elsewhereOf(queue, review, read.counts, tab) else null,
            canUndo = review.done.isNotEmpty(),
        )
    }

    private companion object {
        val ALL = listOf(ReviewTab.SUGGESTIONS, ReviewTab.GROUPS, ReviewTab.FEW, ReviewTab.UNMATCHED, ReviewTab.SKIPPED)
    }
}
