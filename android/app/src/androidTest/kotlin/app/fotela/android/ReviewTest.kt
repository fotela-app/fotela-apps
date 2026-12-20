package app.fotela.android

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.Density
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.Library
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.review.ReviewScreen
import app.fotela.faces.FaceOutbox
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import mockwebserver3.MockResponse
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The review of faces, read from a made-up server, with an outbox of the test's own. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ReviewTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fake = FakeServer()
    private val scope = MainScope()
    private val clock: () -> Long = SystemClock::elapsedRealtime
    private val library = fake.library(level = "writer")
    private val opened = ArrayList<String>()

    /** While set, no answer is sent to the server. */
    @Volatile private var hold: CompletableDeferred<Unit>? = null
    private val outbox = FaceOutbox(
        scope,
        ask = { slug, change, id ->
            hold?.await()
            library.client.send(slug, change, id)
        },
        now = clock,
        onDrained = {},
    )

    @After fun tidy() = fake.close()

    // What the server says.

    private fun box(n: Int) = "[${1000 + n * 100},1000,2000,2000]"
    private fun face(asset: String, n: Int) = """{"asset":"$asset","box":${box(n)}}"""
    private fun person(id: String, name: String, faces: Int = 3) = """{"person_id":"$id","name":"$name","faces":$faces,"cover":${face("c-$id", 0)}}"""

    /** Asks whether [asset] is [id]; [alike] are further faces of other photos. */
    private fun suggestion(id: String, name: String, asset: String, vararg alike: String) = """{"person_id":"$id","name":"$name","faces":[
        {"asset":"$asset","box":${box(1)},"similarity":0.9,"alike":[${alike.mapIndexed { n, a -> face(a, n + 2) }.joinToString(",")}]}]}"""

    private fun group(id: String, size: Int, vararg assets: String) =
        """{"group_id":"$id","size":$size,"faces":[${assets.mapIndexed { n, a -> face(a, n + 1) }.joinToString(",")}]}"""

    private fun unmatched(person: String, verdict: String, asset: String) = """{"person_id":"$person","verdict":"$verdict","asset":"$asset","box":${box(1)}}"""

    private fun queue(
        suggestions: List<String> = emptyList(),
        groups: List<String> = emptyList(),
        few: List<String> = emptyList(),
        skipped: List<String> = emptyList(),
        skippedGroups: List<String> = emptyList(),
        unmatched: List<String> = emptyList(),
        current: Boolean = true,
    ): String {
        val asked = suggestions.sumOf { Regex("similarity").findAll(it).count() }
        val skippedAsked = skipped.sumOf { Regex("similarity").findAll(it).count() }
        return """{"suggestions":[${suggestions.joinToString(",")}],"groups":[${groups.joinToString(",")}],"few":[${few.joinToString(",")}],
            "skipped":{"suggestions":[${skipped.joinToString(",")}],"groups":[${skippedGroups.joinToString(",")}]},
            "unmatched":[${unmatched.joinToString(",")}],
            "counts":{"people":2,"suggestions":$asked,"groups":${groups.size},"few":${few.size},"skipped":${skippedAsked + skippedGroups.size},"unmatched":${unmatched.size}},
            "more":false,"current":$current}"""
    }

    private fun state(enabled: Boolean = true, done: Int = 0, total: Int = 0, running: Boolean = false) =
        """{"enabled":$enabled,"model":"sface","models":[],"progress":{"done":$done,"total":$total,"running":$running},
            "counts":{"people":2,"suggestions":0,"groups":0,"few":0,"skipped":0,"unmatched":0}}"""

    private fun serve(queue: String, people: List<String> = listOf(person("p1", "Beatrix", 9)), state: String = state(), on: FakeServer = fake) {
        on.on(FACES, state)
        on.on("$FACES/queue", queue)
        on.on(PEOPLE, """{"people":[${people.joinToString(",")}],"more":false}""")
    }

    private val twoSuggestions
        get() = queue(suggestions = listOf(suggestion("p1", "Mia", "a1", "a2", "a3"), suggestion("p2", "Noor", "b1")))

    // What is on the screen.

    private fun show(of: Library = library, fontScale: Float = 1f, dark: Boolean = false) {
        rule.setContent { Screen(of, fontScale, dark) }
    }

    @Composable
    private fun Screen(of: Library, fontScale: Float, dark: Boolean) {
        val base = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
            FotelaTheme(isDark = dark) {
                ReviewScreen(of, onPhoto = { opened += it.id }, onBack = {}, outbox = outbox, clock = clock, imageLoader = fake.images(context))
            }
        }
    }

    private fun waitFor(text: String, timeout: Long = 15_000, substring: Boolean = false) = rule.waitUntilAtLeastOneExists(hasText(text, substring), timeout)
    private fun waitForNo(text: String, timeout: Long = 15_000) = rule.waitUntil(timeout) { none(text) }
    private fun none(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
    private fun described(text: String) = rule.onAllNodesWithContentDescription(text).fetchSemanticsNodes().isNotEmpty()
    private fun text(id: Int) = context.getString(id)
    private fun queueReads() = fake.asked.count { "faces/queue" in it }
    private fun sent(n: Int) = JSONObject(fake.changes[n])
    private fun ops() = fake.changes.map { JSONObject(it).getString("op") }
    private fun assetsOf(n: Int) = sent(n).getJSONObject("args").getJSONArray("faces").let { list -> (0 until list.length()).map { list.getJSONObject(it).getString("asset") } }
    private fun waitForChanges(n: Int) = rule.waitUntil(15_000) { fake.changes.size >= n }
    private fun pause() = Thread.sleep(600)

    private fun nameField() = rule.onNode(hasSetTextAction())

    // The answers.

    @Test
    fun yes_sends_the_face_asked_about_and_those_still_ticked_and_the_next_question_shows_before_the_server_answered() {
        serve(twoSuggestions)
        hold = CompletableDeferred()
        show()
        waitFor("Is this Mia?")
        rule.onNodeWithText("And 2 more like it.").assertExists()
        rule.onNodeWithContentDescription("Face 2").performClick()
        rule.onNodeWithText("Yes").performClick()
        waitFor("Is this Noor?")
        assertEquals(emptyList<String>(), fake.changes.toList())
        hold?.complete(Unit)
        waitForChanges(1)
        assertEquals("face.assign", sent(0).getString("op"))
        assertEquals("p1", sent(0).getJSONObject("args").getString("person_id"))
        assertEquals(listOf("a1", "a2"), assetsOf(0))
    }

    @Test
    fun no_and_not_a_face_and_skip_each_send_their_own_change() {
        serve(queue(suggestions = listOf(suggestion("p1", "Mia", "a1"), suggestion("p2", "Noor", "b1"), suggestion("p3", "Olu", "c1"), suggestion("p4", "Pia", "d1"))))
        show()
        waitFor("Is this Mia?")
        rule.onNodeWithText("No").performClick()
        waitFor("Is this Noor?")
        rule.onNodeWithText("Not a face").performClick()
        waitFor("Is this Olu?")
        rule.onNodeWithText("Skip").performClick()
        waitFor("Is this Pia?")
        waitForChanges(3)
        assertEquals(listOf("face.reject", "face.ignore", "face.skip"), ops())
        assertEquals("p1", sent(0).getJSONObject("args").getString("person_id"))
        assertEquals(true, sent(1).getJSONObject("args").getBoolean("value"))
        assertEquals(listOf("a1"), assetsOf(0))
        assertEquals(listOf("b1"), assetsOf(1))
        assertEquals(listOf("c1"), assetsOf(2))
    }

    @Test
    fun skip_among_the_questions_skipped_sends_nothing_and_shows_the_next() {
        serve(queue(skipped = listOf(suggestion("p1", "Mia", "a1"), suggestion("p2", "Noor", "b1"))))
        show()
        // Skipped questions are never the first shown.
        waitFor("Skipped")
        rule.onNodeWithText("Skipped").performClick()
        waitFor("Is this Mia?")
        rule.onNodeWithText("Skip").performClick()
        waitFor("Is this Noor?")
        rule.onNodeWithText("Skip").performClick()
        waitFor("Is this Mia?")
        pause()
        assertEquals(emptyList<String>(), fake.changes.toList())
    }

    @Test
    fun skip_among_the_questions_skipped_pressed_twice_quickly_passes_one_question() {
        serve(queue(skipped = listOf(suggestion("p1", "Mia", "a1"), suggestion("p2", "Noor", "b1"))))
        show()
        waitFor("Skipped")
        rule.onNodeWithText("Skipped").performClick()
        waitFor("Is this Mia?")
        val skip = rule.onNodeWithText("Skip").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnUiThread {
            assertTrue(skip())
            assertTrue(skip())
        }
        waitFor("Is this Noor?")
        pause()
        rule.onNodeWithText("Is this Noor?").assertExists()
    }

    @Test
    fun naming_a_group_with_a_new_name_sends_the_person_first_and_then_the_faces_under_the_same_id() {
        serve(queue(groups = listOf(group("g1", 3, "g1a", "g1b", "g1c"))))
        show()
        waitFor("Who is this?")
        rule.onNodeWithText("Name them").assertIsNotEnabled()
        nameField().performTextInput("  Gustav ")
        rule.onNodeWithText("Name them Gustav").assertIsEnabled().performClick()
        waitForChanges(2)
        assertEquals(listOf("person.create", "face.assign"), ops())
        val made = sent(0).getJSONObject("args")
        assertEquals("Gustav", made.getString("name"))
        assertEquals(made.getString("person_id"), sent(1).getJSONObject("args").getString("person_id"))
        assertEquals(listOf("g1a", "g1b", "g1c"), assetsOf(1))
    }

    @Test
    fun naming_a_group_with_a_name_known_sends_the_faces_only() {
        serve(queue(groups = listOf(group("g1", 2, "g1a", "g1b"))))
        show()
        waitFor("Who is this?")
        nameField().performTextInput("beat")
        rule.onNodeWithText("Name them Beatrix").performClick()
        waitForChanges(1)
        pause()
        assertEquals(listOf("face.assign"), ops())
        assertEquals("p1", sent(0).getJSONObject("args").getString("person_id"))
    }

    @Test
    fun a_known_person_picked_from_the_list_is_given_the_faces() {
        serve(queue(groups = listOf(group("g1", 2, "g1a", "g1b"))))
        show()
        waitFor("Who is this?")
        rule.onNodeWithText("Beatrix").performClick()
        waitForChanges(1)
        assertEquals("p1", sent(0).getJSONObject("args").getString("person_id"))
    }

    @Test
    fun with_nothing_ticked_nothing_is_sent_and_it_says_why() {
        serve(queue(groups = listOf(group("g1", 2, "g1a", "g1b"))))
        show()
        waitFor("Who is this?")
        rule.onNodeWithContentDescription("Face 1").performClick()
        rule.onNodeWithContentDescription("Face 2").performClick()
        nameField().performTextInput("Gustav")
        rule.onNodeWithText("Name them Gustav").performClick()
        waitFor("Tick at least one face.")
        rule.onNodeWithText("Not a face / don’t know them").performClick()
        pause()
        assertEquals(emptyList<String>(), fake.changes.toList())
        rule.onNodeWithContentDescription("Face 1").performClick()
        waitForNo("Tick at least one face.")
    }

    @Test
    fun pressing_yes_twice_quickly_answers_one_question() {
        serve(twoSuggestions)
        hold = CompletableDeferred()
        show()
        waitFor("Is this Mia?")
        // Both presses reach the screen's handler before the next question is drawn.
        val yes = rule.onNodeWithText("Yes").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnUiThread {
            assertTrue(yes())
            assertTrue(yes())
        }
        waitFor("Is this Noor?")
        pause()
        hold?.complete(Unit)
        waitForChanges(1)
        pause()
        assertEquals(listOf("face.assign"), ops())
    }

    @Test
    fun undo_sends_what_takes_the_answer_back_and_shows_that_question_again() {
        serve(twoSuggestions)
        show()
        waitFor("Is this Mia?")
        rule.onNodeWithContentDescription(text(R.string.review_undo_last)).assertIsNotEnabled()
        rule.onNodeWithText("Yes").performClick()
        waitFor("Is this Noor?")
        rule.onNodeWithContentDescription(text(R.string.review_undo_last)).assertIsEnabled().performClick()
        waitFor("Is this Mia?")
        waitForChanges(2)
        assertEquals(listOf("face.assign", "face.clear"), ops())
        assertEquals("p1", sent(1).getJSONObject("args").getString("person_id"))
        assertEquals(listOf("a1", "a2", "a3"), assetsOf(1))
        rule.onNodeWithContentDescription(text(R.string.review_undo_last)).assertIsNotEnabled()
    }

    @Test
    fun a_reading_that_comes_back_different_does_not_change_or_move_the_question_on_screen() {
        serve(queue(suggestions = listOf(suggestion("p1", "Mia", "a1", "a2", "a3")), current = false))
        show()
        waitFor("Is this Mia?")
        val before = queueReads()
        fake.on("$FACES/queue", queue(suggestions = listOf(suggestion("p2", "Noor", "b1"), suggestion("p1", "Mia", "a1", "a3")), current = false))
        rule.waitUntil(15_000) { queueReads() >= before + 2 }
        rule.waitForIdle()
        assertTrue(none("Is this Noor?"))
        rule.onNodeWithText("Is this Mia?").assertExists()
        rule.onNodeWithText("And 2 more like it.").assertExists()
        rule.onNodeWithContentDescription("Face 2").assertExists()
    }

    @Test
    fun with_the_server_away_the_next_questions_still_come_and_try_again_sends_what_was_not_saved() {
        serve(twoSuggestions)
        show()
        waitFor("Is this Mia?")
        fake.away = true
        rule.onNodeWithText("Yes").performClick()
        waitFor("Is this Noor?")
        waitFor("1 answer is not saved yet.", timeout = 30_000)
        rule.onNodeWithText("Is this Noor?").assertExists()
        fake.away = false
        rule.onNodeWithText(text(R.string.try_again)).performClick()
        waitForChanges(1)
        waitForNo("1 answer is not saved yet.")
        assertEquals(listOf("face.assign"), ops())
    }

    // The lists.

    @Test
    fun the_lists_show_their_counts_and_the_last_two_only_while_they_have_something() {
        serve(queue(suggestions = listOf(suggestion("p1", "Mia", "a1")), groups = listOf(group("g1", 2, "g1a", "g1b")), current = false))
        show()
        waitFor("Is this Mia?")
        for ((name, count) in listOf("Is this…?" to "1", "Who is this?" to "1", "In a few photos" to "0")) {
            rule.onNodeWithText(name).assertExists()
            assertTrue(name, described("$name, ${if (count == "1") "1 question" else "0 questions"}"))
        }
        assertTrue(none("To look at"))
        assertTrue(none("Skipped"))
        serve(
            queue(
                suggestions = listOf(suggestion("p1", "Mia", "a1")), skipped = listOf(suggestion("p2", "Noor", "b1"), suggestion("p3", "Olu", "c1"), suggestion("p4", "Pia", "d1")),
                unmatched = listOf(unmatched("p1", "assign", "u1")), current = false,
            ),
        )
        waitFor("Skipped")
        waitFor("To look at")
        assertTrue(described("Skipped, 3 questions"))
        assertTrue(described("To look at, 1 question"))
    }

    @Test
    fun at_the_end_of_a_list_the_first_other_list_with_questions_is_offered() {
        serve(queue(suggestions = listOf(suggestion("p1", "Mia", "a1")), groups = listOf(group("g1", 2, "g1a", "g1b"))))
        show()
        waitFor("Is this Mia?")
        rule.onNodeWithText("Is this…?").performClick()
        rule.onNodeWithText("Yes").performClick()
        waitFor("No more questions here.", timeout = 20_000)
        waitFor("Go to Who is this? (1)")
        assertTrue(described("Go to Who is this?, 1 question"))
        rule.onNodeWithText("Go to Who is this? (1)").performClick()
        waitFor("Untick any face that is not the same person.")
        rule.onNodeWithText("2 faces").assertExists()
    }

    @Test
    fun a_group_shown_in_part_says_how_many_faces_it_has() {
        serve(queue(groups = listOf(group("g1", 12, "g1a", "g1b"))))
        show()
        waitFor("2 of 12 faces shown: naming them names these.")
    }

    // What the review is doing.

    @Test
    fun finding_updating_and_finished_are_told_apart() {
        serve(queue(), state = state(done = 412, total = 917, running = true))
        show()
        waitFor("Finding faces")
        rule.onNodeWithText("412 of 917 photos. More questions appear as faces are found.").assertExists()
        serve(queue(current = false), state = state(done = 917, total = 917))
        waitFor("Updating the questions…", timeout = 20_000)
        serve(queue(), state = state(done = 917, total = 917))
        waitFor("No more questions here.", timeout = 20_000)
        rule.onNodeWithText("All 917 photos checked.").assertExists()
        assertTrue(none("Updating the questions…"))
    }

    @Test
    fun a_library_whose_faces_are_off_says_so() {
        serve(queue(), state = state(enabled = false))
        show()
        waitFor("This library does not find faces.")
        assertTrue(none("Is this…?"))
    }

    @Test
    fun a_reader_is_told_the_library_does_not_find_faces_and_nothing_is_asked() {
        serve(twoSuggestions)
        show(fake.library(level = "reader"))
        waitFor("This library does not find faces.")
        pause()
        assertEquals(emptyList<String>(), fake.asked.toList())
    }

    @Test
    fun a_first_reading_that_failed_says_why_and_is_tried_again_on_request() {
        var broken = true
        serve(twoSuggestions)
        fake.on(FACES) { if (broken) MockResponse(500, body = """{"error":"broken","code":"broken"}""") else MockResponse(200, body = state()) }
        show()
        waitFor(text(R.string.not_read_title))
        rule.onNodeWithText("The server refused: broken").assertExists()
        broken = false
        rule.onNodeWithText(text(R.string.try_again)).performClick()
        waitFor("Is this Mia?")
        assertTrue(none(text(R.string.not_read_title)))
    }

    @Test
    fun after_a_new_login_the_questions_come_from_the_new_client_and_the_old_one_is_not_asked_again() {
        serve(queue(suggestions = listOf(suggestion("p1", "Mia", "a1")), current = false))
        FakeServer().use { other ->
            serve(queue(suggestions = listOf(suggestion("p1", "Mia", "a1"), suggestion("p2", "Noor", "b1")), current = false), on = other)
            var now by mutableStateOf(library)
            rule.setContent { Screen(now, 1f, false) }
            waitFor("Is this Mia?")
            rule.runOnUiThread { now = other.library(level = "writer") }
            // The new server's count, and the question on screen is the one that was.
            rule.waitUntil(15_000) { described("Is this…?, 2 questions") }
            rule.onNodeWithText("Is this Mia?").assertExists()
            val asked = fake.asked.size
            Thread.sleep(1500)
            assertEquals(asked, fake.asked.size)
            assertTrue(other.asked.isNotEmpty())
        }
    }

    // Old answers.

    @Test
    fun an_old_answer_is_forgotten_and_a_person_no_longer_there_is_a_removed_person() {
        serve(queue(unmatched = listOf(unmatched("p1", "assign", "u1"), unmatched("gone", "reject", "u2"))))
        show()
        waitFor("Named Beatrix")
        rule.onNodeWithText("Marked as not a removed person").assertExists()
        rule.onNodeWithText("These answers were given before the face model changed", substring = true).assertExists()
        rule.onAllNodesWithText("Forget")[0].performClick()
        waitForNo("Named Beatrix")
        waitForChanges(1)
        assertEquals("face.clear", sent(0).getString("op"))
        assertEquals("p1", sent(0).getJSONObject("args").getString("person_id"))
        assertEquals(listOf("u1"), assetsOf(0))
        rule.onNodeWithText("Marked as not a removed person").assertExists()
    }

    @Test
    fun open_photo_hands_over_the_photo_and_a_failure_is_said() {
        serve(queue(suggestions = listOf(suggestion("p1", "Mia", "a1")), unmatched = listOf(unmatched("p1", "assign", "u1"))))
        fake.on("/api/v1/assets/a1", FakeServer.item("a1"))
        show()
        waitFor("Is this Mia?")
        rule.onNodeWithText("Open photo").performClick()
        rule.waitUntil(15_000) { opened == listOf("a1") }
        rule.onAllNodesWithText("Is this Mia?").fetchSemanticsNodes().isNotEmpty().let { assertTrue(it) }
        rule.onNodeWithText("To look at").performClick()
        rule.onNodeWithText("Open photo").performClick()
        waitFor("The server refused", substring = true)
    }

    // The phone turned.

    @Test
    fun turning_the_phone_keeps_the_place_the_ticks_and_the_typed_name() {
        serve(
            queue(
                suggestions = listOf(suggestion("p1", "Mia", "a1"), suggestion("p2", "Noor", "b1")),
                groups = listOf(group("g1", 2, "g1a", "g1b")),
            ),
        )
        show()
        waitFor("Is this Mia?")
        rule.onNodeWithText("Yes").performClick()
        waitFor("Is this Noor?")
        turn()
        waitFor("Is this Noor?")
        assertTrue(none("Is this Mia?"))
        rule.onNodeWithText("Who is this?").performClick()
        waitFor("Untick any face that is not the same person.")
        rule.onNodeWithContentDescription("Face 1").performClick()
        nameField().performTextInput("Gust")
        turn()
        waitFor("Untick any face that is not the same person.")
        rule.onNodeWithContentDescription("Face 1").assertIsOff()
        rule.onNodeWithContentDescription("Face 2").assertIsOn()
        rule.onNode(hasSetTextAction() and hasText("Gust")).assertExists()
    }

    /** The activity is made again, as when the phone is turned, and shows the screen again. */
    private fun turn() {
        rule.activityRule.scenario.recreate()
        rule.activityRule.scenario.onActivity { it.setContent { Screen(library, 1f, false) } }
        rule.waitForIdle()
    }

    @Test
    fun at_font_scale_2_every_button_can_be_reached() {
        serve(queue(suggestions = listOf(suggestion("p1", "Mia", "a1", "a2", "a3")), groups = listOf(group("g1", 4, "g1a", "g1b", "g1c", "g1d"))))
        show(fontScale = 2f)
        waitFor("Is this Mia?")
        for (button in listOf("Skip", "Not a face", "No", "Yes", "Open photo")) {
            rule.onNodeWithText(button).performScrollTo().assertIsDisplayed()
        }
        rule.onNodeWithText("Who is this?").performClick()
        waitFor("Untick any face that is not the same person.")
        nameField().performScrollTo().performTextInput("Gustav")
        for (button in listOf("Skip", "Not a face / don’t know them", "Name them Gustav")) {
            rule.onNodeWithText(button).assertIsDisplayed()
        }
        rule.onNodeWithText("Name them Gustav").performClick()
        waitForChanges(2)
    }

    // Pictures for a person to look at, written to the run's output folder (see [screen]). Nothing is checked here: the tests above check.

    @Test
    fun a_suggestion_with_faces_alike_is_written_out_for_looking_at() = scenes(
        "suggestion", withScale = true,
        setup = { serve(queue(suggestions = listOf(suggestion("p1", "Mia", "a1", "a2", "a3", "a4", "a5", "a6")), groups = listOf(group("g1", 3, "g1a", "g1b", "g1c")))) },
    ) { waitFor("Is this Mia?") }

    @Test
    fun a_group_is_written_out_for_looking_at() = scenes(
        "group", withScale = true,
        setup = { serve(queue(groups = listOf(group("g1", 12, "g1a", "g1b", "g1c", "g1d", "g1e", "g1f", "g1g", "g1h"))), people = listOf(person("p1", "Beatrix", 9), person("p2", "Cleo", 4))) },
    ) { waitFor("Untick any face that is not the same person.") }

    @Test
    fun a_group_with_the_keyboard_open_is_written_out_for_looking_at() {
        serve(queue(groups = listOf(group("g1", 12, "g1a", "g1b", "g1c", "g1d", "g1e", "g1f", "g1g", "g1h"))), people = listOf(person("p1", "Beatrix", 9), person("p2", "Cleo", 4)))
        var dark by mutableStateOf(false)
        rule.setContent { Screen(library, 1f, dark) }
        waitFor("Untick any face that is not the same person.")
        nameField().performClick()
        // Typed before the keyboard is up, the text can be lost when it comes.
        rule.waitUntil(10_000) { ViewCompat.getRootWindowInsets(rule.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true }
        nameField().performTextInput("Be")
        Thread.sleep(800)
        rule.onNode(hasSetTextAction() and hasText("Be")).assertExists()
        rule.onNodeWithText("Name them Beatrix").assertIsEnabled()
        screen("group-keyboard-light")
        rule.runOnIdle { dark = true }
        screen("group-keyboard-dark")
    }

    @Test
    fun unsaved_answers_are_written_out_for_looking_at() = scenes("unsaved", withScale = false, setup = { serve(twoSuggestions) }) {
        waitFor("Is this Mia?")
        fake.away = true
        rule.onNodeWithText("Yes").performClick()
        waitFor("1 answer is not saved yet.", timeout = 30_000)
    }

    @Test
    fun finding_is_written_out_for_looking_at() = scenes("finding", withScale = false, setup = { serve(queue(), state = state(done = 412, total = 917, running = true)) }) { waitFor("Finding faces") }

    @Test
    fun finished_is_written_out_for_looking_at() = scenes("finished", withScale = false, setup = { serve(queue(groups = listOf(group("g1", 2, "g1a", "g1b"))), state = state(done = 917, total = 917)) }) {
        waitFor("Is this…?")
        rule.onNodeWithText("Is this…?").performClick()
        waitFor("No more questions here.", timeout = 20_000)
        waitFor("All 917 photos checked.")
    }

    @Test
    fun to_look_at_is_written_out_for_looking_at() = scenes(
        "to-look-at", withScale = false,
        setup = { serve(queue(unmatched = listOf(unmatched("p1", "assign", "u1"), unmatched("gone", "reject", "u2")))) },
    ) { waitFor("Named Beatrix") }

    /** Light, dark, and with [withScale] at font scale 2, of what [prepare] arranges once the screen is up and [setup] has told the server what to say. */
    private fun scenes(name: String, withScale: Boolean, setup: () -> Unit, prepare: () -> Unit) {
        var dark by mutableStateOf(false)
        var scale by mutableFloatStateOf(1f)
        setup()
        rule.setContent { Screen(library, scale, dark) }
        prepare()
        screen("$name-light")
        rule.runOnIdle { dark = true }
        screen("$name-dark")
        if (withScale) {
            rule.runOnIdle {
                dark = false
                scale = 2f
            }
            screen("$name-font-2")
        }
    }

    /**
     * The whole screen, the keyboard and the bars included, in the folder the test run collects
     * (`build/outputs/connected_android_test_additional_output`). Without that folder the test is
     * skipped, not passed.
     */
    private fun screen(name: String) {
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir").also { Assume.assumeTrue("no folder for the pictures", it != null) }!!.let { File(it).apply { mkdirs() } }
        rule.waitForIdle()
        Thread.sleep(700)
        val full = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(folder, "$name.jpg").outputStream().use { full.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    }

    private companion object {
        const val FACES = "/api/v1/libraries/family/faces"
        const val PEOPLE = "/api/v1/libraries/family/people"
    }
}
