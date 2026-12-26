package app.fotela.android

import android.graphics.Bitmap
import android.os.Bundle
import android.os.Parcel
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.PasswordRow
import app.fotela.android.ui.account.DevicesScreen
import app.fotela.android.ui.account.NewPasswordScreen
import app.fotela.android.ui.account.OwnNameScreen
import app.fotela.android.ui.account.Owner
import app.fotela.android.ui.account.PasswordModel
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.MainScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.checkName
import uniffi.fotela_app_core.checkNewPassword

@RunWith(AndroidJUnit4::class)
class OwnAccountTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fake = FakeServer()
    private val scope = MainScope()
    private val namePath = "/api/v1/account/name"
    private val passwordPath = "/api/v1/account/password"
    private val devicesPath = "/api/v1/devices"
    private val horse = "correct horse battery"

    /** What the screen lock answers, how often it was asked, and the latest way to answer it. */
    private var owner = Owner.Proved
    private var asked = 0
    private var answer: (Owner) -> Unit = {}
    private var closed = 0
    private val round = mutableIntStateOf(0)
    private val base by lazy { fake.account(role = "member") }

    @After fun tidy() = fake.close()

    /** The account as a screen is given it: a change has every screen read again. */
    private fun account(): ServerAccount {
        return ServerAccount(base.client, base.libraries, base.account, round.intValue, scope) { round.intValue++ }
    }

    private var content: @Composable () -> Unit = {}

    private fun show(dark: Boolean = false, scale: Float = 1f, screen: @Composable () -> Unit) {
        content = {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) { FotelaTheme(dark) { screen() } }
        }
        rule.runOnUiThread { rule.activity.setContent(content = content) }
        rule.waitForIdle()
    }

    /** Turns the phone: the activity is made again, with what Android keeps and what the view models keep. */
    private fun turn() {
        rule.activityRule.scenario.recreate()
        rule.runOnUiThread { rule.activity.setContent(content = content) }
        rule.waitForIdle()
    }

    private fun name(screen: ServerAccount = account()) = show { OwnNameScreen(screen) { closed++ } }

    private fun password(login: String = "ada") =
        show { NewPasswordScreen(account(), login, "d1", { closed++ }) { next -> answer = next; { asked++; next(owner) } } }

    private fun devices(thisPhone: String = "d1") = show { DevicesScreen(account(), thisPhone) { closed++ } }

    private fun shown(text: String) =
        rule.waitUntil("\"$text\" is shown", 5_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun gone(text: String) =
        rule.waitUntil("\"$text\" is gone", 5_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty() }

    private fun type(label: String, text: String) = rule.onNode(hasSetTextAction() and hasText(label)).performTextReplacement(text)

    private fun typeName(text: String) = rule.onNode(hasSetTextAction()).performTextReplacement(text)

    private fun sent(path: String) = fake.posted.filter { it.first == path }.map { it.second }

    private fun fill(first: String = horse, second: String = first) {
        rule.onNode(hasSetTextAction() and hasText("New password", substring = true) and !hasText("again", substring = true)).performTextReplacement(first)
        rule.onNode(hasSetTextAction() and hasText("New password again")).performTextReplacement(second)
    }

    private fun press() = rule.onNodeWithText("Set the new password").performClick()

    private fun ago(unit: ChronoUnit, count: Long) = Instant.now().minus(count, unit).truncatedTo(ChronoUnit.SECONDS).toString()

    private fun phones(vararg rows: Triple<String, String, String?>) = fake.on(
        devicesPath,
        rows.joinToString(",", """{"devices":[""", "]}") { (id, name, used) ->
            """{"device_id":"$id","name":"$name","created":"2020-03-03T09:00:00Z"${used?.let { ""","last_used":"$it"""" }.orEmpty()}}"""
        },
    )

    private fun threePhones() = phones(Triple("d2", "Cleo’s laptop", ago(ChronoUnit.HOURS, 3)), Triple("d1", "Ada’s phone", ago(ChronoUnit.SECONDS, 5)), Triple("d3", "Gustav’s tablet", null))

    @Test
    fun the_name_is_sent_without_the_spaces_around_it_and_the_screen_closes() {
        name()
        typeName("  Beatrix  ")
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil("the screen closes", 5_000) { closed == 1 }
        assertEquals(listOf("""{"name":"Beatrix"}"""), sent(namePath))
    }

    @Test
    fun the_name_the_account_has_already_cannot_be_saved_and_an_empty_one_says_why() {
        name()
        rule.waitUntil("the field is filled", 5_000) { rule.onAllNodesWithText("Me").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Save").assertIsNotEnabled()
        typeName("  Me ")
        rule.onNodeWithText("Save").assertIsNotEnabled()
        typeName("Noor")
        rule.onNodeWithText("Save").assertIsEnabled()
        typeName("")
        rule.onNodeWithText("Save").assertIsNotEnabled()
        shown(checkName("")!!)
        assertEquals(0, fake.posted.size)
    }

    @Test
    fun a_refused_name_stays_in_the_field_and_is_said() {
        fake.onPost(namePath, """{"error":"no"}""", 400)
        name()
        typeName("Noor")
        rule.onNodeWithText("Save").performClick()
        shown("The server did not accept this name.")
        assertEquals(0, closed)
        rule.onNode(hasSetTextAction() and hasText("Noor")).assertExists()
        fake.onPost(namePath, """{"error":"busy"}""", 503)
        rule.onNodeWithText("Save").performClick()
        shown("The server refused: busy")
        rule.onNode(hasSetTextAction() and hasText("Noor")).assertExists()
    }

    @Test
    fun a_password_is_sent_once_and_only_after_the_screen_lock() {
        fake.onPost(passwordPath)
        password()
        fill()
        press()
        shown("New password set")
        shown("Your other devices and browsers are signed out.")
        assertEquals(1, asked)
        assertEquals(listOf("""{"new":"$horse"}"""), sent(passwordPath))
        rule.onNodeWithText("Done").performClick()
        assertEquals(1, closed)
    }

    @Test
    fun who_signs_in_with_another_service_is_told_where_the_password_is_and_offered_no_new_one() {
        var opened = 0
        show { PasswordRow(elsewhere = true) { opened++ } }
        rule.onNodeWithText("You sign in with another service. Change it there.").assertExists().performClick()
        rule.onNodeWithText("New password").assertDoesNotExist()
        assertEquals(0, opened)
        show { PasswordRow(elsewhere = false) { opened++ } }
        rule.onNodeWithText("New password").performClick()
        assertEquals(1, opened)
    }

    private fun byCode() = fake.on(devicesPath, """{"devices":[{"device_id":"d1","name":"Ada’s phone","created":"2026-12-21T09:00:00Z","by":"code"}]}""")

    private fun typeCurrent(text: String) = type("Current password", text)

    @Test
    fun a_phone_added_by_a_code_asks_for_the_current_password_and_sends_it() {
        byCode()
        fake.onPost(passwordPath)
        password()
        shown("Current password")
        fill()
        rule.onNodeWithText("Set the new password").assertIsNotEnabled()
        typeCurrent("the old one")
        press()
        shown("New password set")
        assertEquals("""{"current":"the old one","new":"$horse"}""", sent(passwordPath).single().trim('{', '}').split(',').sorted().joinToString(",", "{", "}"))
    }

    @Test
    fun a_phone_that_logged_in_with_the_password_is_not_asked_for_it() {
        threePhones()
        password()
        rule.waitUntil("the devices were read", 5_000) { fake.asked.any { it.endsWith(devicesPath) } }
        rule.waitForIdle()
        rule.onNodeWithText("Current password").assertDoesNotExist()
    }

    @Test
    fun a_server_that_wants_the_current_password_after_all_gets_it_and_a_wrong_one_is_said() {
        fake.onPost(passwordPath, """{"error":"no","code":"current_needed"}""", 400)
        password()
        fill()
        press()
        shown("The server also wants your current password.")
        fake.onPost(passwordPath, """{"error":"no","code":"wrong_current"}""", 403)
        typeCurrent("not it")
        press()
        shown("That is not your password.")
        fake.onPost(passwordPath, """{"error":"no","code":"too_many_attempts"}""", 429)
        press()
        shown("Too many tries. Try again later.")
        fake.onPost(passwordPath)
        typeCurrent("the old one")
        press()
        shown("New password set")
        assertEquals(listOf(false, true, true, true), sent(passwordPath).map { "current" in it })
    }

    @Test
    fun nothing_is_sent_when_it_was_not_the_owner_or_there_is_no_screen_lock_and_it_says_why() {
        fake.onPost(passwordPath)
        password()
        fill()
        owner = Owner.NotConfirmed
        press()
        shown("Not confirmed.")
        owner = Owner.NoScreenLock
        press()
        shown("This phone has no screen lock.")
        assertEquals(emptyList<String>(), sent(passwordPath))
        owner = Owner.Proved
        press()
        shown("New password set")
        assertEquals(1, sent(passwordPath).size)
    }

    @Test
    fun two_different_passwords_and_a_short_one_cannot_be_sent_and_it_says_why_once_both_hold_something() {
        password()
        val first = "abcdefgh"
        rule.onNode(hasSetTextAction() and hasText("New password", substring = true) and !hasText("again", substring = true)).performTextReplacement(first)
        rule.onNodeWithText("Set the new password").assertIsNotEnabled()
        gone(checkNewPassword(first, "x")!!)
        fill(first, "abcdefgi")
        shown(checkNewPassword(first, "abcdefgi")!!)
        rule.onNodeWithText("Set the new password").assertIsNotEnabled()
        fill("short", "short")
        shown(checkNewPassword("short", "short")!!)
        rule.onNodeWithText("Set the new password").assertIsNotEnabled()
        fill()
        rule.onNodeWithText("Set the new password").assertIsEnabled()
        assertEquals(0, fake.posted.size)
    }

    @Test
    fun a_refused_password_is_said_and_stays_typed() {
        fake.onPost(passwordPath, """{"error":"no"}""", 400)
        password()
        fill()
        press()
        shown("The server did not accept this password.")
        rule.onNodeWithText("Set the new password").assertIsEnabled()
        assertEquals(horse, ViewModelProvider(rule.activity)[PasswordModel::class.java].new)
    }

    @Test
    fun neither_password_is_in_the_saved_state() {
        password()
        fill()
        val saved = Bundle().also { out -> rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(rule.activity, out) } }
        val bytes = Parcel.obtain().run { writeBundle(saved); marshall().also { recycle() } }
        assertFalse(String(bytes, Charsets.UTF_16LE).contains(horse) || String(bytes, Charsets.ISO_8859_1).contains(horse))
    }

    @Test
    fun nothing_is_left_of_the_passwords_once_the_new_one_is_set() {
        fake.onPost(passwordPath)
        password()
        fill()
        press()
        shown("New password set")
        val model = ViewModelProvider(rule.activity)[PasswordModel::class.java]
        assertEquals("", model.new)
        assertEquals("", model.again)
    }

    @Test
    fun this_phone_comes_first_and_cannot_be_revoked() {
        threePhones()
        devices()
        shown("Ada’s phone")
        shown("This phone")
        rule.onNodeWithContentDescription("Revoke Ada’s phone").assertDoesNotExist()
        rule.onNodeWithContentDescription("Revoke Cleo’s laptop").assertExists()
        rule.onNodeWithContentDescription("Revoke Gustav’s tablet").assertExists()
        shown("Used just now")
        shown("Not used since the server started")
        shown("added")
        shown("2020")
        val tops = listOf("Ada’s phone", "Cleo’s laptop", "Gustav’s tablet").map {
            rule.onAllNodesWithText(it).fetchSemanticsNodes().first().positionInRoot.y
        }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    fun another_device_is_revoked_after_the_question_and_cancelling_sends_nothing() {
        threePhones()
        fake.on("$devicesPath/d2", "{}")
        devices()
        shown("Cleo’s laptop")
        rule.onNodeWithContentDescription("Revoke Cleo’s laptop").performClick()
        shown("Revoke Cleo’s laptop?")
        shown("It is logged out at once.")
        rule.onNodeWithText("Cancel").performClick()
        gone("Revoke Cleo’s laptop?")
        assertFalse(fake.asked.any { it.startsWith("DELETE") })
        rule.onNodeWithContentDescription("Revoke Cleo’s laptop").performClick()
        confirmRevoke()
        rule.waitUntil("it is revoked", 5_000) { fake.asked.any { it == "DELETE /api/v1/devices/d2" } }
        // Read again afterwards, with the list as the server holds it now.
        phones(Triple("d1", "Ada’s phone", ago(ChronoUnit.SECONDS, 5)), Triple("d3", "Gustav’s tablet", null))
        gone("Cleo’s laptop")
    }

    /** The button of the question: the one "Revoke" that is not a row's. */
    private fun confirmRevoke() = rule.onNode(hasText("Revoke") and hasAnyAncestor(isDialog())).performClick()

    @Test
    fun a_refusal_is_said_over_the_list_which_stays() {
        threePhones()
        fake.on("$devicesPath/d3", """{"error":"busy"}""", 503)
        devices()
        shown("Gustav’s tablet")
        rule.onNodeWithContentDescription("Revoke Gustav’s tablet").performClick()
        confirmRevoke()
        shown("The server refused: busy")
        rule.onNodeWithText("Gustav’s tablet").assertExists()
        rule.onNodeWithContentDescription("Revoke Gustav’s tablet").assertIsEnabled()
    }

    @Test
    fun a_device_that_was_gone_already_is_said_nowhere_and_the_list_is_read_again() {
        threePhones()
        fake.on("$devicesPath/d3", """{"error":"gone","code":"not_found"}""", 404)
        devices()
        shown("Gustav’s tablet")
        val reads = fake.asked.count { it == "GET /api/v1/devices" }
        phones(Triple("d1", "Ada’s phone", ago(ChronoUnit.SECONDS, 5)), Triple("d2", "Cleo’s laptop", ago(ChronoUnit.HOURS, 3)))
        rule.onNodeWithContentDescription("Revoke Gustav’s tablet").performClick()
        confirmRevoke()
        gone("Gustav’s tablet")
        assertTrue(fake.asked.count { it == "GET /api/v1/devices" } > reads)
        rule.onAllNodesWithText("The server", substring = true).fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }

    @Test
    fun turning_the_phone_keeps_the_typed_name_the_passwords_and_the_open_question() {
        name()
        typeName("Noor")
        turn()
        rule.onNode(hasSetTextAction() and hasText("Noor")).assertExists()

        password()
        fill()
        turn()
        assertEquals(2, rule.onAllNodesWithText("•".repeat(horse.length)).fetchSemanticsNodes().size)

        threePhones()
        devices()
        shown("Cleo’s laptop")
        rule.onNodeWithContentDescription("Revoke Cleo’s laptop").performClick()
        shown("Revoke Cleo’s laptop?")
        turn()
        shown("Revoke Cleo’s laptop?")
    }

    @Test
    fun the_password_is_sent_once_when_the_phone_was_turned_while_the_screen_lock_lay_over_the_app() {
        fake.onPost(passwordPath)
        password()
        fill()
        // The test's lock never answers by itself: the answer comes after the phone was turned.
        show { NewPasswordScreen(account(), "ada", "d1", { closed++ }) { next -> answer = next; { asked++ } } }
        press()
        assertEquals(1, asked)
        turn()
        rule.runOnUiThread { answer(Owner.Proved) }
        shown("New password set")
        assertEquals(1, sent(passwordPath).size)
    }

    private fun shoot(name: String) {
        rule.waitForIdle()
        val folder = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** One picture of the screen in each look. [prepare] puts the screen in the state to shoot, after it was shown. */
    private fun looks(name: String, screen: @Composable () -> Unit, prepare: () -> Unit) {
        for ((tag, dark, scale) in listOf(Triple("", false, 1f), Triple("-dark", true, 1f), Triple("-scale-2", false, 2f))) {
            show(dark, scale, screen)
            prepare()
            shoot("own-$name$tag")
        }
    }

    @Test fun zz_shot_name() = looks("name", { OwnNameScreen(account()) {} }) { typeName("Noor"); shown("How you are shown") }

    @Test fun zz_shot_password_empty() = looks("password-empty", { NewPasswordScreen(account(), "ada", "d1", {}) }) { shown("At least 8 characters.") }

    @Test fun zz_shot_password_filled() = looks("password-filled", { NewPasswordScreen(account(), "ada", "d1", {}) }) { fill() }

    @Test fun zz_shot_password_different() = looks("password-different", { NewPasswordScreen(account(), "ada", "d1", {}) }) {
        fill("abcdefgh", "abcdefgi")
        shown(checkNewPassword("abcdefgh", "abcdefgi")!!)
    }

    @Test fun zz_shot_password_not_owner() = looks("password-not-owner", { NewPasswordScreen(account(), "ada", "d1", {}) { next -> { next(Owner.NotConfirmed) } } }) {
        fill()
        press()
        shown("Not confirmed.")
    }

    @Test fun zz_shot_password_by_code() {
        byCode()
        looks("password-by-code", { NewPasswordScreen(account(), "ada", "d1", {}) }) { shown("Current password") }
    }

    @Test fun zz_shot_password_done() {
        fake.onPost(passwordPath)
        looks("password-done", { NewPasswordScreen(account(), "ada", "d1", {}) { next -> { next(Owner.Proved) } } }) {
            // The view model keeps it done from one look to the next.
            if (rule.onAllNodesWithText("Set the new password").fetchSemanticsNodes().isNotEmpty()) {
                fill()
                press()
            }
            shown("New password set")
        }
    }

    @Test fun zz_shot_devices() {
        threePhones()
        looks("devices", { DevicesScreen(account(), "d1") {} }) { shown("This phone") }
    }

    @Test fun zz_shot_devices_question() {
        threePhones()
        looks("devices-question", { DevicesScreen(account(), "d1") {} }) {
            shown("Cleo’s laptop")
            rule.onNodeWithContentDescription("Revoke Cleo’s laptop").performClick()
            shown("It is logged out at once.")
        }
    }
}
