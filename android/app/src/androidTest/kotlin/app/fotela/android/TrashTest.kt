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
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.trash.TrashScreen
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.Locale
import java.util.TimeZone
import mockwebserver3.MockResponse
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import androidx.compose.ui.test.junit4.StateRestorationTester
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The trash of a library, from a made-up server. Days are written in British English, the phone's
 * zone is UTC unless a test says otherwise, and "today" is [now] (20 December 2026).
 */
@RunWith(AndroidJUnit4::class)
class TrashTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fake = FakeServer()
    private val now = Instant.parse("2026-12-20T12:00:00Z")
    private val zone = TimeZone.getDefault()
    private val locale = Locale.getDefault()

    @Before fun british_dates_in_utc() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Locale.setDefault(Locale.UK)
    }

    @After fun tidy() {
        TimeZone.setDefault(zone)
        Locale.setDefault(locale)
        fake.close()
    }

    private fun trashed(id: String, movedAt: String, keptUntil: String, captured: String? = "2026-10-18T18:42:10") =
        FakeServer.item(id, captured = captured, more = "\"trashed_at\":\"$movedAt\",\"kept_until\":\"$keptUntil\"")

    /** Answers the first page of the trash with [items]; [next] is the token of a page after it. */
    private fun trash(vararg items: String, next: String? = null) {
        val more = next != null
        val body = """{"items":[${items.joinToString(",")}],"more":$more${next?.let { ""","next":"$it"""" }.orEmpty()}}"""
        fake.on(TRASH, body)
    }

    private fun show(library: Library, dark: Boolean = false) = rule.setContent {
        FotelaTheme(isDark = dark) { TrashScreen(library, onBack = {}, now = now, imageLoader = fake.images(context)) }
    }

    private fun photos() = rule.onAllNodesWithContentDescription("Photo", substring = true).fetchSemanticsNodes().size

    private fun tile(at: Int) = rule.onAllNodesWithContentDescription("Photo", substring = true)[at]

    private fun none(text: String, substring: Boolean = false) = rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isEmpty()

    /** The ids the server was asked to restore by the last change. */
    private fun assetsSent(): List<String> {
        val args = JSONObject(fake.changes.last()).getJSONObject("args").getJSONArray("assets")
        return (0 until args.length()).map { args.getString(it) }
    }

    private val restoreOne = trashed("pic-a", "2026-12-18T10:00:00Z", "2027-01-16T10:00:00Z")
    private val restoreTwo = trashed("pic-b", "2026-12-18T11:00:00Z", "2027-01-16T10:00:00Z")
    private val restoreThree = trashed("pic-c", "2026-12-18T12:00:00Z", "2027-01-16T10:00:00Z")

    @Test
    fun both_pages_of_a_trash_of_two_pages_are_shown() {
        trash(restoreOne, restoreTwo, next = "n1")
        fake.on(TRASH, query = "after=n1") { MockResponse(200, body = FakeServer.page(restoreThree)) }
        show(fake.library(trashed = 3))
        rule.waitUntil(10_000) { photos() == 3 }
        assertEquals(3, photos())
    }

    @Test
    fun the_days_are_the_phones_own_and_the_newest_day_is_first() {
        TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"))
        // 23:30 UTC is the next day in Kiritimati, which is fourteen hours ahead.
        trash(
            trashed("late", "2026-12-01T23:30:00Z", "2027-01-16T10:00:00Z"),
            trashed("early", "2026-12-01T09:00:00Z", "2027-01-16T10:00:00Z"),
        )
        show(fake.library(trashed = 2))
        rule.waitUntil(10_000) { photos() == 2 }
        val next = rule.onNodeWithText("Moved 2 December", substring = true).fetchSemanticsNode().positionInRoot.y
        val previous = rule.onNodeWithText("Moved 1 December", substring = true).fetchSemanticsNode().positionInRoot.y
        assertTrue("the newer day is above the older one", next < previous)
    }

    @Test
    fun kept_until_is_the_earliest_of_the_day_and_has_a_year_only_when_far_away() {
        trash(
            trashed("near-a", "2026-12-18T10:00:00Z", "2027-01-20T10:00:00Z"),
            trashed("near-b", "2026-12-18T11:00:00Z", "2027-01-11T10:00:00Z"),
            trashed("far", "2026-03-01T10:00:00Z", "2026-03-31T10:00:00Z"),
        )
        show(fake.library(trashed = 3))
        rule.waitUntil(10_000) { photos() == 3 }
        rule.onNodeWithText("kept until 11 January", substring = true).assertExists()
        assertTrue("the later day is not the one kept", none("kept until 20 January", substring = true))
        assertTrue("no year for the near day", none("11 January 2027", substring = true))
        rule.onNodeWithText("Moved 1 March 2026", substring = true).assertExists()
        rule.onNodeWithText("kept until 31 March 2026", substring = true).assertExists()
    }

    @Test
    fun restoring_everything_asks_first_and_cancelling_restores_nothing() {
        trash(restoreOne, restoreTwo, restoreThree)
        show(fake.library(level = "writer", trashed = 3))
        rule.waitUntil(10_000) { photos() == 3 }
        rule.onNodeWithText("Restore 3 photos", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Restore 3 photos?").assertExists()
        rule.onNodeWithText("They go back to their place in the library.").assertExists()
        rule.onNodeWithText(context.getString(R.string.cancel)).performClick()
        rule.waitForIdle()
        assertTrue("nothing was sent", fake.changes.isEmpty())

        rule.onNodeWithText("Restore 3 photos", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Restore").performClick()
        rule.waitUntil(10_000) { fake.changes.isNotEmpty() }
        assertEquals(listOf("pic-a", "pic-b", "pic-c"), assetsSent())
    }

    @Test
    fun restoring_the_picked_ones_sends_only_their_ids_and_the_selecting_ends() {
        trash(restoreOne, restoreTwo, restoreThree)
        show(fake.library(level = "writer", trashed = 3))
        rule.waitUntil(10_000) { photos() == 3 }
        tile(0).performTouchInput { longClick() }
        tile(2).performClick()
        rule.onNodeWithText("Restore 2 photos", useUnmergedTree = true).performClick()
        rule.waitUntil(10_000) { fake.changes.isNotEmpty() }
        assertEquals(setOf("pic-a", "pic-c"), assetsSent().toSet())
        rule.waitUntil(10_000) { none(context.getString(R.string.select_photos)) }
        rule.onNodeWithContentDescription(context.getString(R.string.select)).assertExists()
    }

    @Test
    fun a_refusal_says_why_and_the_selection_stays() {
        fake.made = 409 to """{"error":"the library is being changed","code":"busy"}"""
        trash(restoreOne, restoreTwo)
        show(fake.library(level = "writer", trashed = 2))
        rule.waitUntil(10_000) { photos() == 2 }
        tile(0).performTouchInput { longClick() }
        rule.onNodeWithText("Restore 1 photo", useUnmergedTree = true).performClick()
        rule.waitUntil(10_000) { !none("Could not restore") }
        rule.onNodeWithText("the library is being changed", substring = true).assertExists()
        rule.onNodeWithText(context.getString(R.string.trash_ok)).performClick()
        rule.onNodeWithText("1 selected").assertExists()
    }

    @Test
    fun an_empty_trash_says_so_and_has_no_button() {
        trash()
        show(fake.library(level = "writer", trashed = 0))
        rule.waitUntil(10_000) { !none("The trash is empty") }
        rule.onNodeWithContentDescription(context.getString(R.string.select)).assertDoesNotExist()
        assertTrue("no restore button", none("Restore", substring = true))
    }

    @Test
    fun a_reader_has_no_button_and_cannot_select() {
        trash(restoreOne)
        show(fake.library(level = "reader", trashed = 1))
        rule.waitUntil(10_000) { photos() == 1 }
        rule.onNodeWithContentDescription(context.getString(R.string.select)).assertDoesNotExist()
        assertTrue("no restore button", none("Restore", substring = true))
        tile(0).performTouchInput { longClick() }
        assertTrue("a long press selects nothing", none("selected", substring = true))
    }

    @Test
    fun a_photo_opened_and_restored_closes() {
        trash(restoreOne, restoreTwo)
        show(fake.library(level = "writer", trashed = 2))
        rule.waitUntil(10_000) { photos() == 2 }
        tile(0).performClick()
        rule.onNodeWithText("Moved 18 December · kept until 16 January").assertExists()
        rule.onNodeWithText("Restore").performClick()
        rule.waitUntil(10_000) { fake.changes.isNotEmpty() }
        assertEquals(listOf("pic-a"), assetsSent())
        rule.waitUntil(10_000) { none("Restore") }
        assertEquals(2, photos())
    }

    @Test
    fun turning_the_phone_keeps_the_photo_open_and_the_question_asked() {
        trash(restoreOne, restoreTwo)
        val library = fake.library(level = "writer", trashed = 2)
        val turned = StateRestorationTester(rule)
        turned.setContent { FotelaTheme(isDark = false) { TrashScreen(library, onBack = {}, now = now, imageLoader = fake.images(context)) } }
        rule.waitUntil(10_000) { photos() == 2 }
        rule.onNodeWithText("Restore 2 photos", useUnmergedTree = true).performClick()
        turned.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Restore 2 photos?").assertExists()
        rule.onNodeWithText(context.getString(R.string.cancel)).performClick()
        tile(0).performClick()
        turned.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Moved 18 December · kept until 16 January").assertExists()
    }

    /**
     * Pictures of the screens for a person to look at, in the log (see [capture]). Nothing is checked
     * here: the tests above check.
     */
    @Test
    fun the_screens_are_written_out_for_looking_at() {
        trash(restoreOne, restoreTwo, restoreThree)
        val library = fake.library(level = "writer", trashed = 3)
        var dark by mutableStateOf(false)
        var scale by mutableFloatStateOf(1f)
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, scale)) {
                FotelaTheme(isDark = dark) { TrashScreen(library, onBack = {}, now = now, imageLoader = fake.images(context)) }
            }
        }
        rule.waitUntil(10_000) { photos() == 3 }
        capture("trash-light")
        rule.runOnIdle { dark = true }
        capture("trash-dark")
        rule.runOnIdle { dark = false }
        rule.runOnIdle { scale = 2f }
        capture("trash-font-2")
        rule.runOnIdle { scale = 1f }
        tile(0).performTouchInput { longClick() }
        capture("selecting-light")
        rule.onNodeWithContentDescription(context.getString(R.string.stop_selecting)).performClick()
        rule.onNodeWithText("Restore 3 photos", useUnmergedTree = true).performClick()
        capture("question-light", rule.onNode(isDialog()))
        rule.onNodeWithText(context.getString(R.string.cancel)).performClick()
        tile(0).performClick()
        capture("photo-light")
        rule.runOnIdle { dark = true }
        capture("photo-dark")
    }

    @Test
    fun the_empty_trash_is_written_out_for_looking_at() {
        trash()
        val library = fake.library(level = "writer", trashed = 0)
        var dark by mutableStateOf(false)
        rule.setContent { FotelaTheme(isDark = dark) { TrashScreen(library, onBack = {}, now = now, imageLoader = fake.images(context)) } }
        rule.waitUntil(10_000) { !none("The trash is empty") }
        capture("empty-light")
        rule.runOnIdle { dark = true }
        capture("empty-dark")
    }

    /**
     * The picture goes to the log, in pieces: the app and its folders are removed when the run ends, so
     * a file would not be there to pull. Each piece is `TrashShot: <name> <piece> <of> <base64>`.
     */
    private fun capture(name: String, of: SemanticsNodeInteraction? = null) {
        rule.waitForIdle()
        val full = (of ?: rule.onRoot()).captureToImage().asAndroidBitmap()
        val half = Bitmap.createScaledBitmap(full, full.width / 2, full.height / 2, true)
        val bytes = ByteArrayOutputStream().also { half.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        val text = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val pieces = text.chunked(PIECE)
        pieces.forEachIndexed { n, piece -> Log.i(SHOT_TAG, "$name ${n + 1} ${pieces.size} $piece") }
    }

    private companion object {
        const val TRASH = "/api/v1/libraries/family/trash"
        const val SHOT_TAG = "TrashShot"
        const val PIECE = 3000
    }
}
