package app.fotela.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.Library
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.viewer.LibraryViewer
import app.fotela.android.ui.viewer.playersOpen
import app.fotela.library.LibraryClient
import java.time.LocalDate
import java.time.LocalDateTime
import org.json.JSONObject
import java.util.TimeZone
import kotlinx.coroutines.MainScope
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.LibraryInfo
import uniffi.fotela_app_core.TimelineItem

/** The viewer of a library's photos, and what it changes, against a made-up server. */
@RunWith(AndroidJUnit4::class)
class LibraryViewerTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val zone = TimeZone.getDefault()
    private val server = FakeServer()
    private val client = LibraryClient(server.server)
    private val scope = MainScope()

    private var round by mutableIntStateOf(0)
    private var closed = 0
    private val albumsOpened = ArrayList<String>()

    @After fun tidy() {
        if (InstrumentationRegistry.getArguments().getString("night") != null) shell("cmd uimode night no")
        TimeZone.setDefault(zone)
        server.close()
    }

    private fun item(id: String, captured: String? = "2026-10-18T18:42:10", mime: String = "image/jpeg", favourite: Boolean = false, live: Boolean = false) =
        TimelineItem(id, mime, "1", true, 1.5, captured, "$id.jpg", if (mime.startsWith("video/")) 8000uL else null, live, favourite)

    private val holiday = Album("A1", "Holiday", 3uL, null, false, emptyList(), emptyList(), null, null)

    private fun library(level: String) = Library(
        client, LibraryInfo("L1", "family", "Family", level, level != "reader", 10uL, 0uL, 0uL), round, scope,
    ) { round++ }

    private fun content(items: List<TimelineItem>, start: String, level: String, album: Album?): @androidx.compose.runtime.Composable () -> Unit = {
        FotelaTheme {
            val library = remember(round) { library(level) }
            LibraryViewer(library, items, start, album, server.images(context), onAlbum = { albumsOpened += it }, onClose = { closed++ })
        }
    }

    private fun show(items: List<TimelineItem>, start: String = items.first().id, level: String = "owner", album: Album? = null) {
        // The pictures of a run with the argument `night` are taken with the phone in that mode, which makes the screen again.
        InstrumentationRegistry.getArguments().getString("night")?.let {
            shell("cmd uimode night $it")
            Thread.sleep(2000)
            rule.waitForIdle()
        }
        rule.setContent(content(items, start, level, album))
    }

    private fun until(what: String, condition: () -> Boolean) = try {
        rule.waitUntil(10_000) { condition() }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("never: $what", e)
    }

    private fun has(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun shows(text: String): Boolean = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun string(id: Int) = context.getString(id)

    /** The change asked for, as the server was sent it. */
    private fun sent(at: Int) = JSONObject(server.changes[at])

    private fun assets(change: JSONObject) = change.getJSONObject("args").getJSONArray("assets").let { list -> List(list.length()) { list.getString(it) } }

    private fun isFavourite(id: String, expected: Boolean) = rule.onNodeWithTag("heart-$id").assert(
        SemanticsMatcher("favourite is $expected") {
            it.config.getOrNull(SemanticsProperties.StateDescription) ==
                string(if (expected) R.string.library_viewer_is_favourite else R.string.library_viewer_not_favourite)
        },
    )

    /** The asset the details read: titled, with a camera, a file, albums and two tags. */
    private fun asset(id: String, title: String? = "Old title", offset: Int? = 60, captured: String? = "2026-10-18T18:42:10", albums: String = """["A1","A9"]""") {
        server.on(
            "/api/v1/assets/$id",
            """{"id":"$id","mime":"image/jpeg","version":"1","thumb":true,"aspect":1.5,"name":"$id.jpg","favorite":false,""" +
                (captured?.let { """"captured":"$it",""" } ?: "") + (title?.let { """"title":"$it",""" } ?: "") +
                """"width":6000,"height":4000,"camera_make":"Canon","camera_model":"Canon EOS R5","albums":$albums,"tags":["sea","blue"],""" +
                (offset?.let { """"captured_offset_min":$it,""" } ?: "") +
                """"files":[{"role":"original","mime":"image/jpeg","size":8400000,"content_hash":"h","name":"IMG_0001.jpg"}]}""",
        )
        server.on("/api/v1/libraries/family/albums", """{"albums":[{"album_id":"A1","title":"Holiday","count":3}]}""")
    }

    private fun openDetails() {
        rule.onNodeWithText(string(R.string.viewer_details)).performClick()
    }

    private fun refuse() {
        server.made = 403 to """{"error":"read only","code":"forbidden"}"""
    }

    @Test
    fun the_photo_pressed_is_the_one_shown_and_its_day_and_time_are_its_own_in_any_time_zone() {
        TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"))
        show(listOf(item("a"), item("b", "2026-10-18T18:42:10"), item("c")), start = "b")
        until("the photo's heart") { has("heart-b") }
        assertFalse(has("heart-a"))
        val dates = Dates(context)
        val taken = LocalDateTime.parse("2026-10-18T18:42:10")
        rule.onNodeWithText(dates.day(taken.toLocalDate())).assertExists()
        rule.onNodeWithText(dates.time(taken)).assertExists()
    }

    @Test
    fun a_photo_without_a_date_says_so_and_has_no_second_line() {
        show(listOf(item("a", captured = null)))
        until("the top bar") { shows(string(R.string.timeline_no_date)) }
        assertEquals(1, rule.onAllNodesWithText(string(R.string.timeline_no_date)).fetchSemanticsNodes().size)
    }

    @Test
    fun the_heart_sends_one_change_and_turns() {
        show(listOf(item("a")))
        until("the heart") { has("heart-a") }
        isFavourite("a", false)
        rule.onNodeWithTag("heart-a").performClick()
        until("the change") { server.changes.size == 1 }
        isFavourite("a", true)
        assertEquals("favorite.set", sent(0).getString("op"))
        assertEquals(listOf("a"), assets(sent(0)))
        assertTrue(sent(0).getJSONObject("args").getBoolean("value"))
        rule.waitForIdle()
        assertEquals(1, server.changes.size)
    }

    @Test
    fun a_heart_the_server_refuses_turns_back_and_says_why() {
        refuse()
        show(listOf(item("a")))
        until("the heart") { has("heart-a") }
        rule.onNodeWithTag("heart-a").performClick()
        until("the reason") { shows(context.getString(R.string.server_refused, "read only")) }
        isFavourite("a", false)
        assertEquals(1, server.changes.size)
    }

    private fun trash(id: String) {
        rule.onNodeWithText(string(R.string.library_viewer_trash)).performClick()
        rule.onNodeWithText(string(R.string.library_viewer_trash_yes)).performClick()
        until("the change for $id") { server.changes.size == trashed + 1 }
        assertTrue(server.changes[trashed], sent(trashed).getString("op").contains("trash"))
        assertEquals(listOf(id), assets(sent(trashed)))
        trashed++
    }

    private var trashed = 0

    @Test
    fun a_photo_moved_to_the_trash_is_gone_and_the_next_is_shown_and_the_last_closes_the_viewer() {
        show(listOf(item("a"), item("b"), item("c")), start = "b")
        until("the photo") { has("heart-b") }
        trash("b")
        until("the next photo") { has("heart-c") }
        assertFalse(has("heart-b"))
        trash("c")
        until("the one before") { has("heart-a") }
        assertEquals(0, closed)
        trash("a")
        until("the viewer closes") { closed > 0 }
    }

    @Test
    fun a_photo_moved_to_the_trash_stays_gone_after_the_screen_is_made_again() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent(content(listOf(item("a"), item("b"), item("c")), "b", "owner", null))
        until("the photo") { has("heart-b") }
        trash("b")
        until("the next photo") { has("heart-c") }
        restoration.emulateSavedInstanceStateRestore()
        until("the screen again") { has("heart-c") }
        assertFalse(has("heart-b"))
        rule.onNodeWithTag("page-1").assertExists()
        assertFalse("a third page", has("page-2"))
    }

    @Test
    fun cancelling_the_question_moves_nothing() {
        show(listOf(item("a"), item("b")))
        until("the photo") { has("heart-a") }
        rule.onNodeWithText(string(R.string.library_viewer_trash)).performClick()
        rule.onNodeWithText(string(R.string.library_viewer_trash_title)).assertExists()
        rule.onNodeWithText(string(R.string.cancel)).performClick()
        rule.waitForIdle()
        assertEquals(0, server.changes.size)
        assertTrue(has("heart-a"))
        assertFalse(shows(string(R.string.library_viewer_trash_title)))
    }

    @Test
    fun a_title_is_sent_once() {
        asset("a", title = null)
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        openDetails()
        until("the field") { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).performTextInput("Harbour")
        rule.onNode(hasSetTextAction()).performImeAction()
        until("the change") { server.changes.size == 1 }
        assertEquals("field.set", sent(0).getString("op"))
        assertEquals("title", sent(0).getJSONObject("args").getString("name"))
        assertEquals("Harbour", sent(0).getJSONObject("args").getString("value"))
        rule.waitForIdle()
        // Focus came back and went again with the text unchanged: nothing more is sent.
        rule.onNode(hasSetTextAction()).performClick()
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.waitForIdle()
        assertEquals(1, server.changes.size)
    }

    @Test
    fun an_emptied_title_is_cleared_and_an_unchanged_one_sends_nothing() {
        asset("a", title = "Old title")
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        openDetails()
        until("the title") { shows("Old title") }
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.waitForIdle()
        assertEquals("an unchanged title was sent", 0, server.changes.size)
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNode(hasSetTextAction()).performImeAction()
        until("the change") { server.changes.size == 1 }
        assertEquals("field.clear", sent(0).getString("op"))
        assertEquals("title", sent(0).getJSONObject("args").getString("name"))
    }

    @Test
    fun a_title_the_server_refuses_stays_in_the_field_with_the_reason() {
        asset("a", title = null)
        refuse()
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        openDetails()
        until("the field") { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).performTextInput("Harbour")
        rule.onNode(hasSetTextAction()).performImeAction()
        until("the reason") { shows(context.getString(R.string.server_refused, "read only")) }
        rule.onNodeWithText("Harbour").assertExists()
        assertEquals(1, server.changes.size)
    }

    @Test
    fun a_title_typed_and_then_the_sheet_dismissed_is_sent_once() {
        asset("a", title = null)
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        openDetails()
        until("the field") { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).performTextInput("Harbour")
        // The first press of back may only put the keyboard away.
        repeat(2) {
            if (sheetShown()) {
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                rule.waitForIdle()
            }
        }
        until("the change") { server.changes.size == 1 }
        assertEquals("Harbour", sent(0).getJSONObject("args").getString("value"))
        until("the sheet gone") { !sheetShown() }
        rule.waitForIdle()
        assertEquals(1, server.changes.size)
    }

    @Test
    fun a_title_refused_as_the_sheet_closes_is_said_over_the_photo() {
        asset("a", title = null)
        refuse()
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        openDetails()
        until("the field") { sheetShown() }
        rule.onNode(hasSetTextAction()).performTextInput("Harbour")
        repeat(2) {
            if (sheetShown()) {
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                rule.waitForIdle()
            }
        }
        until("the sheet gone") { !sheetShown() }
        until("the reason") { shows(context.getString(R.string.server_refused, "read only")) }
        assertEquals(1, server.changes.size)
    }

    @Test
    fun turning_the_phone_keeps_the_title_being_typed_and_the_time_being_changed() {
        asset("a", title = "Old title")
        val restoration = StateRestorationTester(rule)
        restoration.setContent(content(listOf(item("a")), "a", "owner", null))
        until("the photo") { has("heart-a") }
        openDetails()
        until("the field") { sheetShown() }
        rule.onNode(hasSetTextAction()).performTextReplacement("Harbour at du")
        restoration.emulateSavedInstanceStateRestore()
        until("what was typed") { shows("Harbour at du") }
        openChangeTime()
        restoration.emulateSavedInstanceStateRestore()
        until("the dialog again") { has("time-zone") }
    }

    @Test
    fun a_time_changed_in_the_details_is_the_time_over_the_photo() {
        asset("a")
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        val dates = Dates(context)
        rule.onNodeWithText(dates.time(LocalDateTime.parse("2026-10-18T18:42:10"))).assertExists()
        openDetails()
        openChangeTime()
        asset("a", captured = "2026-10-19T07:05:00")
        rule.onNodeWithTag("time-change").performClick()
        until("the new time") { shows(dates.time(LocalDateTime.parse("2026-10-19T07:05:00"))) }
        rule.onNodeWithText(dates.day(LocalDateTime.parse("2026-10-19T07:05:00").toLocalDate())).assertExists()
    }

    private fun sheetShown() = rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()

    private fun openChangeTime() {
        until("the change button") { shows(string(R.string.library_details_change)) }
        rule.onNodeWithText(string(R.string.library_details_change)).performClick()
        until("the dialog") { has("time-zone") }
    }

    @Test
    fun changing_only_the_time_zone_keeps_the_date_time_and_seconds_in_any_phone_zone() {
        TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"))
        asset("a", offset = null)
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        openDetails()
        until("no zone yet") { shows(string(R.string.library_details_zone_unknown)) }
        openChangeTime()
        // The date picker works in UTC milliseconds: left alone it gives the day back.
        rule.onNodeWithTag("time-date").performClick()
        rule.onNodeWithText(string(R.string.library_time_ok)).performClick()
        rule.onNodeWithTag("time-zone").performClick()
        rule.onNodeWithText("UTC+05:30").performScrollTo().performClick()
        rule.onNodeWithTag("time-change").performClick()
        until("the change") { server.changes.size == 1 }
        val value = sent(0).getJSONObject("args").getJSONObject("value")
        assertEquals("2026-10-18T18:42:10", value.getString("local"))
        assertEquals(330, value.getInt("offset_min"))
    }

    @Test
    fun the_time_picker_left_alone_keeps_the_seconds_and_a_zone_not_known_sends_no_offset() {
        asset("a", offset = 60)
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        openDetails()
        until("the zone") { shows(context.getString(R.string.library_details_offset_taken, "UTC+1")) }
        openChangeTime()
        rule.onNodeWithTag("time-time").performClick()
        rule.onNodeWithText(string(R.string.library_time_pick_time)).assertExists()
        rule.onNodeWithText(string(R.string.library_time_ok)).performClick()
        rule.onNodeWithTag("time-zone").performClick()
        // The menu opens at the zone the photo has.
        rule.onAllNodes(hasText("UTC+01:00") and !hasSetTextAction())[0].assertIsDisplayed()
        rule.onNodeWithText(string(R.string.library_time_zone_unknown)).performScrollTo().performClick()
        rule.onNodeWithTag("time-change").performClick()
        until("the change") { server.changes.size == 1 }
        val value = sent(0).getJSONObject("args").getJSONObject("value")
        assertEquals("2026-10-18T18:42:10", value.getString("local"))
        assertFalse(value.has("offset_min"))
    }

    @Test
    fun a_photo_without_a_date_offers_to_give_it_one() {
        asset("a", captured = null, offset = null)
        show(listOf(item("a", captured = null)))
        until("the photo") { has("heart-a") }
        openDetails()
        until("the change button") { shows(string(R.string.library_details_change)) }
        assertEquals(2, rule.onAllNodesWithText(string(R.string.timeline_no_date)).fetchSemanticsNodes().size)
    }

    @Test
    fun a_reader_sees_no_heart_album_trash_change_or_tag_cross() {
        asset("a")
        show(listOf(item("a")), level = "reader", album = holiday)
        until("the bar") { shows(string(R.string.viewer_share)) }
        assertFalse(has("heart-a"))
        assertFalse(shows(string(R.string.library_viewer_album)))
        assertFalse(shows(string(R.string.library_viewer_trash)))
        assertEquals(0, rule.onAllNodesWithContentDescription(string(R.string.more_actions)).fetchSemanticsNodes().size)
        openDetails()
        until("the title as text") { shows("Old title") }
        until("the tags") { shows("sea") }
        assertFalse(shows(string(R.string.library_details_change)))
        assertFalse(shows(string(R.string.library_details_add_tag)))
        assertEquals(0, rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithContentDescription(context.getString(R.string.library_details_remove_tag, "sea")).fetchSemanticsNodes().size)
        assertTrue(shows("Holiday"))
    }

    @Test
    fun a_reader_sees_no_title_when_there_is_none() {
        asset("a", title = null)
        show(listOf(item("a")), level = "reader")
        until("the bar") { shows(string(R.string.viewer_share)) }
        openDetails()
        until("the file") { shows("IMG_0001.jpg") }
        assertFalse(shows(string(R.string.library_details_title_label)))
        assertFalse(shows(string(R.string.library_details_title_hint)))
    }

    @Test
    fun remove_from_album_is_there_only_for_a_photo_opened_from_an_album() {
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        assertEquals(0, rule.onAllNodesWithContentDescription(string(R.string.more_actions)).fetchSemanticsNodes().size)
    }

    @Test
    fun a_photo_removed_from_the_album_leaves_the_pages() {
        show(listOf(item("a"), item("b")), album = holiday)
        until("the photo") { has("heart-a") }
        rule.onNodeWithContentDescription(string(R.string.more_actions)).performClick()
        rule.onNodeWithText(string(R.string.library_viewer_remove_from_album)).performClick()
        until("the change") { server.changes.size == 1 }
        assertEquals("album.remove", sent(0).getString("op"))
        assertEquals("A1", sent(0).getJSONObject("args").getString("album_id"))
        assertEquals(listOf("a"), assets(sent(0)))
        until("the next photo") { has("heart-b") }
        assertFalse(has("heart-a"))
    }

    @Test
    fun a_tags_cross_removes_that_tag_alone() {
        asset("a")
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        openDetails()
        until("the tags") { shows("sea") }
        rule.onNodeWithContentDescription(context.getString(R.string.library_details_remove_tag, "sea")).performClick()
        until("the change") { server.changes.size == 1 }
        assertEquals("tag.remove", sent(0).getString("op"))
        assertEquals("sea", sent(0).getJSONObject("args").getString("tag"))
        assertEquals(listOf("a"), assets(sent(0)))
        rule.waitForIdle()
        assertEquals(1, server.changes.size)
    }

    @Test
    fun an_album_chip_closes_the_viewer_and_opens_the_album_and_one_without_a_title_is_left_out() {
        asset("a")
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        openDetails()
        until("the album") { shows("Holiday") }
        assertEquals(1, rule.onAllNodesWithText("Holiday").fetchSemanticsNodes().size)
        rule.onNodeWithText("Holiday").assertTouchHeightIsEqualTo(48.dp)
        rule.onNodeWithText("Holiday").performClick()
        until("the album opened") { albumsOpened == listOf("A1") }
        assertEquals(1, closed)
    }

    @Test
    fun a_title_typed_before_an_album_is_opened_is_sent() {
        asset("a", title = null)
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        openDetails()
        until("the album") { shows("Holiday") }
        rule.onNode(hasSetTextAction()).performTextInput("Harbour")
        rule.onNodeWithText("Holiday").performScrollTo().performClick()
        until("the change") { server.changes.size == 1 }
        assertEquals("Harbour", sent(0).getJSONObject("args").getString("value"))
        until("the album opened") { albumsOpened == listOf("A1") }
    }

    @Test
    fun the_bytes_of_a_video_are_asked_for_with_the_token_and_only_when_play_is_pressed() {
        var token: String? = null
        server.on("/o/v1") { request ->
            token = request.headers["Authorization"]
            MockResponse(200, body = "not a video")
        }
        show(listOf(item("v1", mime = "video/mp4")))
        until("the play button") { shows(string(R.string.viewer_play)) || rule.onAllNodesWithContentDescription(string(R.string.viewer_play)).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(1000)
        assertFalse(server.asked.toString(), server.asked.any { it.contains("/o/") })
        rule.onNodeWithContentDescription(string(R.string.viewer_play)).performClick()
        until("the request") { server.asked.any { it.contains("/o/v1") } }
        assertEquals("Bearer fd1_test", token)
        until("the failure said") { shows(string(R.string.library_viewer_cannot_play)) }
        until("the player released") { playersOpen.get() == 0 }
    }

    @Test
    fun a_live_photo_plays_its_video_from_the_server_when_motion_is_pressed() {
        server.on("/o/p1", query = "live_video") { MockResponse(200, body = "not a video") }
        show(listOf(item("p1", live = true)))
        until("the pill") { shows(string(R.string.viewer_motion)) }
        assertFalse(server.asked.any { it.contains("/o/") })
        rule.onNodeWithText(string(R.string.viewer_motion)).performClick()
        until("the request") { server.asked.any { it.contains("/o/p1?role=live_video") } }
        until("the failure said") { shows(string(R.string.library_viewer_cannot_play)) }
    }

    private fun page() = rule.onNodeWithTag("page-0")

    /** A finger down in the middle of the photo for longer than a tap takes, and still there. */
    private fun hold() = page().performTouchInput {
        down(center)
        move(viewConfiguration.longPressTimeoutMillis + 100)
    }

    private fun plays() = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, string(R.string.viewer_playing)))
        .fetchSemanticsNodes().isNotEmpty() && playersOpen.get() == 1

    private fun live() {
        server.onVideo("/o/p1", query = "live_video")
        show(listOf(item("p1", live = true), item("a")))
        until("the pill") { shows(string(R.string.viewer_motion)) }
    }

    /** Lifts the finger: the video goes sooner than it ends by itself, and no tap follows. */
    private fun lift() {
        page().performTouchInput { up() }
        rule.waitUntil(1_500) { !plays() && playersOpen.get() == 0 }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertTrue("the lifting was also a tap", has("heart-p1"))
    }

    @Test
    fun a_live_photo_plays_its_video_from_the_server_while_it_is_held() {
        live()
        hold()
        until("it plays") { plays() }
        assertTrue(server.asked.any { it.contains("/o/p1?role=live_video") })
        lift()
        assertTrue(shows(string(R.string.viewer_motion)))
        assertFalse(shows(string(R.string.library_viewer_cannot_play)))
    }

    @Test
    fun a_photo_that_is_not_live_asks_for_no_video_when_it_is_held() {
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        hold()
        rule.waitForIdle()
        page().performTouchInput { up() }
        until("the long press was a tap, as ever") { !has("heart-a") }
        assertFalse(server.asked.toString(), server.asked.any { it.contains("/o/") })
        assertEquals(0, playersOpen.get())
    }

    @Test
    fun a_finger_that_drifts_while_it_holds_a_live_photo_does_not_move_turn_or_close_it() {
        live()
        val picture = {
            val words = context.getString(R.string.viewer_photo_description, Dates(context).day(LocalDate.parse("2026-10-18")))
            rule.onAllNodesWithContentDescription(words)[0].fetchSemanticsNode().boundsInRoot
        }
        val before = picture()
        hold()
        until("it plays") { plays() }
        for (way in listOf(Offset(0f, 90f), Offset(-90f, 0f))) {
            page().performTouchInput { repeat(8) { moveBy(way) } }
            rule.waitForIdle()
            assertEquals("the picture went with the finger", before, picture())
        }
        assertTrue("it stopped", plays())
        lift()
        assertEquals("the viewer closed", 0, closed)
        assertEquals(before, picture())
    }

    @Test
    fun a_hold_that_android_takes_away_ends_as_a_lifted_one_and_the_photo_is_pulled_down_to_close_afterwards() {
        live()
        hold()
        until("it plays") { plays() }
        page().performTouchInput { cancel() }
        rule.waitUntil(1_500) { !plays() && playersOpen.get() == 0 }
        assertEquals(0, closed)
        page().performTouchInput { swipe(center, center + Offset(0f, 900f)) }
        until("the viewer closes") { closed == 1 }
    }

    @Test
    fun a_slow_swipe_a_pull_a_pinch_and_a_double_tap_do_not_play_a_live_photo() {
        live()
        val slow = 1_500L
        page().performTouchInput { swipe(center, center + Offset(0f, -300f), slow) }
        page().performTouchInput { swipe(center, center + Offset(0f, 150f), slow) }
        page().performTouchInput { swipe(center, center + Offset(-150f, 0f), slow) }
        page().performTouchInput { doubleClick() }
        page().performTouchInput { swipe(center, center + Offset(0f, -300f), slow) }
        page().performTouchInput { doubleClick() }
        page().performTouchInput { pinch(center - Offset(50f, 0f), center - Offset(200f, 0f), center + Offset(50f, 0f), center + Offset(200f, 0f), slow) }
        rule.waitForIdle()
        assertTrue("it is not the page looked at", has("heart-p1"))
        assertFalse(server.asked.toString(), server.asked.any { it.contains("/o/") })
        assertEquals(0, playersOpen.get())
    }

    @Test
    fun a_photo_without_a_picture_says_so_with_the_name_of_its_file() {
        val bare = TimelineItem("n1", "image/x-unknown", "1", false, null, "2026-10-18T18:42:10", "scan.xyz", null, false, false)
        show(listOf(bare))
        until("the words") { shows(string(R.string.library_viewer_no_picture)) }
        rule.onNodeWithText("scan.xyz").assertExists()
    }

    // The screens, as pictures for a person to look at: written by the shell to /data/local/tmp/shots-06.
    // A run with the argument `night` (yes or no) has the phone in that mode first.

    private fun shell(command: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).use { java.io.FileInputStream(it.fileDescriptor).readBytes() }
    }

    /** The phone's own font size, which dialogs and sheets follow; put back after. The screen is made again by it. */
    private fun withFontScale(scale: Float, then: () -> Unit) {
        shell("settings put system font_scale $scale")
        try {
            Thread.sleep(3000)
            rule.waitForIdle()
            then()
        } finally {
            shell("settings put system font_scale 1.0")
        }
    }

    private fun shoot(name: String) {
        rule.waitForIdle()
        Thread.sleep(1500)
        shell("mkdir -p /data/local/tmp/shots-06")
        val mode = InstrumentationRegistry.getArguments().getString("night")?.let { if (it == "yes") "dark" else "light" } ?: "now"
        shell("screencap -p /data/local/tmp/shots-06/$name-$mode.png")
    }

    @Test
    fun shots_of_a_photo_a_video_and_the_details() {
        asset("a")
        server.on("/o/v1") { MockResponse(200, body = "not a video") }
        show(listOf(item("a", favourite = true), item("v1", mime = "video/mp4"), item("p1", live = true)), album = holiday)
        until("the photo") { has("heart-a") }
        shoot("photo")
        openDetails()
        until("the details") { shows("IMG_0001.jpg") && shows("Holiday") }
        shoot("details")
    }

    @Test
    fun shots_of_a_video_that_cannot_be_played() {
        server.on("/o/v1") { MockResponse(200, body = "not a video") }
        show(listOf(item("v1", mime = "video/mp4")))
        until("the play button") { rule.onAllNodesWithContentDescription(string(R.string.viewer_play)).fetchSemanticsNodes().isNotEmpty() }
        shoot("video")
        rule.onNodeWithContentDescription(string(R.string.viewer_play)).performClick()
        until("the failure said") { shows(string(R.string.library_viewer_cannot_play)) }
        shoot("video-failed")
    }

    @Test
    fun shots_of_the_details_of_a_reader() {
        asset("a")
        show(listOf(item("a")), level = "reader")
        until("the bar") { shows(string(R.string.viewer_share)) }
        openDetails()
        until("the details") { shows("IMG_0001.jpg") && shows("Holiday") }
        shoot("details-reader")
    }

    @Test
    fun shots_of_the_change_time_dialog() {
        asset("a")
        show(listOf(item("a")))
        until("the photo") { has("heart-a") }
        openDetails()
        openChangeTime()
        shoot("change-time")
        rule.onNodeWithTag("time-zone").performClick()
        shoot("change-time-zones")
    }

    @Test
    fun shots_of_the_details_at_font_scale_two() {
        asset("a")
        withFontScale(2f) {
            show(listOf(item("a")))
            until("the photo") { has("heart-a") }
            openDetails()
            until("the details") { shows("IMG_0001.jpg") }
            shoot("details-scale-2")
            rule.onNodeWithText("Holiday").performScrollTo()
            shoot("details-scale-2-end")
        }
    }

    @Test
    fun shots_of_the_photo_at_font_scale_two() {
        withFontScale(2f) {
            show(listOf(item("a", favourite = true), item("b")), album = holiday)
            until("the photo") { has("heart-a") }
            shoot("photo-scale-2")
        }
    }

    @Test
    fun shots_of_the_change_time_dialog_at_font_scale_two() {
        asset("a")
        withFontScale(2f) {
            show(listOf(item("a")))
            until("the photo") { has("heart-a") }
            openDetails()
            openChangeTime()
            shoot("change-time-scale-2")
        }
    }
}
