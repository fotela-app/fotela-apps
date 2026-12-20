package app.fotela.android

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.Library
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.people.PeopleScreen
import app.fotela.android.ui.people.PersonScreen
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.MockResponse
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.TimelineItem

/** The people of a library, and one person, from a made-up server. */
@RunWith(AndroidJUnit4::class)
class PeopleTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fake = FakeServer()
    private val loader by lazy { fake.images(context) }

    @After fun tidy() = fake.close()

    private fun face(asset: String) = """{"asset":"$asset","box":[10,10,200,200]}"""

    private fun named(id: String, name: String, faces: Int, member: String? = null) =
        """{"person_id":"$id","name":"$name","faces":$faces,"cover":${face("c-$id")}${member?.let { ""","member":$it""" }.orEmpty()}}"""

    private fun people(vararg each: String) = fake.on(PEOPLE, """{"people":[${each.joinToString(",")}],"more":false}""")

    private fun state(
        enabled: Boolean = true,
        running: Boolean = false,
        suggestions: Int = 0,
        groups: Int = 0,
        few: Int = 0,
        unmatched: Int = 0,
        skipped: Int = 0,
    ) = """{"enabled":$enabled,"model":"m","models":[],"progress":{"done":2,"total":10,"running":$running},""" +
        """"counts":{"people":2,"suggestions":$suggestions,"groups":$groups,"few":$few,"skipped":$skipped,"unmatched":$unmatched}}"""

    private fun photosOf(id: String, vararg ids: String) =
        fake.on(ASSETS, FakeServer.page(*ids.map { FakeServer.item(it) }.toTypedArray()), query = "person=$id")

    private fun showPeople(library: Library, onPerson: (String) -> Unit = {}, onReview: () -> Unit = {}) =
        rule.setContent { FotelaTheme { PeopleScreen(library, onPerson, onReview, onBack = {}, imageLoader = loader) } }

    private fun showPerson(library: Library, id: String = "p1", onOpen: (List<TimelineItem>, TimelineItem) -> Unit = { _, _ -> }, onBack: () -> Unit = {}) =
        rule.setContent { FotelaTheme { PersonScreen(library, id, onOpen, onBack, imageLoader = loader) } }

    private fun none(text: String, substring: Boolean = false) = rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isEmpty()

    private fun nobody(description: String) = rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isEmpty()

    private fun waitFor(what: () -> Boolean) = rule.waitUntil(10_000) { what() }

    private fun reads(path: String) = fake.asked.count { it.startsWith("GET $path") }

    private fun argsOfLast() = JSONObject(fake.changes.last()).getJSONObject("args")

    private fun typed() = rule.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun menu(item: String) {
        rule.onNodeWithContentDescription(context.getString(R.string.more_actions)).performClick()
        rule.onNodeWithText(item).performClick()
    }

    @Test
    fun the_people_are_in_the_servers_order_with_their_counts_and_one_photo_is_in_the_singular() {
        fake.on(FACES, state())
        people(named("p2", "Cleo", 1), named("p1", "Beatrix", 12), named("p3", "Dov", 3))
        showPeople(fake.library())
        waitFor { !nobody("Cleo, 1 photo") }
        rule.onNodeWithContentDescription("Beatrix, 12 photos").assertExists()
        rule.onNodeWithContentDescription("Dov, 3 photos").assertExists()
        val order = listOf("Cleo, 1 photo", "Beatrix, 12 photos", "Dov, 3 photos").map {
            rule.onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot.let { b -> b.top to b.left }
        }
        assertEquals("in the server's order", order, order.sortedWith(compareBy({ it.first }, { it.second })))
    }

    @Test
    fun pressing_a_person_gives_their_id() {
        fake.on(FACES, state())
        people(named("p2", "Cleo", 1))
        var pressed: String? = null
        showPeople(fake.library(), onPerson = { pressed = it })
        waitFor { !nobody("Cleo, 1 photo") }
        rule.onNodeWithContentDescription("Cleo, 1 photo").performClick()
        assertEquals("p2", pressed)
    }

    @Test
    fun a_library_without_faces_says_so_and_asks_for_no_people() {
        fake.on(FACES, state(enabled = false))
        showPeople(fake.library())
        waitFor { !none("This library does not find faces.") }
        assertTrue(none(context.getString(R.string.try_again)))
        assertEquals(0, reads(PEOPLE))
    }

    @Test
    fun a_library_that_answers_404_says_the_same_and_is_not_a_failure() {
        // The fake answers 404 to what it has no answer for.
        showPeople(fake.library())
        waitFor { !none("This library does not find faces.") }
        assertTrue(none(context.getString(R.string.try_again)))
    }

    @Test
    fun no_network_is_a_failure_with_try_again() {
        fake.away = true
        showPeople(fake.library())
        waitFor { !none(context.getString(R.string.try_again)) }
        assertTrue(none("This library does not find faces."))
    }

    @Test
    fun the_review_card_counts_the_open_questions_without_the_skipped_ones() {
        fake.on(FACES, state(suggestions = 2, groups = 1, unmatched = 1, skipped = 5))
        people(named("p1", "Beatrix", 12))
        var reviews = 0
        showPeople(fake.library(level = "writer"), onReview = { reviews++ })
        waitFor { !none("4 questions") }
        rule.onNodeWithText(context.getString(R.string.review_faces)).performClick()
        assertEquals(1, reviews)
    }

    @Test
    fun the_review_card_is_there_with_only_skipped_questions_and_says_no_count() {
        fake.on(FACES, state(skipped = 3))
        people(named("p1", "Beatrix", 12))
        showPeople(fake.library(level = "writer"))
        waitFor { !none(context.getString(R.string.review_faces)) }
        assertTrue(none("question", substring = true))
    }

    @Test
    fun a_reader_has_no_review_card() {
        fake.on(FACES, state(suggestions = 2))
        people(named("p1", "Beatrix", 12))
        showPeople(fake.library(level = "reader"))
        waitFor { !nobody("Beatrix, 12 photos") }
        assertTrue(none(context.getString(R.string.review_faces)))
    }

    @Test
    fun nobody_named_says_so_and_the_review_card_stays_above_it() {
        fake.on(FACES, state(groups = 2))
        people()
        showPeople(fake.library(level = "writer"))
        waitFor { !none("No one is named yet") }
        rule.onNodeWithText("Review faces to name the people in your photos.").assertExists()
        rule.onNodeWithText(context.getString(R.string.review_faces)).assertExists()
    }

    @Test
    fun nobody_named_and_no_questions_says_people_appear_once_faces_are_found() {
        fake.on(FACES, state())
        people()
        showPeople(fake.library(level = "writer"))
        waitFor { !none("No one is named yet") }
        rule.onNodeWithText("People appear here once faces are found and named.").assertExists()
        assertTrue(none(context.getString(R.string.review_faces)))
    }

    @Test
    fun while_faces_are_being_found_it_reads_again_and_stops_when_that_ends() {
        val hits = AtomicInteger()
        fake.on(FACES) { MockResponse(200, body = state(running = hits.incrementAndGet() < 3)) }
        people(named("p1", "Beatrix", 12))
        showPeople(fake.library())
        waitFor { !none("Finding faces", substring = true) }
        waitFor { hits.get() >= 3 }
        waitFor { none("Finding faces", substring = true) }
        // A pass of the 3 seconds more would have read it again.
        Thread.sleep(4_000)
        assertEquals(3, hits.get())
    }

    @Test
    fun a_person_has_their_photos_name_and_count_and_a_photo_opened_is_given_with_all_the_others_in_order() {
        people(named("p1", "Beatrix", 3), named("p2", "Cleo", 1))
        photosOf("p1", "a", "b", "c")
        var given: List<String>? = null
        var pressed: String? = null
        showPerson(fake.library(), onOpen = { all, one -> given = all.map { it.id }; pressed = one.id })
        waitFor { !nobody("Photo, ", true) }
        rule.onNodeWithText("Beatrix").assertExists()
        rule.onNodeWithText("3 photos").assertExists()
        rule.onAllNodesWithContentDescription("Photo", substring = true)[1].performClick()
        assertEquals(listOf("a", "b", "c"), given)
        assertEquals("b", pressed)
    }

    private fun nobody(description: String, substring: Boolean) =
        rule.onAllNodesWithContentDescription(description, substring = substring).fetchSemanticsNodes().isEmpty()

    @Test
    fun a_person_without_photos_says_so() {
        people(named("p1", "Beatrix", 0))
        photosOf("p1")
        showPerson(fake.library())
        waitFor { !none("No photos of this person.") }
    }

    @Test
    fun a_person_gone_from_the_list_says_so_and_the_way_back_is_there() {
        people(named("p2", "Cleo", 1))
        var back = 0
        showPerson(fake.library(), onBack = { back++ })
        waitFor { !none("This person is no longer there.") }
        rule.onNodeWithText(context.getString(R.string.back)).performClick()
        assertEquals(1, back)
        assertEquals(0, reads(ASSETS))
    }

    @Test
    fun a_later_reading_that_failed_is_said_over_the_photos_read_before() {
        people(named("p1", "Beatrix", 1))
        photosOf("p1", "a")
        var library by mutableStateOf(fake.library())
        rule.setContent { FotelaTheme { PersonScreen(library, "p1", { _, _ -> }, {}, imageLoader = loader) } }
        waitFor { !nobody("Photo", true) }
        fake.on(PEOPLE, """{"error":"broke","code":"internal"}""", status = 500)
        library = fake.library(round = 1)
        waitFor { !none("broke", substring = true) }
        assertTrue(!nobody("Photo", true))
        rule.onNodeWithText("Beatrix").assertExists()
    }

    @Test
    fun a_reader_has_no_menu_and_no_selecting() {
        people(named("p1", "Beatrix", 1), named("p2", "Cleo", 1))
        photosOf("p1", "a")
        showPerson(fake.library(level = "reader"))
        waitFor { !nobody("Photo", true) }
        assertTrue(nobody(context.getString(R.string.more_actions)))
        assertTrue(nobody(context.getString(R.string.select)))
        rule.onAllNodesWithContentDescription("Photo", substring = true)[0].performTouchInput { longClick() }
        assertTrue("a long press selects nothing", none("selected", substring = true))
    }

    @Test
    fun the_menu_has_no_merge_with_one_person_and_has_it_with_two() {
        people(named("p1", "Beatrix", 1))
        photosOf("p1", "a")
        showPerson(fake.library())
        waitFor { !none("Beatrix") }
        rule.onNodeWithContentDescription(context.getString(R.string.more_actions)).performClick()
        rule.onNodeWithText("Rename").assertExists()
        rule.onNodeWithText("Remove person").assertExists()
        assertTrue(none("Merge into…"))
    }

    @Test
    fun the_menu_has_merge_with_two_people() {
        people(named("p1", "Beatrix", 1), named("p2", "Cleo", 1))
        photosOf("p1", "a")
        showPerson(fake.library())
        waitFor { !none("Beatrix") }
        rule.onNodeWithContentDescription(context.getString(R.string.more_actions)).performClick()
        rule.onNodeWithText("Merge into…").assertExists()
    }

    @Test
    fun a_rename_starts_with_the_name_all_selected_and_is_sent_trimmed() {
        people(named("p1", "Beatrix", 1))
        photosOf("p1", "a")
        showPerson(fake.library())
        waitFor { !none("Beatrix") }
        menu("Rename")
        val field = rule.onNode(hasSetTextAction())
        assertEquals(TextRange(0, "Beatrix".length), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        field.performTextReplacement("   ")
        rule.onNodeWithText(context.getString(R.string.person_rename_action)).assertIsNotEnabled()
        field.performTextReplacement("  Bea  ")
        rule.onNodeWithText(context.getString(R.string.person_rename_action)).performClick()
        waitFor { fake.changes.isNotEmpty() }
        assertEquals("Bea", argsOfLast().getString("name"))
        assertEquals("p1", argsOfLast().getString("person_id"))
        waitFor { none(context.getString(R.string.person_rename_title)) }
        assertEquals(1, fake.changes.size)
    }

    @Test
    fun a_refusal_for_a_person_with_an_account_names_who_may_and_what_was_typed_stays() {
        people(named("p1", "Beatrix", 1, member = """{"member_id":"m1","name":"Dana","has_account":true}"""))
        photosOf("p1", "a")
        fake.made = 403 to """{"error":"not yours","code":"forbidden"}"""
        showPerson(fake.library())
        waitFor { !none("Beatrix") }
        menu("Rename")
        rule.onNode(hasSetTextAction()).performTextReplacement("Zed")
        rule.onNodeWithText(context.getString(R.string.person_rename_action)).performClick()
        waitFor { !none("Only Dana can rename this person.") }
        assertEquals("Zed", typed())
        rule.onNodeWithText(context.getString(R.string.person_rename_title)).assertExists()
    }

    @Test
    fun a_rename_that_failed_for_another_reason_says_so_in_the_dialog() {
        people(named("p1", "Beatrix", 1))
        photosOf("p1", "a")
        fake.made = 500 to """{"error":"broke","code":"internal"}"""
        showPerson(fake.library())
        waitFor { !none("Beatrix") }
        menu("Rename")
        rule.onNode(hasSetTextAction()).performTextReplacement("Zed")
        rule.onNodeWithText(context.getString(R.string.person_rename_action)).performClick()
        waitFor { !none("broke", substring = true) }
        assertTrue(none("Only", substring = true))
        assertEquals("Zed", typed())
    }

    @Test
    fun turning_the_phone_keeps_the_rename_dialog_with_what_was_typed() {
        people(named("p1", "Beatrix", 1))
        photosOf("p1", "a")
        val library = fake.library()
        val turned = StateRestorationTester(rule)
        turned.setContent { FotelaTheme { PersonScreen(library, "p1", { _, _ -> }, {}, imageLoader = loader) } }
        waitFor { !none("Beatrix") }
        menu("Rename")
        rule.onNode(hasSetTextAction()).performTextReplacement("Zed")
        turned.emulateSavedInstanceStateRestore()
        rule.onNodeWithText(context.getString(R.string.person_rename_title)).assertExists()
        assertEquals("Zed", typed())
    }

    @Test
    fun a_merge_asks_first_sends_this_person_into_the_one_picked_and_the_screen_then_shows_the_one_kept() {
        people(named("p1", "Beatrix", 1), named("p2", "Cleo", 4))
        photosOf("p1", "a")
        photosOf("p2", "x", "y")
        showPerson(fake.library())
        waitFor { !none("Beatrix") }
        menu("Merge into…")
        rule.onNodeWithText("Merge Beatrix into…").assertExists()
        assertEquals("this person is not offered", 1, rule.onAllNodesWithText("Beatrix").fetchSemanticsNodes().size)
        rule.onNodeWithText("Cleo").performClick()
        rule.onNodeWithText("Merge Beatrix into Cleo?").assertExists()
        rule.onNodeWithText("Every face of Beatrix becomes Cleo’s.").assertExists()
        assertTrue("nothing is sent before the answer", fake.changes.isEmpty())
        rule.onNodeWithText(context.getString(R.string.cancel)).performClick()
        rule.onNodeWithText("Merge Beatrix into Cleo?").assertDoesNotExist()
        assertTrue(fake.changes.isEmpty())
        rule.onNodeWithText("Cleo").performClick()
        rule.onNodeWithText(context.getString(R.string.person_merge_action)).performClick()
        waitFor { fake.changes.isNotEmpty() }
        assertEquals("p1", argsOfLast().getString("person_id"))
        assertEquals("p2", argsOfLast().getString("into"))
        waitFor { none("Merge Beatrix into…") }
        waitFor { reads(ASSETS) >= 2 && !nobody("Photo", true) }
        assertTrue(fake.asked.any { it.contains("person=p2") })
        rule.onNodeWithText("4 photos").assertExists()
        assertTrue(none("Beatrix"))
    }

    private fun linked(id: String, name: String, faces: Int, account: Boolean = false, relation: String? = "child", gender: String? = "female") =
        named(
            id, name, faces,
            member = """{"member_id":"m2","name":"Ada","has_account":$account,"relation":${relation?.let { "\"$it\"" }},"gender":${gender?.let { "\"$it\"" }}}""",
        )

    private fun showPersonWho(library: Library, onWho: (String) -> Unit) =
        rule.setContent { FotelaTheme { PersonScreen(library, "p1", { _, _ -> }, {}, imageLoader = loader, onWho = onWho) } }

    @Test
    fun the_line_under_a_person_says_the_member_the_relation_and_no_account() {
        people(linked("p1", "Ada W", 214), named("p2", "Cleo", 3))
        photosOf("p1", "a")
        showPerson(fake.library())
        waitFor { !none("Ada · Your daughter · No account") }
        rule.onNodeWithText("214 photos").assertExists()
    }

    @Test
    fun a_person_without_a_member_has_no_line_and_the_line_leaves_out_what_is_not_known() {
        people(linked("p1", "Ada W", 214, account = true, relation = null, gender = null), named("p2", "Cleo", 3))
        photosOf("p1", "a")
        photosOf("p2", "b")
        var shown by mutableStateOf("p1")
        val library = fake.library()
        rule.setContent { FotelaTheme { PersonScreen(library, shown, { _, _ -> }, {}, imageLoader = loader) } }
        waitFor { !none("Ada") }
        assertTrue(none("No account", substring = true))
        assertTrue(none("Your", substring = true))
        rule.runOnIdle { shown = "p2" }
        waitFor { !none("Cleo") }
        assertTrue(none(" · ", substring = true))
    }

    @Test
    fun the_menu_opens_who_is_this_with_the_person_shown() {
        people(linked("p1", "Ada W", 214), named("p2", "Cleo", 3))
        photosOf("p1", "a")
        var asked: String? = null
        showPersonWho(fake.library()) { asked = it }
        waitFor { !none("Ada W") }
        rule.onNodeWithContentDescription(context.getString(R.string.more_actions)).performClick()
        rule.onNodeWithText("Who is this?").performClick()
        assertEquals("p1", asked)
    }

    @Test
    fun a_reader_opens_who_is_this_by_pressing_the_line_and_has_no_menu() {
        people(linked("p1", "Ada W", 214))
        photosOf("p1", "a")
        var asked: String? = null
        showPersonWho(fake.library(level = "reader")) { asked = it }
        waitFor { !none("Ada · Your daughter · No account") }
        assertTrue(nobody(context.getString(R.string.more_actions)))
        rule.onNodeWithText("Ada · Your daughter · No account").performClick()
        assertEquals("p1", asked)
    }

    @Test
    fun a_writer_reaches_who_is_this_by_the_menu_and_not_by_the_line() {
        people(linked("p1", "Ada W", 214))
        photosOf("p1", "a")
        var asked: String? = null
        showPersonWho(fake.library()) { asked = it }
        waitFor { !none("Ada · Your daughter · No account") }
        rule.onNodeWithText("Ada · Your daughter · No account").performClick()
        assertEquals(null, asked)
    }

    @Test
    fun after_a_merge_who_is_this_is_asked_for_the_person_kept() {
        people(linked("p1", "Ada W", 214), named("p2", "Cleo", 4))
        photosOf("p1", "a")
        photosOf("p2", "x")
        var asked: String? = null
        showPersonWho(fake.library()) { asked = it }
        waitFor { !none("Ada W") }
        menu("Merge into…")
        rule.onNodeWithText("Cleo").performClick()
        rule.onNodeWithText(context.getString(R.string.person_merge_action)).performClick()
        waitFor { fake.changes.isNotEmpty() }
        waitFor { none("Merge Ada W into…") }
        waitFor { !none("4 photos") }
        menu("Who is this?")
        assertEquals("p2", asked)
    }

    @Test
    fun a_merge_that_failed_is_said_and_the_sheet_stays() {
        people(named("p1", "Beatrix", 1), named("p2", "Cleo", 4))
        photosOf("p1", "a")
        fake.made = 500 to """{"error":"broke","code":"internal"}"""
        showPerson(fake.library())
        waitFor { !none("Beatrix") }
        menu("Merge into…")
        rule.onNodeWithText("Cleo").performClick()
        rule.onNodeWithText(context.getString(R.string.person_merge_action)).performClick()
        waitFor { !none("broke", substring = true) }
        rule.onNodeWithText("Merge Beatrix into…").assertExists()
        assertEquals(1, fake.changes.size)
    }

    @Test
    fun removing_asks_first_and_cancelling_sends_nothing() {
        people(named("p1", "Beatrix", 1))
        photosOf("p1", "a")
        showPerson(fake.library())
        waitFor { !none("Beatrix") }
        menu("Remove person")
        rule.onNodeWithText("Remove Beatrix?").assertExists()
        rule.onNodeWithText("Their photos stay in the library; their faces are no longer named.").assertExists()
        rule.onNodeWithText(context.getString(R.string.cancel)).performClick()
        rule.waitForIdle()
        assertTrue(fake.changes.isEmpty())
        rule.onNodeWithText("Remove Beatrix?").assertDoesNotExist()
    }

    @Test
    fun after_removing_the_screen_goes_back_once_and_reads_nothing_again_and_never_says_the_person_is_gone() {
        people(named("p1", "Beatrix", 1))
        photosOf("p1", "a")
        var back = 0
        var library by mutableStateOf<Library?>(null)
        var round = 0
        fun made(): Library = fake.library(round = round) {
            // The server no longer lists the person once the change went through.
            people()
            round++
            library = made()
        }
        library = made()
        rule.setContent { FotelaTheme { PersonScreen(library!!, "p1", { _, _ -> }, { back++ }, imageLoader = loader) } }
        waitFor { !none("Beatrix") }
        val before = reads(PEOPLE)
        menu("Remove person")
        rule.onNodeWithText("Remove").performClick()
        waitFor { back > 0 }
        waitFor { round > 0 }
        rule.waitForIdle()
        Thread.sleep(500)
        assertEquals(1, back)
        assertEquals("the person is not read again", before, reads(PEOPLE))
        assertTrue(none("This person is no longer there."))
        assertEquals(1, fake.changes.size)
        assertEquals("p1", argsOfLast().getString("person_id"))
    }

    @Test
    fun a_removal_that_failed_is_said_and_the_person_is_still_shown() {
        people(named("p1", "Beatrix", 1))
        photosOf("p1", "a")
        fake.made = 500 to """{"error":"broke","code":"internal"}"""
        var back = 0
        showPerson(fake.library(), onBack = { back++ })
        waitFor { !none("Beatrix") }
        menu("Remove person")
        rule.onNodeWithText("Remove").performClick()
        waitFor { !none(context.getString(R.string.person_could_not_remove)) }
        rule.onNodeWithText("broke", substring = true).assertExists()
        assertEquals(0, back)
        rule.onNodeWithText(context.getString(R.string.people_ok)).performClick()
        rule.onNodeWithText("Beatrix").assertExists()
    }

    // Pictures of the screens for a person to look at, in the log (see [capture]). Nothing is checked.
    @Test
    fun the_people_screens_are_written_out_for_looking_at() {
        fake.on(FACES, state(running = true, suggestions = 3, skipped = 1))
        people(
            named("p1", "Beatrix", 12), named("p2", "Cleo", 1), named("p3", "Dov", 3),
            named("p4", "Eleanor Fitzgerald-Montgomery the Third", 40), named("p5", "Ife", 2),
        )
        photosOf("p1", "a", "b", "c", "d", "e")
        val library = fake.library(level = "writer")
        var dark by mutableStateOf(false)
        var scale by mutableFloatStateOf(1f)
        var shownPerson by mutableStateOf(false)
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, scale)) {
                FotelaTheme(isDark = dark) {
                    if (shownPerson) PersonScreen(library, "p1", { _, _ -> }, {}, imageLoader = loader)
                    else PeopleScreen(library, {}, {}, {}, imageLoader = loader)
                }
            }
        }
        waitFor { !nobody("Beatrix, 12 photos") }
        capture("people-finding-light")
        rule.runOnIdle { dark = true }
        capture("people-finding-dark")
        rule.runOnIdle { dark = false; scale = 2f }
        capture("people-font-2")
        rule.runOnIdle { scale = 1f }

        fake.on(FACES, state(suggestions = 3, skipped = 1))
        rule.runOnIdle { dark = false }
        rule.runOnIdle { shownPerson = true }
        waitFor { !none("12 photos") && !nobody("Photo", true) }
        capture("person-light")
        rule.runOnIdle { dark = true }
        capture("person-dark")
        rule.runOnIdle { dark = false; scale = 2f }
        capture("person-font-2")
        rule.runOnIdle { scale = 1f }
        rule.onNodeWithContentDescription(context.getString(R.string.more_actions)).performClick()
        capture("menu-light")
        rule.onNodeWithText("Rename").performClick()
        capture("renaming-light", rule.onNode(isDialog()))
        rule.runOnIdle { dark = true }
        capture("renaming-dark", rule.onNode(isDialog()))
        rule.onNodeWithText(context.getString(R.string.cancel)).performClick()
        rule.runOnIdle { dark = false }
        menu("Merge into…")
        capture("merging-picking-light", rule.onNode(isDialog()))
        rule.onNodeWithText("Cleo").performClick()
        capture("merging-asking-light", rule.onNode(isDialog()))
        rule.runOnIdle { dark = true }
        capture("merging-asking-dark", rule.onNode(isDialog()))
        rule.onNodeWithText(context.getString(R.string.cancel)).performClick()
        capture("merging-picking-dark", rule.onNode(isDialog()))
    }

    @Test
    fun the_screens_of_nobody_named_and_of_removing_are_written_out_for_looking_at() {
        people(named("p1", "Beatrix", 12))
        photosOf("p1", "a", "b")
        fake.on(FACES, state())
        val library = fake.library(level = "writer")
        var dark by mutableStateOf(false)
        rule.setContent { FotelaTheme(isDark = dark) { PersonScreen(library, "p1", { _, _ -> }, {}, imageLoader = loader) } }
        waitFor { !none("Beatrix") }
        menu("Remove person")
        capture("removing-light", rule.onNode(isDialog()))
        rule.runOnIdle { dark = true }
        capture("removing-dark", rule.onNode(isDialog()))
    }

    @Test
    fun the_screen_of_nobody_yet_is_written_out_for_looking_at() {
        fake.on(FACES, state(groups = 2))
        people()
        var dark by mutableStateOf(false)
        val library = fake.library(level = "writer")
        rule.setContent { FotelaTheme(isDark = dark) { PeopleScreen(library, {}, {}, {}, imageLoader = loader) } }
        waitFor { !none("No one is named yet") }
        capture("nobody-light")
        rule.runOnIdle { dark = true }
        capture("nobody-dark")
    }

    /** `PeopleShot: <name> <piece> <of> <base64>`, as the trash's test writes its pictures. */
    private fun capture(name: String, of: SemanticsNodeInteraction? = null) {
        rule.waitForIdle()
        val full = (of ?: rule.onRoot()).captureToImage().asAndroidBitmap()
        val half = Bitmap.createScaledBitmap(full, full.width / 2, full.height / 2, true)
        val bytes = ByteArrayOutputStream().also { half.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        val pieces = Base64.encodeToString(bytes, Base64.NO_WRAP).chunked(PIECE)
        pieces.forEachIndexed { n, piece -> Log.i(SHOT_TAG, "$name ${n + 1} ${pieces.size} $piece") }
    }

    private companion object {
        const val FACES = "/api/v1/libraries/family/faces"
        const val PEOPLE = "/api/v1/libraries/family/people"
        const val ASSETS = "/api/v1/libraries/family/assets"
        const val SHOT_TAG = "PeopleShot"
        const val PIECE = 3000
    }
}
