package app.fotela.android

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.Library
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.share.CollectSection
import app.fotela.android.ui.share.WaitingScreen
import app.fotela.library.Ends
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import mockwebserver3.MockResponse
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.EndChoice

/** Collecting photos from guests with a link, and the photos that wait, from a made-up server. */
@RunWith(AndroidJUnit4::class)
class CollectTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fake = FakeServer()
    private val loader by lazy { fake.images(context) }

    @After fun tidy() = fake.close()

    private fun until(what: String, yes: () -> Boolean) = rule.waitUntil(what, 10_000, yes)

    private fun has(text: String, substring: Boolean = false) = rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun inDialog(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    private fun link(on: Boolean = true, review: Boolean = true, guestsSee: Boolean = false, ends: String? = FAR, changed: String = "2026-12-19T10:00:00Z") =
        """{"link_id":"lk1","album_id":"$ALBUM","ends":${ends?.let { "\"$it\"" }},"on":$on,"review":$review,"guests_see":$guestsSee,"changed":"$changed","files":0}"""

    private fun answer(link: String, token: String? = TOKEN) = """{"link":$link${token?.let { ""","token":"$it","share_origin":"https://share.example.net"""" }.orEmpty()}"""  + "}"

    private fun linkIs(link: String, token: String? = TOKEN) = fake.on(COLLECT, answer(link, token))

    private fun noLink() = fake.on(COLLECT, """{"error":"none","code":"not_found"}""", 404)

    private fun assetsOf(vararg who: Pair<String, String>) =
        """{"assets":[${who.joinToString(",") { """{"id":"${it.first}","version":"1","guest_name":"${it.second}","added":"2026-12-19T10:00:00Z"}""" }}]}"""

    private fun waiting(vararg who: Pair<String, String>) = fake.on(WAITING, assetsOf(*who))

    private fun show(library: Library = fake.library(), dark: Boolean = false, onWaiting: () -> Unit = {}) = rule.setContent {
        FotelaTheme(isDark = dark) { Column(Modifier.verticalScroll(rememberScrollState())) { CollectSection(library, ALBUM, onWaiting, loader) } }
    }

    private fun sent(path: String) = fake.posted.filter { it.first == path }.map { JSONObject(it.second.ifEmpty { "{}" }) }

    private fun code() = rule.onAllNodesWithContentDescription("QR code of the link").fetchSemanticsNodes()

    private fun photos() = rule.onAllNodesWithContentDescription("Photo", substring = true)

    // The link, and what it is.

    @Test
    fun making_a_link_sends_the_end_as_a_time_the_review_switch_and_no_guests_view_once_for_two_presses() {
        noLink()
        fake.on("POST $COLLECT") {
            Thread.sleep(400)
            MockResponse(200, body = answer(link()))
        }
        show()
        until("the form") { has("Make the link") }
        assertTrue(has("In 30 days"))
        rule.onNodeWithText("Make the link").performClick()
        rule.onNodeWithText("Make the link").performClick()
        until("the link is shown") { has("On · anyone with it can add, no account") }
        val body = sent(COLLECT).single()
        assertEquals(Ends.time(EndChoice.Days30, Instant.now()), body.getString("ends"))
        assertTrue(body.getBoolean("review"))
        assertFalse(body.getBoolean("guests_see"))
        assertEquals(1, code().size)
    }

    @Test
    fun a_link_that_is_on_says_so_and_has_the_code_and_its_end() {
        linkIs(link())
        waiting()
        show()
        until("the link is shown") { has("On · anyone with it can add, no account") }
        assertEquals(1, code().size)
        rule.onNodeWithContentDescription("Send the link").assertExists()
        rule.onNodeWithText("Look before they appear").assertIsOn()
        rule.onNodeWithText("Guests see the album").assertIsOff()
        assertTrue(has("Link ends"))
        assertTrue(has(Dates().short(Ends.day(FAR)!!)))
    }

    @Test
    fun a_link_without_its_token_has_no_code_and_no_buttons() {
        linkIs(link(), token = null)
        show()
        until("the link is shown") { has("On · anyone with it can add, no account") }
        assertTrue(code().isEmpty())
        assertTrue(rule.onAllNodesWithContentDescription("Send the link").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun a_link_that_is_off_says_since_when_and_has_no_code() {
        linkIs(link(on = false, changed = Instant.now().minusSeconds(7200).toString()))
        show()
        until("the link is shown") { has("Off · nobody can add with it") }
        assertTrue(code().isEmpty())
        assertTrue(has("Off since 2 hours ago. The link takes no photos", substring = true))
        assertTrue(has("Link ends"))
        assertFalse(has("Look before they appear"))
    }

    @Test
    fun a_link_that_ended_says_when_and_cannot_be_switched_on_but_its_end_can_be_chosen() {
        linkIs(link(ends = "2020-12-03T00:00:00Z"))
        show()
        val day = Dates().short(Ends.day("2020-12-03T00:00:00Z")!!)
        until("the link is shown") { has("This link ended on $day. Choose a new end to use it again.") }
        assertTrue(code().isEmpty())
        rule.onNodeWithText("Collect photos with a link").assertIsNotEnabled().assertIsOff()
        rule.onNodeWithText("Link ends").assertIsEnabled()
    }

    // Changes.

    @Test
    fun each_switch_sends_its_one_thing_and_shows_what_the_server_answered_with_the_code_still_there() {
        linkIs(link())
        fake.onPost(CHANGE, """{"link":${link(review = false)}}""")
        show()
        until("the link is shown") { has("Look before they appear") }
        rule.onNodeWithText("Look before they appear").performClick()
        until("it is off") { sent(CHANGE).size == 1 }
        rule.onNodeWithText("Look before they appear").assertIsOff()
        assertEquals("""{"review":false}""", sent(CHANGE).single().toString())
        assertEquals(1, code().size)

        fake.onPost(CHANGE, """{"link":${link(review = false, guestsSee = true)}}""")
        rule.onNodeWithText("Guests see the album").performClick()
        until("guests see") { sent(CHANGE).size == 2 }
        rule.onNodeWithText("Guests see the album").assertIsOn()
        assertEquals("""{"guests_see":true}""", sent(CHANGE).last().toString())

        fake.onPost(CHANGE, """{"link":${link(on = false, review = false, guestsSee = true)}}""")
        rule.onNodeWithText("Collect photos with a link").performClick()
        until("it is off") { has("Off · nobody can add with it") }
        assertEquals("""{"on":false}""", sent(CHANGE).last().toString())
        assertTrue(code().isEmpty())
    }

    @Test
    fun a_refused_change_is_put_back_and_said() {
        linkIs(link())
        fake.onPost(CHANGE, """{"error":"no"}""", 403)
        show()
        until("the link is shown") { has("Look before they appear") }
        rule.onNodeWithText("Look before they appear").performClick()
        until("the refusal is said") { has("You can no longer add to this album.") }
        rule.onNodeWithText("Look before they appear").assertIsOn()
        assertEquals(1, code().size)

        fake.onPost(CHANGE, """{"error":"no"}""", 400)
        rule.onNodeWithText("Look before they appear").performClick()
        until("the other refusal is said") { has("The server did not accept this change.") }
        assertFalse(has("You can no longer add to this album."))
    }

    @Test
    fun a_link_somebody_else_removed_is_said_and_a_new_one_is_offered() {
        linkIs(link())
        fake.onPost(CHANGE, """{"error":"gone"}""", 404)
        show()
        until("the link is shown") { has("Look before they appear") }
        noLink()
        rule.onNodeWithText("Look before they appear").performClick()
        until("a new link is offered") { has("Make the link") }
        assertTrue(has("The link is no longer there."))
    }

    @Test
    fun a_link_made_elsewhere_meanwhile_is_shown_instead_of_a_second() {
        noLink()
        fake.onPost(COLLECT, """{"error":"there is one","code":"conflict"}""", 409)
        show()
        until("the form") { has("Make the link") }
        linkIs(link())
        rule.onNodeWithText("Make the link").performClick()
        until("the link is shown") { has("On · anyone with it can add, no account") }
        assertEquals(1, code().size)
        assertFalse(has("The server refused", substring = true))
    }

    // Ends.

    @Test
    fun never_sends_no_end_and_a_week_sends_a_time() {
        linkIs(link())
        fake.onPost(CHANGE, """{"link":${link(ends = null)}}""")
        show()
        until("the link is shown") { has("Link ends") }
        rule.onNodeWithText("Link ends").performClick()
        inDialog("Never").performClick()
        until("sent") { sent(CHANGE).size == 1 }
        assertEquals("""{"ends":null}""", sent(CHANGE).single().toString())
        until("shown") { has("Never") }

        fake.onPost(CHANGE, """{"link":${link()}}""")
        rule.onNodeWithText("Link ends").performClick()
        inDialog("In a week").performClick()
        until("sent again") { sent(CHANGE).size == 2 }
        assertEquals(Ends.time(EndChoice.Week, Instant.now()), sent(CHANGE).last().getString("ends"))
    }

    @Test
    fun a_day_that_has_passed_cannot_be_picked() {
        noLink()
        show()
        until("the form") { has("Make the link") }
        rule.onNodeWithText("Link ends").performClick()
        inDialog("On a date…").performClick()
        rule.waitForIdle()
        val today = LocalDate.now()
        // Today's own cell says so before its date.
        fun cell(day: LocalDate) = rule.onNodeWithText(day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)), substring = true)
        // The picker opens on the month of the first day there is to choose.
        cell(today.plusDays(1)).assertIsEnabled()
        if (today.plusDays(1).month == today.month) cell(today).assertIsNotEnabled()
        assertTrue(sent(COLLECT).isEmpty())
    }

    // Removing.

    @Test
    fun removing_the_link_asks_first_and_then_offers_a_new_one() {
        linkIs(link())
        fake.onPost(REMOVE, "{}")
        show()
        until("the link is shown") { has("Remove the link") }
        rule.onNodeWithText("Remove the link").performClick()
        assertTrue(has("It stops working for good. Photos already added stay."))
        inDialog("Cancel").performClick()
        assertTrue(sent(REMOVE).isEmpty())
        rule.onNodeWithText("Remove the link").performClick()
        noLink()
        inDialog("Remove the link").performClick()
        until("a new link is offered") { has("Make the link") }
        assertEquals(1, sent(REMOVE).size)
    }

    // Who sees it.

    @Test
    fun a_reader_sees_nothing_of_it_and_nothing_is_asked() {
        linkIs(link())
        show(fake.library(level = "reader"))
        rule.waitForIdle()
        assertFalse(has("Collect photos with a link"))
        assertTrue(fake.asked.none { "collect" in it || "waiting" in it })
    }

    @Test
    fun a_writer_who_is_refused_with_403_sees_nothing_of_it() {
        fake.on(COLLECT, """{"error":"no"}""", 403)
        show()
        until("it was asked") { fake.asked.any { "collect" in it } }
        rule.waitForIdle()
        assertFalse(has("Collect photos with a link"))
        assertFalse(has("Make the link"))
    }

    // The card of photos that wait.

    @Test
    fun the_card_counts_and_names_who_added_and_says_so_in_the_singular_too() {
        linkIs(link())
        waiting("a" to "Noor", "b" to "Noor", "c" to "Ada")
        show()
        until("the card") { has("3 photos from Noor, Ada are waiting") }
    }

    @Test
    fun the_card_of_one_photo_says_it_is_waiting() {
        linkIs(link())
        waiting("a" to "Noor")
        show()
        until("the card") { has("1 photo from Noor is waiting") }
    }

    @Test
    fun add_all_lets_every_waiting_photo_in_and_the_card_goes() {
        linkIs(link())
        waiting("a" to "Noor", "b" to "Ada")
        fake.onPost(LET_IN, """{"assets":["a","b"]}""")
        show()
        until("the card") { has("2 photos from Noor, Ada are waiting") }
        waiting()
        rule.onNodeWithText("Add all").performClick()
        until("the card is gone") { !has("2 photos from Noor, Ada are waiting") }
        assertEquals(listOf("a", "b"), sent(LET_IN).single().getJSONArray("assets").let { (0 until it.length()).map(it::getString) })
    }

    @Test
    fun leaving_out_asks_first_and_says_where_the_photos_go() {
        linkIs(link())
        waiting("a" to "Noor", "b" to "Ada")
        fake.onPost(LEAVE_OUT, """{"assets":["a","b"]}""")
        show()
        until("the card") { has("2 photos from Noor, Ada are waiting") }
        rule.onNodeWithText("Leave out").performClick()
        assertTrue(has("Leave out 2 photos?"))
        assertTrue(has("They are in the Trash for 30 days."))
        assertTrue(sent(LEAVE_OUT).isEmpty())
        waiting()
        inDialog("Leave out").performClick()
        until("the card is gone") { !has("2 photos from Noor, Ada are waiting") }
        assertEquals(1, sent(LEAVE_OUT).size)
    }

    @Test
    fun look_opens_the_waiting_photos() {
        linkIs(link())
        waiting("a" to "Noor")
        var looked = 0
        show(onWaiting = { looked++ })
        until("the card") { has("Look") }
        rule.onNodeWithText("Look").performClick()
        assertEquals(1, looked)
    }

    // The waiting screen.

    private fun showWaiting(library: Library = fake.library(), onBack: () -> Unit = {}, dark: Boolean = false) = rule.setContent {
        FotelaTheme(isDark = dark) { WaitingScreen(library, ALBUM, onBack, loader) }
    }

    @Test
    fun the_waiting_screen_groups_by_guest_and_sends_the_picked_ones_only() {
        waiting("a" to "Noor", "b" to "Noor", "c" to "Ada")
        fake.onPost(LET_IN, """{"assets":["a","c"]}""")
        showWaiting()
        until("the photos") { photos().fetchSemanticsNodes().size == 3 }
        assertTrue(has("From Noor"))
        assertTrue(has("From Ada"))
        assertTrue(has("2 photos"))
        assertTrue(has("1 photo"))
        assertTrue(has("Guests’ photos wait here until you let them in. What you leave out is in the Trash for 30 days."))
        rule.onNodeWithText("Let in 0").assertIsNotEnabled()
        photos()[0].performClick()
        photos()[2].performClick()
        rule.onNodeWithText("Let in 2").assertIsEnabled().performClick()
        until("sent") { sent(LET_IN).isNotEmpty() }
        val ids = sent(LET_IN).single().getJSONArray("assets").let { (0 until it.length()).map(it::getString) }
        assertEquals(setOf("a", "c"), ids.toSet())
        assertEquals(2, ids.size)
    }

    @Test
    fun the_waiting_screen_closes_when_the_last_photo_is_let_in() {
        waiting("a" to "Noor")
        fake.onPost(LET_IN, """{"assets":["a"]}""")
        var closed = 0
        showWaiting(onBack = { closed++ })
        until("the photo") { photos().fetchSemanticsNodes().size == 1 }
        photos()[0].performClick()
        waiting()
        rule.onNodeWithText("Let in 1").performClick()
        until("it closed") { closed == 1 }
    }

    @Test
    fun add_all_on_the_waiting_screen_lets_in_what_was_not_picked_too() {
        waiting("a" to "Noor", "b" to "Ada")
        fake.onPost(LET_IN, """{"assets":["a","b"]}""")
        var closed = 0
        showWaiting(onBack = { closed++ })
        until("the photos") { photos().fetchSemanticsNodes().size == 2 }
        waiting()
        rule.onNodeWithText("Add all").performClick()
        until("it closed") { closed == 1 }
        assertEquals(setOf("a", "b"), sent(LET_IN).single().getJSONArray("assets").let { (0 until it.length()).map(it::getString) }.toSet())
    }

    @Test
    fun leaving_out_on_the_waiting_screen_asks_for_the_picked_count() {
        waiting("a" to "Noor", "b" to "Noor", "c" to "Ada")
        fake.onPost(LEAVE_OUT, """{"assets":["b","c"]}""")
        showWaiting()
        until("the photos") { photos().fetchSemanticsNodes().size == 3 }
        photos()[1].performClick()
        photos()[2].performClick()
        rule.onNodeWithText("Leave out").performClick()
        assertTrue(has("Leave out 2 photos?"))
        assertTrue(sent(LEAVE_OUT).isEmpty())
        inDialog("Leave out").performClick()
        until("sent") { sent(LEAVE_OUT).isNotEmpty() }
    }

    @Test
    fun a_refusal_on_the_waiting_screen_is_said_and_what_was_picked_stays_picked() {
        waiting("a" to "Noor", "b" to "Ada")
        fake.onPost(LET_IN, """{"error":"no"}""", 400)
        showWaiting()
        until("the photos") { photos().fetchSemanticsNodes().size == 2 }
        photos()[1].performClick()
        rule.onNodeWithText("Let in 1").performClick()
        until("the refusal is said") { has("The server did not accept this change.") }
        photos()[1].assertIsSelected()
        rule.onNodeWithText("Let in 1").assertIsEnabled()
    }

    @Test
    fun a_refusal_that_the_link_or_the_right_is_gone_says_so_and_offers_the_way_back() {
        waiting("a" to "Noor")
        fake.onPost(LET_IN, """{"error":"gone"}""", 404)
        var closed = 0
        showWaiting(onBack = { closed++ })
        until("the photo") { photos().fetchSemanticsNodes().size == 1 }
        photos()[0].performClick()
        fake.on(WAITING, """{"error":"gone"}""", 404)
        rule.onNodeWithText("Let in 1").performClick()
        until("it is said") { has("The link is no longer there.") }
        assertTrue(photos().fetchSemanticsNodes().isEmpty())
        rule.onNode(hasText("Back")).performClick()
        assertEquals(1, closed)
    }

    @Test
    fun the_waiting_screen_with_nothing_waiting_says_so() {
        waiting()
        showWaiting()
        until("it is said") { has("Nothing is waiting.") }
    }

    // Turning the phone, and the token.

    @Test
    fun the_new_links_choices_and_open_dialogs_survive_turning_the_phone() {
        linkIs(link())
        waiting("a" to "Noor")
        noLink()
        val restore = StateRestorationTester(rule)
        val library = fake.library()
        restore.setContent {
            FotelaTheme { Column(Modifier.verticalScroll(rememberScrollState())) { CollectSection(library, ALBUM, {}, loader) } }
        }
        until("the form") { has("Make the link") }
        rule.onNodeWithText("Link ends").performClick()
        inDialog("Tomorrow").performClick()
        rule.onNodeWithText("Look before they appear").performClick()
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Tomorrow").assertExists()
        rule.onNodeWithText("Look before they appear").assertIsOff()
        fake.onPost(COLLECT, answer(link()))
        rule.onNodeWithText("Make the link").performClick()
        until("the link is shown") { has("Remove the link") }
        linkIs(link())
        assertEquals(Ends.time(EndChoice.Tomorrow, Instant.now()), sent(COLLECT).single().getString("ends"))
        assertFalse(sent(COLLECT).single().getBoolean("review"))

        rule.onNodeWithText("Remove the link").performClick()
        restore.emulateSavedInstanceStateRestore()
        assertTrue(has("Remove the link?"))
        inDialog("Cancel").performClick()
        rule.onNodeWithContentDescription("Show it large").performClick()
        restore.emulateSavedInstanceStateRestore()
        until("the large code") { has("https://share.example.net/c#$TOKEN") }
        assertEquals(2, code().size)
        rule.onNodeWithContentDescription("Close").performClick()
        until("back in the sheet") { !has("https://share.example.net/c#$TOKEN") }
        assertEquals(1, code().size)
    }

    @Test
    fun the_token_is_not_in_the_saved_state() {
        linkIs(link())
        val registry = SaveableStateRegistry(null) { true }
        val library = fake.library()
        rule.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                FotelaTheme { Column(Modifier.verticalScroll(rememberScrollState())) { CollectSection(library, ALBUM, {}, loader) } }
            }
        }
        until("the link is shown") { code().isNotEmpty() }
        rule.onNodeWithContentDescription("Show it large").performClick()
        until("the large code") { has("https://share.example.net/c#$TOKEN") }
        val saved = registry.performSave()
        assertTrue(saved.isNotEmpty())
        assertFalse(saved.toString().contains(TOKEN))
    }

    @Test
    fun the_waiting_screen_keeps_what_was_picked_and_its_question_when_the_phone_is_turned() {
        waiting("a" to "Noor", "b" to "Ada")
        val restore = StateRestorationTester(rule)
        val library = fake.library()
        restore.setContent { FotelaTheme { WaitingScreen(library, ALBUM, {}, loader) } }
        until("the photos") { photos().fetchSemanticsNodes().size == 2 }
        photos()[1].performClick()
        rule.onNodeWithText("Leave out").performClick()
        restore.emulateSavedInstanceStateRestore()
        assertTrue(has("Leave out this photo?"))
        inDialog("Cancel").performClick()
        photos()[1].assertIsSelected()
    }

    // Pictures of the screens, for looking at them. They are written where they can be pulled after the run.

    /** The shell takes the picture and puts it where it stays after the run, which removes the app's own folders. */
    private fun shoot(name: String) {
        rule.waitForIdle()
        Thread.sleep(800)
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("screencap -p $SHOTS/$name.png")).use { it.readBytes() }
    }

    /** Shows [content], gets it ready with [ready], and takes a picture of it in the light and in the dark. */
    private fun looks(name: String, scale: Float = 1f, ready: () -> Unit, content: @Composable () -> Unit) {
        var dark by mutableStateOf(false)
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) { FotelaTheme(isDark = dark) { content() } }
        }
        ready()
        shoot("$name-light")
        dark = true
        shoot("$name-dark")
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun InSheet(library: Library, scale: Float = 1f) = ModalBottomSheet(
        {}, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        // The sheet is a window of its own, which keeps the text size of the phone; the content takes this one.
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
            Column(Modifier.verticalScroll(rememberScrollState())) { CollectSection(library, ALBUM, {}, loader) }
        }
    }

    private val threeWaiting = arrayOf("a" to "Noor", "b" to "Noor", "c" to "Ada")

    @Test
    fun picture_no_link() {
        noLink()
        val library = fake.library()
        looks("no-link", ready = { until("the form") { has("Make the link") } }) { InSheet(library) }
    }

    @Test
    fun picture_on() {
        linkIs(link(guestsSee = true))
        val library = fake.library()
        looks("on", ready = { until("on") { code().isNotEmpty() } }) { InSheet(library) }
    }

    @Test
    fun picture_off() {
        linkIs(link(on = false, changed = Instant.now().minusSeconds(7200).toString()))
        val library = fake.library()
        looks("off", ready = { until("off") { has("Off · nobody can add with it") } }) { InSheet(library) }
    }

    @Test
    fun picture_ended() {
        linkIs(link(ends = "2026-12-03T00:00:00Z"))
        val library = fake.library()
        looks("ended", ready = { until("ended") { has("This link ended on", substring = true) } }) { InSheet(library) }
    }

    @Test
    fun picture_large() {
        linkIs(link())
        val library = fake.library()
        looks("large", ready = {
            until("on") { code().isNotEmpty() }
            rule.onNodeWithContentDescription("Show it large").performClick()
            until("large") { has("https://share.example.net/c#$TOKEN") }
        }) { InSheet(library) }
    }

    @Test
    fun picture_waiting_card() {
        linkIs(link())
        waiting(*threeWaiting)
        val library = fake.library()
        looks("card", ready = {
            until("the card") { has("3 photos from Noor, Ada are waiting") }
            rule.onNodeWithText("Remove the link").performScrollTo()
        }) { InSheet(library) }
    }

    @Test
    fun picture_leaving_out() {
        linkIs(link())
        waiting(*threeWaiting)
        val library = fake.library()
        looks("leaving", ready = {
            until("the card") { has("3 photos from Noor, Ada are waiting") }
            rule.onNodeWithText("Remove the link").performScrollTo()
            rule.onNodeWithText("Leave out").performClick()
            until("asked") { has("Leave out 3 photos?") }
        }) { InSheet(library) }
    }

    @Test
    fun picture_on_at_large_text() {
        linkIs(link())
        val library = fake.library()
        looks("on-2x", 2f, ready = { until("on") { code().isNotEmpty() } }) { InSheet(library, 2f) }
    }

    @Test
    fun picture_waiting_card_at_large_text() {
        linkIs(link())
        waiting(*threeWaiting)
        val library = fake.library()
        looks("card-2x", 2f, ready = {
            until("the card") { has("3 photos from Noor, Ada are waiting") }
            rule.onNodeWithText("Remove the link").performScrollTo()
        }) { InSheet(library, 2f) }
    }

    @Test
    fun picture_waiting_screen() {
        waiting(*threeWaiting)
        val library = fake.library()
        looks("waiting", ready = {
            until("the photos") { photos().fetchSemanticsNodes().size == 3 }
            photos()[0].performClick()
            photos()[2].performClick()
        }) { WaitingScreen(library, ALBUM, {}, loader) }
    }

    @Test
    fun picture_waiting_screen_leaving_out() {
        waiting(*threeWaiting)
        val library = fake.library()
        looks("waiting-leaving", ready = {
            until("the photos") { photos().fetchSemanticsNodes().size == 3 }
            photos()[0].performClick()
            photos()[1].performClick()
            rule.onNodeWithText("Leave out").performClick()
            until("asked") { has("Leave out 2 photos?") }
        }) { WaitingScreen(library, ALBUM, {}, loader) }
    }

    @Test
    fun picture_waiting_screen_at_large_text() {
        waiting(*threeWaiting)
        val library = fake.library()
        looks("waiting-2x", 2f, ready = {
            until("the photos") { photos().fetchSemanticsNodes().size == 3 }
            photos()[0].performClick()
        }) { WaitingScreen(library, ALBUM, {}, loader) }
    }

    private companion object {
        const val ALBUM = "al1"
        const val SHOTS = "/data/local/tmp/shots-19"
        const val TOKEN = "0123abcdSECRETtoken"
        const val FAR = "2099-01-01T00:00:00Z"
        const val COLLECT = "/api/v1/albums/$ALBUM/collect"
        const val CHANGE = "$COLLECT/lk1"
        const val REMOVE = "$COLLECT/lk1/remove"
        const val WAITING = "/api/v1/albums/$ALBUM/waiting"
        const val LET_IN = "$WAITING/let-in"
        const val LEAVE_OUT = "$WAITING/leave-out"
    }
}
