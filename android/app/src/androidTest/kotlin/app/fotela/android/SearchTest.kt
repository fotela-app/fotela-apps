package app.fotela.android

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.Library
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.albums.Collected
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.photos.PHOTO_LIST_TAG
import app.fotela.android.ui.search.FIELD_TAG
import app.fotela.android.ui.search.SearchContent
import app.fotela.android.ui.search.SearchModel
import app.fotela.android.ui.search.SearchScreen
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.MainScope
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.TimelineItem

/** Search, against a made-up server. The photos have a plain green for a picture. */
@RunWith(AndroidJUnit4::class)
class SearchTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val server = FakeServer()
    private val release = CountDownLatch(1)

    @After fun tidy() {
        release.countDown()
        server.close()
    }

    private val opened = ArrayList<List<String>>()
    private val albums = ArrayList<String>()
    private val collections = ArrayList<Collected>()
    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var tab by mutableIntStateOf(0)

    /** Goes up as the app's does when something may have changed on the server. */
    private var round by mutableIntStateOf(0)
    private lateinit var model: SearchModel

    private val ready = """{"ready":true,"reason":null,"checking":false,"model":"eg2","speed":"normal","progress":{"done":9,"total":9,"passed_over":0,"running":false,"seconds_left":null},"switch":null}"""

    private fun notReady(reason: String?, checking: Boolean) =
        """{"ready":false,"reason":${reason?.let { "\"$it\"" }},"checking":$checking,"model":"eg2","speed":"normal","progress":{"done":0,"total":9,"passed_over":0,"running":false,"seconds_left":null},"switch":null}"""

    /** The server's answers that every test needs; [photos] says whether it finds photos. */
    private fun serve(photos: Boolean = true, state: String = ready) {
        server.on("/api/v1", """{"versions":[1],"features":["timeline"${if (photos) ""","search"""" else ""}]}""")
        server.on("/api/v1/libraries/family/search/state", state)
        server.on("/api/v1/libraries/family/tags", """{"tags":[{"name":"sea","count":5},{"name":"🌊 sea","count":2},{"name":"snow","count":1}]}""")
        server.on("/api/v1/libraries/family/albums", """{"albums":[{"album_id":"A1","title":"Sea trip","count":4,"cover":${FakeServer.item("cover")}}]}""")
        server.on("/api/v1/libraries/family/months", """{"months":[{"month":"2026-10","count":9}]}""")
        server.on("/api/v1/libraries/family/assets", FakeServer.page(FakeServer.item("t1"), FakeServer.item("t2")))
    }

    private fun results(vararg ids: String, next: String? = null, waiting: Int = 0, likely: Int? = null) =
        """{"items":[${ids.joinToString(",") { FakeServer.item(it) }}],"more":${next != null}${next?.let { ""","next":"$it"""" }.orEmpty()},"searched":120,"waiting":$waiting${likely?.let { ""","likely":$it""" }.orEmpty()}}"""

    private fun found(body: String) = server.on("/api/v1/libraries/family/search", body)

    private fun searches() = server.asked.filter { "/search?" in it }
    private fun stateReads() = server.asked.count { "/search/state" in it }

    private fun show(administrator: Boolean = false, library: Library = server.library(), rest: Long = 500, recheck: Long = 5_000) {
        model = SearchModel(Dates(), rest, recheck)
        rule.setContent {
            val density = LocalDensity.current
            val now = remember(round) { Library(library.client, library.info, round, MainScope()) {} }
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                FotelaTheme(isDark = dark) {
                    SearchContent(
                        model, now, administrator, server.images(context),
                        onOpen = { all, _ -> opened += all.map { it.id } }, onAlbum = { albums += it }, onCollection = { collections += it },
                    )
                }
            }
        }
    }

    private fun typeIn(text: String) = rule.onNodeWithTag(FIELD_TAG).performTextInput(text)

    private fun until(what: String, condition: () -> Boolean) = try {
        rule.waitUntil(10_000) { condition() }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("never: $what\n${server.asked.joinToString("\n")}\n${rule.onRoot().printToString()}", e)
    }

    /** The text on the screen, not the field's own words. */
    private fun node(text: String) = rule.onNode(hasText(text) and !hasSetTextAction())

    private fun has(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun plural(id: Int, n: Int) = context.resources.getQuantityString(id, n, n)

    private fun ids(items: List<TimelineItem>) = items.map { it.id }

    /** Searches at once for [words], and waits for the photos. */
    private fun searchFor(words: String) {
        typeIn(words)
        rule.onNodeWithTag(FIELD_TAG).performImeAction()
        until("the photos of '$words' are shown") { model.shown }
        rule.waitForIdle()
    }

    /** As [searchFor], for a search that does not come to an end. */
    private fun startSearch(words: String) {
        typeIn(words)
        rule.onNodeWithTag(FIELD_TAG).performImeAction()
    }

    /** Has the shell keep a copy of [file]: the app and its files are removed when the run ends. */
    private fun keep(file: File) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.executeShellCommand("mkdir -p $SHOTS").use { ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        val (out, input) = automation.executeShellCommandRw("dd of=$SHOTS/${file.name}")
        ParcelFileDescriptor.AutoCloseOutputStream(input).use { it.write(file.readBytes()) }
        ParcelFileDescriptor.AutoCloseInputStream(out).use { it.readBytes() }
    }

    /** Writes a picture of the screen, light and dark, for [name]. */
    private fun shoot(name: String, both: Boolean = true) {
        val folder = File(context.getExternalFilesDir(null), "shots-10").apply { mkdirs() }
        for (night in if (both) listOf(false, true) else listOf(false)) {
            dark = night
            rule.waitForIdle()
            Thread.sleep(400)
            val file = File(folder, "$name-${if (night) "dark" else "light"}.png")
            file.outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(file.length() > 0)
            keep(file)
        }
        dark = false
    }

    @Test
    fun before_a_server_there_is_the_explanation_and_a_way_to_set_up_sync() {
        var set = 0
        rule.setContent { FotelaTheme { SearchScreen(null, { set++ }, { _, _ -> }, {}, {}) } }
        node(string(R.string.search_unbound_title)).assertExists()
        node(string(R.string.search_unbound_detail)).assertExists()
        node(string(R.string.search)).assertExists()
        node(string(R.string.set_up_sync)).performClick()
        assertEquals(1, set)
        shoot("before-a-server")
    }

    @Test
    fun typing_sends_one_search_once_the_words_rest_and_the_search_key_sends_it_at_once() {
        serve()
        found(results("a", "b"))
        show()
        until("the server's features are read") { model.canSearch }
        typeIn("birthday ")
        typeIn("cake")
        assertEquals("nothing is asked for while the words are typed", 0, searches().size)
        until("the search is sent") { searches().isNotEmpty() }
        Thread.sleep(800)
        assertEquals(listOf("GET /api/v1/libraries/family/search?q=birthday%20cake&size=60"), searches())

        rule.onNodeWithTag(FIELD_TAG).performTextInput(" party")
        rule.onNodeWithTag(FIELD_TAG).performImeAction()
        until("the search key sends it") { searches().size == 2 }
        assertTrue(searches().last().contains("q=birthday%20cake%20party"))
        Thread.sleep(800)
        assertEquals("the rest of the words does not send it again", 2, searches().size)
    }

    @Test
    fun emptied_words_clear_the_photos_at_once() {
        serve()
        found(results("a", "b"))
        show()
        searchFor("cake")
        assertEquals(2, model.shownItems.size)
        rule.onNodeWithContentDescription(string(R.string.search_clear)).performClick()
        until("the photos are gone") { model.shownItems.isEmpty() && !model.shown }
        node(string(R.string.search_describe)).assertExists()
        val before = searches().size
        Thread.sleep(800)
        assertEquals(before, searches().size)
    }

    @Test
    fun an_older_answer_that_comes_late_is_not_shown() {
        serve()
        val late = CountDownLatch(1)
        server.on("/api/v1/libraries/family/search") { request ->
            if ("q=old" in request.target) {
                release.await(5, TimeUnit.SECONDS)
                late.countDown()
                MockResponse(200, body = results("old1", "old2"))
            } else {
                MockResponse(200, body = results("new1"))
            }
        }
        show()
        until("the features are read") { model.canSearch }
        typeIn("old")
        rule.onNodeWithTag(FIELD_TAG).performImeAction()
        until("the old search is asked for") { searches().size == 1 }
        rule.onNodeWithContentDescription(string(R.string.search_clear)).performClick()
        searchFor("new")
        release.countDown()
        assertTrue(late.await(5, TimeUnit.SECONDS))
        Thread.sleep(500)
        rule.waitForIdle()
        assertEquals(listOf("new1"), ids(model.shownItems))
    }

    @Test
    fun the_likely_ones_come_first_and_the_rest_only_when_asked_for_in_the_servers_order_and_none_twice() {
        serve()
        found(results("a", "b", "c", "d", next = "p2", likely = 2))
        server.on("/api/v1/libraries/family/search", query = "after=p2") { MockResponse(200, body = results("d", "e", "f", likely = 2)) }
        show()
        searchFor("cake")
        assertEquals(listOf("a", "b"), ids(model.shownItems))
        node(string(R.string.search_less_likely)).assertDoesNotExist()
        node(string(R.string.search_show_less_likely)).assertExists()
        node(string(R.string.search_show_more)).assertDoesNotExist()

        node(string(R.string.search_show_less_likely)).performClick()
        assertEquals(listOf("a", "b", "c", "d"), ids(model.shownItems))
        assertEquals("the rest was there already", 1, searches().size)
        node(string(R.string.search_less_likely)).assertExists()

        node(string(R.string.search_show_more)).performClick()
        until("the rest is added") { model.shownItems.size == 6 }
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), ids(model.shownItems))
        node(string(R.string.search_show_more)).assertDoesNotExist()
    }

    @Test
    fun after_a_change_the_photos_are_read_again_as_many_as_were_there_and_a_failure_keeps_them() {
        serve()
        found(results("a", "b", next = "p2"))
        server.on("/api/v1/libraries/family/search", query = "after=p2") { MockResponse(200, body = results("c", "d", next = "p3")) }
        show()
        searchFor("cake")
        node(string(R.string.search_show_more)).performClick()
        until("the second page is in") { model.shownItems.size == 4 }
        // "a" was moved to the trash.
        found(results("b", "c", next = "q2"))
        server.on("/api/v1/libraries/family/search", query = "after=q2") { MockResponse(200, body = results("d", "e")) }
        rule.runOnIdle { round++ }
        until("the photos are read again") { ids(model.shownItems) == listOf("b", "c", "d", "e") }
        assertTrue(model.shown)
        server.on("/api/v1/libraries/family/search", """{"error":"busy","code":"internal"}""", status = 500)
        val before = searches().size
        rule.runOnIdle { round++ }
        until("they are asked for once more") { searches().size > before }
        Thread.sleep(300)
        rule.waitForIdle()
        assertEquals(listOf("b", "c", "d", "e"), ids(model.shownItems))
        assertEquals(null, model.failed)
    }

    @Test
    fun a_server_that_was_away_at_first_is_asked_again_whether_it_finds_photos() {
        serve()
        server.on("/api/v1", "", status = 502)
        show()
        until("it is asked") { server.asked.any { it == "GET /api/v1" } }
        rule.waitForIdle()
        assertEquals(false, model.canSearch)
        serve()
        rule.runOnIdle { round++ }
        until("photos can be searched") { model.canSearch }
    }

    @Test
    fun a_filter_for_somebody_who_is_no_longer_there_goes_away() {
        serve()
        found(results("a"))
        server.on("/api/v1/libraries/family/faces", FACES)
        server.on("/api/v1/libraries/family/people", """{"people":[{"person_id":"P1","name":"Robin","faces":3}],"more":false}""")
        show()
        until("the people are read") { model.people.isNotEmpty() }
        rule.runOnIdle { model.setPerson("P1") }
        server.on("/api/v1/libraries/family/people", """{"people":[{"person_id":"P2","name":"Kim","faces":3}],"more":false}""")
        rule.runOnIdle { round++ }
        until("the filter is gone") { model.filters.person == null }
        assertEquals(listOf("Kim"), model.people.map { it.name })
    }

    @Test
    fun the_words_are_kept_for_nobody_after_logging_out_and_never_by_android() {
        serve()
        found(results("a"))
        val library = server.library()
        val turned = StateRestorationTester(rule)
        turned.setContent {
            // A model of its own each time, as after Android ended the app.
            val mine = remember { SearchModel(Dates()) }
            model = mine
            FotelaTheme { SearchContent(mine, library, false, server.images(context), { _, _ -> }, {}, {}) }
        }
        typeIn("a secret")
        until("the model has the words") { model.query == "a secret" }
        turned.emulateSavedInstanceStateRestore()
        until("the app starts again") { model.query.isEmpty() }
        rule.onNodeWithTag(FIELD_TAG).assert(hasText(""))
        until("photos can be searched") { model.canSearch && model.standing != null }
        searchFor("another secret")
        rule.runOnIdle { model.forget() }
        assertEquals("", model.query)
        assertTrue(model.items.isEmpty() && !model.shown && model.found.tags.isEmpty())
    }

    @Test
    fun more_likely_ones_are_asked_for_with_the_next_of_the_page_before() {
        serve()
        found(results("a", "b", next = "p2"))
        server.on("/api/v1/libraries/family/search", query = "after=p2") { MockResponse(200, body = results("c", "d", next = "p3")) }
        server.on("/api/v1/libraries/family/search", query = "after=p3") { MockResponse(200, body = results("e")) }
        show()
        searchFor("cake")
        node(string(R.string.search_show_more)).performClick()
        until("the second page is in") { model.shownItems.size == 4 }
        node(string(R.string.search_show_more)).performClick()
        until("the third page is in") { model.shownItems.size == 5 }
        assertEquals(listOf("a", "b", "c", "d", "e"), ids(model.shownItems))
        assertTrue(searches()[1].endsWith("&after=p2"))
        assertTrue(searches()[2].endsWith("&after=p3"))
        assertEquals(3, searches().size)
        node(string(R.string.search_show_more)).assertDoesNotExist()
    }

    @Test
    fun each_filter_is_in_the_request_and_taking_it_away_takes_it_out() {
        serve()
        server.on("/api/v1/libraries/family/faces", FACES)
        server.on("/api/v1/libraries/family/people", """{"people":[{"person_id":"p1","name":"Ann","faces":3}],"more":false}""")
        found(results("a", "b"))
        show()
        searchFor("cake")
        val today = LocalDate.now().toString()

        node(string(R.string.favourites)).performClick()
        until("favourites are asked for") { searches().last().contains("favorite=1") }
        until("it is shown") { has(string(R.string.search_found_filtered, "2 photos", "1 filter on")) }
        node(string(R.string.favourites)).performClick()
        until("favourites are taken out") { searches().size == 3 && !searches().last().contains("favorite") }

        node(string(R.string.search_from)).performClick()
        node(string(R.string.search_day_ok)).performClick()
        until("the day is asked for") { searches().last().contains("from=$today") }
        val chip = string(R.string.search_day_chip, string(R.string.search_from), Dates(context).short(LocalDate.now()))
        node(chip).assertExists()

        node(string(R.string.search_to)).performClick()
        node(string(R.string.search_day_ok)).performClick()
        until("both days are asked for") { searches().last().contains("from=$today&to=$today") }

        node(string(R.string.search_person)).performClick()
        node("Ann").performClick()
        until("the person is asked for") { searches().last().contains("&person=p1") }

        rule.onNodeWithContentDescription(string(R.string.search_remove_filter, string(R.string.search_person))).performScrollTo().performClick()
        until("the person is taken out") { !searches().last().contains("person") }
        rule.onNodeWithContentDescription(string(R.string.search_remove_filter, string(R.string.search_to))).performScrollTo().performClick()
        until("the second day is taken out") { !searches().last().contains("to=") && searches().last().contains("from=") }
        rule.onNodeWithContentDescription(string(R.string.search_remove_filter, string(R.string.search_from))).performScrollTo().performClick()
        until("the first day is taken out") { searches().last().let { !it.contains("from=") && !it.contains("to=") } }
        assertEquals("q=cake&size=60", searches().last().substringAfter("search?"))
    }

    @Test
    fun from_after_to_asks_nothing_and_says_so() {
        serve()
        found(results("a"))
        show()
        searchFor("cake")
        val before = searches().size
        rule.runOnUiThread { model.setFrom("2026-10-02") }
        until("the first date is asked for") { searches().size == before + 1 && model.shown }
        val asked = searches().size
        rule.runOnUiThread { model.setTo("2026-10-01") }
        until("it is said") { has(string(R.string.search_backwards)) }
        node(string(R.string.search_describe)).assertDoesNotExist()
        Thread.sleep(800)
        assertEquals(asked, searches().size)
        rule.runOnUiThread { model.setTo("2026-10-03") }
        until("it is asked for again") { searches().size == asked + 1 && model.shown }
        assertFalse(has(string(R.string.search_backwards)))
        shoot("backwards", both = false)
    }

    @Test
    fun a_server_without_photo_search_finds_names_only_and_never_asks_for_photos() {
        serve(photos = false)
        show()
        rule.onNode(hasText(string(R.string.search_hint_names)), useUnmergedTree = true).assertExists()
        node(string(R.string.search_names_hint)).assertExists()
        shoot("nothing-typed")
        typeIn("zebra")
        node(string(R.string.search_nothing_named, "zebra")).assertExists()
        rule.onNodeWithContentDescription(string(R.string.search_clear)).performClick()
        typeIn("snow")
        node("snow").assertExists()
        node(string(R.string.search_from)).assertDoesNotExist()
        node(string(R.string.search_describe)).assertDoesNotExist()
        rule.onNodeWithTag(FIELD_TAG).performImeAction()
        Thread.sleep(800)
        assertEquals(emptyList<String>(), searches())
        assertEquals(0, stateReads())
    }

    @Test
    fun a_search_that_is_not_ready_says_why_and_asks_again_while_it_is_being_checked() {
        serve(state = notReady("the model is being checked", checking = true))
        found(results("a", "b"))
        show(administrator = true, recheck = 150)
        typeIn("cake")
        rule.onNodeWithTag(FIELD_TAG).performImeAction()
        until("it says why") { has(string(R.string.search_not_ready_reason, "the model is being checked")) }
        node(string(R.string.search_not_ready_admin)).assertExists()
        until("the state is read again and again") { stateReads() >= 3 }
        assertEquals("no photos are asked for meanwhile", 0, searches().size)
        shoot("not-ready")

        server.on("/api/v1/libraries/family/search/state", ready)
        until("the photos are searched for once it is ready") { model.shown }
        assertEquals(2, model.shownItems.size)
        val reads = stateReads()
        Thread.sleep(600)
        assertEquals("it is not asked again once it is ready", reads, stateReads())
    }

    @Test
    fun the_hint_for_administrators_is_not_shown_to_others_and_a_reason_may_be_missing() {
        serve(state = notReady(null, checking = false))
        show(administrator = false)
        typeIn("cake")
        rule.onNodeWithTag(FIELD_TAG).performImeAction()
        until("it says so") { has(string(R.string.search_not_ready)) }
        assertFalse(has(string(R.string.search_not_ready_admin)))
        val reads = stateReads()
        Thread.sleep(500)
        assertEquals("a state that is not being checked is read once", reads, stateReads())
    }

    @Test
    fun a_search_moved_to_another_model_starts_over_but_not_for_ever() {
        serve()
        server.on("/api/v1/libraries/family/search", """{"error":"moved","code":"search_moved"}""", status = 410)
        show()
        startSearch("cake")
        until("it gives up") { model.failed != null }
        rule.waitForIdle()
        Thread.sleep(600)
        assertEquals("asked, and from the start twice more", 3, searches().size)
        node(string(R.string.search_failed)).assertExists()
    }

    @Test
    fun a_search_that_finds_search_off_shows_why_when_the_state_says_so() {
        serve()
        server.on("/api/v1/libraries/family/search", """{"error":"off","code":"search_off"}""", status = 503)
        server.on("/api/v1/libraries/family/search/state") { MockResponse(200, body = if (searches().isEmpty()) ready else notReady("it is off", checking = false)) }
        show()
        startSearch("cake")
        until("the state says why") { has(string(R.string.search_not_ready_reason, "it is off")) }
    }

    @Test
    fun a_search_that_finds_search_off_shows_the_failure_when_the_state_says_it_can_be_used() {
        serve()
        server.on("/api/v1/libraries/family/search", """{"error":"off","code":"search_off"}""", status = 503)
        show()
        startSearch("cake")
        until("the failure is shown") { model.failed != null }
        rule.waitForIdle()
        node(string(R.string.search_failed)).assertExists()
        assertEquals("it is not asked again at once", 1, searches().size)
    }

    @Test
    fun the_six_sentences_are_each_shown_in_their_state() {
        serve()
        server.on("/api/v1/libraries/family/search") { request ->
            when {
                "q=slow" in request.target -> { release.await(8, TimeUnit.SECONDS); MockResponse(200, body = results("s1")) }
                "q=broken" in request.target -> MockResponse(500, body = """{"error":"broken","code":"internal"}""")
                else -> MockResponse(200, body = results("a", "b", "c", waiting = 214))
            }
        }
        show()
        until("the features are read") { model.canSearch }
        // 3 (no words)
        node(string(R.string.search_describe)).assertExists()
        shoot("nothing-typed-photos")
        // 5 (under way)
        typeIn("slow")
        rule.onNodeWithTag(FIELD_TAG).performImeAction()
        until("it says it is searching") { has(string(R.string.search_searching)) }
        rule.onNodeWithTag(FIELD_TAG).assertIsEnabled()
        release.countDown()
        until("the slow one is in") { model.shown }
        // 4 (failed) and trying again
        rule.onNodeWithContentDescription(string(R.string.search_clear)).performClick()
        typeIn("broken")
        rule.onNodeWithTag(FIELD_TAG).performImeAction()
        until("the failure is shown") { has(string(R.string.search_failed)) }
        node(string(R.string.server_refused, "broken")).assertExists()
        node(string(R.string.try_again)).assertExists()
        shoot("failed", both = false)
        val before = searches().size
        node(string(R.string.try_again)).performClick()
        until("it asks again") { searches().size == before + 1 }
        until("it fails again") { has(string(R.string.search_failed)) }
        // 6 (found), with the photos not searched
        rule.onNodeWithContentDescription(string(R.string.search_clear)).performClick()
        searchFor("cake")
        node("3 photos").assertExists()
        node(plural(R.plurals.search_not_searched, 214)).assertExists()
        assertEquals(3, rule.onAllNodesWithContentDescription("Photo", substring = true).fetchSemanticsNodes().size)
        shoot("found")
        fontScale = 2f
        rule.waitForIdle()
        shoot("found-font-2", both = false)
        fontScale = 1f
    }

    @Test
    fun a_search_with_filters_says_how_many_are_on_and_one_photo_is_singular() {
        serve()
        found(results("a", waiting = 1))
        show()
        until("the features are read") { model.canSearch }
        node(string(R.string.favourites)).performClick()
        searchFor("cake")
        node(string(R.string.search_found_filtered, "1 photo", "1 filter on")).assertExists()
        node(plural(R.plurals.search_not_searched, 1)).assertExists()
        shoot("filtered")
    }

    @Test
    fun no_close_matches_when_only_less_likely_ones_are_there_and_no_photos_match_when_there_are_none() {
        serve()
        server.on("/api/v1/libraries/family/search") { request ->
            MockResponse(200, body = if ("q=none" in request.target) results() else results("a", "b", likely = 0))
        }
        show()
        searchFor("vague")
        node(string(R.string.search_no_close)).assertExists()
        node(string(R.string.search_show_less_likely)).assertExists()
        shoot("no-close")
        node(string(R.string.search_show_less_likely)).performClick()
        node("2 photos").assertExists()
        node(string(R.string.search_less_likely)).assertExists()
        shoot("less-likely")

        rule.onNodeWithContentDescription(string(R.string.search_clear)).performClick()
        searchFor("none")
        node(string(R.string.search_no_match)).assertExists()
        shoot("no-match")
    }

    @Test
    fun the_matched_part_is_bold_for_a_name_with_an_emoji_before_the_match() {
        serve(photos = false)
        show()
        typeIn("sea")
        until("the names match") { model.found.tags.size == 2 }
        val node = node("🌊 sea").fetchSemanticsNode()
        val text = node.config[SemanticsProperties.Text].first()
        val bold = text.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }
        assertEquals(1, bold.size)
        assertEquals("sea", text.text.substring(bold.single().start, bold.single().end))
        assertEquals(3, bold.single().start)
        // A name that starts with the match has it bold from its start.
        val plain = node("sea").fetchSemanticsNode().config[SemanticsProperties.Text].first()
        assertEquals(listOf(0 to 3), plain.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }.map { it.start to it.end })
    }

    @Test
    fun a_tag_an_album_and_a_month_each_call_their_own_way_on() {
        serve(photos = false)
        show()
        val month = Dates().month(YearMonth.of(2026, 10))
        typeIn("sea")
        until("the names match") { model.found.albums.isNotEmpty() && model.tagItems != null }
        node(string(R.string.tags)).assertExists()
        node(string(R.string.albums)).assertExists()
        node("snow").assertDoesNotExist()
        node("sea").performClick()
        assertEquals(listOf<Collected>(Collected.Tag("sea")), collections)
        node("Sea trip").performClick()
        assertEquals(listOf("A1"), albums)
        node(string(R.string.search_tagged, "sea")).assertExists()
        node(string(R.string.search_see_all)).performClick()
        assertEquals(listOf<Collected>(Collected.Tag("sea"), Collected.Tag("sea")), collections)
        assertTrue("the best tag's first photos are asked for", server.asked.any { "assets?tag=sea" in it && "limit=12" in it })
        rule.onAllNodesWithContentDescription("Photo", substring = true).fetchSemanticsNodes().let { assertEquals(2, it.size) }
        rule.onAllNodesWithContentDescription("Photo", substring = true)[0].performClick()
        assertEquals(listOf(listOf("t1", "t2")), opened)
        shoot("names")

        rule.onNodeWithContentDescription(string(R.string.search_clear)).performClick()
        typeIn(month.take(3))
        until("the month matches") { model.found.months.isNotEmpty() }
        node(string(R.string.search_months)).assertExists()
        rule.onNode(hasText(month)).performClick()
        assertEquals(Collected.Month("2026-10"), collections.last())
    }

    @Test
    fun the_words_are_still_there_after_another_tab_and_the_names_are_not_read_again() {
        serve(photos = false)
        val library = server.library()
        rule.setContent {
            FotelaTheme {
                Box {
                    if (tab == 0) SearchScreen(library, {}, { _, _ -> }, {}, {}) else Text("elsewhere")
                }
            }
        }
        typeIn("snow")
        node("snow").assertExists()
        val reads = server.asked.count { "/tags" in it }
        tab = 1
        rule.waitForIdle()
        node("elsewhere").assertExists()
        tab = 0
        rule.waitForIdle()
        rule.onNodeWithTag(FIELD_TAG).assertTextContains("snow")
        node("snow").assertExists()
        assertEquals(reads, server.asked.count { "/tags" in it })
    }

    @Test
    fun the_list_of_photos_is_there_for_scrolling_when_names_follow() {
        serve()
        found(results("a", "b", "c"))
        show()
        searchFor("sea")
        until("the names are below") { model.found.tags.isNotEmpty() }
        rule.onNodeWithTag(PHOTO_LIST_TAG).performScrollToNode(hasText(string(R.string.search_tagged, "sea")))
        node(string(R.string.search_see_all)).assertExists()
    }

    @Test
    fun several_requests_for_the_state_and_names_are_counted_so_that_none_is_made_over_and_over() {
        serve()
        found(results("a"))
        val calls = AtomicInteger()
        server.on("/api/v1/libraries/family/tags") { calls.incrementAndGet(); MockResponse(200, body = """{"tags":[]}""") }
        show()
        searchFor("cake")
        Thread.sleep(600)
        assertEquals(1, calls.get())
        assertEquals(1, stateReads())
    }

    private companion object {
        const val FACES = """{"enabled":true,"model":"m","models":[],"progress":{"done":1,"total":1,"running":false},"counts":{"people":1,"suggestions":0,"groups":0,"few":0,"skipped":0,"unmatched":0}}"""
        const val SHOTS = "/data/local/tmp/shots-10"
    }
}
