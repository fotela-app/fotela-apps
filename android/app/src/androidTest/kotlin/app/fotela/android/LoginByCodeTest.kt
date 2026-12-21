package app.fotela.android

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Parcel
import android.os.ParcelFileDescriptor
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.LoginAgainScreen
import app.fotela.android.ui.LoginScreen
import app.fotela.android.ui.account.OpenedLink
import app.fotela.android.ui.scan.CameraAnswer
import app.fotela.android.ui.scan.CameraTrouble
import app.fotela.android.ui.scan.qrText
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Logging in with a code that was scanned or opened. The camera's place is taken by what a test shows it. */
@RunWith(AndroidJUnit4::class)
class LoginByCodeTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val session get() = screen.activity.app.session
    private val links = OpenedLink()
    private var done = 0
    private var closed = 0

    /** What asking for the camera answers, how often it was asked, and what the camera's place is told. */
    private var camera = CameraAnswer.Allowed
    private var asked = 0
    private var sees: (String) -> Unit = {}
    private var troubles: (CameraTrouble?) -> Unit = {}

    /** Method, path, token and body of everything the server was asked. */
    private val requests = CopyOnWriteArrayList<List<String>>()
    private val drops get() = requests.filter { it[0] == "DELETE" }

    /** What is asked without a token: only a login does. */
    private val strangers get() = requests.filter { it[2].isEmpty() }
    private val trades get() = requests.filter { it[0] == "POST" && it[1] == "/api/v1/devices" }
    @Volatile private var trade: () -> MockResponse = { json(device("lee")) }

    private fun json(body: String, code: Int = 200) = MockResponse(code, headersOf("Content-Type", "application/json"), body)
    private fun no(status: Int, code: String) = json("""{"error":"no","code":"$code"}""", status)
    private fun device(login: String, name: String = login) =
        """{"token":"fd1_$login","device_id":"of-$login","account":{"account_id":"A","login":"$login","name":"$name"}}"""

    private val server = MockWebServer().also {
        it.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                requests += listOf(request.method, path, request.headers["Authorization"].orEmpty(), request.body?.utf8().orEmpty())
                return when {
                    request.method == "DELETE" -> MockResponse(204)
                    path == "/api/v1/devices" && request.method == "POST" -> trade()
                    path == "/api/v1/libraries" ->
                        json("""{"libraries":[{"library_id":"L","slug":"family","name":"Family","level":"owner","uploads":true,"dated":0,"undated":0,"trashed":0}]}""")
                    path == "/api/v1" -> json("""{"versions":[1],"features":["uploads"]}""")
                    else -> no(404, "not_found")
                }
            }
        }
        it.start()
    }
    private val origin get() = "http://127.0.0.1:${server.port}"
    private fun link(origin: String = this.origin) = "fotela://phone#o=$origin&c=$CODE"

    @After fun clean() {
        runBlocking { session.logOut() }
        server.close()
    }

    private fun show(again: Boolean = false, dark: Boolean = false, scale: Float = 1f) = screen.runOnUiThread {
        screen.activity.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                FotelaTheme(dark) {
                    val check: @androidx.compose.runtime.Composable ((CameraAnswer) -> Unit) -> () -> Unit = { answer -> { asked++; answer(camera) } }
                    val place: @androidx.compose.runtime.Composable (androidx.compose.ui.Modifier, (String) -> Unit, (CameraTrouble?) -> Unit) -> Unit = { modifier, onText, onTrouble ->
                        sees = onText
                        troubles = onTrouble
                        Box(modifier.background(Color(0xFF242320)))
                    }
                    if (again) LoginAgainScreen(links, { closed++ }, { done++ }, check, place)
                    else LoginScreen(links, { closed++ }, { done++ }, check, place)
                }
            }
        }
    }

    private fun showsNow(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun shown(text: String) = screen.waitUntil("\"$text\" is shown", 10_000) { showsNow(text) }
    private fun scan() = screen.onNodeWithText("Scan a code").performScrollTo().performClick()

    // The camera's place is there a moment after the press.
    private fun see(text: String) {
        screen.waitForIdle()
        screen.runOnUiThread { sees(text) }
    }
    private fun yes() = screen.onNode(hasText("Log in") and hasAnyAncestor(isDialog())).performClick()
    private fun onServer() = "127.0.0.1:${server.port}"

    @Test
    fun the_camera_is_asked_for_only_when_scanning_and_a_code_logs_in_after_the_question() {
        show()
        shown("On your computer, open fotela, then Settings, Devices, Add a phone.")
        shown("Or type it in")
        assertEquals(0, asked)
        scan()
        shown("Point at the code on your computer")
        assertEquals(1, asked)
        see(link())
        shown("Log in to ${onServer()}?")
        shown("Your photos are not sent until you choose which.")
        // The camera goes on seeing it.
        repeat(5) { see(link()) }
        screen.waitForIdle()
        assertEquals("nothing is sent before the yes", 0, requests.size)
        yes()
        screen.waitUntil(10_000) { done > 0 }
        screen.waitForIdle()
        assertEquals(1, done)
        assertEquals("lee", session.who.value?.account?.login)
        assertEquals(1, trades.size)
        assertTrue(trades.single()[3].contains("\"code\":\"$CODE\""))
    }

    @Test
    fun cancelling_the_question_sends_nothing_and_goes_back_to_the_form() {
        show()
        scan()
        see(link())
        shown("Log in to")
        screen.onNodeWithText("Cancel").performClick()
        shown("Or type it in")
        see(link())
        screen.waitForIdle()
        assertFalse(showsNow("Log in to"))
        assertEquals(0, requests.size)
        assertEquals(0, closed)
    }

    @Test
    fun a_browsers_code_and_any_other_say_so_and_the_scanner_goes_on() {
        show()
        scan()
        see("fotela://sign-in#o=$origin&c=si1_${"ab".repeat(32)}")
        shown("This code signs a browser in")
        see("https://example.com/menu")
        shown("This code does not log a phone in")
        see(link("http://photos.example/somewhere"))
        shown("This code does not log a phone in")
        see(link())
        shown("Log in to ${onServer()}?")
        assertEquals(0, requests.size)
    }

    @Test
    fun without_the_camera_it_says_why_and_the_form_still_logs_in() {
        show()
        camera = CameraAnswer.Refused
        scan()
        shown("Without the camera fotela cannot scan a code.")
        assertFalse(showsNow("Open Settings"))
        camera = CameraAnswer.InSettings
        scan()
        shown("fotela may not use the camera.")
        screen.onNodeWithText("Open Settings").assertExists()
        camera = CameraAnswer.NoCamera
        scan()
        shown("This phone has no camera.")
        for ((label, text) in listOf("Server address" to origin, "Login name" to "lee", "Password" to "right")) {
            screen.onNode(hasSetTextAction() and hasText(label)).performScrollTo().performTextReplacement(text)
        }
        screen.onNodeWithText("Log in").performScrollTo().performClick()
        screen.waitUntil(10_000) { done > 0 }
        assertTrue(trades.single()[3].contains("\"password\":\"right\""))
    }

    @Test
    fun a_camera_that_is_in_use_says_so_until_it_runs() {
        show()
        scan()
        shown("Point at the code on your computer")
        screen.runOnUiThread { troubles(CameraTrouble.InUse) }
        shown("Another app is using the camera")
        screen.runOnUiThread { troubles(null) }
        shown("Point at the code on your computer")
        screen.runOnUiThread { troubles(CameraTrouble.DoesNotStart) }
        shown("The camera does not start")
        screen.onNodeWithContentDescription("Close").performClick()
        shown("Or type it in")
        assertEquals("only the scanner closed", 0, closed)
    }

    @Test
    fun what_the_server_says_of_a_code_stands_under_the_button() {
        show()
        for ((answer, words) in listOf(
            no(404, "not_found") to "This code no longer works. Make a new one on your computer.",
            no(409, "too_many_devices") to "Your account has as many devices as it can have.",
            no(429, "too_many_attempts") to "Too many tries. Try again later.",
        )) {
            trade = { answer }
            scan()
            see(link())
            shown("Log in to")
            yes()
            shown(words)
        }
        assertEquals(0, done)
        assertNull(session.who.value?.account)
        val nobody = ServerSocket(0).use { it.localPort }
        scan()
        see(link("http://127.0.0.1:$nobody"))
        shown("Log in to 127.0.0.1:$nobody?")
        yes()
        shown("127.0.0.1:$nobody does not answer.")
    }

    @Test
    fun an_address_the_app_may_not_use_is_refused_without_the_question() {
        show()
        scan()
        see(link("http://photos.example"))
        shown("only for an address on your own network")
        assertFalse(showsNow("Log in to photos.example?"))
        assertEquals(0, requests.size)
    }

    private fun loggedIn() {
        runBlocking { session.logIn(origin, "lee", "right") }
        requests.clear()
    }

    @Test
    fun logging_in_again_takes_a_code_of_the_same_account() {
        loggedIn()
        val before = session.who.value!!.account!!
        trade = { json("""{"token":"fd1_new","device_id":"D2","account":{"account_id":"A","login":"lee","name":"Lee"}}""") }
        show(again = true)
        shown("Or type your password")
        scan()
        see(link())
        shown("made as lee")
        yes()
        screen.waitUntil(10_000) { done > 0 }
        assertEquals(before.copy(deviceId = "D2"), session.who.value?.account)
        assertEquals("the old device goes, with the new token", listOf(listOf("DELETE", "/api/v1/devices/of-lee", "Bearer fd1_new", "")), drops)
    }

    @Test
    fun logging_in_again_with_another_servers_code_sends_nothing() {
        loggedIn()
        val before = session.who.value!!.account
        show(again = true)
        scan()
        see(link("https://photos.example"))
        shown("This code is for photos.example, and this phone sends its photos to ${onServer()}.")
        assertEquals(emptyList<List<String>>(), strangers)
        assertEquals(before, session.who.value?.account)
    }

    @Test
    fun logging_in_again_with_someone_elses_code_says_whose_it_was_and_removes_their_device() {
        loggedIn()
        val before = session.who.value!!.account
        trade = { json(device("bea", "Bea")) }
        show(again = true)
        scan()
        see(link())
        shown("Log in to")
        yes()
        shown("That was the code of Bea. This phone still belongs to lee, and what waits to be sent is still here.")
        assertEquals(before, session.who.value?.account)
        assertEquals("the phone's own device is not touched", listOf(listOf("DELETE", "/api/v1/devices/of-bea", "Bearer fd1_bea", "")), drops)
        assertEquals(0, done)
    }

    // The links Android hands over, through the whole app.

    private fun open(link: String) = instrumentation.targetContext.startActivity(
        Intent(Intent.ACTION_VIEW, link.toUri()).setPackage(instrumentation.targetContext.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    @Test
    fun an_opened_link_asks_first_and_turning_the_phone_does_not_use_the_code_twice() {
        val answer = CountDownLatch(1)
        trade = { answer.await(20, TimeUnit.SECONDS); json(device("lee")) }
        open(link())
        shown("Log in to ${onServer()}?")
        assertEquals(0, requests.size)
        screen.activityRule.scenario.recreate()
        shown("Log in to ${onServer()}?")
        yes()
        shown("Logging in to ${onServer()}…")
        screen.waitUntil(10_000) { trades.size == 1 }
        screen.activityRule.scenario.recreate()
        shown("Logging in to ${onServer()}…")
        screen.onNodeWithText("Scan a code").assertIsNotEnabled()
        answer.countDown()
        shown("Logged in as lee on ${onServer()}.")
        assertEquals(1, trades.size)
        assertEquals("nothing of the phone's was sent", emptyList<List<String>>(), requests.filter { "uploads" in it[1] })
    }

    @Test
    fun a_link_opened_while_the_app_waits_behind_the_home_screen_is_asked_about_too() {
        instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        val activity = screen.activity
        screen.waitUntil("the app is behind the home screen", 10_000) { !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        open(link())
        screen.waitUntil("the app is in front again", 10_000) { activity.lifecycle.currentState == Lifecycle.State.RESUMED }
        shown("Log in to ${onServer()}?")
        assertEquals(0, requests.size)
    }

    @Test
    fun an_opened_code_is_in_no_saved_state_and_in_no_intent() {
        open(link())
        shown("Log in to")
        val saved = Bundle()
        screen.activityRule.scenario.onActivity {
            instrumentation.callActivityOnSaveInstanceState(it, saved)
            assertNull(it.intent.data)
        }
        val bytes = Parcel.obtain().run { writeBundle(saved); marshall().also { recycle() } }
        assertFalse(String(bytes, Charsets.UTF_16LE).contains(CODE) || String(bytes, Charsets.ISO_8859_1).contains(CODE))
        // Not in the open screens either, as the phone keeps them for its list of apps and over a restart.
        fun kept() = instrumentation.uiAutomation.executeShellCommand("dumpsys activity activities").let {
            ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().readText()
        }
        // Android takes a moment to forget a screen that ended, and its link with it.
        screen.waitUntil("the screen that took the link is gone", 10_000) { !kept().contains("LinkActivity") }
        assertFalse(kept().contains(CODE))
        assertTrue(kept().contains(ComponentName(screen.activity, MainActivity::class.java).flattenToShortString()))
    }

    @Test
    fun an_app_that_is_logged_in_says_so_and_does_not_use_the_code() {
        loggedIn()
        open(link())
        shown("This phone is already logged in")
        shown("It is logged in as lee on ${onServer()}, so the code was not used.")
        screen.onNodeWithText("Close").performClick()
        screen.waitForIdle()
        assertFalse(showsNow("This phone is already logged in"))
        assertEquals(emptyList<List<String>>(), strangers)
    }

    @Test
    fun a_link_that_is_not_fotelas_says_so() {
        for (link in listOf("fotela://phone#c=$CODE", "fotela://sign-in#c=nothing")) {
            open(link)
            shown("Not a fotela link")
            screen.onNodeWithText("Close").performClick()
            screen.waitUntil(5_000) { !showsNow("Not a fotela link") }
        }
        assertEquals(0, requests.size)
    }

    // The decoder, and what the app has with it.

    @Test
    fun a_code_is_read_from_the_grey_values_of_a_frame_whose_rows_are_longer_than_the_picture() {
        val side = 300
        val code = QRCodeWriter().encode(link("https://photos.example"), BarcodeFormat.QR_CODE, side, side)
        val (width, height, row) = Triple(640, 480, 704)
        // The last row ends with the picture, as Android's do.
        val grey = ByteArray(row * (height - 1) + width) { (200).toByte() }
        for (y in 0 until side) for (x in 0 until side) grey[(y + 90) * row + x + 170] = if (code[x, y]) 40 else (220).toByte()
        assertEquals(link("https://photos.example"), qrText(grey, row, width, height))
        assertNull(qrText(ByteArray(grey.size) { (200).toByte() }, row, width, height))
    }

    @Test
    fun the_app_does_not_have_the_part_of_camerax_that_is_under_another_licence() {
        val names = ZipFile(instrumentation.targetContext.applicationInfo.sourceDir).use { zip -> zip.entries().asSequence().map { it.name }.toList() }
        assertTrue(names.any { it.endsWith("libsurface_util_jni.so") })
        assertEquals(emptyList<String>(), names.filter { "image_processing_util" in it || "yuv" in it })
    }

    private fun shoot(name: String) {
        screen.waitForIdle()
        // The whole screen: a dialog is a window of its own, and it comes slowly.
        Thread.sleep(800)
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shots(name: String, dark: Boolean, scale: Float) {
        show(dark = dark, scale = scale)
        shown("Or type it in")
        shoot("login$name")
        camera = CameraAnswer.InSettings
        scan()
        shown("fotela may not use the camera.")
        shoot("login-camera$name")
        camera = CameraAnswer.Allowed
        scan()
        shown("Point at the code")
        shoot("scan$name")
        see("https://example.com")
        shown("This code does not log a phone in")
        shoot("scan-other$name")
        see(link("https://photos.example"))
        shown("Log in to photos.example?")
        shoot("scan-question$name")
        screen.onNodeWithText("Cancel").performClick()
        loggedIn()
        trade = { json(device("bea", "Bea")) }
        show(again = true, dark = dark, scale = scale)
        shown("Or type your password")
        shoot("login-again$name")
        scan()
        see(link())
        shown("Log in to")
        yes()
        shown("That was the code of Bea.")
        shoot("login-again-other$name")
    }

    @Test fun zz_shots_light() = shots("", dark = false, scale = 1f)
    @Test fun zz_shots_dark() = shots("-dark", dark = true, scale = 1f)
    @Test fun zz_shots_large() = shots("-large", dark = false, scale = 2f)

    private companion object {
        val CODE = "pc1_" + "0a".repeat(32)
    }
}
