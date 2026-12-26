package app.fotela.android

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.family.InvitationScreen
import app.fotela.android.ui.family.InviteScreen
import app.fotela.library.Ends
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.EndChoice
import uniffi.fotela_app_core.LibraryInfo

/** Inviting somebody, the invitation made, and one shown again. */
@RunWith(AndroidJUnit4::class)
class InviteTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val fake = FakeServer()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val restore = StateRestorationTester(rule)
    private var closed = 0
    private var registry: SaveableStateRegistry? = null
    private var dark by mutableStateOf(false)
    private var fontScale by mutableFloatStateOf(1f)

    @After fun tidy() = fake.close()

    private val holiday = LibraryInfo("L2", "holiday", "Holiday", "owner", true, 5uL, 0uL, 0uL)

    private fun until(what: String, yes: () -> Boolean) {
        try {
            rule.waitUntil(what, 5_000, yes)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            fun dump(node: androidx.compose.ui.semantics.SemanticsNode, depth: Int): String =
                "  ".repeat(depth) + node.config.joinToString(" ") { (key, value) -> "${key.name}=$value" } + "\n" + node.children.joinToString("") { dump(it, depth + 1) }
            throw AssertionError(e.message + "\n" + rule.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().joinToString("---\n") { dump(it, 0) })
        }
    }

    private fun said(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun shown(text: String) = until("\"$text\" is shown") { said(text) }

    private fun tap(text: String) = rule.onNodeWithText(text).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)

    private fun inDialog(text: String): SemanticsNodeInteraction {
        val match = hasText(text) and hasAnyAncestor(isDialog())
        until("\"$text\" is in a dialog") { rule.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        return rule.onNode(match)
    }

    /** Picks in a dialog that closes with it, and waits for it to go: a press while it is leaving is lost. */
    private fun choose(text: String) {
        inDialog(text).performClick()
        until("the dialog is gone") { rule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
    }

    // Not a touch: the keyboard comes and goes, and the button with it.
    private fun create() = rule.onNodeWithText("Create invitation").performSemanticsAction(SemanticsActions.OnClick)

    private fun type(name: String) = rule.onNode(hasSetTextAction()).performTextInput(name)

    private fun sent() = fake.posted.filter { it.first == "/api/v1/invitations" }.map { JSONObject(it.second) }

    private fun invitation(state: String = "live", ends: String? = "2026-12-26T12:00:00Z", name: String = "Ada") =
        """{"link_id":"inv1","name":"$name","role":"member","created":"2026-12-19T10:00:00Z",${ends?.let { """"ends":"$it",""" }.orEmpty()}"state":"$state"}"""

    private fun again(state: String = "live", token: String? = TOKEN) =
        """{"invitation":${invitation(state)},"token":${token?.let { "\"$it\"" }}}"""

    private fun routes(family: String = """{"me":"m1","members":[{"member_id":"m1","name":"Cleo"}],"relations":[]}""") {
        fake.on("/api/v1/family", family)
        fake.on("/api/v1/groups", """{"groups":[{"group_id":"G1","name":"Cousins","members":[{"account_id":"a1","name":"Noor"},{"account_id":"a2","name":"Gustav"}]},{"group_id":"G2","name":"Neighbours","members":[{"account_id":"a3","name":"Noor"}]}]}""")
        fake.onPost("/api/v1/invitations", """{"invitation":${invitation()},"token":"$TOKEN"}""")
    }

    private fun open(administrator: Boolean = true, more: List<LibraryInfo> = listOf(holiday)) {
        val account = fake.account(if (administrator) "administrator" else "member", more = more)
        restore.setContent { Frame { InviteScreen(account) { closed++ } } }
    }

    private fun card(screen: @Composable () -> Unit) = restore.setContent { Frame(screen) }

    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        registry = LocalSaveableStateRegistry.current
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) { FotelaTheme(isDark = dark, content = content) }
    }

    @Test
    fun the_button_waits_for_a_name_that_will_do_and_the_request_has_what_was_chosen() {
        routes()
        open()
        shown("Cousins")
        rule.onNodeWithText("Create invitation").assertIsNotEnabled()
        type("   ")
        rule.onNodeWithText("Create invitation").assertIsNotEnabled()
        type("x".repeat(65))
        shown("A name is 1 to 64 characters.")
        rule.onNodeWithText("Create invitation").assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextReplacement("  Ada  ")
        rule.onNodeWithText("Create invitation").assertIsEnabled()
        tap("Cousins")
        tap("A library of their own")
        tap("Family")
        choose("Can add")
        tap("Holiday")
        choose("Can view")
        create()
        until("it is sent") { sent().isNotEmpty() }
        val body = sent().single()
        assertEquals("Ada", body.getString("name"))
        assertEquals("member", body.getString("role"))
        assertEquals(false, body.getBoolean("own_library"))
        assertEquals(listOf("G1"), body.getJSONArray("groups").let { list -> (0 until list.length()).map { list.getString(it) } })
        val grants = body.getJSONArray("grants").let { list -> (0 until list.length()).map { list.getJSONObject(it).let { g -> g.getString("library") to g.getString("level") } } }
        assertEquals(listOf("family" to "writer", "holiday" to "reader"), grants)
        assertFalse(body.has("account_ends"))
        assertFalse(body.has("relation"))
    }

    @Test
    fun an_administrator_is_sent_no_libraries_also_when_some_were_chosen_before() {
        routes()
        open()
        shown("Cousins")
        type("Ada")
        tap("Family")
        choose("Can add")
        tap("Role")
        choose("Administrator")
        rule.onNodeWithText("Libraries").assertDoesNotExist()
        create()
        until("it is sent") { sent().isNotEmpty() }
        val body = sent().single()
        assertEquals("administrator", body.getString("role"))
        assertFalse(body.has("grants"))
    }

    /** A server that asks for the administrator's own password, which is "mine". */
    private fun asksForThePassword() = fake.on("POST /api/v1/invitations") {
        when (sent().last().opt("current")) {
            null -> MockResponse(400, body = """{"error":"Give your current password.","code":"current_needed"}""")
            "mine" -> MockResponse(200, body = """{"invitation":${invitation().replace("\"member\"", "\"administrator\"")},"token":"$TOKEN"}""")
            else -> MockResponse(403, body = """{"error":"Wrong.","code":"wrong_current"}""")
        }
    }

    private fun typePassword(text: String) = rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement(text)

    private fun inviteAnAdministrator(family: String = """{"me":"m1","members":[],"relations":[]}""") {
        routes(family)
        asksForThePassword()
        open()
        type("Ada")
        tap("Role")
        choose("Administrator")
        create()
        shown("Invite Ada as an administrator?")
    }

    @Test
    fun an_administrators_invitation_asks_for_the_own_password_and_says_its_link_is_shown_only_now() {
        inviteAnAdministrator()
        typePassword("not it")
        inDialog("Create invitation").performClick()
        shown("That is not your password.")
        typePassword("mine")
        inDialog("Create invitation").performClick()
        shown("This link is shown only now. If it is lost, take the invitation back and make a new one.")
        assertEquals(listOf(null, "not it", "mine"), sent().map { it.opt("current") })
        var saved = ""
        rule.runOnUiThread { saved = registry!!.performSave().toString() }
        assertFalse("the password is not in the saved state", saved.contains("mine"))
        assertEquals(1, onAllCodes())
    }

    @Test
    fun an_administrator_whom_a_service_signs_in_is_sent_to_the_page_and_not_called_no_administrator() {
        routes()
        fake.onPost("/api/v1/invitations", SIGN_IN_AGAIN, 403)
        open()
        type("Ada")
        tap("Role")
        choose("Administrator")
        create()
        shown("Do this on fotela’s web page. You sign in again there first.")
        rule.onNodeWithText("Only an administrator can invite.").assertDoesNotExist()
        assertEquals("no password is asked for", 0, rule.onAllNodes(isDialog()).fetchSemanticsNodes().size)
        assertEquals(1, sent().size)
        shown("Ada")
    }

    @Test
    fun giving_up_on_the_password_makes_no_invitation_and_keeps_the_form() {
        inviteAnAdministrator()
        inDialog("Cancel").performClick()
        until("the question is gone") { rule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("Create invitation").assertIsEnabled()
        shown("Ada")
        assertEquals(1, sent().size)
        assertEquals(0, onAllCodes())
    }

    @Test
    fun the_password_is_asked_after_the_own_member_was_made_and_that_once() {
        routes("""{"me":null,"members":[],"relations":[]}""")
        fake.onPost("/api/v1/family/me", """{"me":"m1","members":[{"member_id":"m1","name":"Cleo"}],"relations":[]}""")
        asksForThePassword()
        open()
        type("Ada")
        tap("To you, your")
        choose("Partner")
        tap("Role")
        choose("Administrator")
        create()
        shown("Invite Ada as an administrator?")
        typePassword("mine")
        inDialog("Create invitation").performClick()
        until("the card is shown") { onAllCodes() == 1 }
        assertEquals(1, fake.posted.count { it.first == "/api/v1/family/me" })
    }

    @Test
    fun a_member_is_invited_without_a_password_and_the_link_can_be_opened_again() {
        routes()
        asksForThePassword()
        fake.onPost("/api/v1/invitations", """{"invitation":${invitation()},"token":"$TOKEN"}""")
        open()
        type("Ada")
        create()
        until("the card is shown") { onAllCodes() == 1 }
        assertFalse(sent().single().has("current"))
        assertFalse(said("This link is shown only now. If it is lost, take the invitation back and make a new one."))
    }

    @Test
    fun an_administrators_invitation_opened_later_has_no_link_and_can_be_taken_back() {
        shownAgain(again("live", null))
        shown("Ada has not used this invitation yet. An administrator’s link is shown only when it is made. If it is lost, take the invitation back and make a new one.")
        assertEquals(0, onAllCodes())
        assertFalse(said("This invitation was taken back."))
        fake.onPost("/api/v1/invitations/inv1/remove", """{"invitation":${invitation("withdrawn")}}""")
        rule.onNodeWithText("Take the invitation back").performClick()
        inDialog("Take the invitation back").performClick()
        until("it closes") { closed == 1 }
    }

    @Test
    fun a_relation_to_oneself_makes_the_own_member_first_and_only_when_there_is_none() {
        routes("""{"me":null,"members":[{"member_id":"m2","name":"Beatrix"}],"relations":[]}""")
        fake.onPost("/api/v1/family/me", """{"me":"m1","members":[{"member_id":"m1","name":"Cleo"},{"member_id":"m2","name":"Beatrix"}],"relations":[]}""")
        open()
        shown("Not set")
        type("Ada")
        tap("To you, your")
        choose("Partner")
        shown("Partner")
        create()
        until("it is sent") { sent().isNotEmpty() }
        assertEquals(listOf("/api/v1/family/me", "/api/v1/invitations"), fake.posted.map { it.first })
        assertEquals(JSONObject("""{"kind":"partner","of":"m1"}""").toString(), sent().single().getJSONObject("relation").toString())
    }

    @Test
    fun a_relation_to_oneself_asks_for_no_own_member_where_there_is_one() {
        routes()
        open()
        shown("Not set")
        type("Ada")
        tap("To you, your")
        choose("Friend")
        create()
        until("it is sent") { sent().isNotEmpty() }
        assertEquals(listOf("/api/v1/invitations"), fake.posted.map { it.first })
        assertEquals("m1", sent().single().getJSONObject("relation").getString("of"))
    }

    @Test
    fun a_relation_to_somebody_else_names_them() {
        routes("""{"me":"m1","members":[{"member_id":"m1","name":"Cleo"},{"member_id":"m2","name":"Beatrix"}],"relations":[]}""")
        open()
        shown("Not set")
        type("Ada")
        tap("To you, your")
        inDialog("To someone else…").performClick()
        inDialog("Beatrix").performClick()
        choose("Sibling")
        shown("To Beatrix, their")
        shown("Sibling")
        create()
        until("it is sent") { sent().isNotEmpty() }
        assertEquals(listOf("/api/v1/invitations"), fake.posted.map { it.first })
        val relation = sent().single().getJSONObject("relation")
        assertEquals("sibling", relation.getString("kind"))
        assertEquals("m2", relation.getString("of"))
    }

    @Test
    fun an_end_is_sent_as_a_time() {
        routes()
        open()
        shown("Cousins")
        type("Ada")
        tap("Account ends")
        choose("In a week")
        create()
        until("it is sent") { sent().isNotEmpty() }
        assertEquals(Ends.time(EndChoice.Week, Instant.now()), sent().single().getString("account_ends"))
    }

    @Test
    fun a_refusal_keeps_everything_that_was_typed_and_chosen_also_when_the_phone_is_turned() {
        routes()
        fake.onPost("/api/v1/invitations", """{"error":"no"}""", 403)
        open()
        shown("Cousins")
        type("Ada")
        tap("Cousins")
        tap("Family")
        choose("Can add")
        create()
        shown("Only an administrator can invite.")
        fun kept() {
            rule.onNode(hasSetTextAction()).assertTextContains("Ada")
            rule.onNode(hasText("Cousins") and isToggleable()).assertIsOn()
            rule.onNode(hasText("Neighbours") and isToggleable()).assertIsOff()
            rule.onNodeWithText("Can add").assertExists()
            rule.onNodeWithText("Create invitation").assertIsEnabled()
        }
        kept()
        restore.emulateSavedInstanceStateRestore()
        shown("Only an administrator can invite.")
        kept()
        fake.onPost("/api/v1/invitations", """{"error":"no"}""", 400)
        create()
        shown("The server did not accept this invitation.")
        fake.onPost("/api/v1/invitations", "{}", 500)
        create()
        shown(context.getString(R.string.server_refused, "500"))
        kept()
        assertEquals(3, sent().size)
    }

    @Test
    fun pressing_twice_makes_one_invitation_also_when_the_phone_is_turned_while_it_is_on_its_way() {
        routes()
        val release = CountDownLatch(1)
        fake.on("POST /api/v1/invitations") {
            release.await(10, TimeUnit.SECONDS)
            MockResponse(200, body = """{"invitation":${invitation()},"token":"$TOKEN"}""")
        }
        open()
        shown("Cousins")
        type("Ada")
        create()
        until("it is on its way") { sent().isNotEmpty() }
        rule.onNodeWithText("Create invitation").assertIsNotEnabled()
        rule.onNodeWithText("Create invitation").performClick()
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Create invitation").performClick()
        release.countDown()
        shown("Ada’s invitation")
        assertEquals(1, sent().size)
        restore.emulateSavedInstanceStateRestore()
        shown("Ada’s invitation")
        assertEquals(1, sent().size)
    }

    @Test
    fun the_card_has_the_code_both_buttons_and_the_end_and_the_token_is_not_in_the_saved_state() {
        routes()
        open()
        shown("Cousins")
        type("Ada")
        create()
        shown("Ada’s invitation")
        shown("Ada points a phone’s camera at this, then chooses a login and password.")
        rule.onNodeWithContentDescription("Send the link").assertExists()
        rule.onNodeWithContentDescription("Copy the link").assertExists()
        val ends = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "dMMMMy")).format(Ends.day("2026-12-26T12:00:00Z"))
        shown("Works once, until $ends.")
        val link = "${fake.server.base.toString().trimEnd('/')}/join#$TOKEN"
        until("the code is drawn") { read() != null }
        assertEquals(link, read())
        var saved = ""
        rule.runOnUiThread { saved = registry!!.performSave().toString() }
        assertFalse(saved.contains(TOKEN))
        assertFalse(saved.contains("join#"))
        // The card is also there after the phone is turned.
        restore.emulateSavedInstanceStateRestore()
        shown("Ada’s invitation")
    }

    private fun read(): String? {
        val picture = rule.onNodeWithContentDescription("QR code of the link").captureToImage().asAndroidBitmap()
        val pixels = IntArray(picture.width * picture.height).also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, picture.height) }
        return runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(picture.width, picture.height, pixels)))).text }.getOrNull()
    }

    @Test
    fun taking_back_asks_then_sends_it_and_closes_and_cancelling_sends_nothing() {
        routes()
        fake.onPost("/api/v1/invitations/inv1/remove", """{"invitation":${invitation("withdrawn")}}""")
        open()
        shown("Cousins")
        type("Ada")
        create()
        shown("Ada’s invitation")
        tap("Take the invitation back")
        shown("Take back Ada’s invitation?")
        shown("The link stops working at once.")
        choose("Cancel")
        rule.waitForIdle()
        assertTrue(fake.posted.none { it.first.endsWith("/remove") })
        assertEquals(0, closed)
        tap("Take the invitation back")
        choose("Take the invitation back")
        until("the screen closes") { closed == 1 }
        assertEquals(1, fake.posted.count { it.first == "/api/v1/invitations/inv1/remove" })
    }

    @Test
    fun a_refused_taking_back_is_said_on_the_card_which_stays() {
        routes()
        fake.onPost("/api/v1/invitations/inv1/remove", """{"error":"no"}""", 403)
        open()
        shown("Cousins")
        type("Ada")
        create()
        shown("Ada’s invitation")
        tap("Take the invitation back")
        choose("Take the invitation back")
        shown(context.getString(R.string.server_refused, "no"))
        assertEquals(0, closed)
        assertEquals(1, onAllCodes())
    }

    private fun onAllCodes() = rule.onAllNodesWithContentDescription("QR code of the link").fetchSemanticsNodes().size

    private fun shownAgain(answer: String, status: Int = 200) {
        fake.on("/api/v1/invitations/inv1", answer, status)
        val account = fake.account()
        card { InvitationScreen(account, "inv1") { closed++ } }
    }

    @Test
    fun an_invitation_shown_again_has_the_card_and_takes_back() {
        fake.onPost("/api/v1/invitations/inv1/remove", """{"invitation":${invitation("withdrawn")}}""")
        shownAgain(again())
        shown("Ada’s invitation")
        assertEquals(1, onAllCodes())
        tap("Take the invitation back")
        choose("Take the invitation back")
        until("the screen closes") { closed == 1 }
    }

    private fun says(answer: String, status: Int, words: String) {
        shownAgain(answer, status)
        shown(words)
        assertEquals(0, onAllCodes())
        assertFalse(said("Take the invitation back"))
    }

    @Test
    fun an_invitation_used_says_so_and_has_no_code() = says(again("used", null), 200, "Ada has joined.")

    @Test
    fun an_invitation_ended_before_it_was_used_says_so_and_has_no_code() = says(again("ended", null), 200, "This invitation ended before it was used.")

    @Test
    fun an_invitation_taken_back_says_so_and_has_no_code() = says(again("withdrawn", null), 200, "This invitation was taken back.")

    @Test
    fun an_invitation_that_is_gone_says_so_and_has_no_code() = says("""{"error":"gone"}""", 404, "This invitation is no longer there.")

    @Test
    fun an_invitation_is_read_again_when_the_app_comes_back_to_the_front() {
        shownAgain(again())
        shown("Ada’s invitation")
        fake.on("/api/v1/invitations/inv1", again("used", null))
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        shown("Ada has joined.")
        assertEquals(0, onAllCodes())
        fake.on("/api/v1/invitations/inv1", """{"error":"gone"}""", 404)
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        shown("This invitation is no longer there.")
    }

    // Screenshots, taken when the run is given `shots=1`; not a test of anything. Each in light and dark.

    private val shooting = InstrumentationRegistry.getArguments().getString("shots") != null

    private fun shoot(name: String, big: Boolean = false) {
        for ((look, night) in listOf("light" to false, "dark" to true)) {
            dark = night
            fontScale = if (big) 2f else 1f
            rule.waitForIdle()
            Thread.sleep(1200)
            val picture = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            keep("$name-${if (big) "big-" else ""}$look.png", ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())
        }
        dark = false
        fontScale = 1f
    }

    // Written through the shell into a folder the next test run on this emulator does not wipe.
    private fun keep(file: String, bytes: ByteArray) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("mkdir -p /data/local/tmp/shots-16")).use { it.readBytes() }
        val (out, input) = automation.executeShellCommandRw("dd of=/data/local/tmp/shots-16/$file")
        ParcelFileDescriptor.AutoCloseOutputStream(input).use { it.write(bytes) }
        ParcelFileDescriptor.AutoCloseInputStream(out).use { it.readBytes() }
    }

    private fun hideKeyboard() {
        rule.runOnUiThread { WindowCompat.getInsetsController(rule.activity.window, rule.activity.window.decorView).hide(WindowInsetsCompat.Type.ime()) }
        rule.waitForIdle()
        Thread.sleep(600)
    }

    private fun prepare(administrator: Boolean = true) {
        assumeTrue(shooting)
        rule.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
        routes("""{"me":"m1","members":[{"member_id":"m1","name":"Cleo"},{"member_id":"m2","name":"Beatrix"}],"relations":[]}""")
        open(administrator)
        shown("Cousins")
    }

    @Test
    fun zz_shots_form() {
        prepare()
        shoot("form-empty")
        shoot("form-empty", big = true)
        type("Ada")
        hideKeyboard()
        tap("Cousins")
        tap("To you, your")
        choose("Parent")
        shown("Parent")
        tap("Family")
        choose("Can add")
        shoot("form-filled")
        shoot("form-filled", big = true)
        tap("Role")
        shoot("choice-role")
        choose("Administrator")
        shoot("form-administrator")
    }

    @Test
    fun zz_shots_choices() {
        prepare()
        tap("To you, your")
        shoot("choice-relation")
        inDialog("To someone else…").performClick()
        shoot("choice-whom")
        inDialog("Beatrix").performClick()
        shoot("choice-words")
        choose("Friend")
        tap("Family")
        shoot("choice-level")
        choose("Can view")
        tap("Account ends")
        shoot("choice-end")
        inDialog("On a date…").performClick()
        shoot("choice-date")
    }

    @Test
    fun zz_shots_refusal_and_keyboard() {
        prepare()
        fake.onPost("/api/v1/invitations", """{"error":"no"}""", 403)
        rule.onNode(hasSetTextAction()).performClick()
        type("Ada")
        shoot("keyboard")
        create()
        shown("Only an administrator can invite.")
        shoot("refusal")
    }

    @Test
    fun zz_shots_card() {
        prepare()
        type("Ada")
        create()
        shown("Ada’s invitation")
        until("the code is drawn") { read() != null }
        shoot("card")
        shoot("card", big = true)
        tap("Take the invitation back")
        shoot("take-back")
    }

    @Test
    fun zz_shots_of_an_administrators_invitation() {
        assumeTrue(shooting)
        rule.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
        inviteAnAdministrator()
        typePassword("mine")
        inDialog("Create invitation").performClick()
        until("the card is shown") { onAllCodes() == 1 }
        shoot("administrator")
        shoot("administrator", big = true)
    }

    @Test
    fun zz_shots_held() {
        assumeTrue(shooting)
        rule.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
        shownAgain(again("live", null))
        until("it is shown") { rule.onAllNodesWithText("Take the invitation back").fetchSemanticsNodes().isNotEmpty() }
        shoot("held")
        shoot("held", big = true)
    }

    @Test
    fun zz_shots_used() {
        assumeTrue(shooting)
        rule.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
        shownAgain(again("used", null))
        shown("Ada has joined.")
        shoot("used")
    }

    private companion object {
        const val TOKEN = "01J0ABCDEFGHJKMNPQRSTVWXYZ0123456789abcdef"
    }
}
