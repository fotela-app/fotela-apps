package app.fotela.android

import android.graphics.Bitmap
import android.os.Bundle
import android.os.Parcel
import android.util.Base64
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.family.AccountDevicesScreen
import app.fotela.android.ui.family.AccountScreen
import app.fotela.android.ui.photos.Dates
import app.fotela.library.Ends
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.MockResponse
import okhttp3.Headers.Companion.headersOf
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.EndChoice
import uniffi.fotela_app_core.LibraryInfo

/** The administrator's page of one account, and its devices, from a made-up server. */
@RunWith(AndroidJUnit4::class)
class AccountScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val fake = FakeServer()
    private val restore = StateRestorationTester(rule)

    private val accounts = LinkedHashMap<String, JSONObject>()
    private val devices = ArrayList<JSONObject>()
    private var family = """{"me":null,"members":[],"relations":[]}"""
    private var registry: SaveableStateRegistry? = null

    private var shown by mutableStateOf("a2")
    private var devicesShown by mutableStateOf(false)
    private var dark by mutableStateOf(false)
    private var scale by mutableFloatStateOf(1f)
    private val backs = AtomicInteger()

    @After fun tidy() = fake.close()

    private fun until(what: String, yes: () -> Boolean) = rule.waitUntil(what, 5_000, yes)

    private fun shows(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String) = until("“$text” is there") { shows(text) }

    private fun person(
        id: String,
        name: String,
        role: String = "member",
        grants: List<Pair<String, String>> = emptyList(),
        ends: String? = null,
        disabled: Boolean = false,
    ) = JSONObject()
        .put("account_id", id).put("login", name.lowercase()).put("name", name).put("role", role)
        .put("disabled", disabled).put("removed", false).put("ends", ends ?: JSONObject.NULL).put("created", "2026-12-03T10:00:00Z")
        .put("grants", JSONArray(grants.map { (library, level) -> JSONObject().put("library", library).put("level", level) }))
        .also { accounts[id] = it }

    private val attic = LibraryInfo("L2", "attic", "Attic", "owner", true, 0uL, 0uL, 0uL)
    private val cellar = LibraryInfo("L3", "cellar", "Cellar", "owner", true, 0uL, 0uL, 0uL)

    /** The server holds [accounts]; a change to an account is applied to it as the server would. */
    private fun serve() {
        for (id in accounts.keys) fake.on("$ACCOUNTS/$id/devices") { MockResponse(200, body = """{"devices":${JSONArray(if (id == "a2") devices else emptyList<JSONObject>())}}""") }
        fake.on(ACCOUNTS) { MockResponse(200, body = """{"accounts":${JSONArray(accounts.values.toList())}}""") }
        fake.on(FAMILY) { MockResponse(200, body = family) }
        fake.on("POST $ACCOUNTS/a2") {
            val change = JSONObject(fake.posted.last().second)
            val account = accounts.getValue("a2")
            for (key in change.keys()) account.put(key, change.get(key))
            MockResponse(200, body = """{"account":$account}""")
        }
        fake.on("POST $ACCOUNTS/a2/remove") {
            MockResponse(200, body = """{"account":${accounts.remove("a2")}}""")
        }
        fake.on("POST $ACCOUNTS/a2/devices/d1/remove") {
            devices.removeAll { it.getString("device_id") == "d1" }
            MockResponse(200, body = "{}")
        }
    }

    private fun device(id: String, name: String, lastUsed: String? = null) =
        JSONObject().put("device_id", id).put("name", name).put("created", "2026-12-01T10:00:00Z").also { if (lastUsed != null) it.put("last_used", lastUsed) }

    private fun show(role: String = "administrator", id: String = "a2") {
        shown = id
        restore.setContent {
            registry = LocalSaveableStateRegistry.current
            var round by remember { mutableIntStateOf(0) }
            val account = remember(round) { fake.account(role, more = listOf(attic, cellar), round = round, onChanged = { round++ }) }
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, scale)) {
                FotelaTheme(isDark = dark) {
                    // A screen is made for one account: another one is another screen.
                    key(shown) {
                        if (devicesShown) {
                            AccountDevicesScreen(account, shown, onBack = { devicesShown = false })
                        } else {
                            AccountScreen(account, shown, onDevices = { devicesShown = true }, onBack = { backs.incrementAndGet() })
                        }
                    }
                }
            }
        }
    }

    private fun inPopup(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(isPopup()))

    private fun inDialog(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    private fun changes() = fake.posted.filter { it.first == "$ACCOUNTS/a2" }.map { JSONObject(it.second) }

    private fun grantsOf(body: JSONObject) = body.getJSONArray("grants").let { all -> (0 until all.length()).map { all.getJSONObject(it).let { g -> g.getString("library") to g.getString("level") } } }

    @Test
    fun an_administrator_sees_every_library() {
        person("a2", "Ada", role = "administrator", grants = listOf("family" to "owner"))
        person("me", "Me", role = "administrator")
        serve()
        show()
        waitFor("Sees every library")
        assertFalse(shows("Add a library…"))
        assertTrue(shows("ada · Administrator · Joined ${Dates().short(java.time.LocalDate.of(2026, 12, 3))}"))
    }

    @Test
    fun a_members_grants_show_their_levels_and_an_owners_cannot_be_changed() {
        person("a2", "Noor", grants = listOf("family" to "reader", "attic" to "writer", "cellar" to "owner", "ghost" to "writer"))
        person("me", "Me", role = "administrator")
        serve()
        show()
        waitFor("Cellar")
        for (name in listOf("Family", "Attic", "ghost")) assertTrue(name, shows(name))
        assertTrue(shows("Owner"))
        rule.onNodeWithText("Cellar").performClick()
        rule.waitForIdle()
        assertTrue("an owner's level is not offered", rule.onAllNodes(hasText("Stop sharing")).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithText("Family").performClick()
        inPopup("Stop sharing").assertExists()
        inPopup("Can view").assertExists()
        inPopup("Can add").assertExists()
    }

    @Test
    fun changing_one_level_sends_every_grant_with_that_one_changed_and_a_library_not_known_stays_as_it_was() {
        person("a2", "Noor", grants = listOf("family" to "reader", "attic" to "writer", "ghost" to "reader"))
        person("me", "Me", role = "administrator")
        serve()
        show()
        waitFor("Family")
        rule.onNodeWithText("Family").performClick()
        inPopup("Can add").performClick()
        until("the change is sent") { changes().size == 1 }
        assertEquals(listOf("family" to "writer", "attic" to "writer", "ghost" to "reader"), grantsOf(changes()[0]))
        until("the page shows what the server holds") { rule.onAllNodesWithText("Can add").fetchSemanticsNodes().size == 2 }

        rule.onNodeWithText("Attic").performClick()
        inPopup("Stop sharing").performClick()
        until("the second change is sent") { changes().size == 2 }
        assertEquals(listOf("family" to "writer", "ghost" to "reader"), grantsOf(changes()[1]))
        until("the library is gone from the list") { !shows("Attic") }

        rule.onNodeWithText("Add a library…").performClick()
        inPopup("Attic").assertExists()
        inPopup("Cellar").performClick()
        until("the third change is sent") { changes().size == 3 }
        assertEquals(listOf("family" to "writer", "ghost" to "reader", "cellar" to "reader"), grantsOf(changes()[2]))
    }

    @Test
    fun the_only_administrators_role_end_and_turning_off_are_disabled_and_it_says_why() {
        person("me", "Me", role = "administrator")
        serve()
        show(id = "me")
        waitFor("The only administrator cannot be turned off, given an end or made a member.")
        rule.onNodeWithText("Role").assertIsNotEnabled()
        rule.onNodeWithText("Account ends").assertIsNotEnabled()
        rule.onNodeWithText("Turn off account").assertIsNotEnabled()
        assertFalse(shows("Not related to you yet"))
        assertTrue("one cannot remove oneself", rule.onAllNodes(hasText("Remove", substring = true) and hasText("…", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun an_end_in_a_week_is_sent_as_a_time_and_shown_as_its_day_and_never_sends_none() {
        person("a2", "Noor")
        person("me", "Me", role = "administrator")
        serve()
        show()
        waitFor("Account ends")
        rule.onNodeWithText("Account ends").performScrollTo().performClick()
        rule.onNodeWithText("In a week").performClick()
        until("the end is sent") { changes().size == 1 }
        val sent = changes()[0].getString("ends")
        assertEquals(Ends.time(EndChoice.Week, Instant.now()), sent)
        val day = Dates().short(Ends.day(sent)!!)
        until("the day is shown") { shows(day) }

        rule.onNodeWithText("Account ends").performScrollTo().performClick()
        inDialog("Never").performClick()
        until("never is sent") { changes().size == 2 }
        assertTrue(changes()[1].isNull("ends"))
        until("never is shown") { !shows(day) }
    }

    @Test
    fun turning_off_asks_turning_on_does_not_and_cancelling_sends_nothing() {
        person("a2", "Noor")
        person("me", "Me", role = "administrator")
        serve()
        show()
        waitFor("Turn off account")
        rule.onNodeWithText("Turn off account").performScrollTo().performClick()
        waitFor("Turn off Noor’s account?")
        assertTrue(shows("They are logged out everywhere and cannot log in until it is turned on again."))
        inDialog("Cancel").performClick()
        rule.waitForIdle()
        assertEquals(0, changes().size)
        assertFalse(shows("Turn off Noor’s account?"))

        rule.onNodeWithText("Turn off account").performScrollTo().performClick()
        inDialog("Turn off account").performClick()
        until("it is turned off") { changes().size == 1 }
        assertEquals(true, changes()[0].getBoolean("disabled"))
        waitFor("Turn on account")
        rule.onNodeWithText("Turn on account").performScrollTo().performClick()
        until("it is turned on without a question") { changes().size == 2 }
        assertEquals(false, changes()[1].getBoolean("disabled"))
        assertFalse(shows("Turn off Noor’s account?"))
    }

    @Test
    fun a_reset_link_is_asked_for_once_survives_turning_the_phone_and_leaves_nothing_after_closing() {
        person("a2", "Noor")
        person("me", "Me", role = "administrator")
        serve()
        val token = "tok-3f9a1c77e2b84d05-reset"
        fake.onPost("$ACCOUNTS/a2/reset", """{"token":"$token","ends":"2026-12-20T18:40:00Z"}""")
        show()
        waitFor("Make a reset link")
        rule.onNodeWithText("Make a reset link").performScrollTo().performClick()
        waitFor("Make a reset link for Noor?")
        assertTrue(shows("It works once, for 24 hours. Their password keeps working until it is used."))
        inDialog("Make a reset link").performClick()
        until("the sheet is shown") { rule.onAllNodesWithContentDescription("QR code of the link").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, fake.posted.count { it.first == "$ACCOUNTS/a2/reset" })
        assertTrue(shows("A link for Noor to choose a new password."))
        rule.onNodeWithContentDescription("Send the link").assertExists()
        rule.onNodeWithContentDescription("Copy the link").assertExists()
        rule.onNodeWithText("Done").assertExists()
        assertTrue(shows("Works once, until ${Dates(rule.activity).short(Instant.parse("2026-12-20T18:40:00Z").atZone(java.time.ZoneId.systemDefault()).toLocalDate())}, ${Dates(rule.activity).time(Instant.parse("2026-12-20T18:40:00Z").atZone(java.time.ZoneId.systemDefault()))}."))

        assertFalse("the token is not in the saved state", saved().contains(token))
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithContentDescription("QR code of the link").assertExists()
        assertEquals(1, fake.posted.count { it.first == "$ACCOUNTS/a2/reset" })

        rule.onNodeWithText("Done").performClick()
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithContentDescription("QR code of the link").fetchSemanticsNodes().isEmpty())
        assertFalse(shows("Reset link"))
        assertFalse(shows("Done"))
        restore.emulateSavedInstanceStateRestore()
        assertTrue(rule.onAllNodesWithContentDescription("QR code of the link").fetchSemanticsNodes().isEmpty())
    }

    /** What the saved state holds, written into a bundle and then into a parcel, as bytes of text. */
    private fun saved(): String {
        val bundle = Bundle()
        registry!!.performSave().forEach { (key, values) -> bundle.putSerializable(key, ArrayList(values)) }
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(bundle)
            val bytes = parcel.marshall()
            // A parcel keeps text as UTF-16 or UTF-8; both are looked for.
            return String(bytes, Charsets.UTF_8) + "\n" + String(bytes, Charsets.UTF_16LE) + "\n" + String(bytes.copyOfRange(1, bytes.size), Charsets.UTF_16LE)
        } finally {
            parcel.recycle()
        }
    }

    /** What a server that asks for the administrator's own password answers; "mine" is that password. */
    private fun wantsPassword(path: String, taken: (JSONObject) -> MockResponse) = fake.on("POST $path") {
        val body = JSONObject(fake.posted.last().second)
        when (body.remove("current")) {
            null -> MockResponse(400, body = """{"error":"Give your current password.","code":"current_needed"}""")
            "mine" -> taken(body)
            "often" -> MockResponse(429, headersOf("Retry-After", "20"), """{"error":"Wait.","code":"too_many_attempts"}""")
            else -> MockResponse(403, body = """{"error":"Wrong.","code":"wrong_current"}""")
        }
    }

    private fun typePassword(text: String) = rule.onNode(hasSetTextAction() and hasText("Your own password")).performTextReplacement(text)

    private fun makeAdministrator() {
        rule.onNodeWithText("Role").performScrollTo().performClick()
        inDialog("Administrator").performClick()
        waitFor("Make Noor an administrator?")
    }

    private fun askingServer() {
        person("a2", "Noor")
        person("me", "Me", role = "administrator")
        serve()
        wantsPassword("$ACCOUNTS/a2") { change ->
            val account = accounts.getValue("a2")
            for (key in change.keys()) account.put(key, change.get(key))
            MockResponse(200, body = """{"account":$account}""")
        }
        wantsPassword("$ACCOUNTS/a2/reset") { MockResponse(200, body = """{"token":"fr1_x","ends":"2026-12-20T18:40:00Z"}""") }
        show()
        waitFor("Role")
    }

    @Test
    fun making_an_administrator_asks_for_the_own_password_until_it_is_right() {
        askingServer()
        makeAdministrator()
        inDialog("Make administrator").assertIsNotEnabled()
        typePassword("not it")
        inDialog("Make administrator").performClick()
        waitFor("That is not your password.")
        assertEquals("member", accounts.getValue("a2").getString("role"))
        typePassword("often")
        assertFalse(shows("That is not your password."))
        inDialog("Make administrator").performClick()
        waitFor("Too many tries. Wait 20 seconds, then try again.")
        typePassword("mine")
        inDialog("Make administrator").performClick()
        waitFor("Sees every library")
        assertEquals(listOf(null, "not it", "often", "mine"), changes().map { it.opt("current") })
        assertTrue(changes().all { it.getString("role") == "administrator" })
        assertTrue(rule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun giving_up_on_the_password_leaves_the_role_as_it_was_and_the_page_goes_on() {
        askingServer()
        makeAdministrator()
        typePassword("mine")
        assertFalse("the password is not in the saved state", saved().contains("mine"))
        inDialog("Cancel").performClick()
        until("the question is gone") { !shows("Make Noor an administrator?") }
        assertEquals("member", accounts.getValue("a2").getString("role"))
        assertEquals(1, changes().size)
        assertFalse(shows("Make administrator"))
        // The page asks for other things again, and for the password again from the start.
        makeAdministrator()
        inDialog("Make administrator").assertIsNotEnabled()
    }

    @Test
    fun a_reset_link_is_made_with_the_own_password() {
        askingServer()
        rule.onNodeWithText("Make a reset link").performScrollTo().performClick()
        inDialog("Make a reset link").performClick()
        waitFor("The server wants your own password first.")
        assertTrue(rule.onAllNodesWithContentDescription("QR code of the link").fetchSemanticsNodes().isEmpty())
        typePassword("mine")
        inDialog("Make a reset link").performClick()
        until("the sheet is shown") { rule.onAllNodesWithContentDescription("QR code of the link").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("{}", """{"current":"mine"}"""), fake.posted.filter { it.first == "$ACCOUNTS/a2/reset" }.map { it.second })
    }

    @Test
    fun an_administrator_whom_a_service_signs_in_is_sent_to_the_page_and_asked_for_no_password() {
        person("a2", "Noor")
        person("me", "Me", role = "administrator")
        serve()
        for (path in listOf("$ACCOUNTS/a2", "$ACCOUNTS/a2/reset")) fake.onPost(path, SIGN_IN_AGAIN, 403)
        val sentence = "Do this on fotela’s web page. You sign in again there first."
        // Large words, so that the sentence is below the screen until the page goes to it.
        scale = 2f
        show()
        waitFor("Role")
        rule.onNodeWithText("Role").performScrollTo().performClick()
        inDialog("Administrator").performClick()
        waitFor(sentence)
        rule.onNodeWithText(sentence).assertIsDisplayed()
        assertTrue(rule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty())
        fake.onPost("$ACCOUNTS/a2/reset", "{}", 503)
        rule.onNodeWithText("Make a reset link").performScrollTo().performClick()
        inDialog("Make a reset link").performClick()
        until("the first sentence went") { !shows(sentence) }
        fake.onPost("$ACCOUNTS/a2/reset", SIGN_IN_AGAIN, 403)
        rule.onNodeWithText("Make a reset link").performScrollTo().performClick()
        inDialog("Make a reset link").performClick()
        waitFor(sentence)
        rule.onNodeWithText(sentence).assertIsDisplayed()
        assertTrue(rule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty())
        assertEquals("member", accounts.getValue("a2").getString("role"))
    }

    @Test
    fun a_server_from_before_is_never_sent_a_password() {
        person("a2", "Noor")
        person("me", "Me", role = "administrator")
        serve()
        fake.onPost("$ACCOUNTS/a2/reset", """{"token":"fr1_x","ends":"2026-12-20T18:40:00Z"}""")
        show()
        waitFor("Role")
        rule.onNodeWithText("Role").performScrollTo().performClick()
        inDialog("Administrator").performClick()
        waitFor("Sees every library")
        assertEquals("""{"role":"administrator"}""", changes().single().toString())
        rule.onNodeWithText("Make a reset link").performScrollTo().performClick()
        inDialog("Make a reset link").performClick()
        until("the sheet is shown") { rule.onAllNodesWithContentDescription("QR code of the link").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("{}", fake.posted.last { it.first == "$ACCOUNTS/a2/reset" }.second)
    }

    @Test fun zz_shot_own_password() = ownPassword("account-own-password")
    @Test fun zz_shot_own_password_dark() { dark = true; ownPassword("account-own-password-dark") }
    @Test fun zz_shot_own_password_large() { scale = 2f; ownPassword("account-own-password-large") }

    private fun ownPassword(name: String) {
        askingServer()
        makeAdministrator()
        typePassword("not it")
        inDialog("Make administrator").performClick()
        waitFor("That is not your password.")
        shootScreen(name)
    }

    /** The whole screen: a dialog is a window of its own. */
    private fun shootScreen(name: String) {
        rule.waitForIdle()
        Thread.sleep(800)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun removing_an_owner_asks_for_the_new_owner_first_sends_it_and_goes_back_once() {
        person("a2", "Noor", grants = listOf("attic" to "owner"))
        person("a4", "Cleo")
        person("me", "Me", role = "administrator")
        serve()
        show()
        waitFor("Remove Noor…")
        rule.onNodeWithText("Remove Noor…").performScrollTo().performClick()
        waitFor("Who gets Attic?")
        assertTrue(shows("Me (you)"))
        rule.onNodeWithText("Cleo").performClick()
        rule.onNodeWithText("Continue").performClick()
        waitFor("Remove Noor?")
        assertTrue(shows("Their account goes for good. Their photos and libraries stay."))
        inDialog("Remove").performClick()
        until("it went back") { backs.get() == 1 }
        val body = JSONObject(fake.posted.single { it.first == "$ACCOUNTS/a2/remove" }.second)
        assertEquals(1, body.getJSONArray("new_owners").length())
        assertEquals("attic", body.getJSONArray("new_owners").getJSONObject(0).getString("library"))
        assertEquals("a4", body.getJSONArray("new_owners").getJSONObject(0).getString("account_id"))
        rule.waitForIdle()
        assertEquals(1, backs.get())
        assertFalse("nothing says the account is gone", shows("This account is no longer there."))
    }

    @Test
    fun removing_without_anybody_to_take_the_library_cannot_go_on() {
        person("a2", "Noor", grants = listOf("attic" to "owner"))
        serve()
        show()
        waitFor("Remove Noor…")
        rule.onNodeWithText("Remove Noor…").performScrollTo().performClick()
        waitFor("Nobody can take it.")
        rule.onNodeWithText("Continue").assertIsNotEnabled()
        assertFalse(shows("Remove Noor?"))
        assertEquals(0, fake.posted.count { it.first == "$ACCOUNTS/a2/remove" })
    }

    @Test
    fun a_refusal_stands_under_its_section_and_the_page_shows_what_the_server_holds() {
        person("a2", "Noor")
        person("me", "Me", role = "administrator")
        serve()
        fake.onPost("$ACCOUNTS/a2", """{"error":"last"}""", 409)
        show()
        waitFor("Role")
        val reads = { fake.asked.count { it == "GET $ACCOUNTS" } }
        val before = reads()
        rule.onNodeWithText("Role").performClick()
        inDialog("Administrator").performClick()
        waitFor("The server refused: this would leave no administrator who can log in, or the account was removed.")
        until("the page was read again") { reads() > before }
        rule.onNodeWithText("Role").assertTextContains("Member")

        fake.onPost("$ACCOUNTS/a2/remove", """{"error":"owners"}""", 409)
        rule.onNodeWithText("Remove Noor…").performScrollTo().performClick()
        inDialog("Remove").performClick()
        waitFor("The server refused: someone must own each library first.")
        assertFalse(shows("The server refused: this would leave no administrator who can log in, or the account was removed."))
        assertEquals("a refused removal does not leave", 0, backs.get())

        fake.onPost("$ACCOUNTS/a2", """{"error":"bad"}""", 400)
        rule.onNodeWithText("Turn off account").performScrollTo().performClick()
        inDialog("Turn off account").performClick()
        waitFor("The server did not accept this change.")
    }

    @Test
    fun an_account_that_is_gone_says_so() {
        person("me", "Me", role = "administrator")
        serve()
        show()
        waitFor("This account is no longer there.")
        rule.onNodeWithText("Back", substring = false).assertExists()
    }

    @Test
    fun an_account_the_server_has_no_devices_for_is_gone_too() {
        person("a2", "Noor")
        serve()
        fake.on("$ACCOUNTS/a2/devices", """{"error":"gone"}""", 404)
        show()
        waitFor("This account is no longer there.")
    }

    @Test
    fun a_device_is_removed_after_the_question_and_the_count_follows() {
        person("a2", "Noor")
        person("me", "Me", role = "administrator")
        devices += device("d1", "Noor’s phone", Instant.now().minusSeconds(300).toString())
        devices += device("d2", "Old laptop")
        serve()
        show()
        waitFor("Devices")
        until("the count is shown") { shows("2") }
        rule.onNodeWithText("Devices").performClick()
        waitFor("Noor’s phone")
        assertTrue(shows("Last used 5 minutes ago"))
        assertTrue(shows("Never used since the server started"))
        rule.onNodeWithContentDescription("Remove Noor’s phone").performClick()
        waitFor("Remove Noor’s phone?")
        assertTrue(shows("It is logged out at once."))
        assertEquals(0, fake.posted.size)
        inDialog("Remove").performClick()
        until("the device is gone") { !shows("Noor’s phone") }
        assertEquals(1, fake.posted.count { it.first == "$ACCOUNTS/a2/devices/d1/remove" })
        assertTrue(shows("Old laptop"))
        devicesShown = false
        until("the count follows") { shows("1") }
    }

    @Test
    fun an_account_without_devices_says_so() {
        person("a2", "Noor")
        serve()
        devicesShown = true
        show()
        waitFor("No phone or program is logged in to this account.")
    }

    // The pictures: `AccountShot: <name> <piece> <of> <base64>`, half size, as the other screens' tests write theirs.

    private fun capture(name: String, of: () -> SemanticsNodeInteraction = { rule.onRoot() }) {
        rule.waitForIdle()
        for (theme in listOf(false, true)) {
            rule.runOnIdle { dark = theme }
            rule.waitForIdle()
            val full = of().captureToImage().asAndroidBitmap()
            val half = Bitmap.createScaledBitmap(full, full.width / 2, full.height / 2, true)
            val bytes = ByteArrayOutputStream().also { half.compress(Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray()
            val pieces = Base64.encodeToString(bytes, Base64.NO_WRAP).chunked(PIECE)
            val full2 = "$name-${if (theme) "dark" else "light"}"
            pieces.forEachIndexed { n, piece -> Log.i(SHOT_TAG, "$full2 ${n + 1} ${pieces.size} $piece") }
        }
        rule.runOnIdle { dark = false }
    }

    private fun household() {
        person("a3", "Ada", role = "administrator", ends = "2027-06-01T00:00:00Z")
        person("a2", "Noor", grants = listOf("family" to "reader", "attic" to "writer", "cellar" to "owner"))
        person("a4", "Cleo", grants = listOf("attic" to "owner"))
        person("me", "Me", role = "administrator")
        family = """{"me":"m1","members":[""" +
            """{"member_id":"m1","name":"Me","has_account":true,"account_id":"me"},""" +
            """{"member_id":"m2","name":"Noor","has_account":true,"account_id":"a2","relation":"child","gender":"female"}],"relations":[]}"""
        devices += device("d1", "Noor’s phone", Instant.now().minusSeconds(300).toString())
        devices += device("d2", "Old laptop")
        serve()
        fake.on("/api/v1/libraries/family/people", """{"people":[{"person_id":"p1","name":"Noor","faces":4,"member":{"member_id":"m2","name":"Noor","has_account":true}}],"more":false}""")
        fake.onPost("$ACCOUNTS/a2/reset", """{"token":"tok-shot","ends":"2026-12-20T18:40:00Z"}""")
    }

    @Test
    fun shots_of_the_pages() {
        household()
        show()
        waitFor("Remove Noor…")
        waitFor("In photos")
        capture("account-member")
        rule.runOnIdle { shown = "a3" }
        waitFor("Sees every library")
        capture("account-admin")
        rule.runOnIdle { shown = "me" }
        waitFor("The only administrator cannot be turned off, given an end or made a member.")
        capture("account-own-locked")
        rule.runOnIdle { shown = "a2"; scale = 2f }
        waitFor("Remove Noor…")
        capture("account-font2")
        rule.onNodeWithText("Remove Noor…").performScrollTo()
        capture("account-font2-bottom")
    }

    @Test
    fun shots_of_the_questions() {
        household()
        show()
        waitFor("Remove Noor…")
        rule.onNodeWithText("Account ends").performScrollTo().performClick()
        capture("account-ends-list") { rule.onNode(isDialog()) }
        inDialog("Cancel").performClick()
        rule.onNodeWithText("Role").performClick()
        capture("account-role") { rule.onNode(isDialog()) }
        inDialog("Cancel").performClick()
        rule.onNodeWithText("Turn off account").performScrollTo().performClick()
        capture("account-off") { rule.onNode(isDialog()) }
        inDialog("Cancel").performClick()
        rule.onNodeWithText("Make a reset link").performScrollTo().performClick()
        capture("account-reset-question") { rule.onNode(isDialog()) }
        inDialog("Cancel").performClick()
        rule.onNodeWithText("Remove Noor…").performScrollTo().performClick()
        capture("account-owners") { rule.onNode(isDialog()) }
    }

    @Test
    fun shots_of_the_sheets_and_the_devices() {
        household()
        show(id = "a4")
        waitFor("Remove Cleo…")
        rule.onNodeWithText("Remove Cleo…").performScrollTo().performClick()
        waitFor("Who gets Attic?")
        capture("account-new-owners") { rule.onNode(isDialog()) }
        rule.onNodeWithText("Continue").performClick()
        capture("account-remove-question") { rule.onNode(isDialog()) }
        inDialog("Cancel").performClick()
        rule.runOnIdle { shown = "a2" }
        waitFor("Make a reset link")
        rule.runOnIdle { devicesShown = true }
        waitFor("Noor’s phone")
        capture("account-devices")
        rule.onNodeWithContentDescription("Remove Noor’s phone").performClick()
        capture("account-device-question") { rule.onNode(isDialog()) }
        inDialog("Cancel").performClick()
        rule.runOnIdle { devicesShown = false }
        waitFor("Make a reset link")
        // Last: asking for the link has the page read again, which must not be cut off by leaving it.
        rule.onNodeWithText("Make a reset link").performScrollTo().performClick()
        inDialog("Make a reset link").performClick()
        until("the sheet is shown") { rule.onAllNodesWithContentDescription("QR code of the link").fetchSemanticsNodes().isNotEmpty() }
        capture("account-reset-link") { rule.onNode(isDialog()) }
    }

    private companion object {
        const val ACCOUNTS = "/api/v1/accounts"
        const val FAMILY = "/api/v1/family"
        const val SHOT_TAG = "AccountShot"
        const val PIECE = 3000
    }
}
