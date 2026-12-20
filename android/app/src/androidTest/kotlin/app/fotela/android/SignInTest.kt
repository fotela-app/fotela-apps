package app.fotela.android

import android.graphics.Bitmap
import android.os.Bundle
import android.os.Parcel
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.account.OpenedLink
import app.fotela.android.ui.account.Owner
import app.fotela.android.ui.account.SignInScreen
import app.fotela.android.ui.account.Signer
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SignInTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fake = FakeServer()
    private val code = "si1_" + "ab".repeat(32)
    private val look = "/api/v1/sign-in/look"
    private val approve = "/api/v1/sign-in/approve"
    private val firefox = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10.15; rv:140.0) Gecko/20100101 Firefox/140.0"

    /** What the screen lock answers, and how often it was asked. */
    private var owner = Owner.Proved
    private var asked = 0
    private var closed = 0

    @After fun tidy() = fake.close()

    private fun link(origin: String = fake.server.base.toString().trimEnd('/')) = "fotela://sign-in#o=$origin&c=$code"

    private fun asks(address: String = "192.0.2.7") =
        fake.onPost(look, """{"browser":"$firefox","address":"$address","started":"2026-12-20T17:42:00Z","choices":[27,64,81]}""")

    private fun show(link: String = link(), signer: Signer? = Signer.Person(fake.account().client, "ada"), dark: Boolean = false, scale: Float = 1f) {
        val links = OpenedLink().apply { open(link) }
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                FotelaTheme(dark) {
                    SignInScreen(links.opened!!, signer, onClose = { closed++ }, ownerCheck = { answer -> { asked++; answer(owner) } })
                }
            }
        }
    }

    private fun shown(text: String) =
        rule.waitUntil("\"$text\" is shown", 5_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun sent() = fake.posted.filter { it.first == approve }.map { it.second }

    @Test
    fun the_browser_is_signed_in_with_the_number_pressed_after_the_screen_lock() {
        asks()
        fake.onPost(approve)
        show()
        shown("Firefox on Mac at 192.0.2.7 asks to sign in as ada")
        rule.onNodeWithContentDescription("The browser shows 64").performClick()
        shown("Signed in")
        assertEquals(1, asked)
        assertEquals(1, sent().size)
        assertEquals(true, sent()[0].contains("\"number\":64"))
        rule.onNodeWithText("Done").performClick()
        assertEquals(1, closed)
    }

    @Test
    fun nothing_is_sent_when_it_was_not_the_owner_and_the_question_stays() {
        asks()
        show()
        shown("Which number")
        owner = Owner.NotConfirmed
        rule.onNodeWithContentDescription("The browser shows 27").performClick()
        shown("Not confirmed.")
        owner = Owner.NoScreenLock
        rule.onNodeWithContentDescription("The browser shows 27").performClick()
        shown("This phone has no screen lock.")
        assertEquals(emptyList<String>(), sent())
    }

    @Test
    fun not_me_refuses_at_once_without_a_number_and_without_the_screen_lock() {
        asks()
        fake.onPost(approve)
        show()
        shown("Which number")
        rule.onNodeWithText("Not me").performClick()
        shown("The browser was not signed in.")
        assertEquals(0, asked)
        assertFalse(sent().single().contains("number"))
    }

    @Test
    fun a_wrong_number_ends_it_and_says_so() {
        asks()
        fake.onPost(approve, """{"error":"no","code":"wrong_number"}""", 403)
        show()
        shown("Which number")
        rule.onNodeWithContentDescription("The browser shows 81").performClick()
        shown("That was not the number")
    }

    @Test
    fun a_sign_in_that_ended_and_one_of_another_server_are_told_apart() {
        fake.onPost(look, """{"error":"no","code":"not_found"}""", 404)
        show(link("https://photos.example.net"))
        shown("This code is for another server")
        shown("It is for photos.example.net. This phone signs in to 127.0.0.1.")
    }

    @Test
    fun a_sign_in_of_this_server_that_is_gone_has_ended() {
        fake.onPost(look, """{"error":"no","code":"not_found"}""", 404)
        show()
        shown("This sign-in has ended")
    }

    @Test
    fun a_server_that_is_away_can_be_asked_again() {
        fake.onPost(look, """{"error":"busy"}""", 503)
        show()
        shown("The server refused: busy")
        asks()
        rule.onNodeWithText("Try again").performClick()
        shown("Which number")
    }

    @Test
    fun a_link_of_something_else_and_a_phone_without_a_login_ask_the_server_nothing() {
        show("fotela://sign-in#c=nothing")
        shown("Not a sign-in link")
        assertEquals(0, fake.posted.size)
    }

    @Test
    fun a_phone_without_a_login_says_to_set_up_sync_first() {
        show(signer = Signer.Nobody)
        shown("Set up sync on this phone first.")
        assertEquals(0, fake.posted.size)
    }

    @Test
    fun marks_in_what_the_server_says_are_shown_and_not_read() {
        asks(address = "<b>192.0.2.7</b> &amp; more")
        show()
        shown("at <b>192.0.2.7</b> &amp; more asks to sign in")
    }

    @Test
    fun turning_the_phone_asks_the_server_nothing_again_and_the_code_is_in_no_saved_state() {
        // The activity's own content, since a rule's does not come back with a new activity.
        val links = OpenedLink().apply { open(link()) }
        val signer = Signer.Person(fake.account().client, "ada")
        owner = Owner.NotConfirmed
        asks()
        fun content(activity: ComponentActivity) = activity.setContent {
            FotelaTheme { SignInScreen(links.opened!!, signer, onClose = {}, ownerCheck = { answer -> { asked++; answer(owner) } }) }
        }
        rule.activityRule.scenario.onActivity(::content)
        shown("Which number")
        rule.onNodeWithContentDescription("The browser shows 27").performClick()
        shown("Not confirmed.")
        val saved = Bundle()
        rule.activityRule.scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(it, saved) }
        val bytes = Parcel.obtain().run { writeBundle(saved); marshall().also { recycle() } }
        assertFalse(String(bytes, Charsets.UTF_16LE).contains(code) || String(bytes, Charsets.ISO_8859_1).contains(code))
        rule.activityRule.scenario.recreate()
        rule.activityRule.scenario.onActivity(::content)
        shown("Not confirmed.")
        assertEquals(1, fake.posted.count { it.first == look })
    }

    private fun shoot(name: String) {
        rule.waitForIdle()
        val folder = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun zz_shot_question() { asks(); show(); shown("Which number"); shoot("sign-in") }
    @Test fun zz_shot_question_dark() { asks(); show(dark = true); shown("Which number"); shoot("sign-in-dark") }
    @Test fun zz_shot_question_large() { asks(); show(scale = 2f); shown("Which number"); shoot("sign-in-large") }
    @Test fun zz_shot_done() { asks(); fake.onPost(approve); show(); shown("Which number"); rule.onNodeWithContentDescription("The browser shows 64").performClick(); shown("Signed in"); shoot("sign-in-done") }
}
