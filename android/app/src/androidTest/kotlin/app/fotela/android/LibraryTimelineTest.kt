package app.fotela.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.Library
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.photos.LibraryTimeline
import app.fotela.android.ui.photos.LibraryTimelineModel
import app.fotela.android.ui.photos.MonthSize
import app.fotela.android.ui.photos.MonthSource
import app.fotela.android.ui.photos.RowEntry
import app.fotela.android.ui.photos.SyncPart
import app.fotela.android.ui.photos.TILE_GAP
import app.fotela.android.ui.photos.TIMELINE_TAG
import app.fotela.android.ui.photos.UNDATED
import app.fotela.android.ui.photos.monthName
import app.fotela.library.LibraryClient
import app.fotela.server.Server
import coil3.ImageLoader
import java.io.IOException
import java.time.YearMonth
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.LibraryInfo
import uniffi.fotela_app_core.TimelineItem

/** The timeline of a library, read from a made-up server. The photos have no pictures. */
@RunWith(AndroidJUnit4::class)
class LibraryTimelineTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = MainScope()
    private val zone = TimeZone.getDefault()

    @After fun tidy() = TimeZone.setDefault(zone)

    /** Months as given; each is answered at once, or when [gates] lets it through. */
    private class Made(var months: Map<String, List<TimelineItem>>) : MonthSource {
        val asked = ArrayList<String>()
        val gates = HashMap<String, CompletableDeferred<Unit>>()
        var down = false

        fun hold(vararg names: String) = names.forEach { gates[it] = CompletableDeferred() }

        override suspend fun sizes(): List<MonthSize> {
            if (down) throw IOException("no server")
            return months.map { (name, items) -> MonthSize(if (name == UNDATED) null else YearMonth.parse(name), items.size) }
        }

        override suspend fun items(month: String): List<TimelineItem> {
            asked += month
            gates[month]?.await()
            if (down) throw IOException("no server")
            return months.getValue(month)
        }
    }

    private fun item(id: String, captured: String?, favourite: Boolean = false) =
        TimelineItem(id, "image/jpeg", "1", false, 1.0, captured, id, null, false, favourite)

    /** [count] photos, all on the 15th, newest first. */
    private fun month(name: String, count: Int) = name to List(count) { item("$name-$it", "$name-15T12:00:00") }

    private lateinit var model: LibraryTimelineModel
    private var bar by mutableStateOf<(@Composable () -> Unit)?>(null)
    private val opened = ArrayList<Pair<Int, String>>()

    private fun show(from: Made, total: Int = from.months.values.sumOf { it.size }) {
        model = LibraryTimelineModel(Dates(), "No date")
        val undated = from.months[UNDATED]?.size ?: 0
        val info = LibraryInfo("1", "family", "Family", "owner", true, (total - undated).toULong(), undated.toULong(), 0uL)
        val library = Library(LibraryClient(Server.at("http://127.0.0.1:1")), info, 0, scope) {}
        rule.setContent {
            FotelaTheme {
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f)) {
                        LibraryTimeline(
                            model, library, SyncPart.Unknown, ImageLoader(context), refresh = { model.readAgain(from) },
                            onOpen = { all, one -> opened += all.size to one.id }, onSource = {}, onSync = {}, onBar = { bar = it },
                        )
                    }
                }
            }
        }
        read(from)
    }

    private fun read(from: Made) = runBlocking { withContext(Dispatchers.Main) { model.readAgain(from) } }

    private fun until(what: String, condition: () -> Boolean) = try {
        rule.waitUntil(10_000) { condition() }
    } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        throw AssertionError("never: $what", e)
    }

    private fun isRead(month: String) = model.laid.value?.layout?.entries.orEmpty().any { it is RowEntry && it.monthName == month }

    /** How far into [month], in dp, the top of the screen is, where it has one day. */
    private fun depth(month: String): Double {
        val anchor = checkNotNull(model.place.anchor)
        val entries = checkNotNull(model.laid.value).layout.entries
        val at = entries.indexOfFirst { it.key == anchor.key }
        assertEquals("the month at the top", month, entries[at].monthName)
        val before = (entries.indexOfFirst { it.monthName == month } until at).sumOf { n ->
            (entries[n] as? RowEntry)?.let { it.height + TILE_GAP } ?: HEADING
        }
        return before + anchor.offset / context.resources.displayMetrics.density
    }

    @Test
    fun a_month_read_while_the_list_stands_in_it_leaves_the_list_where_it_was() {
        val from = Made(mapOf(month("2026-10", 60), month("2026-09", 60), month("2026-08", 60), month("2026-07", 60)))
        from.hold("2026-10", "2026-09", "2026-08", "2026-07")
        show(from)
        until("the months' sizes are shown") { model.laid.value != null }
        rule.onNodeWithTag(TIMELINE_TAG).performScrollToIndex(1)
        rule.onNodeWithTag(TIMELINE_TAG).performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> assertTrue(scroll(0f, 900f * context.resources.displayMetrics.density)) }
        // The scrolling is animated: it has arrived when the place stays the same.
        until("the list stands deep in September") {
            model.place.anchor?.let { it.key == "m:2026-09" && it.offset > 890 * context.resources.displayMetrics.density } == true
        }
        rule.waitForIdle()
        val before = depth("2026-09")
        assertTrue("only $before dp into the month", before > 800)
        until("the months around are asked for") { from.asked.containsAll(listOf("2026-10", "2026-09", "2026-08")) }

        // The one above, the one itself and the one below, as fast as they can come.
        listOf("2026-10", "2026-08", "2026-09").forEach { from.gates.getValue(it).complete(Unit) }
        until("September is read") { isRead("2026-09") && isRead("2026-10") && isRead("2026-08") }
        rule.waitForIdle()
        until("the place is known again") { model.place.anchor?.key?.startsWith("r:2026-09") == true }
        assertEquals(before, depth("2026-09"), 2.0)
    }

    @Test
    fun only_the_months_on_the_screen_and_their_neighbours_are_read() {
        val names = (1..12).map { "2026-%02d".format(Locale.ROOT, it) }.reversed()
        val from = Made(names.associate { month(it, 200) })
        show(from)
        until("the first is read") { isRead("2026-12") && isRead("2026-11") }
        rule.waitForIdle()
        assertEquals(setOf("2026-12", "2026-11"), from.asked.toSet())
        assertEquals("each once", from.asked.distinct(), from.asked)
    }

    @Test
    fun a_server_that_is_away_is_asked_once_and_the_screen_says_so() {
        val from = Made(mapOf(month("2026-10", 9))).apply { down = true }
        show(from)
        rule.onNodeWithText(context.getString(R.string.server_unreachable)).assertExists()
        assertEquals(emptyList<String>(), from.asked)
        from.down = false
        rule.onNodeWithText(context.getString(R.string.try_again)).performClick()
        until("the month is read") { isRead("2026-10") }
        rule.onNodeWithText(context.getString(R.string.server_unreachable)).assertDoesNotExist()
    }

    @Test
    fun a_month_that_fails_is_not_asked_for_over_and_over() {
        val from = Made(mapOf(month("2026-10", 9)))
        from.hold("2026-10")
        show(from)
        until("it is asked for") { from.asked.size == 1 }
        from.down = true
        from.gates.getValue("2026-10").complete(Unit)
        until("the banner is there") { rule.onAllNodesWithText(context.getString(R.string.timeline_unreachable)).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(600)
        rule.waitForIdle()
        assertEquals(1, from.asked.size)
    }

    @Test
    fun what_was_read_stays_on_the_screen_until_it_is_read_again() {
        val from = Made(mapOf("2026-10" to listOf(item("old", "2026-10-15T12:00:00"))))
        show(from)
        until("it is read") { isRead("2026-10") }
        rule.onNodeWithText("old").assertExists()
        from.hold("2026-10")
        from.months = mapOf("2026-10" to listOf(item("new", "2026-10-15T12:00:00")))
        read(from)
        until("it is asked for again") { from.asked.size == 2 }
        rule.onNodeWithText("old").assertExists()
        from.gates.getValue("2026-10").complete(Unit)
        until("the new one is there") { rule.onAllNodesWithText("new").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("old").assertDoesNotExist()
    }

    @Test
    fun a_photo_is_on_the_day_it_was_taken_there_whatever_the_phones_time_zone_and_one_without_a_date_comes_last() {
        TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"))
        val from = Made(mapOf("2026-10" to listOf(item("late", "2026-10-31T23:59:59"), item("early", "2026-10-31T00:00:00")), UNDATED to listOf(item("none", null))))
        show(from)
        until("all is read") { isRead("2026-10") && isRead(UNDATED) }
        val entries = checkNotNull(model.laid.value).layout.entries
        assertEquals(listOf("2026-10-31", UNDATED), entries.map { it.day }.distinct())
        rule.onNodeWithText("No date").assertExists()
        rule.onNodeWithContentDescription("No date", substring = true).performClick()
        assertEquals(listOf(3 to "none"), opened)
    }

    @Test
    fun a_long_press_begins_to_select_and_a_tap_then_picks_rather_than_opens() {
        val items = listOf(item("a", "2026-10-15T12:00:00"), item("b", "2026-10-15T11:00:00"), item("c", "2026-10-14T11:00:00"))
        show(Made(mapOf("2026-10" to items)))
        until("it is read") { isRead("2026-10") }
        rule.onNodeWithText("a").performTouchInput { longClick() }
        rule.onNodeWithText(context.resources.getQuantityString(R.plurals.selected, 1, 1)).assertExists()
        assertTrue("the tabs make place for what can be done", bar != null)
        rule.onNodeWithText("a").assertIsSelected()
        rule.onNodeWithText("b").assertIsNotSelected()
        rule.onNodeWithText("c").performClick()
        rule.onNodeWithText("a").performClick()
        assertEquals(listOf("c"), model.selection.picked.map { it.id })
        rule.onNodeWithText(context.getString(R.string.select_day)).performClick()
        assertEquals(setOf("a", "b", "c"), model.selection.picked.map { it.id }.toSet())
        assertEquals(emptyList<Pair<Int, String>>(), opened)

        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(false, model.selection.on)
        assertEquals(null, bar)
        rule.onNodeWithText("a").performClick()
        assertEquals(listOf(3 to "a"), opened)
    }

    @Test
    fun a_month_of_ten_thousand_photos_can_be_waited_for() {
        val from = Made(mapOf(month("2026-10", 10_000)))
        from.hold("2026-10")
        show(from)
        until("it is asked for") { from.asked.size == 1 }
        rule.onNodeWithTag(TIMELINE_TAG).assertExists()
    }

    @Test
    fun a_favourite_says_so_to_a_screen_reader() {
        show(Made(mapOf("2026-10" to listOf(item("a", "2026-10-15T12:00:00", favourite = true)))))
        until("it is read") { isRead("2026-10") }
        rule.onAllNodesWithContentDescription(context.getString(R.string.timeline_favourite), substring = true).fetchSemanticsNodes().let { assertEquals(1, it.size) }
    }

    private companion object {
        /** A day's heading at the usual size of text, in dp. */
        const val HEADING = 48.0
    }
}
