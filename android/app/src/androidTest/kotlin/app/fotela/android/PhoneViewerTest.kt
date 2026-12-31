package app.fotela.android

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.PhonePhoto
import app.fotela.android.data.PhonePhotos
import app.fotela.android.ui.photos.Dates
import app.fotela.android.ui.viewer.MotionPhoto
import app.fotela.android.ui.viewer.NotOnServer
import app.fotela.android.ui.viewer.PhoneSync
import app.fotela.android.ui.viewer.PhoneViewer
import app.fotela.android.ui.viewer.notOnServer
import app.fotela.android.ui.viewer.playersOpen
import app.fotela.android.ui.viewer.shareIntent
import app.fotela.sync.SyncChoice
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The viewer of the phone's own photos, with real files on the phone. */
@RunWith(AndroidJUnit4::class)
class PhoneViewerTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val source = PhonePhotos(context)
    private val phone = SharedPhotos(FOLDER)
    private val made = File(context.getExternalFilesDir(null), "viewer-test").apply { mkdirs() }
    private val dates = Dates(context)

    /** Grey, without sound, four seconds. */
    private val clip = instrumentation.context.assets.open("clip.mp4").use { it.readBytes() }

    private val off = PhoneSync(false, null, emptySet())
    private var sync by mutableStateOf(off)
    private var open by mutableStateOf(true)
    private val shared = ArrayList<Intent>()

    @After fun clean() {
        phone.shell("rm -rf /sdcard/DCIM/$FOLDER")
        phone.scan()
        made.deleteRecursively()
    }

    private fun jpeg(name: String, exif: ExifInterface.() -> Unit = {}) = File(made, name).also { file ->
        val picture = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFF336699.toInt()) }
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file).apply(exif).saveAttributes()
    }

    /** As a phone's camera writes it: what it holds is named in the XMP after the first two bytes, and the video is at the end. */
    private fun motion(name: String) = jpeg(name).also { file ->
        val xmp = """<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">""" +
            """<rdf:Description xmlns:GCamera="http://ns.google.com/photos/1.0/camera/" xmlns:Container="http://ns.google.com/photos/1.0/container/" """ +
            """xmlns:Item="http://ns.google.com/photos/1.0/container/item/" GCamera:MotionPhoto="1" GCamera:MotionPhotoVersion="1">""" +
            """<Container:Directory><rdf:Seq><rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0"/></rdf:li>""" +
            """<rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="${clip.size}"/></rdf:li>""" +
            """</rdf:Seq></Container:Directory></rdf:Description></rdf:RDF></x:xmpmeta>"""
        val part = "http://ns.adobe.com/xap/1.0/\u0000$xmp".toByteArray()
        val length = part.size + 2
        val plain = file.readBytes()
        file.writeBytes(
            plain.copyOfRange(0, 2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) +
                part + plain.copyOfRange(2, plain.size) + clip,
        )
    }

    private fun video(name: String) = File(made, name).also { it.writeBytes(clip) }

    /** Puts the files on the phone as another app's. The dates are given here: how Android reads them is [PhonePhotosTest]'s matter. */
    private fun put(vararg files: Pair<File, String>): List<PhonePhoto> {
        phone.allow()
        phone.allowLocations()
        phone.shell("mkdir -p /sdcard/DCIM/$FOLDER")
        for ((file, _) in files) phone.shell("cp ${file.path} /sdcard/DCIM/$FOLDER/${file.name}")
        phone.scan()
        val limit = System.currentTimeMillis() + 60_000
        while (true) {
            val listed = runBlocking { source.photos() }.filter { it.folderName == FOLDER }.associateBy { it.file.name }
            if (files.all { (file, _) -> listed[file.name]?.bytes == file.length() }) {
                return files.map { (file, taken) -> listed.getValue(file.name).let { it.copy(file = it.file.copy(taken = Instant.parse(taken))) } }
            }
            if (System.currentTimeMillis() > limit) throw AssertionError("the files did not reach the MediaStore: ${phone.rows()}")
            Thread.sleep(250)
        }
    }

    private fun show(photos: List<PhonePhoto>, start: PhonePhoto = photos.first()) = rule.setContent {
        if (open) PhoneViewer(photos, start.file.asset, { open = false }, sync, source) { shared += it }
    }

    private fun until(what: String, condition: () -> Boolean) = try {
        rule.waitUntil(20_000) { condition() }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("never: $what", e)
    }

    private fun shows(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun shows(text: Int) = shows(string(text))

    private fun string(id: Int, vararg with: Any) = context.getString(id, *with)

    private fun isIn(state: Int) = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, string(state))).fetchSemanticsNodes().isNotEmpty()

    private fun day(photo: PhonePhoto) = dates.day(dates.dayOf(photo.file.taken))

    private fun play() {
        rule.onNodeWithContentDescription(string(R.string.viewer_play)).performClick()
        until("the video plays") { isIn(R.string.viewer_playing) }
        assertEquals(1, playersOpen.get())
    }

    /** Gives the frames itself: with the app left, nothing on the screen waits for one. */
    private fun noPlayerLeft() {
        val limit = System.currentTimeMillis() + 10_000
        while (playersOpen.get() > 0 && System.currentTimeMillis() < limit) {
            rule.mainClock.advanceTimeByFrame()
            Thread.sleep(20)
        }
        assertEquals("a player was not released", 0, playersOpen.get())
    }

    @Test
    fun it_opens_on_the_photo_asked_for_and_a_swipe_shows_the_next_with_its_date() {
        val photos = put(jpeg("c.jpg") to "2026-10-18T12:00:00Z", jpeg("b.jpg") to "2026-08-11T12:00:00Z", jpeg("a.jpg") to "2025-03-05T12:00:00Z")
        show(photos, start = photos[1])
        until("the day of the photo asked for") { shows(day(photos[1])) }
        rule.onNodeWithTag("page-1").performTouchInput { swipeLeft() }
        until("the day of the next") { shows(day(photos[2])) }
        assertTrue(shows(dates.time(photos[2].file.taken.atZone(dates.zone))))
    }

    @Test
    fun a_tap_takes_the_bars_away_and_another_brings_them_back() {
        show(put(jpeg("a.jpg") to "2026-10-18T12:00:00Z"))
        until("the bars") { shows(R.string.viewer_share) && shows(R.string.viewer_details) }
        rule.onNodeWithTag("page-0").performTouchInput { click() }
        until("the bars go") { !shows(R.string.viewer_share) && !shows(R.string.viewer_details) }
        rule.onNodeWithTag("page-0").performTouchInput { click() }
        until("the bars are back") { shows(R.string.viewer_share) && shows(R.string.viewer_details) }
    }

    @Test
    fun a_video_stops_and_its_player_is_released_when_another_page_is_shown_the_app_is_left_or_the_viewer_closes() {
        val photos = put(video("v.mp4") to "2026-10-18T12:00:00Z", jpeg("a.jpg") to "2026-10-17T12:00:00Z")
        assertTrue(photos[0].video)
        show(photos)
        until("the video waits") { isIn(R.string.viewer_stopped) }
        assertEquals(0, playersOpen.get())

        play()
        rule.onNodeWithTag("page-0").performTouchInput { swipeLeft() }
        until("the next page") { shows(day(photos[1])) }
        noPlayerLeft()

        rule.onNodeWithTag("page-1").performTouchInput { swipeRight() }
        until("the video's page, not playing") { shows(day(photos[0])) && isIn(R.string.viewer_stopped) }
        play()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        noPlayerLeft()
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        until("the video waits again") { isIn(R.string.viewer_stopped) }

        play()
        rule.runOnIdle { open = false }
        rule.waitForIdle()
        noPlayerLeft()
    }

    @Test
    fun a_motion_photo_plays_the_video_in_it_once_and_a_plain_one_has_none() = runBlocking<Unit> {
        val (moving, plain) = put(motion("m.jpg") to "2026-10-18T12:00:00Z", jpeg("a.jpg") to "2026-10-17T12:00:00Z")
        assertNull(MotionPhoto.find(context, source, plain))
        val length = MotionPhoto.find(context, source, moving)
        assertEquals(clip.size.toLong(), length)
        val taken = MotionPhoto.extract(context, source, moving, length!!)
        assertNotNull(taken)
        assertArrayEquals("not the video in the photo", clip, File(taken!!.path!!).readBytes())

        show(listOf(moving, plain))
        until("the Motion button") { shows(R.string.viewer_motion) }
        rule.onNodeWithText(string(R.string.viewer_motion)).performClick()
        until("it plays") { isIn(R.string.viewer_playing) }
        assertTrue("the button stays while it plays", !shows(R.string.viewer_motion))
        until("it ends by itself") { shows(R.string.viewer_motion) && !isIn(R.string.viewer_playing) }
        noPlayerLeft()
    }

    /** Puts a finger down in the middle of the page and leaves it there for longer than a tap takes. */
    private fun hold() = rule.onNodeWithTag("page-0").performTouchInput {
        down(center)
        move(viewConfiguration.longPressTimeoutMillis + 100)
    }

    private fun lift() = rule.onNodeWithTag("page-0").performTouchInput { up() }

    /** Sooner than the clip ends by itself. */
    private fun stopsAtOnce() {
        rule.waitUntil(1_500) { !isIn(R.string.viewer_playing) && playersOpen.get() == 0 }
        // A tap would be one only now, when no second has followed it.
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
    }

    @Test
    fun a_motion_photo_plays_while_it_is_held_and_the_bars_stay_when_the_finger_lifts() {
        show(put(motion("m.jpg") to "2026-10-18T12:00:00Z"))
        until("the Motion button") { shows(R.string.viewer_motion) }
        hold()
        until("it plays") { isIn(R.string.viewer_playing) }
        assertEquals(1, playersOpen.get())
        lift()
        stopsAtOnce()
        assertTrue("the lifting was also a tap", shows(R.string.viewer_share))
        assertTrue(shows(R.string.viewer_motion))
    }

    @Test
    fun a_motion_photo_let_go_before_its_video_is_read_out_does_not_play_afterwards() {
        show(put(motion("m.jpg") to "2026-10-18T12:00:00Z"))
        until("the Motion button") { shows(R.string.viewer_motion) }
        hold()
        // The page is drawn once more, which begins the reading, and not waited for.
        rule.waitForIdle()
        lift()
        val limit = System.currentTimeMillis() + 1_500
        while (System.currentTimeMillis() < limit) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            assertEquals("it plays with no finger on it", 0, playersOpen.get())
            Thread.sleep(20)
        }
        assertTrue(shows(R.string.viewer_motion) && shows(R.string.viewer_share))
    }

    @Test
    fun a_plain_photo_held_plays_nothing_and_its_long_press_is_still_a_tap() {
        show(put(jpeg("a.jpg") to "2026-10-18T12:00:00Z"))
        until("the bars") { shows(R.string.viewer_share) }
        hold()
        rule.waitForIdle()
        assertEquals(0, playersOpen.get())
        lift()
        until("the bars go") { !shows(R.string.viewer_share) }
        assertEquals(0, playersOpen.get())
    }

    @Test
    fun a_finger_that_drifts_while_it_holds_a_motion_photo_does_not_move_turn_or_close_it() {
        val photos = put(motion("m.jpg") to "2026-10-18T12:00:00Z", jpeg("a.jpg") to "2026-08-11T12:00:00Z")
        show(photos)
        until("the Motion button") { shows(R.string.viewer_motion) }
        val picture = { rule.onNodeWithContentDescription(string(R.string.viewer_photo_description, day(photos[0]))).fetchSemanticsNode().boundsInRoot }
        val before = picture()
        hold()
        until("it plays") { isIn(R.string.viewer_playing) }
        for (way in listOf(Offset(0f, 90f), Offset(-90f, 0f))) {
            rule.onNodeWithTag("page-0").performTouchInput { repeat(8) { moveBy(way) } }
            rule.waitForIdle()
            assertEquals("the picture went with the finger", before, picture())
        }
        assertTrue("it stopped", isIn(R.string.viewer_playing))
        lift()
        stopsAtOnce()
        assertTrue("the viewer closed", open)
        assertTrue("the page turned", shows(day(photos[0])))
        assertEquals(before, picture())
    }

    @Test
    fun the_older_kind_of_motion_photo_is_known_and_a_length_the_file_cannot_hold_is_not_believed() {
        val older = """<rdf:Description GCamera:MicroVideo="1" GCamera:MicroVideoVersion="1" GCamera:MicroVideoOffset="300"/>"""
        assertEquals(300L, MotionPhoto.videoLength(older, 1000))
        assertNull(MotionPhoto.videoLength(older, 300))
        assertNull(MotionPhoto.videoLength(older.replace("MicroVideo=\"1\"", "MicroVideo=\"0\""), 1000))
        assertNull(MotionPhoto.videoLength("", 1000))
    }

    @Test
    fun details_name_the_time_where_it_was_taken_the_camera_the_file_and_the_place() {
        val file = jpeg("IMG_0001.jpg") {
            setAttribute(ExifInterface.TAG_MAKE, "Canon")
            setAttribute(ExifInterface.TAG_MODEL, "Canon EOS R5")
            setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, "+05:45")
            setLatLong(51.5, -0.12)
        }
        show(put(file to "2026-10-18T12:57:10Z"))
        rule.onNodeWithText(string(R.string.viewer_details)).performClick()
        val there = Instant.parse("2026-10-18T12:57:10Z").atZone(ZoneOffset.ofHoursMinutes(5, 45))
        until("the time where it was taken") { shows(dates.full(there)) }
        assertTrue(shows("UTC+5:45, where it was taken"))
        assertTrue("the make is said twice or not at all", shows("Canon EOS R5"))
        assertTrue(shows("IMG_0001.jpg"))
        assertTrue(shows("40 × 20 · " + Formatter.formatShortFileSize(context, file.length())))
        assertTrue(shows("51.5000° N, 0.1200° W"))
        val maps = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW, "geo:51.5,-0.12".toUri()), 0)
        assertEquals("the button is there only with an app that takes a place", maps.isNotEmpty(), shows(R.string.viewer_open_maps))
    }

    @Test
    fun details_of_a_video_give_its_length_and_leave_out_what_the_file_does_not_say() {
        val photo = put(video("v.mp4") to "2026-10-18T12:00:00Z").single()
        show(listOf(photo))
        rule.onNodeWithText(string(R.string.viewer_details)).performClick()
        until("the time on this phone") { shows(dates.full(photo.file.taken.atZone(dates.zone))) }
        assertTrue(shows(R.string.viewer_phone_zone))
        assertTrue(shows("176 × 144 · " + Formatter.formatShortFileSize(context, clip.size.toLong()) + " · 0:04"))
        assertTrue(!shows(R.string.viewer_open_maps))
    }

    @Test
    fun details_say_why_a_photo_is_not_on_the_server_and_nothing_once_it_is() {
        val photo = put(jpeg("a.jpg") to "2026-10-18T12:00:00Z").single()
        val taken = photo.file.taken
        val all = SyncChoice("family", taken.minusSeconds(1), everything = false, folders = setOf(photo.file.folder))
        val notes = listOf(
            Triple(off, NotOnServer.SyncOff, string(R.string.viewer_note_sync_off)),
            Triple(PhoneSync(true, null, emptySet()), NotOnServer.SyncOff, string(R.string.viewer_note_sync_off)),
            Triple(PhoneSync(true, all.copy(folders = setOf("another")), emptySet()), NotOnServer.Folder(FOLDER), string(R.string.viewer_note_folder, FOLDER)),
            // Sync sends what was taken after that moment, so the moment itself is left out.
            Triple(PhoneSync(true, all.copy(since = taken), emptySet()), NotOnServer.Before(taken), string(R.string.viewer_note_before, dates.short(dates.dayOf(taken)))),
            Triple(PhoneSync(true, all, emptySet()), NotOnServer.Waiting, string(R.string.viewer_note_waiting)),
            Triple(PhoneSync(true, all.copy(since = taken.plusSeconds(60), everything = true), emptySet()), NotOnServer.Waiting, string(R.string.viewer_note_waiting)),
        )
        val sentences = notes.map { it.third }.distinct()
        show(listOf(photo))
        rule.onNodeWithText(string(R.string.viewer_details)).performClick()
        for ((state, why, sentence) in notes) {
            assertEquals(why, notOnServer(photo, state))
            rule.runOnIdle { sync = state }
            until(sentence) { sentences.filter(::shows) == listOf(sentence) }
        }
        val there = PhoneSync(true, all, setOf(photo.file.key))
        assertNull(notOnServer(photo, there))
        rule.runOnIdle { sync = there }
        until("no note") { shows("a.jpg") && sentences.none(::shows) }
    }

    @Test
    fun sharing_hands_over_the_photos_address_with_the_permission_to_read_it() {
        val photo = put(jpeg("a.jpg") to "2026-10-18T12:00:00Z").single()
        show(listOf(photo))
        rule.onNodeWithText(string(R.string.viewer_share)).performClick()
        rule.waitForIdle()
        for (intent in listOf(shared.single(), shareIntent(photo))) {
            assertEquals(Intent.ACTION_SEND, intent.action)
            assertEquals("image/jpeg", intent.type)
            assertEquals(photo.uri, IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            assertEquals("the chooser passes the permission on for the clip alone", photo.uri, intent.clipData?.getItemAt(0)?.uri)
            assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        }
    }

    private companion object {
        const val FOLDER = "FotelaViewerTest"
    }
}
