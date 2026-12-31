package app.fotela.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.Library
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.albums.AlbumsScreen
import app.fotela.android.ui.people.ViewerFaces
import app.fotela.android.ui.viewer.LibraryViewer
import app.fotela.android.ui.viewer.playersOpen
import app.fotela.faces.Outgoing
import app.fotela.library.LibraryClient
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.Answer
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.Face
import uniffi.fotela_app_core.FaceBox
import uniffi.fotela_app_core.LibraryInfo
import uniffi.fotela_app_core.TimelineItem
import uniffi.fotela_app_core.answerChanges

/** Faces where the photos are: the boxes over a photo, the question, the details, and the strip above the albums. */
@RunWith(AndroidJUnit4::class)
class FacesInPlaceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fake = FakeServer()
    private val loader by lazy { fake.images(context) }

    private var round by mutableIntStateOf(0)
    private var closed = 0
    private var tries = 0
    private val people = ArrayList<String>()
    private val sent = java.util.concurrent.CopyOnWriteArrayList<Pair<String, List<Change>>>()
    private val outgoing = MutableStateFlow(Outgoing())
    private val look = InstrumentationRegistry.getArguments().getString("night")

    @Before fun fresh() {
        ViewerFaces.shown = false
    }

    @After fun tidy() {
        if (look != null) shell("cmd uimode night no")
        shell("settings put system font_scale 1.0")
        holds.forEach { it.countDown() }
        fake.close()
    }

    private fun text(id: Int) = context.getString(id)

    private fun until(what: String, condition: () -> Boolean) = try {
        rule.waitUntil(10_000) { condition() }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("never: $what", e)
    }

    private fun has(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun shows(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun described(description: String) = rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

    /** How many boxes are drawn over the photo. */
    private fun boxes(onPage: Int? = null) = rule.onAllNodes(
        SemanticsMatcher("a face's box") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("face-") == true }
            and (if (onPage == null) SemanticsMatcher("anywhere") { true } else hasAnyAncestor(hasTestTag("page-$onPage"))),
    ).fetchSemanticsNodes().size

    private fun item(id: String, aspect: Double = 1.5, mime: String = "image/jpeg", live: Boolean = false) =
        TimelineItem(id, mime, "1", true, aspect, "2026-10-18T18:42:10", "$id.jpg", null, live, false)

    private fun face(x: Int, y: Int, w: Int, h: Int, state: String, person: String? = null, name: String? = null) =
        """{"box":[$x,$y,$w,$h],"state":"$state"""" + (person?.let { ""","person_id":"$it"""" } ?: "") + (name?.let { ""","name":"$it"""" } ?: "") + "}"

    private fun assetJson(id: String, faces: List<String>) =
        """{"id":"$id","mime":"image/jpeg","version":"1","thumb":true,"aspect":1.5,"name":"$id.jpg","favorite":false,"captured":"2026-10-18T18:42:10",""" +
            """"albums":[],"tags":[],"files":[],"faces":[${faces.joinToString(",")}]}"""

    private fun photo(id: String, vararg faces: String) = fake.on("/api/v1/assets/$id", assetJson(id, faces.toList()))

    private fun state(
        enabled: Boolean = true,
        suggestions: Int = 0,
        groups: Int = 0,
        unmatched: Int = 0,
        skipped: Int = 0,
    ) = """{"enabled":$enabled,"model":"m","models":[],"progress":{"done":2,"total":10,"running":false},""" +
        """"counts":{"people":2,"suggestions":$suggestions,"groups":$groups,"few":0,"skipped":$skipped,"unmatched":$unmatched}}"""

    private fun named(id: String, name: String, faces: Int) =
        """{"person_id":"$id","name":"$name","faces":$faces,"cover":{"asset":"c-$id","box":[10,10,200,200]}}"""

    private fun known(vararg each: String) = fake.on(PEOPLE, """{"people":[${each.joinToString(",")}],"more":false}""")

    /** A library that finds faces, with the people [each] named. */
    private fun withFaces(vararg each: String) {
        fake.on(FACES, state())
        known(*each)
    }

    private fun faceOf(asset: String, x: Int, y: Int, w: Int, h: Int) = Face(asset, FaceBox(x.toUShort(), y.toUShort(), w.toUShort(), h.toUShort()))

    private var open by mutableStateOf(true)

    /** The one client of the app: it changes with a login, not with every reading. */
    private val client = LibraryClient(fake.server)
    private val scope = MainScope()

    private fun stable(level: String) = Library(
        client, LibraryInfo("L1", "family", "Family", level, level != "reader", 10uL, 0uL, 0uL), round, scope,
    ) { round++ }

    /** A server answer that waits until the test lets it go; whatever is left is let go at the end. */
    private fun held(): CountDownLatch = CountDownLatch(1).also { holds += it }

    private val holds = ArrayList<CountDownLatch>()

    private fun content(items: List<TimelineItem>, start: String, level: String): @androidx.compose.runtime.Composable () -> Unit = {
        FotelaTheme(isDark = true) {
            val library = remember(round) { stable(level) }
            if (open) {
                LibraryViewer(
                    library, items, start, null, loader, onAlbum = {}, onClose = { closed++ }, onPerson = { people += it },
                    sendAnswers = { slug, changes -> sent += slug to changes }, outgoing = outgoing, tryAgain = { tries++ },
                )
            }
        }
    }

    private fun show(items: List<TimelineItem>, start: String = items.first().id, level: String = "owner") {
        look?.let {
            shell("cmd uimode night $it")
            Thread.sleep(2000)
            rule.waitForIdle()
        }
        rule.setContent(content(items, start, level))
    }

    private fun showFaces() {
        until("the faces button") { described(text(R.string.faces_show)) }
        rule.onNodeWithContentDescription(text(R.string.faces_show)).performClick()
    }

    private fun page(at: Int) = rule.onNodeWithTag("page-$at")

    /** Where a picture of this shape lies when fitted into the page, in the root's pixels. */
    private fun fitted(of: Int, aspect: Float): Rect {
        val bounds = page(of).fetchSemanticsNode().boundsInRoot
        val width = if (aspect > bounds.width / bounds.height) bounds.width else bounds.height * aspect
        val height = width / aspect
        return Rect(
            bounds.left + (bounds.width - width) / 2, bounds.top + (bounds.height - height) / 2,
            bounds.left + (bounds.width + width) / 2, bounds.top + (bounds.height + height) / 2,
        )
    }

    private fun turnToNext() = page(0).performTouchInput { swipeLeft() }

    /** The question about a face nobody has named: it has the field for a name. */
    private fun asksWho() = rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()

    /** Presses the button the face's box is, the way TalkBack does. */
    private fun ask(x: Int, y: Int) {
        until("the box at $x,$y asks") { has("ask-$x-$y") }
        rule.onNodeWithTag("ask-$x-$y").performClick()
    }

    private fun answerChangesOf(answer: Answer) = answerChanges(answer)

    // ---- the button and the boxes

    @Test
    fun a_photo_with_faces_has_the_button_and_one_without_has_none_and_the_boxes_are_there_only_after_the_press() {
        withFaces()
        photo("a", face(1000, 1000, 2000, 2000, "unknown"))
        photo("b")
        show(listOf(item("a"), item("b")))
        until("the button") { described(text(R.string.faces_show)) }
        assertEquals("boxes before the press", 0, boxes())
        showFaces()
        until("the box") { boxes() == 1 }
        assertTrue(described(text(R.string.faces_hide)))
        turnToNext()
        until("the next photo") { has("heart-b") && !described(text(R.string.faces_hide)) }
        assertFalse(described(text(R.string.faces_show)))
        assertEquals(0, boxes())
    }

    @Test
    fun the_boxes_are_still_there_in_a_viewer_opened_afterwards() {
        withFaces()
        photo("a", face(1000, 1000, 2000, 2000, "unknown"))
        show(listOf(item("a")))
        showFaces()
        until("the box") { boxes() == 1 }
        rule.runOnIdle { open = false }
        until("the viewer gone") { !has("heart-a") }
        rule.runOnIdle { open = true }
        until("the box again") { boxes() == 1 }
        assertTrue(described(text(R.string.faces_hide)))
    }

    private fun boxStandsWhereItsFaceIs(aspect: Double) {
        withFaces()
        photo("a", face(2000, 3000, 3000, 2000, "unknown"), face(6500, 500, 1000, 1500, "assigned", "p1", "Beatrix"))
        show(listOf(item("a", aspect)))
        showFaces()
        until("both boxes") { boxes() == 2 }
        rule.waitForIdle()
        val picture = fitted(0, aspect.toFloat())
        val tolerance = context.resources.displayMetrics.density
        for ((x, y, w, h) in listOf(listOf(2000, 3000, 3000, 2000), listOf(6500, 500, 1000, 1500))) {
            val expected = Rect(
                picture.left + picture.width * x / 10000f, picture.top + picture.height * y / 10000f,
                picture.left + picture.width * (x + w) / 10000f, picture.top + picture.height * (y + h) / 10000f,
            )
            val actual = rule.onNodeWithTag("face-$x-$y").fetchSemanticsNode().boundsInRoot
            for ((name, want, got) in listOf(
                Triple("left", expected.left, actual.left), Triple("top", expected.top, actual.top),
                Triple("right", expected.right, actual.right), Triple("bottom", expected.bottom, actual.bottom),
            )) {
                assertEquals("$name of the box at $x,$y for a picture of $aspect", want, got, tolerance)
            }
        }
    }

    @Test
    fun a_box_stands_where_its_face_is_in_a_picture_wider_than_the_page() = boxStandsWhereItsFaceIs(1.5)

    @Test
    fun a_box_stands_where_its_face_is_in_a_picture_taller_than_the_page() = boxStandsWhereItsFaceIs(0.6)

    @Test
    fun the_boxes_are_in_the_three_looks_and_a_name_is_said_under_each() {
        withFaces()
        photo(
            "a", face(1000, 1000, 2000, 2000, "assigned", "p1", "Beatrix"), face(4000, 1000, 2000, 2000, "suggested", "p2", "Cleo"),
            face(7000, 1000, 2000, 2000, "unknown"),
        )
        show(listOf(item("a")))
        showFaces()
        until("three boxes") { boxes() == 3 }
        rule.onNodeWithText("Beatrix").assertIsDisplayed()
        rule.onNodeWithText("Cleo?").assertIsDisplayed()
        rule.onNodeWithText(text(R.string.who_is_this)).assertIsDisplayed()
        // Named is no button; the other two are, and say so.
        assertFalse(has("ask-1000-1000"))
        rule.onNodeWithContentDescription("Is this Cleo?").assertExists()
        rule.onNodeWithContentDescription(text(R.string.face_name_this)).assertExists()
    }

    @Test
    fun a_box_that_asks_is_at_least_48_dp_each_way() {
        withFaces()
        photo("a", face(1000, 1000, 100, 100, "unknown"))
        show(listOf(item("a")))
        showFaces()
        until("the box") { has("ask-1000-1000") }
        val bounds = rule.onNodeWithTag("ask-1000-1000").getBoundsInRoot()
        assertTrue("${bounds.width} wide", bounds.width.value >= 47.99f)
        assertTrue("${bounds.height} high", bounds.height.value >= 47.99f)
    }

    @Test
    fun zoomed_in_the_boxes_are_gone_and_back_when_the_picture_fits_again() {
        withFaces()
        photo("a", face(1000, 1000, 2000, 2000, "unknown"))
        show(listOf(item("a")))
        showFaces()
        until("the box") { boxes() == 1 }
        page(0).performTouchInput { doubleClick(Offset(width * 0.8f, height * 0.8f)) }
        until("the box gone") { boxes() == 0 }
        page(0).performTouchInput { doubleClick(Offset(width * 0.8f, height * 0.8f)) }
        until("the box back") { boxes() == 1 }
    }

    @Test
    fun a_pinch_that_begins_on_a_box_zooms_and_a_swipe_that_begins_on_it_turns_the_page() {
        withFaces()
        photo("a", face(6500, 1000, 2000, 2000, "unknown"))
        photo("b")
        show(listOf(item("a"), item("b")))
        showFaces()
        until("the box") { boxes() == 1 }
        val centre = rule.onNodeWithTag("ask-6500-1000").fetchSemanticsNode().boundsInRoot.center
        val origin = page(0).fetchSemanticsNode().boundsInRoot.topLeft
        val at = centre - origin
        page(0).performTouchInput { pinch(at - Offset(10f, 0f), at - Offset(150f, 0f), at + Offset(10f, 0f), at + Offset(150f, 0f)) }
        until("zoomed") { boxes() == 0 }
        page(0).performTouchInput { doubleClick() }
        until("fits again") { boxes() == 1 }
        page(0).performTouchInput { swipe(at, Offset(width * 0.1f, at.y)) }
        until("the next photo") { has("heart-b") && !has("heart-a") }
        assertEquals(0, sent.size)
        assertFalse("a swipe was taken for a question", asksWho())
    }

    @Test
    fun a_tap_on_a_box_asks_and_leaves_the_bars_and_one_beside_it_hides_them() {
        withFaces()
        photo("a", face(1000, 1000, 2000, 2000, "unknown"))
        show(listOf(item("a", aspect = 0.6)))
        showFaces()
        until("the box") { boxes() == 1 }
        val origin = page(0).fetchSemanticsNode().boundsInRoot.topLeft
        val inside = rule.onNodeWithTag("ask-1000-1000").fetchSemanticsNode().boundsInRoot.center - origin
        page(0).performTouchInput { click(inside) }
        until("the question") { asksWho() }
        assertTrue("the bars stay", has("heart-a"))
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        until("the question gone") { !asksWho() }
        rule.waitForIdle()
        assertTrue("the bars stay", has("heart-a"))
        // Beside every box.
        page(0).performTouchInput { click(Offset(width * 0.9f, height * 0.9f)) }
        until("the bars hidden") { !has("heart-a") }
    }

    /** Holds the face at 1000,1000 of the photo [item] until [then] is so, and lifts. */
    private fun holdTheFace(item: TimelineItem, then: () -> Unit) {
        withFaces()
        photo(item.id, face(1000, 1000, 2000, 2000, "unknown"))
        show(listOf(item))
        showFaces()
        until("the box") { boxes() == 1 }
        val at = rule.onNodeWithTag("ask-1000-1000").fetchSemanticsNode().boundsInRoot.center - page(0).fetchSemanticsNode().boundsInRoot.topLeft
        page(0).performTouchInput {
            down(at)
            move(viewConfiguration.longPressTimeoutMillis + 100)
        }
        then()
        page(0).performTouchInput { up() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertTrue("the bars stay", has("heart-${item.id}"))
    }

    @Test
    fun a_live_photo_held_on_a_face_plays_and_does_not_ask_who_it_is() {
        fake.onVideo("/o/p", query = "live_video")
        holdTheFace(item("p", live = true)) { until("it plays") { playersOpen.get() == 1 } }
        assertFalse("the lifting asked", asksWho())
        until("the box back") { boxes() == 1 }
        assertEquals(0, playersOpen.get())
    }

    @Test
    fun a_live_photo_held_on_a_face_does_not_ask_either_when_its_video_is_over_before_the_finger_lifts() {
        fake.on("/o/p", query = "live_video") { MockResponse(200, body = "not a video") }
        holdTheFace(item("p", live = true)) { until("it is over") { shows(text(R.string.library_viewer_cannot_play)) && boxes() == 1 } }
        assertFalse("the lifting asked", asksWho())
        // The next press is a new one.
        ask(1000, 1000)
        until("the question") { asksWho() }
    }

    @Test
    fun a_face_on_a_photo_that_is_not_live_is_asked_about_however_long_it_was_pressed() {
        holdTheFace(item("a")) { rule.waitForIdle() }
        until("the question") { asksWho() }
    }

    // ---- which photo's faces

    @Test
    fun after_a_swipe_the_faces_are_the_next_photos_and_nothing_of_the_last_is_drawn_while_they_come() {
        withFaces()
        photo("a", face(1000, 1000, 2000, 2000, "unknown"))
        val slow = held()
        fake.on("/api/v1/assets/b") {
            slow.await(15, TimeUnit.SECONDS)
            MockResponse(200, body = assetJson("b", listOf(face(5000, 5000, 2000, 2000, "assigned", "p1", "Beatrix"))))
        }
        show(listOf(item("a"), item("b")))
        showFaces()
        until("the first photo's box") { has("face-1000-1000") }
        turnToNext()
        until("the next photo") { has("heart-b") && !has("heart-a") }
        rule.waitForIdle()
        assertEquals("the last photo's faces are over this one", 0, boxes(onPage = 1))
        slow.countDown()
        until("the next photo's own") { has("face-5000-5000") }
        assertFalse(has("face-1000-1000"))
    }

    @Test
    fun the_faces_of_a_slow_answer_for_the_photo_before_are_not_drawn() {
        withFaces()
        val slow = held()
        fake.on("/api/v1/assets/a") {
            slow.await(15, TimeUnit.SECONDS)
            MockResponse(200, body = assetJson("a", listOf(face(1000, 1000, 2000, 2000, "unknown"))))
        }
        photo("b", face(5000, 5000, 2000, 2000, "assigned", "p1", "Beatrix"))
        ViewerFaces.shown = true
        show(listOf(item("a"), item("b")))
        until("the first photo") { has("heart-a") }
        turnToNext()
        until("the next photo's box") { has("face-5000-5000") }
        slow.countDown()
        rule.waitForIdle()
        Thread.sleep(500)
        rule.waitForIdle()
        assertFalse("the photo before's box is over this one", has("face-1000-1000"))
        assertEquals(1, boxes())
    }

    @Test
    fun a_reading_that_began_before_an_answer_does_not_bring_the_old_box_back() {
        withFaces()
        photo("a", face(1000, 1000, 2000, 2000, "unknown"), face(5000, 5000, 2000, 2000, "assigned", "p1", "Beatrix"))
        show(listOf(item("a")))
        showFaces()
        until("both boxes") { boxes() == 2 }
        val slow = held()
        fake.on("/api/v1/assets/a") {
            slow.await(15, TimeUnit.SECONDS)
            MockResponse(200, body = assetJson("a", listOf(face(1000, 1000, 2000, 2000, "unknown"), face(5000, 5000, 2000, 2000, "assigned", "p1", "Beatrix"))))
        }
        val before = fake.asked.count { it.startsWith("GET /api/v1/assets/a") }
        rule.runOnIdle { round++ }
        until("the reading is on its way") { fake.asked.count { it.startsWith("GET /api/v1/assets/a") } > before }
        ask(1000, 1000)
        until("the question") { shows(text(R.string.face_not_a_face)) }
        rule.onNodeWithText(text(R.string.face_not_a_face)).performClick()
        until("the box gone at once") { !has("face-1000-1000") }
        slow.countDown()
        Thread.sleep(500)
        rule.waitForIdle()
        assertFalse("the old box came back", has("face-1000-1000"))
        assertTrue(has("face-5000-5000"))
    }

    @Test
    fun a_second_reading_that_fails_leaves_what_the_first_found() {
        withFaces()
        photo("a", face(1000, 1000, 2000, 2000, "unknown"))
        show(listOf(item("a")))
        showFaces()
        until("the box") { boxes() == 1 }
        fake.on("/api/v1/assets/a", "no", status = 500)
        val before = fake.asked.count { it.startsWith("GET /api/v1/assets/a") }
        rule.runOnIdle { round++ }
        until("the reading failed") { fake.asked.count { it.startsWith("GET /api/v1/assets/a") } > before }
        rule.waitForIdle()
        assertEquals(1, boxes())
    }

    // ---- the question and its answers

    private fun suggestedAndUnknown() {
        withFaces(named("p9", "Dov", 3))
        photo("a", face(1000, 1000, 2000, 2000, "suggested", "p1", "Beatrix"), face(6000, 1000, 2000, 2000, "unknown"))
    }

    private val suggestedFace = faceOf("a", 1000, 1000, 2000, 2000)
    private val unknownFace = faceOf("a", 6000, 1000, 2000, 2000)

    @Test
    fun yes_sends_what_the_core_says_for_it_and_the_box_is_named_at_once() {
        suggestedAndUnknown()
        show(listOf(item("a")))
        showFaces()
        ask(1000, 1000)
        until("the question") { shows("Is this Beatrix?") }
        rule.onNodeWithText(text(R.string.face_answer_yes)).performClick()
        until("the box is named") { !has("ask-1000-1000") && shows("Beatrix") }
        assertEquals(listOf("family" to answerChangesOf(Answer.Yes("p1", listOf(suggestedFace)))), sent.toList())
        until("the question closed") { !shows("Is this Beatrix?") }
    }

    @Test
    fun no_sends_what_the_core_says_for_it_and_the_box_asks_who_it_is() {
        suggestedAndUnknown()
        show(listOf(item("a")))
        showFaces()
        ask(1000, 1000)
        until("the question") { shows("Is this Beatrix?") }
        rule.onNodeWithText(text(R.string.face_answer_no)).performClick()
        until("the box asks who") { described(text(R.string.face_name_this)) && !described("Is this Beatrix?") }
        assertEquals(listOf("family" to answerChangesOf(Answer.No("p1", listOf(suggestedFace)))), sent.toList())
    }

    @Test
    fun a_known_name_is_sent_with_the_person_it_means() {
        suggestedAndUnknown()
        show(listOf(item("a")))
        showFaces()
        ask(6000, 1000)
        until("the question") { asksWho() }
        rule.onNode(hasSetTextAction()).performTextInput("Do")
        until("the person offered") { shows("Dov") }
        rule.onNodeWithText("Dov").performClick()
        until("the box is named") { !has("ask-6000-1000") && shows("Dov") }
        assertEquals(listOf("family" to answerChangesOf(Answer.Name("p9", "Dov", false, listOf(unknownFace)))), sent.toList())
    }

    @Test
    fun a_new_name_makes_the_person_before_it_gives_them_the_face() {
        suggestedAndUnknown()
        show(listOf(item("a")))
        showFaces()
        ask(6000, 1000)
        until("the field") { asksWho() }
        rule.onNode(hasSetTextAction()).performTextInput("Edda")
        until("a new person offered") { shows(context.getString(R.string.new_person, "Edda")) }
        rule.onNodeWithText(context.getString(R.string.new_person, "Edda")).performClick()
        until("the box is named") { !has("ask-6000-1000") && shows("Edda") }
        assertEquals(1, sent.size)
        val made = sent[0].second.first() as Change.PersonCreate
        assertEquals("Edda", made.name)
        assertEquals(answerChangesOf(Answer.Name(made.personId, "Edda", true, listOf(unknownFace))), sent[0].second)
        assertEquals(2, sent[0].second.size)
    }

    @Test
    fun not_a_face_sends_what_the_core_says_for_it_and_the_box_goes() {
        suggestedAndUnknown()
        show(listOf(item("a")))
        showFaces()
        ask(6000, 1000)
        until("the button") { shows(text(R.string.face_not_a_face)) }
        rule.onNodeWithText(text(R.string.face_not_a_face)).performClick()
        until("the box gone") { !has("face-6000-1000") }
        assertEquals(listOf("family" to answerChangesOf(Answer.NotFace(listOf(unknownFace)))), sent.toList())
        assertTrue(has("face-1000-1000"))
    }

    @Test
    fun two_presses_before_the_screen_is_drawn_again_give_one_answer() {
        suggestedAndUnknown()
        show(listOf(item("a")))
        showFaces()
        ask(1000, 1000)
        until("the question") { shows("Is this Beatrix?") }
        rule.runOnUiThread {
            val press = rule.onNodeWithText(text(R.string.face_answer_no)).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
            repeat(2) { press() }
        }
        rule.waitForIdle()
        assertEquals(1, sent.size)
    }

    @Test
    fun a_swipe_closes_the_question() {
        suggestedAndUnknown()
        photo("b")
        show(listOf(item("a"), item("b")))
        showFaces()
        ask(1000, 1000)
        until("the question") { shows("Is this Beatrix?") }
        turnToNext()
        until("the question closed") { !shows("Is this Beatrix?") }
        until("the next photo") { has("heart-b") }
        assertEquals(0, sent.size)
    }

    @Test
    fun turning_the_phone_keeps_the_question_with_what_was_typed() {
        suggestedAndUnknown()
        val restoration = StateRestorationTester(rule)
        restoration.setContent(content(listOf(item("a")), "a", "owner"))
        showFaces()
        ask(6000, 1000)
        until("the field") { asksWho() }
        rule.onNode(hasSetTextAction()).performTextInput("Cle")
        restoration.emulateSavedInstanceStateRestore()
        until("the question again") { asksWho() }
        assertEquals("Cle", rule.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        assertTrue(shows(text(R.string.who_is_this)))
    }

    // ---- who may do what

    @Test
    fun a_reader_sees_the_named_faces_only_and_none_is_a_button() {
        withFaces()
        photo(
            "a", face(1000, 1000, 2000, 2000, "assigned", "p1", "Beatrix"), face(4000, 1000, 2000, 2000, "suggested", "p2", "Cleo"),
            face(7000, 1000, 2000, 2000, "unknown"),
        )
        show(listOf(item("a")), level = "reader")
        showFaces()
        until("the box") { boxes() == 1 }
        rule.onNodeWithText("Beatrix").assertIsDisplayed()
        assertEquals(0, rule.onAllNodes(SemanticsMatcher("a button") { it.config.getOrNull(SemanticsProperties.Role) != null && it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("ask-") == true }).fetchSemanticsNodes().size)
        // Where a suggested face is for a writer.
        val picture = fitted(0, 1.5f)
        val origin = page(0).fetchSemanticsNode().boundsInRoot.topLeft
        val on = Offset(picture.left + picture.width * 0.5f, picture.top + picture.height * 0.2f) - origin
        page(0).performTouchInput { click(on) }
        rule.waitForIdle()
        assertFalse(asksWho())
        assertFalse(shows("Is this Cleo?"))
    }

    @Test
    fun a_photo_of_a_library_without_faces_asks_for_the_state_once_and_for_nothing_else() {
        fake.on(FACES, state(enabled = false))
        photo("a", face(1000, 1000, 2000, 2000, "unknown"))
        photo("b")
        show(listOf(item("a"), item("b")))
        until("the photo") { has("heart-a") }
        // Turned away from before the answer is read, the photo leaves the question to the next one.
        until("the state was asked for") { fake.asked.isNotEmpty() }
        Thread.sleep(500)
        turnToNext()
        until("the next photo") { has("heart-b") }
        rule.waitForIdle()
        Thread.sleep(500)
        assertFalse(described(text(R.string.faces_show)))
        assertEquals(listOf("GET /api/v1/libraries/family/faces"), fake.asked.toList())
    }

    // ---- not saved

    @Test
    fun answers_that_were_not_saved_are_said_over_the_photo_also_with_the_bars_away() {
        withFaces()
        photo("a", face(1000, 1000, 2000, 2000, "unknown"))
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        outgoing.value = Outgoing(waiting = 2, stopped = IOException("gone"))
        until("the words") { shows("2 answers are not saved yet.") }
        page(0).performTouchInput { click(Offset(width * 0.9f, height * 0.9f)) }
        until("the bars away") { !has("heart-a") }
        assertTrue(shows("2 answers are not saved yet."))
        rule.onNodeWithText(text(R.string.try_again)).performClick()
        assertEquals(1, tries)
    }

    // ---- the details

    @Test
    fun the_details_list_the_named_people_and_pressing_one_opens_the_person() {
        withFaces()
        photo(
            "a", face(1000, 1000, 2000, 2000, "assigned", "p1", "Beatrix"), face(4000, 1000, 2000, 2000, "unknown"),
            face(7000, 1000, 2000, 2000, "suggested", "p2", "Cleo"),
        )
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        rule.onNodeWithText(text(R.string.viewer_details)).performClick()
        until("the people") { shows(text(R.string.people)) && shows("Beatrix") }
        assertFalse("a suggestion is not a person", shows("Cleo"))
        assertEquals(1, rule.onAllNodesWithText("Beatrix").fetchSemanticsNodes().size)
        rule.onNodeWithText("Beatrix").performClick()
        until("the person") { people == listOf("p1") }
        until("the viewer closed") { closed > 0 }
    }

    @Test
    fun the_details_of_a_photo_nobody_is_named_on_have_no_people_group() {
        withFaces()
        photo("a", face(4000, 1000, 2000, 2000, "unknown"))
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        rule.onNodeWithText(text(R.string.viewer_details)).performClick()
        until("the details") { shows(text(R.string.library_details_title)) }
        until("read") { shows(text(R.string.timeline_no_date)) || shows("a.jpg") }
        assertFalse(shows(text(R.string.people)))
    }

    // ---- above the albums

    private fun albumJson(id: String, title: String) = """{"album_id":"$id","title":"$title","count":3}"""

    private fun albums(vararg titles: String) {
        fake.on("/api/v1/libraries/family/albums", """{"albums":[${titles.mapIndexed { n, t -> albumJson("A$n", t) }.joinToString(",")}]}""")
        fake.on("/api/v1/libraries/family/assets/ids", """{"ids":[]}""")
        fake.on("/api/v1/libraries/family/assets", FakeServer.page())
    }

    private fun showAlbums(
        level: String = "owner",
        onPeople: () -> Unit = {},
        onPerson: (String) -> Unit = {},
        onReview: () -> Unit = {},
    ) {
        look?.let {
            shell("cmd uimode night $it")
            Thread.sleep(2000)
            rule.waitForIdle()
        }
        rule.setContent {
            FotelaTheme(isDark = look?.let { it == "yes" } ?: false) {
                Box(Modifier.fillMaxSize()) {
                    val library: Library = remember { stable(level) }
                    AlbumsScreen(library, {}, {}, {}, loader, onPeople, onPerson, onReview)
                }
            }
        }
    }

    private fun lefts(vararg names: String) = names.map { rule.onNodeWithText(it).getBoundsInRoot().left.value }

    @Test
    fun the_strip_has_the_first_four_in_the_servers_order_the_open_questions_and_the_ways_in() {
        fake.on(FACES, state(suggestions = 2, groups = 1, unmatched = 1, skipped = 5))
        known(named("p2", "Cleo", 9), named("p1", "Beatrix", 7), named("p3", "Dov", 5), named("p4", "Edda", 3), named("p5", "Fenn", 1))
        albums("Trip")
        val opened = ArrayList<String>()
        var peoplePressed = 0
        var reviewed = 0
        showAlbums(onPeople = { peoplePressed++ }, onPerson = { opened += it }, onReview = { reviewed++ })
        until("the strip") { shows("Cleo") }
        until("the albums") { shows("Trip") }
        assertTrue(lefts("Cleo", "Beatrix", "Dov", "Edda").zipWithNext().all { (a, b) -> a < b })
        assertFalse("a fifth person", shows("Fenn"))
        assertTrue("above the albums", rule.onNodeWithText(text(R.string.people)).getBoundsInRoot().bottom <= rule.onNodeWithText("Trip").getBoundsInRoot().top)
        rule.onNodeWithContentDescription("Review faces, 4 questions").assertExists()
        rule.onNodeWithContentDescription("Review faces, 4 questions").performClick()
        assertEquals(1, reviewed)
        rule.onNodeWithText(text(R.string.people)).performClick()
        assertEquals(1, peoplePressed)
        rule.onNodeWithText("Dov").performClick()
        assertEquals(listOf("p3"), opened)
    }

    @Test
    fun with_only_skipped_questions_the_chip_says_no_number() {
        fake.on(FACES, state(skipped = 3))
        known(named("p1", "Beatrix", 7))
        albums("Trip")
        showAlbums()
        until("the strip") { shows("Beatrix") }
        rule.onNodeWithContentDescription(text(R.string.review_faces)).assertExists()
    }

    @Test
    fun a_reader_has_the_strip_without_review() {
        fake.on(FACES, state(suggestions = 2))
        known(named("p1", "Beatrix", 7))
        albums("Trip")
        showAlbums(level = "reader")
        until("the strip") { shows("Beatrix") }
        assertFalse(described(text(R.string.review_faces)))
        assertFalse(described("Review faces, 2 questions"))
        assertFalse(shows(text(R.string.people_strip_review)))
    }

    @Test
    fun a_library_without_faces_has_no_strip() {
        fake.on(FACES, state(enabled = false))
        albums("Trip")
        showAlbums()
        until("the albums") { shows("Trip") }
        rule.waitForIdle()
        assertFalse(shows(text(R.string.people)))
    }

    @Test
    fun the_albums_are_there_when_the_strip_cannot_be_read() {
        fake.on(FACES, "no", status = 500)
        albums("Trip")
        showAlbums()
        until("the albums") { shows("Trip") }
        rule.waitForIdle()
        assertFalse(shows(text(R.string.people)))
        assertFalse(shows(text(R.string.try_again)))
    }

    @Test
    fun the_strip_stands_above_the_words_when_there_are_no_albums_yet() {
        fake.on(FACES, state())
        known(named("p1", "Beatrix", 7))
        albums()
        showAlbums()
        until("the strip") { shows("Beatrix") }
        until("the words") { shows(text(R.string.albums_empty_title)) }
        assertTrue(rule.onNodeWithText(text(R.string.people)).getBoundsInRoot().bottom <= rule.onNodeWithText(text(R.string.albums_empty_title)).getBoundsInRoot().top)
    }

    @Test
    fun a_strip_that_comes_late_is_seen_by_a_list_that_stands_at_its_top() {
        val slow = held()
        fake.on(FACES) {
            slow.await(15, TimeUnit.SECONDS)
            MockResponse(200, body = state())
        }
        known(named("p1", "Beatrix", 7))
        albums(*Array(12) { "Album $it" })
        showAlbums()
        until("the albums") { shows("Album 0") }
        slow.countDown()
        until("the strip") { shows("Beatrix") }
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.people)).assertIsDisplayed()
    }

    // ---- the screens, as pictures for a person to look at: written to /data/local/tmp/shots-13

    private fun shell(command: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).use { java.io.FileInputStream(it.fileDescriptor).readBytes() }
    }

    private fun shoot(name: String) {
        rule.waitForIdle()
        Thread.sleep(1500)
        shell("mkdir -p /data/local/tmp/shots-13")
        shell("screencap -p /data/local/tmp/shots-13/$name-${look?.let { if (it == "yes") "dark" else "light" } ?: "now"}.png")
    }

    private fun withFontScale(scale: Float, then: () -> Unit) {
        shell("settings put system font_scale $scale")
        Thread.sleep(3000)
        rule.waitForIdle()
        then()
    }

    @Test
    fun shots_of_a_photo_with_the_three_boxes_and_of_both_questions() {
        withFaces(named("p9", "Dov", 3), named("p8", "Edda", 2))
        photo(
            "a", face(1500, 2500, 2200, 3200, "assigned", "p1", "Beatrix"), face(4800, 2200, 2200, 3200, "suggested", "p2", "Cleo"),
            face(7400, 3000, 1800, 2600, "unknown"),
        )
        show(listOf(item("a")))
        showFaces()
        until("three boxes") { boxes() == 3 }
        shoot("boxes")
        ask(4800, 2200)
        until("the question") { shows("Is this Cleo?") }
        shoot("question-suggested")
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        until("the question closed") { !shows("Is this Cleo?") }
        ask(7400, 3000)
        until("the field") { asksWho() }
        shoot("question-unknown")
    }

    @Test
    fun shots_of_the_details_with_people() {
        withFaces()
        photo("a", face(1500, 2500, 2200, 3200, "assigned", "p1", "Beatrix"), face(4800, 2200, 2200, 3200, "assigned", "p2", "Cleo"))
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        rule.onNodeWithText(text(R.string.viewer_details)).performClick()
        until("the people") { shows("Beatrix") && shows("Cleo") }
        shoot("details-people")
    }

    @Test
    fun shots_of_the_albums_with_the_strip() {
        fake.on(FACES, state(suggestions = 3, groups = 1))
        known(named("p2", "Cleo", 9), named("p1", "Beatrix", 7), named("p3", "Dov", 5), named("p4", "Edda", 3))
        albums("Trip", "Home", "Garden")
        showAlbums()
        until("the strip") { shows("Cleo") && shows("Trip") }
        shoot("albums-strip")
    }

    @Test
    fun shots_of_the_strip_and_a_question_at_font_scale_two() {
        fake.on(FACES, state(suggestions = 3, groups = 1))
        known(named("p2", "Cleo", 9), named("p1", "Beatrix", 7), named("p3", "Dov", 5), named("p4", "Edda", 3))
        albums("Trip", "Home", "Garden")
        withFontScale(2f) {
            showAlbums()
            until("the strip") { shows("Cleo") && shows("Trip") }
            shoot("albums-strip-scale-2")
        }
    }

    @Test
    fun shots_of_a_question_at_font_scale_two() {
        withFaces(named("p9", "Dov", 3), named("p8", "Edda", 2))
        photo("a", face(4800, 2200, 2200, 3200, "unknown"))
        withFontScale(2f) {
            show(listOf(item("a")))
            showFaces()
            ask(4800, 2200)
            until("the field") { asksWho() }
            shoot("question-scale-2")
        }
    }

    private companion object {
        const val FACES = "/api/v1/libraries/family/faces"
        const val PEOPLE = "/api/v1/libraries/family/people"
    }
}
