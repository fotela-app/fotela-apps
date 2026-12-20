package app.fotela.android

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.PhonePhoto
import app.fotela.android.data.PhonePhotos
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.colours
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.photos.PhoneThumbnailFetcher
import app.fotela.android.ui.photos.PhoneThumbnailKeyer
import app.fotela.android.ui.photos.PhoneTimeline
import app.fotela.android.ui.photos.PhoneTimelineModel
import app.fotela.android.ui.photos.SyncPart
import app.fotela.android.ui.photos.TIMELINE_TAG
import app.fotela.sync.PhoneFile
import app.fotela.sync.PhotoAccess
import app.fotela.sync.SyncCard
import app.fotela.sync.SyncChoice
import coil3.ImageLoader
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import coil3.size.Size
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * The tests of layout and marks use made-up photos, which have no pictures: their tiles stay the
 * colour of a tile. The tests of the pictures put real files on the phone.
 */
@RunWith(AndroidJUnit4::class)
class PhoneTimelineTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val zone = ZoneId.systemDefault()
    private val dates = Dates()

    /** Where screenshots go when the run is given `shots`; without it none is taken. */
    private val shots: String? = InstrumentationRegistry.getArguments().getString("shots")
    private val made = File(context.getExternalFilesDir(null), "timeline-test").apply { mkdirs() }
    private val shared = "/sdcard/DCIM/FotelaTimelineTest"

    private val loader = ImageLoader.Builder(context).components {
        add(PhoneThumbnailKeyer)
        add(PhoneThumbnailFetcher.Factory())
    }.build()

    @After fun clean() {
        shell("rm -rf $shared")
        scan()
        made.deleteRecursively()
    }

    // The rule is applied by hand: the speed test must run without it, for the Compose test clock is not the phone's.
    private fun onScreen(body: ComposeContentTestRule.() -> Unit) {
        val rule = createAndroidComposeRule<ComponentActivity>()
        val test = object : Statement() {
            override fun evaluate() = rule.body()
        }
        rule.apply(test, Description.createTestDescription(PhoneTimelineTest::class.java, "screen")).evaluate()
    }

    private fun day(year: Int, month: Int, day: Int, hour: Int = 12): Instant = LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant()

    private val shapes = listOf(4000 to 3000, 3000 to 4000, 1600 to 900, 3000 to 3000, 4000 to 3000)

    private fun photo(n: Int, taken: Instant, folder: String = "f", video: Boolean = false): PhonePhoto {
        val (w, h) = shapes[n % shapes.size]
        return PhonePhoto(
            file = PhoneFile("1:external_primary:$n", "100:200", "IMG_$n.jpg", taken, folder),
            uri = Uri.parse("content://media/external/${if (video) "video" else "images"}/media/$n"),
            video = video, mime = if (video) "video/mp4" else "image/jpeg", width = w, height = h,
            durationMs = if (video) 24_000L else null, bytes = 1_000, favourite = false, folderName = "Made",
        )
    }

    /** Photos on two days, newest first: three on 18 October 2026 and two on the 17th. */
    private fun twoDays() = listOf(
        photo(1, day(2026, 10, 18, 18)), photo(2, day(2026, 10, 18, 12), video = true), photo(3, day(2026, 10, 18, 8)),
        photo(4, day(2026, 10, 17, 20)), photo(5, day(2026, 10, 17, 9)),
    )

    private fun ComposeContentTestRule.show(
        model: PhoneTimelineModel,
        access: PhotoAccess = PhotoAccess.All,
        sync: () -> SyncPart = { SyncPart.NoAccount },
        fontScale: Float = 1f,
        width: () -> Int? = { null },
        ask: () -> Unit = {},
        openSettings: () -> Unit = {},
        onOpen: (PhonePhoto) -> Unit = {},
        onSource: () -> Unit = {},
        onSetUp: () -> Unit = {},
        onSync: () -> Unit = {},
        imageLoader: ImageLoader = loader,
    ) = setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            FotelaTheme {
                val narrow = width()
                Box(Modifier.fillMaxSize().background(colours.bg).windowInsetsPadding(WindowInsets.systemBars)) {
                    Box(if (narrow == null) Modifier.fillMaxSize() else Modifier.width(narrow.dp).fillMaxSize()) {
                        PhoneTimeline(model, access, sync(), imageLoader, ask, openSettings, onOpen, onSource, onSetUp, onSync)
                    }
                }
            }
        }
    }

    private fun ComposeContentTestRule.untilListed() = waitUntil(20_000) { onAllNodesWithTag(TIMELINE_TAG).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeContentTestRule.until(what: String, ready: () -> Boolean) {
        try {
            waitUntil(20_000, ready)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            fail("gave up waiting for $what")
        }
    }

    private fun ComposeContentTestRule.marked() = onAllNodes(hasContentDescription("Not on the server yet", substring = true))

    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    @Test
    fun before_access_is_asked_the_screen_explains_and_lists_nothing() = onScreen {
        var asked = 0
        show(PhoneTimelineModel(twoDays()), PhotoAccess.NotAsked, ask = { asked++ })
        onNodeWithText("Your photos, here").assertIsDisplayed()
        onNodeWithContentDescription("This phone, Not shown yet. Choose which photos to show").assertIsDisplayed()
        assertEquals(0, onAllNodesWithTag(TIMELINE_TAG).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodes(hasContentDescription("Photo", substring = true)).fetchSemanticsNodes().size)
        shot("not-asked")
        onNodeWithText("Show my photos").performClick()
        assertEquals(1, asked)
    }

    @Test
    fun refused_access_says_so_and_opens_the_settings() = onScreen {
        var opened = 0
        show(PhoneTimelineModel(twoDays()), PhotoAccess.None, openSettings = { opened++ })
        onNodeWithText("fotela cannot see your photos").assertIsDisplayed()
        onNodeWithContentDescription("This phone, No access. Choose which photos to show").assertIsDisplayed()
        shot("refused")
        onNodeWithText("Open Settings").performClick()
        assertEquals(1, opened)
        assertEquals(0, onAllNodesWithTag(TIMELINE_TAG).fetchSemanticsNodes().size)
    }

    @Test
    fun a_phone_without_photos_says_so() = onScreen {
        show(PhoneTimelineModel(emptyList<PhonePhoto>()))
        until("the empty phone") { onAllNodesWithText("No photos on this phone").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Photos you take appear here.").assertIsDisplayed()
        onNodeWithContentDescription("This phone, No items. Choose which photos to show").assertIsDisplayed()
    }

    @Test
    fun only_some_photos_come_with_a_banner_that_asks_again() = onScreen {
        var asked = 0
        show(PhoneTimelineModel(twoDays()), PhotoAccess.Some, ask = { asked++ })
        untilListed()
        onNodeWithText("fotela sees only the photos you chose for it.").assertIsDisplayed()
        shot("banner")
        onNodeWithText("Choose more").performClick()
        assertEquals(1, asked)
    }

    @Test
    fun photos_of_two_days_come_under_two_headings_with_their_counts_newest_first() = onScreen {
        show(PhoneTimelineModel(twoDays()))
        untilListed()
        val headings = onAllNodes(heading)
        assertEquals(2, headings.fetchSemanticsNodes().size)
        headings[0].assertTextEquals(dates.day(LocalDate.of(2026, 10, 18)), "3 items")
        headings[1].assertTextEquals(dates.day(LocalDate.of(2026, 10, 17)), "2 items")
        onNodeWithContentDescription("This phone, 5 items. Choose which photos to show").assertIsDisplayed()
        // A tile says what it is and when.
        onNode(hasContentDescription("Video, 24 seconds, ${dates.moment(day(2026, 10, 18, 12))}")).assertIsDisplayed()
    }

    @Test
    fun a_photo_sync_has_not_sent_is_marked_one_the_log_has_is_not_and_nothing_is_marked_without_a_choice() = onScreen {
        val items = listOf(
            photo(1, day(2026, 10, 18, 18)), photo(2, day(2026, 10, 18, 12)), photo(3, day(2026, 10, 18, 8), folder = "other"),
        )
        val choice = SyncChoice("family", Instant.EPOCH, everything = true, folders = setOf("f"))
        var sync by mutableStateOf<SyncPart>(SyncPart.Account(SyncCard.NothingYet, choice, setOf(items[0].file.key)))
        show(PhoneTimelineModel(items), sync = { sync })
        untilListed()
        until("the unsent photo to be marked") { marked().fetchSemanticsNodes().isNotEmpty() }
        assertEquals("only the second photo is unsent and chosen", 1, marked().fetchSemanticsNodes().size)
        onNode(hasContentDescription(dates.moment(items[1].file.taken), substring = true) and hasContentDescription("Not on the server yet", substring = true)).assertIsDisplayed()
        shot("marks")

        sync = SyncPart.Account(SyncCard.NothingYet, null, setOf(items[0].file.key))
        until("the marks to go with the choice") { marked().fetchSemanticsNodes().isEmpty() }

        sync = SyncPart.Account(SyncCard.NothingYet, choice, items.map { it.file.key }.toSet())
        waitForIdle()
        Thread.sleep(500)
        assertEquals(0, marked().fetchSemanticsNodes().size)
    }

    @Test
    fun a_tap_opens_the_photo_tapped() = onScreen {
        val opened = mutableListOf<PhonePhoto>()
        val items = twoDays()
        show(PhoneTimelineModel(items), onOpen = { opened += it })
        untilListed()
        onNode(hasContentDescription(dates.moment(items[3].file.taken), substring = true)).performClick()
        assertEquals(listOf(items[3]), opened)
    }

    @Test
    fun the_title_and_the_sync_button_say_where_the_photos_and_sync_stand() = onScreen {
        var sources = 0
        var setups = 0
        var syncs = 0
        var sync by mutableStateOf<SyncPart>(SyncPart.Unknown)
        show(PhoneTimelineModel(twoDays()), sync = { sync }, onSource = { sources++ }, onSetUp = { setups++ }, onSync = { syncs++ })
        untilListed()
        assertEquals(0, onAllNodesWithText("Set up sync").fetchSemanticsNodes().size)
        onNodeWithContentDescription("This phone, 5 items. Choose which photos to show").performClick()
        assertEquals(1, sources)

        sync = SyncPart.NoAccount
        onNodeWithText("Set up sync").performClick()
        assertEquals(1, setups)

        val looks = listOf(
            SyncCard.UpToDate(Instant.EPOCH) to "Sync: up to date",
            SyncCard.NothingYet to "Sync: nothing synced yet",
            SyncCard.Reading to "Sync",
            SyncCard.Sending(left = 3, done = 1, atOnce = 1, sentBytes = 10, checking = false, hot = false) to "Sync: 3 photos left",
            SyncCard.Paused(2) to "Sync is waiting",
            SyncCard.NoSpace(2) to "Sync is waiting",
            SyncCard.Stopped(2) to "Sync has stopped",
            SyncCard.Refused(null, 2) to "Sync has stopped",
            SyncCard.Failed(2, null) to "Some photos failed",
        )
        for ((card, said) in looks) {
            sync = SyncPart.Account(card, null, emptySet())
            onNodeWithContentDescription(said).assertIsDisplayed()
        }
        onNodeWithContentDescription("Some photos failed").performClick()
        assertEquals(1, syncs)
    }

    @Test
    fun dragging_the_scrubber_to_the_last_month_shows_that_months_day() = onScreen {
        // One photo on the 15th of each month of 2026, newest first.
        val items = (12 downTo 1).map { photo(it, day(2026, it, 15)) }
        show(PhoneTimelineModel(items))
        untilListed()
        mainClock.autoAdvance = false
        try {
            // A finger on the list: the label shows while the list scrolls, not for a jump made from outside.
            onNodeWithTag(TIMELINE_TAG).performTouchInput { swipeUp(durationMillis = 100) }
            mainClock.advanceTimeBy(300)
            val scrubber = onNodeWithContentDescription("Month")
            scrubber.assertIsDisplayed()
            scrubber.performTouchInput {
                down(center)
                moveBy(Offset(0f, 4000f))
                up()
            }
            mainClock.advanceTimeBy(500)
            onNodeWithText(dates.day(LocalDate.of(2026, 1, 15))).assertIsDisplayed()
            onNodeWithContentDescription("Month").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, dates.month(java.time.YearMonth.of(2026, 1))))
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test
    fun the_list_keeps_its_day_when_the_width_changes_and_when_the_phones_photos_change() = onScreen {
        // Three photos a day for 30 days.
        val list = (0 until 90).map { photo(it, day(2026, 10, 30, 20).minusSeconds(it / 3 * 86_400L + it % 3 * 3_600L)) }.toMutableList()
        val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val model = PhoneTimelineModel({ list.toList() }, changes)
        var narrow by mutableStateOf<Int?>(null)
        show(model, width = { narrow })
        untilListed()
        val target = dates.day(dates.dayOf(list[45].file.taken))
        onNodeWithTag(TIMELINE_TAG).performScrollToNode(hasText(target))
        onNodeWithText(target).assertIsDisplayed()

        narrow = 280
        until("the rows for the new width") { model.laid.value?.layout?.width == 280.0 }
        waitForIdle()
        onNodeWithText(target).assertIsDisplayed()

        list.add(0, photo(1000, day(2026, 10, 31)))
        changes.tryEmit(Unit)
        until("the new photo to be read") { model.laid.value?.items?.size == 91 }
        waitForIdle()
        onNodeWithText(target).assertIsDisplayed()
    }

    @Test
    fun the_text_still_fits_at_twice_the_size_and_the_scrubber_does_not_grow() = onScreen {
        show(PhoneTimelineModel(twoDays()), fontScale = 2f, sync = { SyncPart.NoAccount })
        untilListed()
        onNodeWithText("Set up sync").assertIsDisplayed()
        onNodeWithContentDescription("This phone, 5 items. Choose which photos to show").assertIsDisplayed()
        onAllNodes(heading)[0].assertIsDisplayed()
        shot("font-2")
    }

    @Test
    fun a_photo_changed_in_place_has_another_memory_key() {
        val before = photo(1, day(2026, 10, 18))
        val after = before.copy(file = before.file.copy(resource = "101:201"))
        val options = Options(context)
        assertNotEquals(PhoneThumbnailKeyer.key(before, options), PhoneThumbnailKeyer.key(after, options))
        assertEquals(PhoneThumbnailKeyer.key(before, options), PhoneThumbnailKeyer.key(before.copy(bytes = 5), options))
    }

    @Test
    fun a_thumbnail_comes_from_the_phones_own_photo_and_is_far_smaller_than_it() = runBlocking<Unit> {
        grantPhotos()
        draw("big.jpg", 3000, 2000, "2026:12:18 12:00:00", 120)
        putAll("big.jpg")
        val photos = PhonePhotos(context)
        val ours = photos.photos().filter { it.folderName == "FotelaTimelineTest" }.single()
        val result = PhoneThumbnailFetcher(ours, Options(context, size = Size(2000, 2000))).fetch() as ImageFetchResult
        // Android answers with the next size down that it can decode quickly, which is under twice what was asked.
        assertTrue("the thumbnail is ${result.image.width} x ${result.image.height}", result.image.width < 720 && result.image.height < 720)
        assertTrue("the thumbnail is empty", result.image.width > 0 && result.image.height > 0)
        // The longer side is the width, as in the photo.
        assertTrue(result.image.width > result.image.height)
    }

    @Test
    fun photos_on_the_phone_come_by_day_with_their_thumbnails() = onScreen {
        grantPhotos()
        val days = listOf("2026:12:18", "2026:12:17", "2026:12:12")
        val names = ArrayList<String>()
        for ((d, taken) in days.withIndex()) {
            for (i in 0 until 5) {
                val (w, h) = shapes[(d + i) % shapes.size]
                val name = "p$d$i.jpg"
                draw(name, w / 4, h / 4, "$taken 1$i:00:00", (d * 90 + i * 40) % 360)
                names += name
            }
        }
        putAll(*names.toTypedArray())
        val photos = PhonePhotos(context)
        val ours = runBlocking { photos.photos() }.filter { it.folderName == "FotelaTimelineTest" }
        assertEquals(15, ours.size)
        val everything = SyncChoice("family", Instant.EPOCH, everything = true, folders = ours.map { it.file.folder }.toSet())
        val onServer = ours.filterIndexed { i, _ -> i % 3 == 0 }.map { it.file.key }.toSet()
        var sync by mutableStateOf<SyncPart>(SyncPart.NoAccount)
        show(PhoneTimelineModel(photos), sync = { sync })
        untilListed()
        val newest = dates.day(dates.dayOf(ours.first().file.taken))
        onNodeWithTag(TIMELINE_TAG).performScrollToNode(hasText(newest))
        onNodeWithText(newest).assertIsDisplayed()
        // Pictures are read off the main thread, after the test thinks it is idle.
        Thread.sleep(2_500)
        waitForIdle()
        shot("photos")
        sync = SyncPart.Account(SyncCard.Sending(left = 10, done = 5, atOnce = 1, sentBytes = 0, checking = false, hot = false), everything, onServer)
        until("the marks") { marked().fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(500)
        waitForIdle()
        shot("photos-with-marks")
    }

    @Test
    fun thirty_thousand_items_are_laid_out_and_flung_through_and_measured() {
        val step = 8 * 365 * 24 * 3600 * 1000L / 30_000
        val newest = day(2026, 12, 18).toEpochMilli()
        val items = (0 until 30_000).map { photo(it, Instant.ofEpochMilli(newest - it * step), video = it % 25 == 0) }
        val days = items.map { dates.dayOf(it.file.taken) }.toSet().size
        // The tiles have no pictures: the loader has no fetcher, so a tile fails at once and stays a tile's colour.
        val plain = ImageLoader.Builder(context).build()

        val times = (1..3).map {
            val model = PhoneTimelineModel(items)
            val began = System.nanoTime()
            runBlocking {
                model.setWidth(411.0)
                launch(Dispatchers.Default) { model.follow() }
                withTimeout(120_000) { model.laid.first { it != null } }
            }
            (System.nanoTime() - began) / 1_000_000
        }
        report("layout of 30000 items over $days days, items to rows ready, three runs", times.joinToString(" ms, ", postfix = " ms"))

        val model = PhoneTimelineModel(items)
        val intent = Intent(context, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as ComponentActivity
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    FotelaTheme {
                        Box(Modifier.fillMaxSize().background(colours.bg).windowInsetsPadding(WindowInsets.systemBars)) {
                            PhoneTimeline(model, PhotoAccess.All, SyncPart.NoAccount, plain, {}, {}, {}, {}, {}, {})
                        }
                    }
                }
            }
            runBlocking { withTimeout(120_000) { model.laid.first { it != null } } }
            Thread.sleep(3_000)
            val metrics = activity.resources.displayMetrics
            val x = metrics.widthPixels / 2f
            val from = metrics.heightPixels * 0.8f
            val to = metrics.heightPixels * 0.25f
            val pkg = context.packageName
            shell("dumpsys gfxinfo $pkg reset")
            repeat(30) { fling(x, from, to) }
            repeat(30) { fling(x, to, from) }
            Thread.sleep(1_500)
            val dump = shell("dumpsys gfxinfo $pkg")
            val wanted = listOf("Total frames rendered", "Janky frames", "50th percentile", "90th percentile", "95th percentile", "99th percentile", "Number Missed Vsync", "Number High input latency", "Number Slow UI thread", "Number Slow bitmap uploads", "Number Slow issue draw commands", "Number Frame deadline missed")
            val lines = dump.lines().map { it.trim() }.filter { line -> wanted.any { line.startsWith(it) } }
            report("fling through 30000 items, 60 flings, gfxinfo of $pkg", lines.joinToString(" | "))
            assertTrue("no frames were drawn:\n$dump", lines.any { it.startsWith("Total frames rendered") && it.substringAfter(':').trim().toInt() > 0 })
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    /** One swipe by the finger, with its own timing, as on a phone. */
    private fun fling(x: Float, from: Float, to: Float) {
        val automation = instrumentation.uiAutomation
        val down = SystemClock.uptimeMillis()
        val steps = 8
        fun send(action: Int, y: Float, at: Long) {
            val event = MotionEvent.obtain(down, at, action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            automation.injectInputEvent(event, true)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, from, down)
        for (i in 1..steps) {
            SystemClock.sleep(12)
            send(MotionEvent.ACTION_MOVE, from + (to - from) * i / steps, SystemClock.uptimeMillis())
        }
        send(MotionEvent.ACTION_UP, to, SystemClock.uptimeMillis())
        SystemClock.sleep(450)
    }

    private fun report(what: String, numbers: String) {
        Log.i("PhoneTimelineTest", "MEASURED $what: $numbers")
    }

    private fun shot(name: String) {
        val dir = shots ?: return
        val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        shell("mkdir -p $dir")
        shell("screencap -p $dir/$name-${if (dark) "dark" else "light"}.png")
    }

    private fun draw(name: String, width: Int, height: Int, taken: String, hue: Int) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.45f, 0.85f)))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.HSVToColor(floatArrayOf((hue + 40f) % 360, 0.55f, 0.6f)) }
        canvas.drawCircle(width * 0.5f, height * 0.55f, minOf(width, height) * 0.28f, paint)
        paint.color = Color.HSVToColor(floatArrayOf((hue + 200f) % 360, 0.3f, 0.95f))
        canvas.drawRect(0f, 0f, width * 0.35f, height * 0.2f, paint)
        val file = File(made, name)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, taken)
            setAttribute(ExifInterface.TAG_DATETIME, taken)
            setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, taken)
            // Without the offset the media scanner leaves the date taken empty.
            setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, "+00:00")
            saveAttributes()
        }
    }

    /** Copies the files where the media scanner reads them as another app's photos, and waits for every row. */
    private fun putAll(vararg names: String) {
        shell("rm -rf $shared")
        shell("mkdir -p $shared")
        for (name in names) shell("cp ${File(made, name).path} $shared/$name")
        scan()
        val limit = System.currentTimeMillis() + 90_000
        while (names.any { name -> "/FotelaTimelineTest/$name," !in rows() }) {
            if (System.currentTimeMillis() > limit) fail("gave up waiting for the photos to reach the MediaStore: ${rows()}")
            Thread.sleep(250)
        }
    }

    /** The command line is split at spaces without quotes, so the rows are filtered here, not by a where. */
    private fun rows() = shell("content query --uri content://media/external/file --projection _data:_size").lines().filter { "/FotelaTimelineTest/" in it }.joinToString("\n")

    private fun scan() {
        shell("content call --uri content://media --method scan_volume --arg external_primary")
    }

    private fun grantPhotos() {
        for (permission in listOf(
            "android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED", "android.permission.ACCESS_MEDIA_LOCATION",
        )) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
    }

    /** The command's whole output: the call returns before the command is done. */
    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString() }
}
