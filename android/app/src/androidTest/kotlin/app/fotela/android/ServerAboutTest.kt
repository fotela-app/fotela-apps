package app.fotela.android

import android.os.ParcelFileDescriptor
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.account.AboutScreen
import app.fotela.android.ui.account.LICENCE_TAG
import app.fotela.android.ui.account.Licence
import app.fotela.android.ui.account.LicenceScreen
import app.fotela.android.ui.account.SERVER_BAR_TAG
import app.fotela.android.ui.account.SERVER_LOAD_BUSY_TAG
import app.fotela.android.ui.account.SERVER_LOAD_TAG
import app.fotela.android.ui.account.ServerScreen
import app.fotela.android.ui.account.appVersion
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The server as an administrator sees it, and About, from a made-up server. */
@RunWith(AndroidJUnit4::class)
class ServerAboutTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fake = FakeServer()
    private val account = fake.account()
    private var dark by mutableStateOf(false)
    private var large by mutableStateOf(false)

    @After fun tidy() = fake.close()

    private fun size(bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun await(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    private fun show(content: @Composable () -> Unit) = rule.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, if (large) 2f else density.fontScale)) {
            FotelaTheme(isDark = dark) { content() }
        }
    }

    /** Sets the server's answer, from the server's own address. */
    private fun serve(body: String, status: Int = 200) = fake.on("/api/v1/server", body, status)

    private fun serverShown() = show { ServerScreen(account, onBack = {}) }

    private fun reads() = fake.asked.count { it == "GET /api/v1/server" }

    @Test
    fun the_server_version_time_sizes_and_libraries_are_shown() {
        serve(FULL)
        serverShown()
        await(text(R.string.server_version, "0.1.0"))
        rule.onNodeWithText(text(R.string.server_version, "0.1.0"), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Up 3 days", useUnmergedTree = true).assertExists()
        rule.onNodeWithText(context.resources.getQuantityString(R.plurals.server_cores, 8, 8), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Load 0.42 · 0.38 · 0.31", useUnmergedTree = true).assertExists()
        rule.onNodeWithText(text(R.string.server_processor_uses, "1.2"), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(text(R.string.server_memory_uses, size(PROCESS_MEMORY)), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(text(R.string.server_disk_available, size(DISK_FREE)), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(text(R.string.server_used_of, size(MEMORY_IN_USE), size(MEMORY_TOTAL)), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(text(R.string.server_used_of, size(DISK_TOTAL - DISK_FREE), size(DISK_TOTAL)), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(size(ORIGINALS), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Family", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("3,050 items · 2 in the trash · 3 albums", useUnmergedTree = true).assertExists()
        rule.onNodeWithText(size(LIBRARY_BYTES), useUnmergedTree = true).assertExists()
        rule.onAllNodesWithTag(SERVER_BAR_TAG, useUnmergedTree = true).assertCountEquals(2)
        shoot("server-filled")
    }

    @Test
    fun a_size_of_nothing_is_a_dash_and_a_total_of_zero_has_no_bar() {
        serve(UNREAD)
        serverShown()
        await(text(R.string.server_version, "0.1.0"))
        rule.onNodeWithText("fotela uses —", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("—", useUnmergedTree = true).assertCountEquals(5)
        rule.onAllNodesWithTag(SERVER_BAR_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun a_load_over_the_number_of_cores_is_marked_as_a_warning() {
        serve(FULL.replace("0.42", "9.50"))
        serverShown()
        await("Load 9.50 · 0.38 · 0.31")
        rule.onAllNodesWithTag(SERVER_LOAD_BUSY_TAG, useUnmergedTree = true).assertCountEquals(1)
        rule.onAllNodesWithTag(SERVER_LOAD_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun the_memory_row_says_how_much_is_used_in_percent_for_talkback() {
        serve(FULL)
        serverShown()
        await(text(R.string.server_version, "0.1.0"))
        val percent = (MEMORY_IN_USE.toDouble() / MEMORY_TOTAL * 100).toInt()
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, context.resources.getQuantityString(R.plurals.server_percent_used, percent, percent)), useUnmergedTree = true)
            .assertCountEquals(1)
    }

    @Test
    fun a_refusal_says_that_only_an_administrator_can_see_the_server() {
        serve("""{"error":"not an administrator","code":"forbidden"}""", status = 403)
        serverShown()
        await(text(R.string.server_only_administrator))
        rule.onNodeWithText(text(R.string.server_only_administrator)).assertExists()
    }

    @Test
    fun a_server_that_is_too_old_says_it_needs_a_newer_version() {
        serve("""{"error":"no such page","code":"not_found"}""", status = 404)
        serverShown()
        await(text(R.string.server_newer_needed))
    }

    @Test
    fun a_later_failure_keeps_what_was_read_under_the_banner() {
        serve(FULL)
        serverShown()
        await(text(R.string.server_version, "0.1.0"))
        serve("""{"error":"busy","code":"busy"}""", status = 500)
        // The screen reads again every 10 seconds while it is shown.
        await(text(R.string.server_refused, "busy"))
        rule.onNodeWithText(text(R.string.server_version, "0.1.0"), useUnmergedTree = true).assertExists()
    }

    @Test
    fun the_server_is_read_again_after_10_seconds_while_it_is_shown() {
        serve(FULL)
        serverShown()
        rule.waitUntil(20_000) { reads() >= 1 }
        rule.waitUntil(20_000) { reads() >= 2 }
    }

    @Test
    fun the_server_is_not_read_again_while_it_is_not_started() {
        serve(FULL)
        val owner = Shown()
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) { FotelaTheme { ServerScreen(account, onBack = {}) } }
        }
        rule.runOnUiThread { owner.registry.currentState = Lifecycle.State.CREATED }
        rule.waitUntil(20_000) { reads() >= 1 }
        Thread.sleep(12_000)
        assertEquals(1, reads())
        rule.runOnUiThread { owner.registry.currentState = Lifecycle.State.STARTED }
        rule.waitUntil(20_000) { reads() >= 2 }
    }

    @Test
    fun the_about_screen_shows_the_version_of_the_app_with_its_version_code() {
        show { AboutScreen(onLicence = {}, onBack = {}, openAddress = { true }) }
        val code = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        rule.onNodeWithText(text(R.string.about_version_number, appVersion(context), code)).assertExists()
        rule.onNodeWithText("Copyright © 2026 The fotela authors").assertExists()
    }

    @Test
    fun source_code_and_the_privacy_policy_open_their_addresses_in_the_browser() {
        val opened = mutableListOf<String>()
        show { AboutScreen(onLicence = {}, onBack = {}, openAddress = { opened += it; true }) }
        rule.onNodeWithText("Source code").performClick()
        rule.onNodeWithText("Privacy policy").performClick()
        rule.runOnIdle { assertEquals(listOf("https://github.com/fotela-app/fotela-apps", "https://fotela.app/privacy"), opened) }
        rule.onNodeWithText(text(R.string.about_no_browser)).assertDoesNotExist()
    }

    @Test
    fun without_a_browser_the_screen_says_so() {
        show { AboutScreen(onLicence = {}, onBack = {}, openAddress = { false }) }
        rule.onNodeWithText("Source code").performClick()
        rule.onNodeWithText(text(R.string.about_no_browser)).assertExists()
    }

    @Test
    fun licence_and_open_source_used_open_their_texts() {
        val chosen = mutableListOf<Licence>()
        show { AboutScreen(onLicence = { chosen += it }, onBack = {}, openAddress = { true }) }
        rule.onNodeWithText("Licence").performClick()
        rule.onNodeWithText("Open source used").performClick()
        rule.runOnIdle { assertEquals(listOf(Licence.App, Licence.Inside), chosen) }
    }

    @Test
    fun the_licence_text_holds_the_agpl_licence() {
        show { LicenceScreen(Licence.App, onBack = {}) }
        rule.waitUntil(20_000) { rule.onAllNodesWithTag(LICENCE_TAG).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(LICENCE_TAG).performScrollToNode(hasText("GNU AFFERO GENERAL PUBLIC LICENSE", substring = true))
    }

    @Test
    fun the_open_source_text_holds_the_android_libraries_licences() {
        show { LicenceScreen(Licence.Inside, onBack = {}) }
        rule.waitUntil(20_000) { rule.onAllNodesWithTag(LICENCE_TAG).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(LICENCE_TAG).performScrollToNode(hasText("com.squareup.okhttp3", substring = true))
        // Compiled into CameraX, which does not bring its text.
        rule.onNodeWithTag(LICENCE_TAG).performScrollToNode(hasText("The LibYuv Project Authors", substring = true))
    }

    @Test
    fun the_server_is_pictured_light_dark_and_at_font_scale_2() {
        serve(FULL)
        serverShown()
        await(text(R.string.server_version, "0.1.0"))
        shoot("server")
        rule.runOnIdle { dark = true }
        shoot("server")
        rule.runOnIdle { dark = false; large = true }
        shoot("server-large")
    }

    @Test
    fun the_server_with_a_full_disk_is_pictured() {
        serve(FULL.replace("\"disk_available\":$DISK_FREE", "\"disk_available\":${DISK_TOTAL / 20}"))
        serverShown()
        await(text(R.string.server_version, "0.1.0"))
        shoot("server-full-disk")
        rule.runOnIdle { dark = true }
        shoot("server-full-disk")
    }

    @Test
    fun the_refused_server_is_pictured() {
        serve("""{"error":"not an administrator","code":"forbidden"}""", status = 403)
        serverShown()
        await(text(R.string.server_only_administrator))
        shoot("server-refused")
        rule.runOnIdle { dark = true }
        shoot("server-refused")
    }

    @Test
    fun about_is_pictured_light_dark_and_at_font_scale_2() {
        show { AboutScreen(onLicence = {}, onBack = {}, openAddress = { true }) }
        shoot("about")
        rule.runOnIdle { dark = true }
        shoot("about")
        rule.runOnIdle { dark = false; large = true }
        shoot("about-large")
    }

    @Test
    fun the_licence_texts_are_pictured_at_their_start() {
        show { LicenceScreen(Licence.App, onBack = {}) }
        rule.waitUntil(20_000) { rule.onAllNodesWithTag(LICENCE_TAG).fetchSemanticsNodes().isNotEmpty() }
        shoot("licence-app")
        rule.runOnIdle { dark = true }
        shoot("licence-app")
    }

    @Test
    fun the_open_source_texts_are_pictured_at_their_start() {
        show { LicenceScreen(Licence.Inside, onBack = {}) }
        rule.waitUntil(20_000) { rule.onAllNodesWithTag(LICENCE_TAG).fetchSemanticsNodes().isNotEmpty() }
        shoot("licence-inside")
        rule.runOnIdle { dark = true }
        shoot("licence-inside")
    }

    /** Writes a picture of the screen for [name], light or dark as it is now, and copies it to the shots folder. */
    private fun shoot(name: String) {
        rule.waitForIdle()
        val file = File(context.getExternalFilesDir(null), "shots-21/$name-${if (dark) "dark" else "light"}${if (large) "-2" else ""}.png").apply { parentFile?.mkdirs() }
        file.outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        keep(file)
    }

    /** Copies a file to the shots folder on the device, where the shell can pull it. */
    private fun keep(file: File) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.executeShellCommand("mkdir -p $SHOTS").use { ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        val (out, input) = automation.executeShellCommandRw("dd of=$SHOTS/${file.name}")
        ParcelFileDescriptor.AutoCloseOutputStream(input).use { it.write(file.readBytes()) }
        ParcelFileDescriptor.AutoCloseInputStream(out).use { it.readBytes() }
        assertTrue(file.length() > 0)
    }

    /** A screen's owner of its lifecycle, moved by the test. */
    private class Shown : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private companion object {
        const val SHOTS = "/data/local/tmp/shots-21"
        const val MEMORY_TOTAL = 17_179_869_184L
        const val MEMORY_AVAILABLE = 11_811_160_064L
        const val MEMORY_IN_USE = MEMORY_TOTAL - MEMORY_AVAILABLE
        const val DISK_TOTAL = 4_398_046_511_104L
        const val DISK_FREE = 2_199_023_255_552L
        const val ORIGINALS = 1_234_000_000L
        const val LIBRARY_BYTES = 1_000_000_000L
        const val PROCESS_MEMORY = 335_544_320L

        // Three days and four hours up; the load over the cores (8) is not a warning.
        val FULL = """{"version":"0.1.0","uptime_seconds":273600,"resources":{"cpu_cores":8,"load_average":[0.42,0.38,0.31],
            "process_cpu_percent":1.2,"memory_total":$MEMORY_TOTAL,"memory_available":$MEMORY_AVAILABLE,"process_memory":335544320,
            "disk_total":$DISK_TOTAL,"disk_available":$DISK_FREE,"originals_bytes":$ORIGINALS,"thumbnails_bytes":200000000,"index_bytes":30000000},
            "libraries":[{"slug":"family","name":"Family","assets":3050,"trashed":2,"albums":3,"bytes":$LIBRARY_BYTES}]}"""

        // What the server could not read: the sizes are null, the disk's total is 0.
        const val UNREAD = """{"version":"0.1.0","uptime_seconds":5,"resources":{"cpu_cores":4,"load_average":null,
            "process_cpu_percent":null,"memory_total":0,"memory_available":0,"process_memory":null,"disk_total":0,"disk_available":0,
            "originals_bytes":null,"thumbnails_bytes":null,"index_bytes":null},"libraries":[]}"""
    }
}
