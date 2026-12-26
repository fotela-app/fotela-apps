package app.fotela.android

import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.LoginAgainScreen
import app.fotela.android.ui.LoginScreen
import app.fotela.android.ui.account.OpenedLink
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LoginScreenTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    private val session get() = screen.activity.app.session
    private val links = OpenedLink()
    private var done = mutableIntStateOf(0)
    private var closed = mutableIntStateOf(0)

    private fun json(body: String, code: Int = 200) = MockResponse(code, headersOf("Content-Type", "application/json"), body)

    private val server = MockWebServer().also {
        it.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when {
                    request.method == "DELETE" -> MockResponse(204)
                    path == "/api/v1/devices" ->
                        if (request.body?.utf8().orEmpty().contains(WRONG)) json("""{"error":"Wrong.","code":"wrong_login"}""", 401)
                        else json("""{"token":"fd1_x","device_id":"D1","account":{"account_id":"A","login":"lee"}}""")
                    path == "/api/v1/libraries" ->
                        json("""{"libraries":[{"library_id":"L","slug":"family","name":"Family","level":"owner","uploads":true,"dated":0,"undated":0,"trashed":0}]}""")
                    path == "/api/v1/session" -> json("""{"no_login":false,"setup":false${service?.let { ""","sign_in":{"name":"$it"}""" }.orEmpty()}}""")
                    else -> json("""{"versions":[1],"features":["uploads"]}""")
                }
            }
        }
        it.start()
    }
    private val address get() = "http://127.0.0.1:${server.port}"

    /** The sign-in service the server names. */
    @Volatile private var service: String? = null

    @After fun clean() {
        runBlocking { session.logOut() }
        server.close()
    }

    // The activity's own content is replaced, so that the screens stand alone with their callbacks.
    private fun show(again: Boolean = false) = screen.runOnUiThread {
        screen.activity.setContent {
            FotelaTheme {
                if (again) LoginAgainScreen(links, onClose = { closed.intValue++ }, onDone = { done.intValue++ })
                else LoginScreen(links, onClose = { closed.intValue++ }, onDone = { done.intValue++ })
            }
        }
    }

    private fun field(label: String) = screen.onNode(hasSetTextAction() and hasText(label))

    private fun fill(address: String = this.address, login: String = "lee", password: String = "right") {
        field("Server address").performTextReplacement(address)
        field("Login name").performTextInput(login)
        field("Password").performTextInput(password)
    }

    @Test
    fun the_button_waits_until_every_field_is_filled() {
        show()
        val button = screen.onNodeWithText("Log in")
        button.assertIsNotEnabled()
        field("Server address").performTextReplacement(address)
        button.assertIsNotEnabled()
        field("Login name").performTextInput("lee")
        button.assertIsNotEnabled()
        field("Password").performTextInput("right")
        button.assertIsEnabled()
        field("Server address").performTextReplacement("https://")
        button.assertIsNotEnabled()
    }

    @Test
    fun a_login_that_works_calls_on_done_once_and_leaves_the_account() {
        show()
        fill()
        screen.onNodeWithText("Log in").performScrollTo().performClick()
        screen.waitUntil(10_000) { done.intValue > 0 }
        screen.waitForIdle()
        assertEquals(1, done.intValue)
        assertEquals("lee", session.who.value?.account?.login)
        assertEquals("family", session.who.value?.account?.library)
    }

    @Test
    fun a_wrong_password_shows_its_sentence_keeps_what_was_typed_and_loses_the_sentence_with_a_change() {
        show()
        fill(password = WRONG)
        screen.onNodeWithText("Log in").performScrollTo().performClick()
        screen.waitUntil(10_000) { screen.onAllNodes(hasText("The login name or the password is wrong.")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, done.intValue)
        assertNull(session.who.value?.account)
        screen.onNode(hasSetTextAction() and hasText("lee")).assertExists()
        screen.onNode(hasSetTextAction() and hasText(address)).assertExists()
        field("Login name").performTextInput("x")
        screen.onNodeWithText("The login name or the password is wrong.").assertDoesNotExist()
    }

    @Test
    fun where_a_service_signs_people_in_a_refused_password_points_to_the_code() {
        service = "Example sign-in"
        show()
        fill(password = WRONG)
        screen.onNodeWithText("Log in").performScrollTo().performClick()
        val told = "The login name or the password is wrong. If you sign in with Example sign-in, scan a code instead."
        screen.waitUntil(10_000) { screen.onAllNodes(hasText(told)).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Scan a code").assertExists()
    }

    @Test
    fun a_plain_http_address_on_the_internet_shows_the_rule_and_sends_nothing() {
        show()
        fill(address = "http://example.com")
        screen.onNodeWithText("Log in").performScrollTo().performClick()
        screen.waitUntil(10_000) { screen.onAllNodes(hasText("only for an address on your own network", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, server.requestCount)
        assertEquals(0, done.intValue)
    }

    @Test
    fun logging_in_again_asks_only_for_the_password_and_names_who_and_where() {
        runBlocking { session.logIn(address, "lee", "right") }
        show(again = true)
        screen.onNodeWithText("Log in again", substring = false).assertExists()
        screen.onNode(hasText("lee on 127.0.0.1.", substring = true)).assertExists()
        assertEquals(1, screen.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
        screen.onNodeWithText("Log in").assertIsNotEnabled()
        field("Password").performTextInput("right")
        screen.onNodeWithText("Log in").performScrollTo().performClick()
        screen.waitUntil(10_000) { done.intValue > 0 }
        assertEquals(1, done.intValue)
        assertNotNull(session.who.value?.account)
    }

    @Test
    fun the_screen_keeps_what_was_typed_when_the_activity_is_recreated() {
        screen.onNode(hasText("More") and isSelectable()).performClick()
        screen.waitUntil(5_000) { screen.onAllNodes(hasText("Set up sync")).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Set up sync").performClick()
        fill(password = "secret")
        screen.activityRule.scenario.recreate()
        screen.waitForIdle()
        screen.onNode(hasSetTextAction() and hasText(address)).assertExists()
        screen.onNode(hasSetTextAction() and hasText("lee")).assertExists()
        screen.onNode(hasSetTextAction() and hasText("••••••")).assertExists()
    }

    private companion object {
        const val WRONG = "not-it"
    }
}
