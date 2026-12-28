package app.fotela.android

import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateFormat
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import app.fotela.android.R
import app.fotela.android.data.PhoneSays
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.sync.FoldersPage
import app.fotela.android.ui.sync.NotSent
import app.fotela.android.ui.sync.NotSentPage
import app.fotela.android.ui.sync.PhoneFolder
import app.fotela.android.ui.sync.SendTarget
import app.fotela.android.ui.sync.SetupPage
import app.fotela.android.ui.sync.SyncCardActions
import app.fotela.android.ui.sync.SyncCardView
import app.fotela.android.ui.sync.SyncPage
import app.fotela.sync.Hold
import app.fotela.sync.PURGED
import app.fotela.sync.PhotoAccess
import app.fotela.sync.SyncCard
import app.fotela.sync.SyncChoice
import app.fotela.sync.SyncSettings
import app.fotela.sync.SyncStatus
import app.fotela.sync.UNREADABLE
import app.fotela.sync.syncCard
import java.time.Instant
import java.util.Date
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncScreensTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) =
        screen.runOnUiThread { screen.activity.setContent { FotelaTheme { content() } } }

    private val pressed = mutableListOf<String>()
    private val actions = SyncCardActions(
        onSendMissing = { pressed += "send missing" },
        onResume = { pressed += "resume" },
        onLogInAgain = { pressed += "log in again" },
        onChoose = { pressed += "choose" },
        onAllow = { pressed += "allow" },
        onOpenSettings = { pressed += "open settings" },
        onSeeFailed = { pressed += "see failed" },
    )

    /** What a card shows, and the button it has with what the button does. */
    private class Shown(val title: String, val detail: String, val button: String? = null, val action: String? = null)

    private val long = Instant.now().minus((4.minutes + 10.seconds).toJavaDuration())
    private val since = Instant.now().minusSeconds(120)

    // No `else`: a card that is not here does not compile.
    private fun shown(card: SyncCard): Shown = when (card) {
        is SyncCard.UpToDate -> Shown("Up to date", "Last synced 4 minutes ago")
        SyncCard.NothingYet -> Shown("Nothing synced yet", "Photos go to Family")
        SyncCard.Reading -> Shown("Looking at your photos", "")
        is SyncCard.Sending -> when {
            card.hot -> Shown("340 photos left", "The phone is hot: sending waits until it cools")
            card.checking -> Shown("340 photos left", "Checking with the server")
            else -> Shown("340 photos left", "Sending 3 at a time · 42 MB sent")
        }
        is SyncCard.Held -> when (card.by) {
            Hold.WaitingForWifi -> Shown("Waiting for Wi-Fi", "6 waiting · mobile data is off")
            Hold.NoNetwork -> Shown("Waiting for a network", "6 waiting")
            Hold.BatterySaver -> Shown("6 held back by Android", "Battery saver is on", "Send what’s missing", "send missing")
            Hold.Hot -> Shown("The phone is hot: sending waits until it cools", "")
        }
        is SyncCard.Silent -> Shown("Server not answering", "Since ${DateFormat.getTimeFormat(screen.activity).format(Date.from(since))} · 6 waiting")
        is SyncCard.NoSpace -> Shown("The server is full", "6 waiting · it needs more space", "Send what’s missing", "send missing")
        is SyncCard.Refused -> Shown("The server refuses photos", card.why ?: "The server did not say why.", "Send what’s missing", "send missing")
        is SyncCard.Broken -> Shown(
            "Something on this phone stopped sync", "6 waiting · the phone’s storage may be full. fotela tries again by itself.", "Send what’s missing", "send missing",
        )
        is SyncCard.Paused -> Shown("Sync paused", "57 waiting", "Resume sync", "resume")
        is SyncCard.Stopped -> Shown("Sync has stopped", "This phone was logged out · 57 waiting", "Log in again", "log in again")
        is SyncCard.Failed -> Shown("2 photos failed", "The rest are up to date", "See what failed", "see failed")
        SyncCard.Choose -> Shown("Choose what to sync", "Everything, or only photos from now on", "Choose…", "choose")
        SyncCard.AskAccess -> Shown("Allow access to photos", "fotela needs it to copy them to your server", "Allow", "allow")
        SyncCard.NoAccess -> Shown("No access to photos", "Turned off in Android’s settings", "Open Settings", "open settings")
        is SyncCard.NeedsLocations -> Shown(
            "Allow photo locations",
            "Without it Android hides where photos were taken, and fotela sends only whole originals.", "Allow", "allow",
        )
    }

    private fun sending(checking: Boolean = false, hot: Boolean = false) =
        SyncCard.Sending(left = 340, done = 1660, atOnce = if (checking) 0 else 3, sentBytes = 42_000_000, checking = checking, hot = hot)

    private val fine = PhoneSays.State(notices = true, unlimited = false)

    private val cards = listOf(
        SyncCard.UpToDate(long), SyncCard.NothingYet, SyncCard.Reading,
        sending(), sending(checking = true), sending(hot = true),
        SyncCard.Held(Hold.WaitingForWifi, 6), SyncCard.Held(Hold.NoNetwork, 6), SyncCard.Held(Hold.BatterySaver, 6),
        SyncCard.Silent(since, 6), SyncCard.NoSpace(6), SyncCard.Refused("The quota is used up.", 6), SyncCard.Refused(null, 6), SyncCard.Broken(6),
        SyncCard.Paused(57), SyncCard.Stopped(57), SyncCard.Failed(2, null), SyncCard.Choose,
        SyncCard.AskAccess, SyncCard.NoAccess, SyncCard.NeedsLocations(0),
    )

    @Test
    fun every_card_shows_its_title_detail_and_button_and_the_button_acts() {
        var card by mutableStateOf<SyncCard>(SyncCard.NothingYet)
        show { SyncCardView(card, "Family", actions) }
        for (next in cards) {
            card = next
            screen.waitForIdle()
            val expected = shown(next)
            screen.onNodeWithText(expected.title).assertIsDisplayed()
            if (expected.detail.isNotEmpty()) screen.onNodeWithText(expected.detail).assertIsDisplayed()
            pressed.clear()
            if (expected.button == null) {
                for (name in listOf("Send what’s missing", "Resume sync", "Log in again", "See what failed", "Choose…", "Allow", "Open Settings")) {
                    screen.onNodeWithText(name).assertDoesNotExist()
                }
            } else {
                screen.onNodeWithText(expected.button).performClick()
                assertEquals("${next::class.simpleName}", listOf(expected.action), pressed)
            }
        }
    }

    @Test
    fun a_sending_card_shows_how_much_is_done() {
        show { SyncCardView(sending(), "Family", actions) }
        screen.onNodeWithText("1,660 of 2,000 done").assertIsDisplayed()
    }

    private val camera = PhoneFolder("1", "Camera", 120)
    private val shots = PhoneFolder("2", "Screenshots", 30)
    private val other = PhoneFolder("3", "Download", 10)

    @Test
    fun setup_keeps_from_now_on_and_one_folder_less() {
        var kept: Pair<Boolean, Set<String>>? = null
        show { SetupPage("ada", "photos.example", "Family", listOf(camera, shots, other), PhotoAccess.All, false, {}, {}) { e, f -> kept = e to f } }
        screen.onNodeWithText("Start sync").assertIsEnabled()
        screen.onNodeWithText("Only photos taken from now on").performClick()
        screen.onNodeWithText("Screenshots").performClick()
        screen.onNodeWithText("Start sync").performClick()
        assertEquals(false to setOf("1"), kept)
    }

    @Test
    fun setup_starts_with_everything_and_the_usual_folders() {
        var kept: Pair<Boolean, Set<String>>? = null
        show { SetupPage("ada", "photos.example", "Family", listOf(camera, shots, other), PhotoAccess.All, false, {}, {}) { e, f -> kept = e to f } }
        screen.onNodeWithText("Start sync").performClick()
        assertEquals(true to setOf("1", "2"), kept)
    }

    @Test
    fun start_sync_waits_for_access_and_for_a_folder() {
        var access by mutableStateOf(PhotoAccess.NotAsked)
        show { SetupPage("ada", "photos.example", "Family", if (access == PhotoAccess.All) listOf(camera) else null, access, false, { access = PhotoAccess.All }, {}) { _, _ -> } }
        screen.onNodeWithText("fotela asks for your photos first").assertIsDisplayed()
        screen.onNodeWithText("Start sync").assertIsNotEnabled()
        screen.onNodeWithText("Allow").performClick()
        screen.onNodeWithText("Start sync").assertIsEnabled()
        screen.onNodeWithText("Camera").performClick()
        screen.onNodeWithText("Start sync").assertIsNotEnabled()
    }

    @Test
    fun not_now_leaves_setup_without_starting() {
        var left = 0
        var started = 0
        show { SetupPage("ada", "photos.example", "Family", listOf(camera), PhotoAccess.All, false, {}, { left++ }) { _, _ -> started++ } }
        screen.onNodeWithText("Not now").performClick()
        assertEquals(1, left)
        assertEquals(0, started)
    }

    @Test
    fun pausing_and_resuming_from_the_sync_screen_changes_the_setting() {
        var settings by mutableStateOf(SyncSettings(choice = SyncChoice("family", since, true, setOf("1"))))
        show {
            val card = syncCard(SyncStatus(known = true, lastReached = long), settings, false, PhotoAccess.All, true)
            SyncPage(
                card, settings, "family", "Family", listOf("Camera"), listOf(SendTarget("family", "Family")), 0, 0, fine,
                SyncCardActions({}, { settings = settings.copy(paused = false) }, {}, {}, {}, {}), {}, {},
                { how -> settings = how(settings) }, {}, {}, {}, {},
            )
        }
        screen.onNodeWithText("Up to date").assertIsDisplayed()
        screen.onNodeWithText("Pause sync").performScrollTo().performClick()
        assertTrue(settings.paused)
        screen.onNodeWithText("Sync paused").performScrollTo().assertIsDisplayed()
        screen.onNodeWithText("Pause sync").assertDoesNotExist()
        screen.onNodeWithText("Resume sync").performClick()
        assertFalse(settings.paused)
        screen.onNodeWithText("Pause sync").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun sync_warns_while_notifications_are_off_and_the_switches_show_what_android_says() {
        var says by mutableStateOf(PhoneSays.State(notices = false, unlimited = false))
        var settings by mutableStateOf(SyncSettings(choice = SyncChoice("family", since, true, setOf("1"))))
        val asked = mutableListOf<Boolean>()
        var turnedOn = 0
        show {
            SyncPage(
                SyncCard.NothingYet, settings, "family", "Family", listOf("Camera"), null, 0, 0, says, actions,
                { turnedOn++ }, { asked += it }, { how -> settings = how(settings) }, {}, {}, {}, {},
            )
        }
        screen.onNodeWithText("Notifications are off").assertIsDisplayed()
        screen.onNodeWithText("Turn on").performClick()
        assertEquals(1, turnedOn)
        // Not changed in Android's settings: the switch stays as Android has it.
        screen.onNodeWithText("No battery limits").performClick()
        assertEquals(listOf(true), asked)
        screen.onNodeWithText("No battery limits").assertIsOff()
        says = PhoneSays.State(notices = true, unlimited = true)
        screen.waitForIdle()
        screen.onNodeWithText("Notifications are off").assertDoesNotExist()
        screen.onNodeWithText("No battery limits").assertIsOn()
        screen.onNodeWithText("Sync in the background").assertIsOn().performClick()
        assertFalse(settings.background)
        screen.onNodeWithText("Sync in the background").assertIsOff()
    }

    @Suppress("DEPRECATION") // Before Android 13 the flags are an Int; from Android 13 they are PackageInfoFlags.
    @Test
    fun the_app_does_not_ask_for_the_permission_to_lift_its_own_battery_limits() {
        val pm = screen.activity.packageManager
        val name = screen.activity.packageName
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(name, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        } else {
            pm.getPackageInfo(name, PackageManager.GET_PERMISSIONS)
        }
        assertFalse(info.requestedPermissions.orEmpty().contains("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
    }

    @Test
    fun no_battery_limits_says_what_to_choose_in_androids_settings() {
        val settings = SyncSettings(choice = SyncChoice("family", since, true, setOf("1")))
        show {
            SyncPage(
                SyncCard.NothingYet, settings, "family", "Family", listOf("Camera"), null, 0, 0,
                PhoneSays.State(notices = true, unlimited = false), actions,
                {}, {}, {}, {}, {}, {}, {},
            )
        }
        val expected = screen.activity.getString(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) R.string.sync_no_limits_detail else R.string.sync_no_limits_detail_list,
        )
        screen.onNodeWithText(expected).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun setup_says_that_android_asks_about_notifications_only_where_it_does() {
        var asks by mutableStateOf(true)
        show { SetupPage("ada", "photos.example", "Family", listOf(camera), PhotoAccess.All, asks, {}, {}) { _, _ -> } }
        screen.onNodeWithText("Android asks next whether fotela may show a notification while it sends.").performScrollTo().assertIsDisplayed()
        asks = false
        screen.waitForIdle()
        screen.onNodeWithText("Android asks next whether fotela may show a notification while it sends.").assertDoesNotExist()
    }

    @Test
    fun choosing_from_now_on_again_moves_the_start_to_now() {
        var settings by mutableStateOf(SyncSettings(choice = SyncChoice("family", since, false, setOf("1"))))
        show {
            SyncPage(
                SyncCard.NothingYet, settings, "family", "Family", listOf("Camera"), null, 0, 0, fine, actions, {}, {},
                { how -> settings = how(settings) }, {}, {}, {}, {},
            )
        }
        screen.onNodeWithText("Which photos").performClick()
        screen.onNodeWithText("Only photos taken from now on").performClick()
        screen.waitForIdle()
        assertTrue(settings.choice!!.since.isAfter(since.plusSeconds(60)))
        assertFalse(settings.choice!!.everything)
    }

    @Test
    fun the_library_row_is_disabled_while_the_server_does_not_answer() {
        val settings = SyncSettings(choice = SyncChoice("family", since, true, setOf("1")))
        show {
            SyncPage(SyncCard.NothingYet, settings, "family", "Family", listOf("Camera"), null, 0, 2, fine, actions, {}, {}, {}, {}, {}, {}, {})
        }
        screen.onNodeWithText("Into library").performClick()
        screen.onNodeWithText("Photos already sent stay where they are.").assertDoesNotExist()
        screen.onNodeWithText("2 failed").assertIsDisplayed()
    }

    @Test
    fun the_last_folder_cannot_be_taken_away() {
        var chosen by mutableStateOf(setOf("1", "2"))
        show { FoldersPage(listOf(camera, shots), chosen, PhotoAccess.All, {}, {}) { chosen = it } }
        screen.onNodeWithText("Screenshots").performClick()
        assertEquals(setOf("1"), chosen)
        screen.onNodeWithText("Camera").assertIsNotEnabled()
        screen.onNodeWithText("Camera").performClick()
        assertEquals(setOf("1"), chosen)
        screen.onNodeWithText("Screenshots").performClick()
        assertEquals(setOf("1", "2"), chosen)
    }

    @Test
    fun not_sent_names_each_failure_and_its_reason() {
        val failures = listOf(
            NotSent("IMG_0001.jpg", PURGED, null),
            NotSent("IMG_0002.jpg", "$UNREADABLE: Permission denied", null),
            NotSent("IMG_0003.jpg", "the server said no", null),
        )
        show { NotSentPage(SyncCard.Failed(3, null), "Family", failures, actions) {} }
        screen.onNodeWithText("What failed").assertIsDisplayed()
        screen.onNodeWithText("IMG_0001.jpg").assertIsDisplayed()
        screen.onNodeWithText("Deleted for good on the server, so not sent again").assertIsDisplayed()
        screen.onNodeWithText("IMG_0002.jpg").assertIsDisplayed()
        screen.onNodeWithText("The file could not be read on this phone").assertIsDisplayed()
        screen.onNodeWithText("IMG_0003.jpg").assertIsDisplayed()
        screen.onNodeWithText("the server said no").assertIsDisplayed()
        pressed.clear()
        screen.onNodeWithText("Send what’s missing").performClick()
        assertEquals(listOf("send missing"), pressed)
    }
}
