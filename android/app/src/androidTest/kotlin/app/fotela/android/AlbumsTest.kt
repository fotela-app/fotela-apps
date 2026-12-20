package app.fotela.android

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.junit4.StateRestorationTester
import android.graphics.Bitmap
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.Library
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.albums.AlbumScreen
import app.fotela.android.ui.albums.AlbumsScreen
import app.fotela.android.ui.albums.Collected
import app.fotela.android.ui.albums.CollectionScreen
import app.fotela.android.ui.albums.TagsScreen
import app.fotela.android.ui.albums.albumSpan
import app.fotela.android.ui.photos.Dates
import java.io.File
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.TimelineItem

/** The Albums tab, an album, the collections and the tags, read from a made-up server. */
@RunWith(AndroidJUnit4::class)
class AlbumsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val server = FakeServer()
    private val images = server.images(context)
    private val look = InstrumentationRegistry.getArguments().getString("shots")

    @After fun tidy() = server.close()

    private fun text(id: Int) = context.getString(id)

    /** [look] names the look of a screenshot; a test of behaviour is shown in the phone's own. */
    private fun show(content: @Composable () -> Unit) = rule.setContent {
        val density = LocalDensity.current
        val big = look?.startsWith("big") == true
        CompositionLocalProvider(LocalDensity provides if (big) Density(density.density, fontScale = 2f) else density) {
            FotelaTheme(isDark = if (look == null) isSystemInDarkTheme() else look.endsWith("dark")) { Box(Modifier.fillMaxSize()) { content() } }
        }
    }

    private fun until(what: String, condition: () -> Boolean) = try {
        rule.waitUntil(10_000) { condition() }
    } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        throw AssertionError("never: $what", e)
    }

    private fun shown(text: String) = until("\"$text\" is shown") { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** The keyboard is up, which is what lets a person type at once. */
    private fun keyboardUp() = until("the keyboard is open") {
        val insets = rule.activity.window.decorView.rootWindowInsets
        insets != null && WindowInsetsCompat.toWindowInsetsCompat(insets).isVisible(WindowInsetsCompat.Type.ime())
    }

    private fun described(description: String) =
        until("\"$description\" is shown") { rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty() }

    private fun albumJson(id: String, title: String, count: Int = 3) = """{"album_id":"$id","title":"$title","count":$count}"""

    /** What the server answers for the library's albums and favourites. */
    private fun answer(albums: List<String>, favourites: List<String> = emptyList()) {
        server.on("/api/v1/libraries/family/albums", """{"albums":[${albums.joinToString(",")}]}""")
        server.on("/api/v1/libraries/family/assets/ids", """{"ids":[${favourites.joinToString(",") { "\"$it\"" }}]}""")
        server.on("/api/v1/libraries/family/assets", FakeServer.page(*favourites.map { FakeServer.item(it, favourite = true) }.toTypedArray()))
    }

    private val photos = listOf(
        FakeServer.item("p1", "2026-10-18T18:42:10"),
        FakeServer.item("p2", "2026-10-17T09:00:00"),
        FakeServer.item("p3", "2026-09-30T20:15:00"),
    )

    /** The album A1 with the photos p1 to p3; [mine] says whether the library lists it as its own. */
    private fun answerAlbum(mine: Boolean = true) {
        server.on("/api/v1/albums/A1", albumJson("A1", "Trip"))
        server.on("/api/v1/albums/A1/assets", FakeServer.page(*photos.toTypedArray()))
        server.on("/api/v1/libraries/family/albums", """{"albums":[${if (mine) albumJson("A1", "Trip") else ""}]}""")
    }

    private fun albumScreen(library: Library, opened: MutableList<Triple<List<String>, String, Album?>> = ArrayList(), back: () -> Unit = {}) = show {
        AlbumScreen(library, "A1", { all, one, album -> opened += Triple(all.map(TimelineItem::id), one.id, album) }, back, images)
    }

    @Test
    fun a_photo_of_an_album_shown_by_somebody_else_is_opened_to_be_looked_at_only() {
        answerAlbum(mine = false)
        val own = ArrayList<String>()
        val shown = ArrayList<String>()
        show {
            AlbumScreen(server.library(), "A1", { _, one, _ -> own += one.id }, {}, images, onOpenShown = { all, one -> shown += "${one.id} of ${all.size}" })
        }
        shown("Trip")
        photo(1).performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), own)
        assertEquals(listOf("p2 of 3"), shown)
        assertEquals(false, server.library().shownOnly().canWrite)
    }

    private fun photo(at: Int) = rule.onAllNodesWithContentDescription(text(R.string.timeline_photo), substring = true)[at]

    private fun openMenu() {
        described(text(R.string.more_actions))
        rule.onNodeWithContentDescription(text(R.string.more_actions)).performClick()
    }

    /** Presses it twice before the screen can have drawn again. */
    private fun pressTwice(label: String) = rule.runOnUiThread {
        val press = rule.onNodeWithText(label).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        repeat(2) { press() }
    }

    @Test
    fun before_a_server_there_is_the_explanation_and_its_button() {
        var pressed = 0
        show { AlbumsScreen(null, { pressed++ }, {}, {}, images) }
        rule.onNodeWithText(text(R.string.albums_no_server_title)).assertExists()
        rule.onNodeWithText(text(R.string.albums_no_server_detail)).assertExists()
        rule.onNodeWithText(text(R.string.albums)).assertExists()
        rule.onNodeWithContentDescription(text(R.string.back)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.set_up_sync)).performClick()
        assertEquals(1, pressed)
    }

    @Test
    fun favourites_come_first_when_there_are_any_and_are_not_there_when_there_are_none() {
        answer(listOf(albumJson("A1", "Trip"), albumJson("A2", "Home")), favourites = listOf("p1", "p2"))
        val opened = ArrayList<Collected>()
        show { AlbumsScreen(server.library(), {}, {}, { opened += it }, images) }
        shown("Trip")
        val first = rule.onNodeWithText(text(R.string.favourites)).getBoundsInRoot()
        val second = rule.onNodeWithText("Trip").getBoundsInRoot()
        assertTrue("Favourites is before the first album", first.left < second.left && first.top == second.top)
        rule.onNodeWithText("2 items").assertExists()
        assertTrue("the cover of Favourites is its newest photo", server.asked.any { "favorite=1" in it && "limit=1" in it })
        rule.onNodeWithText(text(R.string.favourites)).performClick()
        assertEquals(listOf<Collected>(Collected.Favourites), opened)
    }

    @Test
    fun there_is_no_favourites_card_when_nothing_is_a_favourite() {
        answer(listOf(albumJson("A1", "Trip")))
        show { AlbumsScreen(server.library(), {}, {}, {}, images) }
        shown("Trip")
        rule.onNodeWithText(text(R.string.favourites)).assertDoesNotExist()
        assertTrue("no cover was asked for", server.asked.none { "limit=1" in it })
    }

    @Test
    fun albums_are_in_the_servers_order() {
        answer(listOf(albumJson("A1", "Zebra"), albumJson("A2", "Apple")))
        show { AlbumsScreen(server.library(), {}, {}, {}, images) }
        shown("Zebra")
        assertTrue(rule.onNodeWithText("Zebra").getBoundsInRoot().left < rule.onNodeWithText("Apple").getBoundsInRoot().left)
    }

    @Test
    fun no_albums_says_so_and_a_writer_can_make_one_and_a_reader_cannot() {
        answer(emptyList())
        show { AlbumsScreen(server.library(), {}, {}, {}, images) }
        shown(text(R.string.albums_empty_title))
        rule.onNodeWithText(text(R.string.albums_empty_detail)).assertExists()
        rule.onNodeWithText(text(R.string.albums_new)).assertExists()
    }

    @Test
    fun a_reader_has_no_way_to_make_an_album() {
        answer(listOf(albumJson("A1", "Trip")))
        show { AlbumsScreen(server.library(level = "reader"), {}, {}, {}, images) }
        shown("Trip")
        rule.onNodeWithContentDescription(text(R.string.albums_new)).assertDoesNotExist()
    }

    @Test
    fun a_reader_with_no_albums_is_not_offered_a_new_one() {
        answer(emptyList())
        show { AlbumsScreen(server.library(level = "reader"), {}, {}, {}, images) }
        shown(text(R.string.albums_empty_title))
        rule.onNodeWithText(text(R.string.albums_new)).assertDoesNotExist()
    }

    @Test
    fun a_new_album_is_sent_with_the_title_trimmed_and_is_opened() {
        answer(listOf(albumJson("A1", "Trip")))
        val opened = CopyOnWriteArrayList<String>()
        show { AlbumsScreen(server.library(), {}, { opened += it }, {}, images) }
        described(text(R.string.albums_new))
        rule.onNodeWithContentDescription(text(R.string.albums_new)).performClick()
        keyboardUp()
        rule.onNodeWithText(text(R.string.albums_create)).assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextInput("   ")
        rule.onNodeWithText(text(R.string.albums_create)).assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextInput("  Holiday  ")
        rule.onNodeWithText(text(R.string.albums_create)).assertIsEnabled().performClick()
        until("the album is opened") { opened.isNotEmpty() }
        assertEquals(1, server.changes.size)
        val body = server.changes.single()
        assertTrue(body, "\"title\":\"Holiday\"" in body)
        assertTrue(body, "album.create" in body)
        assertTrue("the album opened is the one sent: $body", opened.single() in body)
    }

    @Test
    fun a_refusal_of_a_new_album_is_said_in_the_dialog_and_keeps_what_was_typed() {
        answer(listOf(albumJson("A1", "Trip")))
        server.made = 409 to """{"error":"title taken","code":"conflict"}"""
        val opened = CopyOnWriteArrayList<String>()
        show { AlbumsScreen(server.library(), {}, { opened += it }, {}, images) }
        described(text(R.string.albums_new))
        rule.onNodeWithContentDescription(text(R.string.albums_new)).performClick()
        keyboardUp()
        rule.onNode(hasSetTextAction()).performTextInput("Holiday")
        rule.onNodeWithText(text(R.string.albums_create)).performClick()
        shown(context.getString(R.string.server_refused, "title taken"))
        rule.onNode(hasSetTextAction()).assert(hasText("Holiday"))
        assertTrue(opened.isEmpty())
        // It can be sent again, for the same album, once the server takes it.
        val first = server.changes.single()
        server.made = 200 to """{"op_id":"01MA9C7S2NSHG29DE94EJRMZNX","seq":1,"left_out":[]}"""
        rule.onNodeWithText(text(R.string.albums_create)).performClick()
        until("it is opened") { opened.isNotEmpty() }
        assertEquals(2, server.changes.size)
        assertTrue(first, opened.single() in first && opened.single() in server.changes.last())
    }

    @Test
    fun pressing_create_twice_makes_one_album() {
        answer(listOf(albumJson("A1", "Trip")))
        val opened = CopyOnWriteArrayList<String>()
        show { AlbumsScreen(server.library(), {}, { opened += it }, {}, images) }
        described(text(R.string.albums_new))
        rule.onNodeWithContentDescription(text(R.string.albums_new)).performClick()
        rule.onNode(hasSetTextAction()).performTextInput("Holiday")
        pressTwice(text(R.string.albums_create))
        until("the album is opened") { opened.isNotEmpty() }
        rule.waitForIdle()
        assertEquals(1, server.changes.size)
        assertEquals(1, opened.size)
    }

    @Test
    fun a_renamed_album_is_sent_with_the_title_trimmed() {
        answerAlbum()
        albumScreen(server.library())
        shown("Trip")
        openMenu()
        rule.onNodeWithText(text(R.string.album_rename)).performClick()
        // The title is selected, so what is typed takes its place.
        keyboardUp()
        rule.onNode(hasSetTextAction()).performTextInput(" Autumn ")
        rule.onAllNodesWithText(text(R.string.album_rename)).onLast().performClick()
        until("it is sent") { server.changes.isNotEmpty() }
        val body = server.changes.single()
        assertTrue(body, "album.rename" in body && "\"title\":\"Autumn\"" in body)
    }

    @Test
    fun a_deleted_album_is_asked_about_first_and_cancelling_deletes_nothing() {
        answerAlbum()
        var back = 0
        albumScreen(server.library(), back = { back++ })
        shown("Trip")
        openMenu()
        rule.onNodeWithText(text(R.string.album_delete)).performClick()
        shown(text(R.string.album_delete_title))
        rule.onNodeWithText(text(R.string.album_delete_detail)).assertExists()
        rule.onNodeWithText(text(R.string.cancel)).performClick()
        rule.waitForIdle()
        assertTrue(server.changes.isEmpty())
        assertEquals(0, back)

        openMenu()
        rule.onNodeWithText(text(R.string.album_delete)).performClick()
        shown(text(R.string.album_delete_title))
        rule.onAllNodesWithText(text(R.string.album_delete)).onLast().performClick()
        until("it goes back") { back == 1 }
        val body = server.changes.single()
        assertTrue(body, "album.delete" in body)
    }

    @Test
    fun an_album_deleted_here_is_not_said_to_be_gone_while_the_screen_leaves() {
        answerAlbum()
        var round by mutableIntStateOf(0)
        var back = 0
        show { AlbumScreen(server.library(round = round), "A1", { _, _, _ -> }, { back++ }, images) }
        shown("Trip")
        openMenu()
        rule.onNodeWithText(text(R.string.album_delete)).performClick()
        server.on("/api/v1/albums/A1", """{"error":"no such album","code":"not_found"}""", status = 404)
        rule.onAllNodesWithText(text(R.string.album_delete)).onLast().performClick()
        until("it goes back") { back == 1 }
        val before = server.asked.count { it == "GET /api/v1/albums/A1" }
        rule.runOnIdle { round++ }
        until("it is read again") { server.asked.count { it == "GET /api/v1/albums/A1" } > before }
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.album_gone)).assertDoesNotExist()
    }

    @Test
    fun turning_the_phone_keeps_the_title_typed_for_a_new_album() {
        answer(listOf(albumJson("A1", "Trip")))
        val library = server.library()
        val turned = StateRestorationTester(rule)
        turned.setContent { FotelaTheme { AlbumsScreen(library, {}, {}, {}, images) } }
        described(text(R.string.albums_new))
        rule.onNodeWithContentDescription(text(R.string.albums_new)).performClick()
        rule.onNode(hasSetTextAction()).performTextInput("Holiday")
        turned.emulateSavedInstanceStateRestore()
        rule.onNode(hasSetTextAction()).assert(hasText("Holiday"))
    }

    @Test
    fun a_deletion_that_fails_is_said_and_does_not_leave() {
        answerAlbum()
        server.made = 500 to """{"error":"disk full","code":"internal"}"""
        var back = 0
        albumScreen(server.library(), back = { back++ })
        shown("Trip")
        openMenu()
        rule.onNodeWithText(text(R.string.album_delete)).performClick()
        rule.onAllNodesWithText(text(R.string.album_delete)).onLast().performClick()
        shown(context.getString(R.string.server_refused, "disk full"))
        assertEquals(0, back)
    }

    @Test
    fun removing_takes_only_the_photos_picked_out_of_the_album_and_selecting_ends_when_it_went_through() {
        answerAlbum()
        albumScreen(server.library())
        shown("Trip")
        openMenu()
        rule.onNodeWithText(text(R.string.select)).performClick()
        rule.onNodeWithText(text(R.string.album_remove)).assertIsNotEnabled()
        photo(0).performClick()
        photo(2).performClick()
        rule.onNodeWithText(context.resources.getQuantityString(R.plurals.selected, 2, 2)).assertExists()
        rule.onNodeWithText(text(R.string.album_remove)).assertIsEnabled().performClick()
        until("it is sent") { server.changes.isNotEmpty() }
        val body = server.changes.single()
        assertTrue(body, "album.remove" in body && "p1" in body && "p3" in body)
        assertFalse(body, "p2" in body)
        until("selecting ends") { rule.onAllNodesWithText(text(R.string.album_remove)).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun a_removal_that_fails_is_said_and_the_selecting_goes_on() {
        answerAlbum()
        server.made = 500 to """{"error":"disk full","code":"internal"}"""
        albumScreen(server.library())
        shown("Trip")
        openMenu()
        rule.onNodeWithText(text(R.string.select)).performClick()
        photo(1).performClick()
        rule.onNodeWithText(text(R.string.album_remove)).performClick()
        shown(context.getString(R.string.server_refused, "disk full"))
        rule.onNodeWithText(text(R.string.album_remove)).assertIsEnabled()
        rule.onNodeWithText(context.resources.getQuantityString(R.plurals.selected, 1, 1)).assertExists()
    }

    @Test
    fun an_album_shown_by_somebody_else_has_no_menu_and_cannot_be_selected() {
        answerAlbum(mine = false)
        val opened = ArrayList<Triple<List<String>, String, Album?>>()
        albumScreen(server.library(), opened)
        shown("Trip")
        rule.onNodeWithContentDescription(text(R.string.more_actions)).assertDoesNotExist()
        photo(1).performClick()
        assertEquals(listOf("p1", "p2", "p3"), opened.single().first)
        assertEquals("p2", opened.single().second)
        assertNull("it may not be changed from the viewer", opened.single().third)
    }

    @Test
    fun an_album_for_a_reader_has_no_menu() {
        answerAlbum()
        val opened = ArrayList<Triple<List<String>, String, Album?>>()
        albumScreen(server.library(level = "reader"), opened)
        shown("Trip")
        rule.onNodeWithContentDescription(text(R.string.more_actions)).assertDoesNotExist()
        photo(0).performClick()
        assertNull(opened.single().third)
    }

    @Test
    fun a_photo_opened_from_an_album_is_given_with_all_the_others_in_the_order_shown_and_the_album() {
        answerAlbum()
        val opened = ArrayList<Triple<List<String>, String, Album?>>()
        albumScreen(server.library(), opened)
        shown("Trip")
        rule.onNodeWithText("3 items · September – October 2026").assertExists()
        photo(2).performClick()
        assertEquals(listOf("p1", "p2", "p3"), opened.single().first)
        assertEquals("p3", opened.single().second)
        assertEquals("A1", opened.single().third?.albumId)
    }

    @Test
    fun an_empty_album_says_how_to_fill_it() {
        server.on("/api/v1/albums/A1", albumJson("A1", "Trip", 0))
        server.on("/api/v1/albums/A1/assets", FakeServer.page())
        server.on("/api/v1/libraries/family/albums", """{"albums":[${albumJson("A1", "Trip", 0)}]}""")
        albumScreen(server.library())
        shown(text(R.string.album_empty_title))
        rule.onNodeWithText(text(R.string.album_empty_detail)).assertExists()
        rule.onNodeWithText("Trip").assertExists()
    }

    @Test
    fun the_span_of_an_album_is_one_month_two_months_of_a_year_two_years_or_nothing() {
        val dates = Dates(ZoneId.of("UTC"), Locale.UK)
        fun item(captured: String?) = TimelineItem("i", "image/jpeg", "1", false, 1.0, captured, null, null, false, false)
        fun span(vararg captured: String?) = albumSpan(captured.map(::item), dates) { a, b -> context.getString(R.string.album_span, a, b) }
        assertEquals("October 2026", span("2026-10-03T10:00:00", "2026-10-30T23:59:59"))
        assertEquals("September – October 2026", span("2026-10-03T10:00:00", "2026-09-30T23:59:59", null))
        assertEquals("2025 – 2026", span("2026-02-03T10:00:00", "2025-12-30T23:59:59"))
        assertNull(span(null, null))
        assertNull(span())
    }

    @Test
    fun an_album_that_is_gone_says_so() {
        server.on("/api/v1/albums/A1", """{"error":"no such album","code":"not_found"}""", status = 404)
        server.on("/api/v1/albums/A1/assets", """{"error":"no such album","code":"not_found"}""", status = 404)
        server.on("/api/v1/libraries/family/albums", """{"albums":[]}""")
        var back = 0
        albumScreen(server.library(), back = { back++ })
        shown(text(R.string.album_gone))
        rule.onNodeWithContentDescription(text(R.string.more_actions)).assertDoesNotExist()
        rule.onNodeWithContentDescription(text(R.string.back)).performClick()
        assertEquals(1, back)
    }

    @Test
    fun a_collection_has_its_title_and_how_many_photos_it_holds() {
        server.on("/api/v1/libraries/family/assets", FakeServer.page(photos[0], photos[1]))
        show { CollectionScreen(server.library(), Collected.Tag("holiday 2026/Italy"), { _, _ -> }, {}, images) }
        shown("2 items")
        rule.onNodeWithText("holiday 2026/Italy").assertExists()
        assertTrue(server.asked.toString(), server.asked.any { "tag=holiday%202026%2FItaly" in it })
    }

    @Test
    fun the_favourites_undated_and_month_collections_ask_for_their_own() {
        server.on("/api/v1/libraries/family/assets", FakeServer.page(photos[0]))
        server.on("/api/v1/libraries/family/months/2026-10", FakeServer.page(photos[0], photos[1], photos[2]))
        show { CollectionScreen(server.library(), Collected.Favourites, { _, _ -> }, {}, images) }
        shown("1 item")
        rule.onNodeWithText(text(R.string.favourites)).assertExists()
        assertTrue(server.asked.toString(), server.asked.any { "favorite=1" in it })
    }

    @Test
    fun the_undated_collection_asks_for_the_photos_without_a_date() {
        server.on("/api/v1/libraries/family/assets", FakeServer.page(FakeServer.item("u1", captured = null)))
        show { CollectionScreen(server.library(), Collected.Undated, { _, _ -> }, {}, images) }
        shown("1 item")
        rule.onNodeWithText(text(R.string.no_date)).assertExists()
        assertTrue(server.asked.toString(), server.asked.any { "undated=1" in it })
    }

    @Test
    fun a_month_is_titled_with_its_name_and_asks_for_that_month() {
        server.on("/api/v1/libraries/family/months/2026-10", FakeServer.page(photos[0], photos[1], photos[2]))
        val opened = ArrayList<Pair<List<String>, String>>()
        show { CollectionScreen(server.library(), Collected.Month("2026-10"), { list, one -> opened += list.map { it.id } to one.id }, {}, images) }
        shown("3 items")
        val title = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMMMy"), Locale.getDefault()).format(YearMonth.of(2026, 10))
        rule.onNodeWithText(title).assertExists()
        assertTrue(server.asked.toString(), server.asked.any { "/months/2026-10" in it })
        photo(1).performClick()
        assertEquals(listOf("p1", "p2", "p3") to "p2", opened.single())
    }

    @Test
    fun an_empty_collection_says_what_is_missing() {
        server.on("/api/v1/libraries/family/assets", FakeServer.page())
        show { CollectionScreen(server.library(), Collected.Favourites, { _, _ -> }, {}, images) }
        shown(text(R.string.collection_favourites_empty_title))
        rule.onNodeWithText(text(R.string.collection_favourites_empty_detail)).assertExists()
    }

    @Test
    fun the_tags_are_listed_in_the_servers_order_and_one_can_be_opened() {
        server.on("/api/v1/libraries/family/tags", """{"tags":[{"name":"zoo","count":12},{"name":"a b/c","count":1200}]}""")
        val opened = ArrayList<String>()
        show { TagsScreen(server.library(), { opened += it }, {}) }
        shown("zoo")
        assertTrue(rule.onNodeWithText("zoo").getBoundsInRoot().top < rule.onNodeWithText("a b/c").getBoundsInRoot().top)
        rule.onNodeWithText("12").assertExists()
        rule.onNodeWithText("a b/c").performClick()
        assertEquals(listOf("a b/c"), opened)
    }

    @Test
    fun no_tags_says_how_to_make_one() {
        server.on("/api/v1/libraries/family/tags", """{"tags":[]}""")
        show { TagsScreen(server.library(), {}, {}) }
        shown(text(R.string.tags_empty_title))
        rule.onNodeWithText(text(R.string.tags_empty_detail)).assertExists()
    }

    @Test
    fun a_server_that_is_away_says_so_and_can_be_asked_again() {
        answer(listOf(albumJson("A1", "Trip")))
        server.away = true
        show { AlbumsScreen(server.library(), {}, {}, {}, images) }
        shown(text(R.string.try_again))
        rule.onNodeWithText(context.getString(R.string.server_refused, "502")).assertExists()
    }

    // Screenshots, taken when the run is given `shots=light|dark|big|bigdark`; not a test of anything.
    private fun shoot(name: String) {
        rule.waitForIdle()
        Thread.sleep(1500)
        val picture = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), "$look-$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun zz_shots_albums() {
        assumeTrue(look != null)
        answer(listOf(albumJson("A1", "Trip to the coast", 42), albumJson("A2", "Home", 7), albumJson("A3", "A very long title that does not fit on one line", 1200)), favourites = listOf("p1", "p2"))
        show { AlbumsScreen(server.library(), {}, {}, {}, images) }
        shown("Home")
        shoot("albums")
    }

    @Test
    fun zz_shots_albums_empty() {
        assumeTrue(look != null)
        answer(emptyList())
        show { AlbumsScreen(server.library(), {}, {}, {}, images) }
        shown(text(R.string.albums_empty_title))
        shoot("albums-empty")
    }

    @Test
    fun zz_shots_albums_no_server() {
        assumeTrue(look != null)
        show { AlbumsScreen(null, {}, {}, {}, images) }
        shoot("albums-no-server")
    }

    @Test
    fun zz_shots_new_album() {
        assumeTrue(look != null)
        answer(listOf(albumJson("A1", "Trip")))
        show { AlbumsScreen(server.library(), {}, {}, {}, images) }
        described(text(R.string.albums_new))
        rule.onNodeWithContentDescription(text(R.string.albums_new)).performClick()
        rule.onNode(hasSetTextAction()).performTextInput("Holiday")
        shoot("new-album")
    }

    @Test
    fun zz_shots_album() {
        assumeTrue(look != null)
        answerAlbum()
        albumScreen(server.library())
        shown("Trip")
        shoot("album")
    }

    @Test
    fun zz_shots_album_selecting() {
        assumeTrue(look != null)
        answerAlbum()
        albumScreen(server.library())
        shown("Trip")
        openMenu()
        rule.onNodeWithText(text(R.string.select)).performClick()
        photo(0).performClick()
        shoot("album-selecting")
    }

    @Test
    fun zz_shots_album_menu() {
        assumeTrue(look != null)
        answerAlbum()
        albumScreen(server.library())
        shown("Trip")
        openMenu()
        shown(text(R.string.album_rename))
        shoot("album-menu")
    }

    @Test
    fun zz_shots_favourites() {
        assumeTrue(look != null)
        server.on("/api/v1/libraries/family/assets", FakeServer.page(*photos.toTypedArray()))
        show { CollectionScreen(server.library(), Collected.Favourites, { _, _ -> }, {}, images) }
        shown("3 items")
        shoot("favourites")
    }

    @Test
    fun zz_shots_tags() {
        assumeTrue(look != null)
        server.on("/api/v1/libraries/family/tags", """{"tags":[{"name":"holiday","count":120},{"name":"family","count":48},{"name":"a b/c","count":3}]}""")
        show { TagsScreen(server.library(), {}, {}) }
        shown("holiday")
        shoot("tags")
    }
}
