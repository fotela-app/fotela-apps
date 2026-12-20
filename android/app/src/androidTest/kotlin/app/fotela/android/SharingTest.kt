package app.fotela.android

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.share.AlbumShareSheet
import app.fotela.android.ui.share.AlbumShownToScreen
import app.fotela.android.ui.share.LibraryAccessScreen
import app.fotela.android.ui.share.SharedScreen
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.fotela_app_core.LibraryInfo

/** Sharing a library and an album, and what is shared with this account, against a made-up server. */
@RunWith(AndroidJUnit4::class)
class SharingTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fake = FakeServer()
    private var round by mutableIntStateOf(0)
    private var dark by mutableStateOf(false)
    private var scale by mutableFloatStateOf(1f)

    @After fun tidy() = fake.close()

    private fun until(what: String, yes: () -> Boolean) = try {
        rule.waitUntil(10_000) { yes() }
    } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        throw AssertionError("never: $what", e)
    }

    private fun shown(text: String) = until("\"$text\" is shown") { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun there(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun described(description: String) =
        until("\"$description\" is there") { rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty() }

    private fun inDialog(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    private fun addButton() = rule.onNodeWithText("Add a person or a group", useUnmergedTree = true)

    private fun inMenu(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(isPopup()))

    private fun inDialogThere(text: String) = rule.onAllNodes(hasText(text) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty()

    /** Waits until nothing the person pressed is still on its way, which is when a pressed thing is enabled again. */
    private fun ready(of: () -> SemanticsNodeInteraction) = until("it can be pressed again") { runCatching { of().assertIsEnabled() }.isSuccess }

    private fun posts(path: String) = fake.posted.filter { it.first == path }.map { it.second }

    private fun ops(): List<JSONObject> = posts("/api/v1/libraries/family/ops").map(::JSONObject)

    /** The account of the test, which is read again whenever something was changed. */
    private fun account(role: String = "administrator") = fake.account(role = role, round = round, onChanged = { round++ })

    /** The look of the moment: dark or light, and the size of text. */
    @Composable
    private fun Looked(content: @Composable () -> Unit) {
        val base = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(base.density, scale)) {
            FotelaTheme(isDark = dark) { Box(Modifier.fillMaxSize()) { content() } }
        }
    }

    private fun show(content: @Composable (ServerAccount) -> Unit) = rule.setContent { Looked { content(account()) } }

    // What the server says.

    private val own = """{"account_id":"me","name":"Ada","level":"owner"}"""
    private val gustav = """{"account_id":"u1","name":"Gustav","level":"owner"}"""
    private val noor = """{"account_id":"u2","name":"Noor","level":"writer"}"""
    private val beatrix = """{"account_id":"u3","name":"Beatrix","level":"reader"}"""
    private val cousins = """{"group_id":"g1","name":"Cousins","level":"reader"}"""
    private val neighbours = """{"group_id":"g2","name":"Neighbours","level":"writer"}"""

    private fun access(accounts: List<String>, groups: List<String> = emptyList()) =
        """{"accounts":[${accounts.joinToString(",")}],"groups":[${groups.joinToString(",")}]}"""

    private fun givenAccess(body: String = access(listOf(own, gustav, noor, beatrix), listOf(cousins, neighbours)), status: Int = 200) =
        fake.on("/api/v1/libraries/family/access", body, status)

    private fun people(vararg names: Pair<String, String>) =
        fake.on("/api/v1/people", """{"people":[${names.joinToString(",") { """{"account_id":"${it.first}","name":"${it.second}"}""" }}]}""")

    private fun groups() = fake.on(
        "/api/v1/groups",
        """{"groups":[
            {"group_id":"g1","name":"Cousins","members":[{"account_id":"u2","name":"Noor"},{"account_id":"u3","name":"Beatrix"}]},
            {"group_id":"g2","name":"Neighbours","members":[{"account_id":"u2","name":"Noor"},{"account_id":"u3","name":"Beatrix"},{"account_id":"u4","name":"Cleo"},{"account_id":"u5","name":"Hugo"},{"account_id":"u6","name":"Ines"}]},
            {"group_id":"g3","name":"Colleagues","members":[{"account_id":"u4","name":"Cleo"}]}
        ]}""",
    )

    private fun family() = fake.on(
        "/api/v1/family",
        """{"me":"m1","members":[
            {"member_id":"m1","name":"Ada","has_account":true,"account_id":"me"},
            {"member_id":"m2","name":"Noor","has_account":true,"account_id":"u2","gender":"female","relation":"child"},
            {"member_id":"m3","name":"Beatrix","has_account":true,"account_id":"u3"}
        ],"relations":[]}""",
    )

    private fun everyoneIsKnown() {
        givenAccess()
        people("u2" to "Noor", "u3" to "Beatrix", "u4" to "Cleo")
        groups()
        family()
        fake.onPost("/api/v1/libraries/family/access", access(listOf(own, gustav, noor, beatrix), listOf(cousins, neighbours)))
    }

    private fun albumItem(id: String, title: String, count: Int, more: String = "") =
        """{"album_id":"$id","title":"$title","count":$count,"cover":${FakeServer.item("c-$id")}$more}"""

    // The access to a library.

    @Test
    fun the_rows_say_who_they_are_what_they_are_to_one_and_the_level_and_an_owners_level_cannot_be_changed() {
        everyoneIsKnown()
        show { LibraryAccessScreen(it, "family", {}, {}, fake.images(context)) }
        shown("Noor")
        shown("Your daughter")
        shown("Group · Noor, Beatrix and 3 others")
        rule.onNodeWithText("Ada (you)").assertExists()
        // Oneself, and an owner who is nothing to one, made it.
        rule.onAllNodesWithText("Made this library").assertCountEquals(2)
        rule.onNodeWithText("Your daughter").assertExists()
        rule.onAllNodesWithText("Owner").assertCountEquals(2)
        rule.onNodeWithContentDescription("Access for Noor").assertExists()
        // Noor and Neighbours can add; Beatrix and Cousins can view.
        rule.onAllNodesWithText("Can add").assertCountEquals(2)
        rule.onAllNodesWithText("Can view").assertCountEquals(2)
        rule.onAllNodesWithContentDescription("Access for Ada").assertCountEquals(0)
        rule.onAllNodesWithContentDescription("Access for Gustav").assertCountEquals(0)
        rule.onNodeWithText("Group · Noor and Beatrix").assertExists()
        rule.onNodeWithText("Group · Noor, Beatrix and 3 others").assertExists()
        rule.onNodeWithText("10 photos. Whoever is here sees every photo, album and person in it, and what is added later.").assertExists()
        rule.onNodeWithText("An owner or an administrator shares a library. Anyone here can leave it themselves.").assertExists()
    }

    @Test
    fun a_level_changed_stopped_and_given_is_sent_for_the_right_account_or_group_and_who_is_here_already_is_not_offered() {
        everyoneIsKnown()
        show { LibraryAccessScreen(it, "family", {}, {}, fake.images(context)) }
        shown("Noor")
        val path = "/api/v1/libraries/family/access"

        rule.onNodeWithContentDescription("Access for Noor").performClick()
        inMenu("Can view").performClick()
        until("the level is sent") { posts(path).size == 1 }
        assertEquals("""{"account_id":"u2","level":"reader"}""", posts(path)[0])

        ready { rule.onNodeWithContentDescription("Access for Beatrix") }
        rule.onNodeWithContentDescription("Access for Beatrix").performClick()
        inMenu("Stop sharing").performClick()
        until("stopping is sent") { posts(path).size == 2 }
        assertEquals("""{"account_id":"u3","level":null}""", posts(path)[1])

        ready { rule.onNodeWithContentDescription("Access for Cousins") }
        rule.onNodeWithContentDescription("Access for Cousins").performClick()
        inMenu("Can add").performClick()
        until("the group's level is sent") { posts(path).size == 3 }
        assertEquals("""{"group_id":"g1","level":"writer"}""", posts(path)[2])

        // Noor and Beatrix are here; Cleo is not. Cousins and Neighbours are here, Colleagues is not.
        ready { addButton() }
        addButton().performClick()
        shown("Share with")
        until("the sheet offers somebody") { inDialogThere("Cleo") }
        assertTrue(!inDialogThere("Noor") && !inDialogThere("Beatrix"))
        assertTrue(inDialogThere("Colleagues") && !inDialogThere("Cousins") && !inDialogThere("Neighbours"))
        inDialog("Cleo").performClick()
        until("the level is asked for") { inDialogThere("Can view") }
        assertTrue(inDialogThere("Cleo"))
        inDialog("Can add").performClick()
        until("giving is sent") { posts(path).size == 4 }
        assertEquals("""{"account_id":"u4","level":"writer"}""", posts(path)[3])

        ready { addButton() }
        addButton().performClick()
        until("the sheet is open again") { inDialogThere("Colleagues") }
        inDialog("Colleagues").performClick()
        inDialog("Can view").performClick()
        until("giving to a group is sent") { posts(path).size == 5 }
        assertEquals("""{"group_id":"g3","level":"reader"}""", posts(path)[4])
    }

    @Test
    fun nobody_to_share_with_says_so() {
        givenAccess(access(listOf(own, noor), emptyList()))
        people("u2" to "Noor")
        fake.on("/api/v1/groups", """{"groups":[]}""")
        family()
        show { LibraryAccessScreen(it, "family", {}, {}, fake.images(context)) }
        shown("Noor")
        addButton().performClick()
        until("it says so") { inDialogThere("No one else to share with.") }
    }

    @Test
    fun a_refused_change_is_said_and_the_list_is_the_servers() {
        everyoneIsKnown()
        fake.onPost("/api/v1/libraries/family/access", """{"error":"no"}""", 403)
        show { LibraryAccessScreen(it, "family", {}, {}, fake.images(context)) }
        shown("Noor")
        val before = fake.asked.count { it == "GET /api/v1/libraries/family/access" }
        rule.onNodeWithContentDescription("Access for Noor").performClick()
        inMenu("Stop sharing").performClick()
        shown("The change was not made.")
        until("the list is read again") { fake.asked.count { it == "GET /api/v1/libraries/family/access" } > before }
        // Noor is still there, with the level the server holds.
        rule.onNodeWithContentDescription("Access for Noor").assertExists()
        rule.onAllNodesWithText("Can add").assertCountEquals(2)
    }

    @Test
    fun a_library_that_is_no_longer_ones_own_says_so_and_goes_back() {
        everyoneIsKnown()
        givenAccess("""{"error":"no such library"}""", 404)
        var back = 0
        show { LibraryAccessScreen(it, "family", {}, { back++ }, fake.images(context)) }
        shown("This library is no longer yours to share.")
        addButton().assertDoesNotExist()
        rule.onNodeWithText("Back").performClick()
        assertEquals(1, back)
    }

    @Test
    fun the_rows_are_there_when_people_groups_and_family_cannot_be_read() {
        givenAccess()
        show { LibraryAccessScreen(it, "family", {}, {}, fake.images(context)) }
        shown("Noor")
        rule.onNodeWithText("Beatrix").assertExists()
        rule.onNodeWithText("Cousins").assertExists()
        rule.onNodeWithText("Neighbours").assertExists()
        rule.onNodeWithContentDescription("Access for Noor").assertExists()
        // Nothing to say under a name that is not known.
        rule.onAllNodesWithText("Made this library").assertCountEquals(2)
        rule.onAllNodesWithText("Your daughter").assertCountEquals(0)
        rule.onAllNodesWithText("Group", substring = true).assertCountEquals(0)
    }

    @Test
    fun the_albums_of_the_library_are_listed_and_open_that_album() {
        everyoneIsKnown()
        fake.on("/api/v1/libraries/family/albums", """{"albums":[${albumItem("A1", "Holiday", 57)},${albumItem("A2", "Birthday", 1)}]}""")
        val opened = ArrayList<String>()
        show { LibraryAccessScreen(it, "family", { id -> opened += id }, {}, fake.images(context)) }
        shown("Holiday")
        rule.onNodeWithText("Only some photos?").assertExists()
        rule.onNodeWithText("Share an album").assertExists()
        rule.onNodeWithText("They see that album and nothing else").assertExists()
        rule.onNodeWithText("57 items").assertExists()
        rule.onNodeWithText("1 item").assertExists()
        rule.onNodeWithText("Birthday").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("A2"), opened)
    }

    @Test
    fun a_library_without_albums_says_so() {
        everyoneIsKnown()
        fake.on("/api/v1/libraries/family/albums", """{"albums":[]}""")
        show { LibraryAccessScreen(it, "family", {}, {}, fake.images(context)) }
        shown("Family has no albums yet.")
    }

    // What is shared with this account.

    private fun lists(libraryNew: Boolean = true, albumNew: Boolean = true, libraries: Boolean = true, albums: Boolean = true) = """{
        "libraries":[${if (libraries) """{"slug":"garden","name":"Garden","level":"reader","new":$libraryNew},{"slug":"studio","name":"Studio","level":"writer","new":false}""" else ""}],
        "albums":[${if (albums) albumItem("A9", "Holiday", 57, ""","new":$albumNew""") else ""}]
    }"""

    private fun seenPosts() = posts("/api/v1/shared/seen")

    @Test
    fun the_libraries_and_albums_are_listed_with_what_each_is_to_one_and_a_dot_where_it_is_new() {
        fake.on("/api/v1/shared", lists())
        fake.onPost("/api/v1/shared/seen")
        show { SharedScreen(it, {}, {}, {}, syncedTo = null, imageLoader = fake.images(context)) }
        shown("Garden")
        rule.onNodeWithText("Can view").assertExists()
        rule.onNodeWithText("Can add").assertExists()
        rule.onNodeWithText("57 items").assertExists()
        rule.onNodeWithText("Libraries").assertExists()
        rule.onNodeWithText("Albums").assertExists()
        // The library Garden and the album Holiday are new, Studio is not.
        rule.onAllNodesWithContentDescription("New", useUnmergedTree = true).assertCountEquals(2)
    }

    @Test
    fun a_row_is_pressed_for_its_library_or_album() {
        fake.on("/api/v1/shared", lists(libraryNew = false, albumNew = false))
        val opened = ArrayList<String>()
        show { SharedScreen(it, { id -> opened += "library $id" }, { id -> opened += "album $id" }, {}, syncedTo = null, imageLoader = fake.images(context)) }
        shown("Garden")
        rule.onNodeWithText("Garden").performClick()
        rule.onNodeWithText("Holiday").performClick()
        assertEquals(listOf("library garden", "album A9"), opened)
    }

    @Test
    fun what_is_new_is_told_once_for_a_visit_and_its_dots_stay_after_reading_again_and_turning_the_phone() {
        fake.on("/api/v1/shared", lists())
        fake.onPost("/api/v1/shared/seen")
        val restore = StateRestorationTester(rule)
        restore.setContent { FotelaTheme { SharedScreen(account(), {}, {}, {}, syncedTo = null, imageLoader = fake.images(context)) } }
        shown("Garden")
        until("the server is told") { seenPosts().size == 1 }
        // It was not asked through the account, which would have had every screen read again.
        assertEquals(0, round)
        // The server now holds nothing as new, and the screen reads again.
        fake.on("/api/v1/shared", lists(libraryNew = false, albumNew = false))
        val before = fake.asked.count { it == "GET /api/v1/shared" }
        rule.runOnIdle { round++ }
        until("it is read again") { fake.asked.count { it == "GET /api/v1/shared" } > before }
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription("New", useUnmergedTree = true).assertCountEquals(2)
        restore.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription("New", useUnmergedTree = true).assertCountEquals(2)
        Thread.sleep(300)
        assertEquals(1, seenPosts().size)
    }

    @Test
    fun nothing_is_told_when_nothing_is_new() {
        fake.on("/api/v1/shared", lists(libraryNew = false, albumNew = false))
        fake.onPost("/api/v1/shared/seen")
        show { SharedScreen(it, {}, {}, {}, syncedTo = null, imageLoader = fake.images(context)) }
        shown("Garden")
        rule.waitForIdle()
        Thread.sleep(500)
        assertEquals(0, seenPosts().size)
        rule.onAllNodesWithContentDescription("New", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun a_refusal_of_what_is_seen_is_not_said() {
        fake.on("/api/v1/shared", lists())
        fake.onPost("/api/v1/shared/seen", """{"error":"no"}""", 500)
        show { SharedScreen(it, {}, {}, {}, syncedTo = null, imageLoader = fake.images(context)) }
        shown("Garden")
        until("the server is asked") { seenPosts().size == 1 }
        rule.waitForIdle()
        Thread.sleep(300)
        rule.onAllNodesWithText("The server refused", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("The change was not made.").assertCountEquals(0)
        rule.onNodeWithText("Garden").assertExists()
    }

    @Test
    fun leaving_asks_first_and_then_sends_it_for_a_library_and_for_an_album() {
        fake.on("/api/v1/shared", lists(libraryNew = false, albumNew = false))
        fake.onPost("/api/v1/libraries/garden/leave")
        fake.onPost("/api/v1/albums/A9/leave")
        show { SharedScreen(it, {}, {}, {}, syncedTo = null, imageLoader = fake.images(context)) }
        shown("Garden")
        rule.onNodeWithContentDescription("Leave Garden").performClick()
        shown("Leave Garden?")
        rule.onNodeWithText("It is no longer shown to you. The person who shared it can share it again.").assertExists()
        inDialog("Cancel").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), posts("/api/v1/libraries/garden/leave"))
        assertTrue(!there("Leave Garden?"))

        fake.on("/api/v1/shared", lists(libraries = false, albumNew = false))
        rule.onNodeWithContentDescription("Leave Garden").performClick()
        inDialog("Leave").performClick()
        until("leaving is sent") { posts("/api/v1/libraries/garden/leave").size == 1 }
        until("the list is read again") { !there("Garden") }

        ready { rule.onNodeWithContentDescription("Leave Holiday") }
        rule.onNodeWithContentDescription("Leave Holiday").performClick()
        shown("Leave Holiday?")
        fake.on("/api/v1/shared", lists(libraries = false, albums = false))
        inDialog("Leave").performClick()
        until("leaving the album is sent") { posts("/api/v1/albums/A9/leave").size == 1 }
        until("the list is empty") { there("An administrator sees every library already.") }
    }

    @Test
    fun a_refused_leave_is_said_and_the_list_is_the_servers() {
        fake.on("/api/v1/shared", lists(libraryNew = false, albumNew = false))
        fake.onPost("/api/v1/libraries/garden/leave", """{"error":"no"}""", 403)
        show { SharedScreen(it, {}, {}, {}, syncedTo = null, imageLoader = fake.images(context)) }
        shown("Garden")
        rule.onNodeWithContentDescription("Leave Garden").performClick()
        inDialog("Leave").performClick()
        shown("The change was not made.")
        rule.onNodeWithText("Garden").assertExists()
    }

    @Test
    fun the_library_this_phone_syncs_to_is_not_left_and_it_says_why() {
        fake.on("/api/v1/shared", lists(libraryNew = false, albumNew = false))
        fake.onPost("/api/v1/libraries/garden/leave")
        show { SharedScreen(it, {}, {}, {}, syncedTo = "garden", imageLoader = fake.images(context)) }
        shown("Garden")
        rule.onNodeWithContentDescription("Leave Garden").performClick()
        shown("This phone syncs to Garden")
        rule.onNodeWithText("Choose another library for sync first, then leave this one.").assertExists()
        assertTrue(!there("Leave Garden?"))
        inDialog("OK").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), posts("/api/v1/libraries/garden/leave"))
        // The other library can be left.
        rule.onNodeWithContentDescription("Leave Studio").performClick()
        shown("Leave Studio?")
    }

    @Test
    fun an_administrator_with_nothing_shared_is_told_why_and_somebody_else_is_told_it_is_nothing() {
        fake.on("/api/v1/shared", lists(libraries = false, albums = false))
        rule.setContent { FotelaTheme { SharedScreen(account("administrator"), {}, {}, {}, syncedTo = null) } }
        shown("An administrator sees every library already.")
        assertTrue(!there("Nothing is shared with you yet."))
    }

    @Test
    fun somebody_who_is_not_an_administrator_with_nothing_shared_is_told_so() {
        fake.on("/api/v1/shared", lists(libraries = false, albums = false))
        rule.setContent { FotelaTheme { SharedScreen(account("member"), {}, {}, {}, syncedTo = null) } }
        shown("Nothing is shared with you yet.")
        assertTrue(!there("An administrator sees every library already."))
    }

    // An album.

    private fun albumJson(shared: Boolean, people: String = "", groups: String = "") =
        """{"album_id":"A1","title":"Holiday","count":3,"shared":$shared,"people":[$people],"groups":[$groups]}"""

    private fun photo(id: String) = uniffi.fotela_app_core.readPage(FakeServer.page(FakeServer.item(id))).items

    @Test
    fun an_albums_sheet_names_the_people_then_the_groups_and_not_shared_says_so() {
        fake.on("/api/v1/albums/A1", albumJson(true, """{"account_id":"u2","name":"Noor"}""", """{"group_id":"g1","name":"Cousins"}"""))
        var shownTo = 0
        rule.setContent { FotelaTheme { AlbumShareSheet(fake.library(), "A1", photo("p1"), { shownTo++ }, {}, {}) } }
        until("the sheet names them") { inDialogThere("Noor, Cousins") }
        assertTrue(inDialogThere("Share this album"))
        assertTrue(inDialogThere("Send copies to another app"))
        inDialog("Shown to").performClick()
        assertEquals(1, shownTo)
    }

    @Test
    fun an_album_that_is_not_shared_is_not_shown_to_anyone_even_when_it_lists_people() {
        fake.on("/api/v1/albums/A1", albumJson(false, """{"account_id":"u2","name":"Noor"}"""))
        rule.setContent { FotelaTheme { AlbumShareSheet(fake.library(), "A1", photo("p1"), {}, {}, {}) } }
        until("it says so") { inDialogThere("Not shown to anyone") }
        assertTrue(!inDialogThere("Noor"))
    }

    @Test
    fun an_album_shared_with_nobody_is_not_shown_to_anyone() {
        fake.on("/api/v1/albums/A1", albumJson(true))
        rule.setContent { FotelaTheme { AlbumShareSheet(fake.library(), "A1", photo("p1"), {}, {}, {}) } }
        until("it says so") { inDialogThere("Not shown to anyone") }
    }

    @Test
    fun copies_cannot_be_sent_of_an_album_without_photos() {
        fake.on("/api/v1/albums/A1", albumJson(false))
        rule.setContent { FotelaTheme { AlbumShareSheet(fake.library(), "A1", emptyList(), {}, {}, {}) } }
        until("the sheet is there") { inDialogThere("Not shown to anyone") }
        rule.onNode(hasText("Send copies to another app") and hasAnyAncestor(isDialog())).assertIsNotEnabled()
    }

    @Test
    fun copies_can_be_sent_of_an_album_with_photos() {
        fake.on("/api/v1/albums/A1", albumJson(false))
        rule.setContent { FotelaTheme { AlbumShareSheet(fake.library(), "A1", photo("p1"), {}, {}, {}) } }
        until("the sheet is there") { inDialogThere("Not shown to anyone") }
        rule.onNode(hasText("Send copies to another app") and hasAnyAncestor(isDialog())).assertIsEnabled()
    }

    private fun shownToScreen() = rule.setContent {
        Looked { AlbumShownToScreen(fake.library(round = round, onChanged = { round++ }), account(), "A1", {}, fake.images(context)) }
    }

    private fun loaded() {
        shown("Noor")
        shown("Cousins")
        shown("Your daughter")
    }

    private fun givenShownTo(shared: Boolean = false, shownPeople: String = "", shownGroups: String = "") {
        fake.on("/api/v1/albums/A1", albumJson(shared, shownPeople, shownGroups))
        people("u2" to "Noor", "u4" to "Cleo")
        groups()
        family()
    }

    @Test
    fun the_switch_and_the_boxes_show_the_people_and_groups_it_is_shown_to() {
        givenShownTo(true, """{"account_id":"u2","name":"Noor"}""", """{"group_id":"g1","name":"Cousins"}""")
        shownToScreen()
        loaded()
        rule.onNodeWithText("Show it to people on this server").assertExists()
        rule.onNodeWithText("They see these photos, not the rest of the library").assertExists()
        rule.onNodeWithText("Your daughter").assertExists()
        rule.onNode(isToggleable() and hasText("Noor")).assertIsOn()
        rule.onNode(isToggleable() and hasText("Cleo")).assertIsOff()
        rule.onNode(isToggleable() and hasText("Cousins")).assertIsOn()
        rule.onNode(isToggleable() and hasText("Neighbours")).assertIsOff()
        rule.onNodeWithText("2 people").assertExists()
        rule.onNodeWithText("5 people").assertExists()
        rule.onNodeWithText("People").assertExists()
        rule.onNodeWithText("Groups").assertExists()
    }

    @Test
    fun the_switch_and_the_boxes_send_the_right_change() {
        givenShownTo(false, """{"account_id":"u2","name":"Noor"}""", """{"group_id":"g1","name":"Cousins"}""")
        shownToScreen()
        loaded()
        fun toggle(name: String) = rule.onNode(isToggleable() and hasText(name))
        fun sent(n: Int, op: String): JSONObject {
            until("$op is sent") { ops().size == n }
            assertEquals(op, ops()[n - 1].getString("op"))
            return ops()[n - 1].getJSONObject("args")
        }

        // The people can be picked while the switch is off.
        toggle("Cleo").assertIsEnabled().performClick()
        assertEquals("u4", sent(1, "album.grant").getString("account_id"))
        ready { toggle("Noor") }
        toggle("Noor").performClick()
        assertEquals("u2", sent(2, "album.revoke").getString("account_id"))
        ready { toggle("Neighbours") }
        toggle("Neighbours").performClick()
        assertEquals("g2", sent(3, "album.grant_group").getString("group_id"))
        ready { toggle("Cousins") }
        toggle("Cousins").performClick()
        assertEquals("g1", sent(4, "album.revoke_group").getString("group_id"))
        ready { rule.onNodeWithText("Show it to people on this server") }
        rule.onNodeWithText("Show it to people on this server").performClick()
        val shared = sent(5, "album.share")
        assertEquals("A1", shared.getString("album_id"))
        assertTrue(shared.getBoolean("shared"))
    }

    @Test
    fun while_one_change_is_on_its_way_the_others_cannot_be_pressed() {
        givenShownTo()
        val gate = CountDownLatch(1)
        fake.on("POST /api/v1/libraries/family/ops") { gate.await(30, TimeUnit.SECONDS); MockResponse(200, body = fake.made.second) }
        shownToScreen()
        shown("Cleo")
        fun toggle(name: String) = rule.onNode(isToggleable() and hasText(name))
        toggle("Cleo").performClick()
        until("it is on its way") { ops().size == 1 }
        until("the others are disabled") { runCatching { toggle("Noor").assertIsNotEnabled() }.isSuccess }
        rule.onNodeWithText("Show it to people on this server").performClick()
        gate.countDown()
        ready { toggle("Noor") }
        assertEquals(1, ops().size)
    }

    @Test
    fun a_refused_change_is_said_and_the_boxes_show_what_the_server_holds() {
        givenShownTo()
        fake.made = 403 to """{"error":"no","code":"forbidden"}"""
        shownToScreen()
        shown("Cleo")
        val before = fake.asked.count { it == "GET /api/v1/albums/A1" }
        rule.onNode(isToggleable() and hasText("Cleo")).performClick()
        shown("The change was not made.")
        until("the album is read again") { fake.asked.count { it == "GET /api/v1/albums/A1" } > before }
        rule.onNode(isToggleable() and hasText("Cleo")).assertIsOff()
    }

    @Test
    fun an_album_that_is_gone_says_so() {
        fake.on("/api/v1/albums/A1", """{"error":"no such album"}""", 404)
        people("u2" to "Noor")
        shownToScreen()
        shown("This album is no longer there.")
        rule.onNodeWithText("Show it to people on this server").assertDoesNotExist()
    }

    @Test
    fun nobody_else_with_an_account_says_so() {
        fake.on("/api/v1/albums/A1", albumJson(false))
        people()
        groups()
        fake.on("/api/v1/groups", """{"groups":[]}""")
        family()
        shownToScreen()
        shown("No one else has an account on this server.")
        rule.onNodeWithText("Groups").assertDoesNotExist()
    }

    // Turning the phone.

    @Test
    fun the_sheet_and_the_question_are_still_open_after_turning_the_phone() {
        everyoneIsKnown()
        fake.on("/api/v1/shared", lists(libraryNew = false, albumNew = false))
        val restore = StateRestorationTester(rule)
        var onShared by mutableStateOf(false)
        restore.setContent {
            FotelaTheme {
                if (onShared) SharedScreen(account(), {}, {}, {}, syncedTo = null, imageLoader = fake.images(context))
                else LibraryAccessScreen(account(), "family", {}, {}, fake.images(context))
            }
        }
        shown("Noor")
        addButton().performClick()
        until("the sheet offers somebody") { inDialogThere("Cleo") }
        inDialog("Cleo").performClick()
        until("the level is asked for") { inDialogThere("Can view") }
        restore.emulateSavedInstanceStateRestore()
        until("it is still asking") { inDialogThere("Can view") && inDialogThere("Cleo") }
        inDialog("Cancel").performClick()
        until("the list is back") { inDialogThere("Colleagues") }

        rule.runOnIdle { onShared = true }
        shown("Garden")
        rule.onNodeWithContentDescription("Leave Garden").performClick()
        shown("Leave Garden?")
        restore.emulateSavedInstanceStateRestore()
        shown("Leave Garden?")
    }

    // Pictures of the screens, to be looked at. Nothing is checked: the tests above check.

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }

    private fun shot(name: String) {
        rule.waitForIdle()
        Thread.sleep(900)
        shell("mkdir -p /data/local/tmp/shots-18")
        shell("screencap -p /data/local/tmp/shots-18/$name-${if (dark) "dark" else "light"}${if (scale > 1f) "-2x" else ""}.png")
    }

    private fun both(name: String, then: () -> Unit = {}) {
        for (night in listOf(false, true)) {
            rule.runOnIdle { dark = night }
            then()
            shot(name)
        }
        rule.runOnIdle { dark = false }
    }

    @Test
    fun the_screens_of_a_library_are_written_out_for_looking_at() {
        everyoneIsKnown()
        fake.on("/api/v1/libraries/family/albums", """{"albums":[${albumItem("A1", "Holiday", 57)},${albumItem("A2", "Birthday", 12)}]}""")
        show { LibraryAccessScreen(it, "family", {}, {}, fake.images(context)) }
        shown("Holiday")
        both("access")
        rule.onNodeWithContentDescription("Access for Noor").performClick()
        both("access-menu") { until("the menu") { rule.onAllNodes(hasText("Stop sharing") and hasAnyAncestor(isPopup())).fetchSemanticsNodes().isNotEmpty() } }
        inMenu("Can view").performClick()
        ready { addButton() }
        addButton().performClick()
        until("the sheet") { inDialogThere("Cleo") }
        both("adding-who")
        inDialog("Cleo").performClick()
        until("the level") { inDialogThere("Can view") }
        both("adding-level")
    }

    @Test
    fun the_screen_of_a_library_at_twice_the_text_is_written_out_for_looking_at() {
        everyoneIsKnown()
        fake.on("/api/v1/libraries/family/albums", """{"albums":[${albumItem("A1", "Holiday", 57)}]}""")
        scale = 2f
        show { LibraryAccessScreen(it, "family", {}, {}, fake.images(context)) }
        shown("Noor")
        both("access")
    }

    @Test
    fun the_screen_of_a_library_with_nobody_else_is_written_out_for_looking_at() {
        givenAccess(access(listOf(own), emptyList()))
        people()
        fake.on("/api/v1/groups", """{"groups":[]}""")
        family()
        fake.on("/api/v1/libraries/family/albums", """{"albums":[]}""")
        show { LibraryAccessScreen(it, "family", {}, {}, fake.images(context)) }
        shown("Family has no albums yet.")
        both("access-empty")
        addButton().performClick()
        until("the sheet") { inDialogThere("No one else to share with.") }
        both("adding-nobody")
    }

    @Test
    fun the_screens_of_what_is_shared_are_written_out_for_looking_at() {
        fake.on("/api/v1/shared", lists())
        fake.onPost("/api/v1/shared/seen")
        show { SharedScreen(it, {}, {}, {}, syncedTo = "garden", imageLoader = fake.images(context)) }
        shown("Garden")
        both("shared")
        rule.onNodeWithContentDescription("Leave Garden").performClick()
        both("shared-cannot-leave") { shown("This phone syncs to Garden") }
        inDialog("OK").performClick()
        rule.onNodeWithContentDescription("Leave Studio").performClick()
        both("shared-leave") { shown("Leave Studio?") }
    }

    @Test
    fun the_screen_of_what_is_shared_at_twice_the_text_is_written_out_for_looking_at() {
        fake.on("/api/v1/shared", lists())
        fake.onPost("/api/v1/shared/seen")
        scale = 2f
        show { SharedScreen(it, {}, {}, {}, syncedTo = null, imageLoader = fake.images(context)) }
        shown("Garden")
        both("shared")
    }

    @Test
    fun the_screens_of_nothing_shared_are_written_out_for_looking_at() {
        fake.on("/api/v1/shared", lists(libraries = false, albums = false))
        show { SharedScreen(it, {}, {}, {}, syncedTo = null) }
        shown("An administrator sees every library already.")
        both("shared-empty-administrator")
    }

    @Test
    fun the_sheet_and_the_screen_of_an_album_are_written_out_for_looking_at() {
        givenShownTo(true, """{"account_id":"u2","name":"Noor"}""", """{"group_id":"g1","name":"Cousins"}""")
        shownToScreen()
        shown("Noor")
        both("shown-to")
        rule.runOnIdle { scale = 2f }
        both("shown-to")
    }

    @Test
    fun the_sheet_of_an_album_is_written_out_for_looking_at() {
        fake.on("/api/v1/albums/A1", albumJson(true, """{"account_id":"u2","name":"Noor"}""", """{"group_id":"g1","name":"Cousins"}"""))
        rule.setContent { FotelaTheme(isDark = dark) { AlbumShareSheet(fake.library(), "A1", photo("p1"), {}, {}, {}) } }
        until("the sheet names them") { inDialogThere("Noor, Cousins") }
        both("album-sheet")
    }

    @Test
    fun the_screen_of_an_album_nobody_has_is_written_out_for_looking_at() {
        givenShownTo()
        people()
        fake.on("/api/v1/groups", """{"groups":[]}""")
        shownToScreen()
        shown("No one else has an account on this server.")
        both("shown-to-empty")
    }
}
