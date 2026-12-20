package app.fotela.android

import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.Library
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.organise.AddToAlbumSheet
import app.fotela.android.ui.organise.SelectionActions
import app.fotela.android.ui.organise.ShareOriginals
import app.fotela.android.ui.organise.TagSheet
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.TimelineItem

/** What can be done with the photos selected, against a made-up server. */
@RunWith(AndroidJUnit4::class)
class OrganiseTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val server = FakeServer()
    private var done by mutableIntStateOf(0)

    @After fun tidy() {
        server.close()
        shell("settings put system font_scale 1.0")
    }

    private fun item(id: String, favourite: Boolean = false, mime: String = "image/jpeg") =
        TimelineItem(id, mime, "1", false, 1.0, "2026-10-18T18:42:10", "$id.jpg", null, false, favourite)

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun changes(contains: String) = server.changes.count { contains in it }

    private fun until(what: String, condition: () -> Boolean) = try {
        rule.waitUntil(10_000) { condition() }
    } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        throw AssertionError("never: $what; changes: ${server.changes}", e)
    }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) = rule.setContent {
        FotelaTheme(isDark = false) { Box(Modifier.fillMaxSize()) { Box(Modifier.align(Alignment.BottomCenter)) { content() } } }
    }

    private fun bar(library: Library, picked: List<TimelineItem>) = show {
        SelectionActions(library, picked, onDone = { done++ })
    }

    @Test
    fun nothing_can_be_pressed_with_nothing_picked_and_a_reader_has_share_alone() {
        bar(server.library(), emptyList())
        for (label in listOf(R.string.organise_share, R.string.organise_album, R.string.organise_favourite, R.string.organise_tag, R.string.organise_trash)) {
            rule.onNodeWithText(text(label)).assertIsNotEnabled()
        }
    }

    @Test
    fun a_reader_has_share_alone() {
        bar(server.library("reader"), listOf(item("a")))
        rule.onNodeWithText(text(R.string.organise_share)).assertIsEnabled()
        for (label in listOf(R.string.organise_album, R.string.organise_favourite, R.string.organise_tag, R.string.organise_trash)) {
            rule.onNodeWithText(text(label)).assertDoesNotExist()
        }
    }

    @Test
    fun favourite_marks_all_when_one_is_not_a_favourite_and_unmarks_when_all_are() {
        bar(server.library(), listOf(item("a", favourite = true), item("b")))
        rule.onNodeWithText(text(R.string.organise_favourite)).performClick()
        until("the change is sent") { server.changes.size == 1 && done == 1 }
        assertTrue(server.changes.single(), "\"value\":true" in server.changes.single())
        assertTrue("\"a\"" in server.changes.single() && "\"b\"" in server.changes.single())
    }

    @Test
    fun favourite_takes_the_mark_from_all_when_every_one_has_it() {
        bar(server.library(), listOf(item("a", favourite = true), item("b", favourite = true)))
        rule.onNodeWithText(text(R.string.organise_favourite)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.organise_unfavourite)).performClick()
        until("the change is sent") { server.changes.size == 1 && done == 1 }
        assertTrue(server.changes.single(), "\"value\":false" in server.changes.single())
    }

    @Test
    fun the_trash_asks_first_and_cancelling_sends_nothing() {
        bar(server.library(), listOf(item("a"), item("b"), item("c")))
        rule.onNodeWithText(text(R.string.organise_trash)).performClick()
        rule.onNodeWithText("Move 3 items to the trash?").assertExists()
        rule.onNodeWithText("They stay in the trash for at least 30 days and can be restored until then.").assertExists()
        rule.onNodeWithText(text(R.string.cancel)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Move 3 items to the trash?").assertDoesNotExist()
        assertEquals(emptyList<String>(), server.changes.toList())
        assertEquals(0, done)
    }

    @Test
    fun the_question_for_one_photo_is_in_the_singular() {
        bar(server.library(), listOf(item("a")))
        rule.onNodeWithText(text(R.string.organise_trash)).performClick()
        rule.onNodeWithText("Move 1 item to the trash?").assertExists()
        rule.onNodeWithText("It stays in the trash for at least 30 days and can be restored until then.").assertExists()
    }

    @Test
    fun a_refused_trash_keeps_the_selection_and_says_why() {
        server.made = 403 to """{"error":"this library is read-only","code":"forbidden"}"""
        bar(server.library(), listOf(item("a"), item("b")))
        rule.onNodeWithText(text(R.string.organise_trash)).performClick()
        rule.onNodeWithText(text(R.string.organise_trash_yes)).performClick()
        until("it is refused") { rule.onAllNodesWithText(text(R.string.server_refused, "this library is read-only")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, done)
        assertEquals(1, changes("\"a\""))
        rule.onNodeWithText(text(R.string.organise_ok)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.organise_trash)).assertIsEnabled()
        server.made = 200 to """{"op_id":"01MA9C7S2NSHG29DE94EJRMZNX","seq":1,"left_out":[]}"""
        rule.onNodeWithText(text(R.string.organise_trash)).performClick()
        rule.onNodeWithText(text(R.string.organise_trash_yes)).performClick()
        until("it goes through") { done == 1 }
        assertEquals(2, server.changes.size)
    }

    private fun albums(vararg titles: String) = server.on(
        "/api/v1/libraries/family/albums",
        titles.mapIndexed { n, title -> """{"album_id":"A$n","title":"$title","count":${n + 3},"cover":${FakeServer.item("cover$n")}}""" }
            .joinToString(",", """{"albums":[""", "]}"),
    )

    private fun sheet(library: Library, assets: List<String>, onAdded: () -> Unit = { done++ }) = show {
        AddToAlbumSheet(library, assets, onClose = {}, onAdded = onAdded, imageLoader = server.images(context))
    }

    @Test
    fun a_new_album_that_was_made_is_not_made_twice_when_adding_failed_the_first_time() {
        albums("Holiday")
        // The album is made, and then the server goes wrong for the photos' sake.
        val library = server.library(onChanged = { if (server.changes.size == 1) server.made = 500 to """{"error":"disk full","code":"internal"}""" })
        sheet(library, listOf("a", "b"))
        rule.onNodeWithText(text(R.string.organise_new_album)).performClick()
        rule.onNodeWithText(text(R.string.organise_album_name)).performTextInput("  Trip  ")
        rule.onNodeWithText(text(R.string.organise_create)).performClick()
        until("the failure is said") { rule.onAllNodesWithText(text(R.string.server_refused, "disk full")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, done)

        server.made = 200 to """{"op_id":"01MA9C7S2NSHG29DE94EJRMZNX","seq":1,"left_out":[]}"""
        rule.onNodeWithText(text(R.string.organise_new_album)).performClick()
        rule.onNodeWithText(text(R.string.organise_create)).performClick()
        until("the photos are added") { done == 1 }
        assertEquals(server.changes.toString(), 1, changes("album.create"))
        assertEquals(server.changes.toString(), 2, changes("album.add"))
        val made = Regex(""""album_id":"([^"]+)"""").find(server.changes.first { "album.create" in it })!!.groupValues[1]
        assertTrue(server.changes.last().contains(made))
    }

    @Test
    fun what_was_no_longer_in_the_library_is_told_before_the_sheet_closes() {
        albums("Holiday", "Trip")
        server.made = 200 to """{"op_id":"01MA9C7S2NSHG29DE94EJRMZNX","seq":1,"left_out":["x","y"]}"""
        sheet(server.library(), listOf("a", "b", "x", "y"))
        until("the albums are shown") { rule.onAllNodesWithText("Trip").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Trip").performClick()
        until("it is told") { rule.onAllNodesWithText("2 items were no longer in the library.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, done)
        rule.onNodeWithText("Holiday").assertIsNotEnabled()
        rule.onNodeWithText(text(R.string.organise_ok)).performClick()
        assertEquals(1, done)
    }

    @Test
    fun a_tag_typed_with_spaces_around_it_is_sent_without_them_and_pressing_add_twice_sends_one_change() {
        server.on("/api/v1/libraries/family/tags", """{"tags":[{"name":"sea","count":4}]}""")
        show { TagSheet(server.library(), listOf("a"), onClose = {}, onAdded = { done++ }) }
        rule.onNodeWithText(text(R.string.organise_tag_field)).performTextInput("  holiday  ")
        val add = checkNotNull(rule.onNodeWithText(text(R.string.organise_tag_add)).fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.action)
        // Both presses come before the answer could: the second must find the first under way.
        rule.runOnUiThread { check(add()); check(add()) }
        until("it is sent") { done == 1 }
        Thread.sleep(300)
        assertEquals(server.changes.toString(), 1, server.changes.size)
        assertTrue(server.changes.single(), "\"tag\":\"holiday\"" in server.changes.single())
    }

    @Test
    fun a_tag_that_failed_stays_typed_and_the_failure_is_said() {
        server.made = 500 to """{"error":"disk full","code":"internal"}"""
        show { TagSheet(server.library(), listOf("a"), onClose = {}, onAdded = { done++ }) }
        rule.onNodeWithText(text(R.string.organise_tag_field)).performTextInput("holiday")
        rule.onNodeWithText(text(R.string.organise_tag_add)).performClick()
        until("the failure is said") { rule.onAllNodesWithText(text(R.string.server_refused, "disk full")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, done)
        rule.onNodeWithText("holiday").assertExists()
        rule.onNodeWithText(text(R.string.organise_tag_add)).assertIsEnabled()
    }

    @Test
    fun a_chip_adds_its_tag_and_typing_offers_the_tags_found() {
        server.on("/api/v1/libraries/family/tags", """{"tags":[{"name":"sea","count":4},{"name":"mountain","count":9}]}""")
        show { TagSheet(server.library(), listOf("a"), onClose = {}, onAdded = { done++ }) }
        until("the tags are offered") { rule.onAllNodesWithText("mountain").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(text(R.string.organise_used_often)).assertExists()
        rule.onNodeWithText(text(R.string.organise_tag_field)).performTextInput("sea")
        until("the others are gone") { rule.onAllNodesWithText("mountain").fetchSemanticsNodes().isEmpty() }
        // The field holds it, and so does the chip.
        assertEquals(2, rule.onAllNodesWithText("sea").fetchSemanticsNodes().size)
        rule.onAllNodesWithText("sea")[1].performClick()
        until("it is sent") { done == 1 }
        assertTrue(server.changes.single(), "\"tag\":\"sea\"" in server.changes.single())
    }

    private fun originals(vararg ids: String) = ids.forEach { server.on("/o/$it", "bytes of $it") }

    @Test
    fun the_share_intent_holds_one_readable_address_for_each_photo_in_their_order() {
        originals("a", "b", "c")
        val sent = CopyOnWriteArrayList<Intent>()
        show { ShareOriginals(server.library(), listOf(item("a"), item("b"), item("c")), onDone = { done++ }, launch = { sent += it }) }
        until("the intent is given") { sent.size == 1 && done == 1 }
        val intent = sent.single()
        assertEquals(Intent.ACTION_SEND_MULTIPLE, intent.action)
        assertEquals("image/jpeg", intent.type)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        @Suppress("DEPRECATION")
        val addresses = checkNotNull(intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM))
        assertEquals(listOf("bytes of a", "bytes of b", "bytes of c"), addresses.map { read(it) })
        assertEquals(addresses, List(3) { checkNotNull(intent.clipData).getItemAt(it).uri })
        assertEquals(listOf("a.jpg", "b.jpg", "c.jpg"), addresses.map { it.lastPathSegment })
    }

    @Test
    fun a_share_that_was_cancelled_leaves_nothing_to_the_next_one() {
        val begun = CountDownLatch(1)
        server.on("/o/slow") {
            begun.countDown()
            MockResponse.Builder().body("x".repeat(300_000)).throttleBody(1_000, 20, TimeUnit.SECONDS).build()
        }
        originals("next")
        var sharing by mutableStateOf<List<TimelineItem>?>(listOf(item("slow")))
        var intent: Intent? = null
        val library = server.library()
        show { sharing?.let { items -> ShareOriginals(library, items, onDone = { sharing = null }) { intent = it } } }
        assertTrue(begun.await(5, TimeUnit.SECONDS))
        rule.onNodeWithText(text(R.string.cancel)).performClick()
        until("the dialog has gone") { sharing == null }
        rule.runOnIdle { sharing = listOf(item("next")) }
        until("the next share is handed on") { intent != null }
        @Suppress("DEPRECATION")
        assertEquals("bytes of next", read(checkNotNull(intent!!.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))))
    }

    @Test
    fun one_photo_goes_as_a_single_send() {
        originals("a", "v")
        val sent = CopyOnWriteArrayList<Intent>()
        show { ShareOriginals(server.library(), listOf(item("a")), onDone = { done++ }, launch = { sent += it }) }
        until("the intent is given") { done == 1 }
        assertEquals(Intent.ACTION_SEND, sent.single().action)
        @Suppress("DEPRECATION")
        assertEquals("bytes of a", read(sent.single().getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!))
    }

    @Test
    fun above_a_hundred_photos_it_asks_first() {
        val many = List(101) { item("p$it") }
        show { ShareOriginals(server.library(), many, onDone = { done++ }, launch = { throw AssertionError("nothing was fetched") }) }
        rule.onNodeWithText("Send 101 originals?").assertExists()
        rule.onNodeWithText(text(R.string.cancel)).performClick()
        assertEquals(1, done)
        assertEquals(emptyList<String>(), server.asked.toList())
    }

    @Test
    fun five_hundred_and_one_photos_are_refused() {
        show { ShareOriginals(server.library(), List(501) { item("p$it") }, onDone = { done++ }) }
        rule.onNodeWithText("Choose 500 photos at most to share at once.").assertExists()
        rule.onNodeWithText(text(R.string.organise_ok)).performClick()
        assertEquals(1, done)
        assertEquals(emptyList<String>(), server.asked.toList())
    }

    @Test
    fun a_photo_that_cannot_be_read_is_named_and_the_others_can_still_be_shared() {
        originals("a", "c")
        server.on("/o/b", """{"error":"gone","code":"not_found"}""", status = 404)
        val sent = CopyOnWriteArrayList<Intent>()
        show { ShareOriginals(server.library(), listOf(item("a"), item("b"), item("c")), onDone = { done++ }, launch = { sent += it }) }
        until("the failure is said") { rule.onAllNodesWithText("Could not read b.jpg", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, done)
        rule.onNodeWithText(text(R.string.organise_share_others)).assertExists()
        rule.onNodeWithText(text(R.string.organise_share_others)).performClick()
        until("the others go") { done == 1 }
        assertTrue(sent.single().action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE))
    }

    private fun read(address: Uri) = context.contentResolver.openInputStream(address)!!.use { it.readBytes().decodeToString() }

    /** A look at the screen as it is: the screens' pictures are made by this and pulled afterwards. */
    private fun shot(name: String) {
        rule.waitForIdle()
        Thread.sleep(700)
        for (command in listOf("mkdir -p /data/local/tmp/shots-07", "screencap -p /data/local/tmp/shots-07/$name.png")) shell(command)
    }

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.copyTo(java.io.OutputStream.nullOutputStream()) }

    /** Windows of their own, such as a sheet, take the phone's setting and nothing given to the screen under them. */
    private fun looks(dark: Boolean, scale: Float, suffix: String) {
        if (scale != 1f) {
            shell("settings put system font_scale $scale")
            Thread.sleep(2500)
            rule.waitForIdle()
        }
        val a = item("a")
        val b = item("b", favourite = true)
        albums("Holiday", "Trip")
        server.on("/api/v1/libraries/family/tags", """{"tags":[{"name":"sea","count":4},{"name":"mountain","count":9},{"name":"family","count":21}]}""")
        originals("a", "b")
        val gate = CountDownLatch(1)
        server.on("/o/a") { gate.await(60, TimeUnit.SECONDS); MockResponse(200, body = "bytes") }
        var open by mutableStateOf("bar")
        val library = server.library()
        rule.setContent {
            FotelaTheme(dark) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.align(Alignment.BottomCenter)) {
                        when (open) {
                            "bar" -> SelectionActions(library, listOf(a, b), onDone = {})
                            "album" -> AddToAlbumSheet(library, listOf("a"), onClose = {}, imageLoader = server.images(context))
                            "tag" -> TagSheet(library, listOf("a"), onClose = {})
                            "share" -> ShareOriginals(library, listOf(a, b), onDone = {}, launch = {})
                        }
                    }
                }
            }
        }
        shot("bar-$suffix")
        rule.onNodeWithText(text(R.string.organise_trash)).performClick()
        shot("trash-$suffix")
        rule.onNodeWithText(text(R.string.cancel)).performClick()
        if (scale == 1f) {
            open = "album"
            until("albums") { rule.onAllNodesWithText("Trip").fetchSemanticsNodes().isNotEmpty() }
            shot("album-$suffix")
            open = "share"
            until("preparing") { rule.onAllNodesWithText("Preparing", substring = true).fetchSemanticsNodes().isNotEmpty() }
            shot("share-$suffix")
            gate.countDown()
        }
        open = "tag"
        until("tags") { rule.onAllNodesWithText("mountain").fetchSemanticsNodes().isNotEmpty() }
        shot("tag-$suffix")
        assertNotNull(open)
    }

    @Test fun screens_in_the_light() = looks(dark = false, scale = 1f, suffix = "light")

    @Test fun screens_in_the_dark() = looks(dark = true, scale = 1f, suffix = "dark")

    @Test fun the_bar_and_the_tag_sheet_at_twice_the_size_of_text_in_the_light() = looks(dark = false, scale = 2f, suffix = "light-2x")

    @Test fun the_bar_and_the_tag_sheet_at_twice_the_size_of_text_in_the_dark() = looks(dark = true, scale = 2f, suffix = "dark-2x")
}
