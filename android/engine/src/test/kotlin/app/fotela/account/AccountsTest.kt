package app.fotela.account

import app.fotela.server.Server
import app.fotela.sync.EventLog
import app.fotela.sync.PhoneFile
import app.fotela.sync.RealServer
import app.fotela.sync.eventLogs
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uniffi.fotela_app_core.AddPhoneLink
import uniffi.fotela_app_core.EventKind
import uniffi.fotela_app_core.devicePath
import uniffi.fotela_app_core.devicesPath
import uniffi.fotela_app_core.needsCurrentPassword
import uniffi.fotela_app_core.readDevices
import uniffi.fotela_app_core.serverName

private class Memory(var works: Boolean = true) : AccountStore {
    override var account: Account? = null
    override var token: String? = null
    var refusesToSave = false

    override fun check() { if (!works) throw IOException("no key") }

    override fun save(account: Account, token: String) {
        if (refusesToSave) throw IOException("the disk is full")
        this.account = account
        this.token = token
    }

    override fun remove() { account = null; token = null }
}

private val CODE = "pc1_" + "0a".repeat(32)
private const val MINE = """{"libraries":[{"library_id":"L","slug":"family","name":"Family","level":"owner","uploads":true,"dated":0,"undated":0,"trashed":0}]}"""

class AccountsTest {
    @get:Rule val folder = TemporaryFolder()
    private val store = Memory()
    private val log by lazy { EventLog(File(folder.root, "log.jsonl")) }
    private val accounts by lazy { Accounts(store, log, "Test phone") }
    private val fake = MockWebServer()
    private var real: RealServer? = null

    @After fun stop() {
        real?.close()
        fake.close()
    }

    private fun real() = RealServer.start(folder.root).also { real = it }
    private val RealServer.address get() = "http://127.0.0.1:$port"
    private val RealServer.devices get() = runBlocking { readDevices(logIn().get(devicesPath())).devices() }
    private fun List<uniffi.fotela_app_core.DeviceInfo>.devices() = filter { it.name == "Test phone" }.map { it.deviceId }

    private inline fun <reified T : LoginProblem> refused(noinline login: suspend () -> Unit): T =
        assertThrows(T::class.java) { runBlocking { login() } }

    private fun answers(vararg answers: MockResponse): String {
        answers.forEach(fake::enqueue)
        fake.start()
        return "http://127.0.0.1:${fake.port}"
    }

    private fun json(body: String, code: Int = 200) =
        MockResponse(code, headersOf("Content-Type", "application/json"), body)

    private val discovery = json("""{"versions":[1],"features":["uploads"]}""")
    private val device = json("""{"token":"fd1_x","device_id":"D1","account":{"account_id":"A","login":"lee"}}""")

    @Test
    fun `a login keeps the account and a token the server takes`() = runBlocking {
        val real = real()
        val account = accounts.logIn(" ${real.address} ", " ${RealServer.LOGIN} ", RealServer.PASSWORD)
        assertEquals("family", account.library)
        assertEquals(RealServer.LOGIN, account.login)
        assertEquals(account, store.account)
        assertEquals(listOf(account.deviceId), real.devices)
        assertTrue(accounts.server()!!.get("api/v1/session").contains(RealServer.LOGIN))
    }

    @Test
    fun `a wrong password leaves nothing on the phone or the server`() {
        val real = real()
        refused<LoginProblem.WrongLogin> { accounts.logIn(real.address, RealServer.LOGIN, "not it") }
        assertNull(store.account)
        assertEquals(emptyList<String>(), real.devices)
    }

    @Test
    fun `a refused login says which service else signs people in there`() {
        val wrong = json("""{"error":"no","code":"wrong_login"}""", 401)
        val session = json("""{"no_login":false,"setup":false,"sign_in":{"name":"Example sign-in"}}""")
        val at = answers(discovery, wrong, session, discovery, wrong, json("""{"no_login":false,"setup":false}"""), discovery, wrong, MockResponse(500))
        val service = { refused<LoginProblem.WrongLogin> { accounts.logIn(at, "lee", "not it") }.service }
        assertEquals("Example sign-in", service())
        assertNull(service())
        assertNull("the server did not say", service())
        assertNull(store.account)
    }

    @Test
    fun `logging in again replaces the device and ends the need to log in`() = runBlocking {
        val real = real()
        val first = accounts.logIn(real.address, RealServer.LOGIN, RealServer.PASSWORD)
        log.add("app", EventKind.LOG_IN, "the server no longer accepts this phone's token")
        assertTrue(log.ledger().needsLogin() != null)

        val again = accounts.logInAgain(RealServer.PASSWORD)
        assertNotEquals(first.deviceId, again.deviceId)
        assertEquals(first.copy(deviceId = again.deviceId), again)
        assertEquals(listOf(again.deviceId), real.devices)
        assertNull(log.ledger().needsLogin())
    }

    @Test
    fun `a wrong password when logging in again keeps the account as it was`() = runBlocking {
        val real = real()
        val first = accounts.logIn(real.address, RealServer.LOGIN, RealServer.PASSWORD)
        val token = store.token
        refused<LoginProblem.WrongLogin> { accounts.logInAgain("not it") }
        assertEquals(first, store.account)
        assertEquals(token, store.token)
        assertEquals(listOf(first.deviceId), real.devices)
    }

    @Test
    fun `a code logs in once, as the account that made it`() = runBlocking {
        val real = real()
        val link = real.phoneLink()
        val account = accounts.logIn(link)
        assertEquals(RealServer.LOGIN, account.login)
        assertEquals("family", account.library)
        assertEquals(account, store.account)
        assertTrue(accounts.server()!!.get("api/v1/session").contains(RealServer.LOGIN))
        assertTrue(needsCurrentPassword(readDevices(accounts.server()!!.get(devicesPath())), account.deviceId))

        accounts.logOut()
        refused<LoginProblem.CodeDoesNotWork> { accounts.logIn(link) }
        assertNull(store.account)
        assertEquals(emptyList<String>(), real.devices)
    }

    @Test
    fun `a code logs in again and keeps what the record is found by`() = runBlocking {
        val real = real()
        val first = accounts.logIn(real.address, RealServer.LOGIN.uppercase(), RealServer.PASSWORD)
        log.add("app", EventKind.LOG_IN, "the server no longer accepts this phone's token")

        val again = accounts.logInAgain(real.phoneLink())
        assertNotEquals(first.deviceId, again.deviceId)
        assertEquals(first.copy(deviceId = again.deviceId), again)
        assertEquals(listOf(again.deviceId), real.devices)
        assertNull(log.ledger().needsLogin())
    }

    @Test
    fun `someone else's code does not log in again, and leaves them no device`() = runBlocking {
        val real = real()
        real.stop()
        real.command("account", "create", "bea", input = RealServer.PASSWORD + "\n")
        real.start()
        val first = accounts.logIn(real.address, RealServer.LOGIN, RealServer.PASSWORD)
        val token = store.token
        log.add("app", EventKind.LOG_IN, "the server no longer accepts this phone's token")

        val problem = refused<LoginProblem.OtherAccount> { accounts.logInAgain(real.phoneLink("bea")) }
        assertEquals("bea", problem.whose)
        assertEquals(RealServer.LOGIN, problem.login)
        assertEquals(first, store.account)
        assertEquals(token, store.token)
        assertTrue(log.ledger().needsLogin() != null)
        assertEquals(listOf(first.deviceId), real.devices)
        assertEquals(emptyList<String>(), readDevices(real.logIn(login = "bea").get(devicesPath())).devices())
    }

    @Test
    fun `the device made with someone else's code is dropped with its own token`() {
        val address = answers(discovery, json("""{"token":"fd1_new","device_id":"D2","account":{"account_id":"B","login":"bea","name":"Bea"}}"""), MockResponse(204))
        val old = Account("$address/", "lee", "D1", "family", "Family")
        store.save(old, "fd1_old")
        assertEquals("Bea", refused<LoginProblem.OtherAccount> { accounts.logInAgain(link(address)) }.whose)
        assertEquals(old, store.account)
        assertEquals("fd1_old", store.token)
        val asked = List(3) { fake.takeRequest() }
        assertEquals("""{"code":"$CODE","name":"Test phone"}""", asked[1].body!!.utf8())
        assertEquals("DELETE /${devicePath("D2")}", "${asked[2].method} ${asked[2].url.encodedPath}")
        assertEquals("Bearer fd1_new", asked[2].headers["Authorization"])
        assertEquals(3, fake.requestCount)
    }

    @Test
    fun `a code of another server or of an address the app may not use is refused before anything is sent`() {
        val address = answers()
        store.save(Account("$address/", "lee", "D1", "family", "Family"), "fd1_old")
        val other = link("https://photos.example")
        for (login in listOf<suspend () -> Unit>({ accounts.check(other, again = true) }, { accounts.logInAgain(other) })) {
            val problem = refused<LoginProblem.OtherServer>(login)
            assertEquals("photos.example", problem.there)
            assertEquals(address.removePrefix("http://"), problem.here)
        }
        accounts.check(link(address), again = true)
        accounts.check(other, again = false)
        refused<LoginProblem.Address> { accounts.check(link("http://photos.example"), again = false) }
        refused<LoginProblem.Address> { accounts.logIn(link("http://photos.example")) }
        assertEquals(0, fake.requestCount)
    }

    @Test
    fun `each refusal of a code is told apart`() {
        fun no(status: Int, code: String, wait: Long? = null) =
            MockResponse(status, if (wait == null) headersOf() else headersOf("Retry-After", "$wait"), """{"error":"no","code":"$code"}""")
        val address = answers(
            discovery, no(404, "not_found"), discovery, no(409, "too_many_devices"), discovery, no(409, "no_account"),
            discovery, no(429, "too_many_attempts", 30), discovery, no(400, "bad_request"),
        )
        val login: suspend () -> Unit = { accounts.logIn(link(address)) }
        refused<LoginProblem.CodeDoesNotWork>(login)
        refused<LoginProblem.TooManyDevices>(login)
        refused<LoginProblem.NoAccount>(login)
        assertEquals(30L, refused<LoginProblem.TooManyTries>(login).waitSeconds)
        // A server from before codes knows no such field.
        assertEquals("no", refused<LoginProblem.Refused>(login).error)
        assertNull(store.account)
    }

    @Test
    fun `neither a code nor a token is in the record`() = runBlocking {
        val address = answers(discovery, device, json(MINE), discovery, device, json(MINE), MockResponse(204))
        accounts.logIn(link(address))
        accounts.logInAgain(link(address))
        val kept = File(folder.root, "log.jsonl").readText()
        assertTrue(kept.contains("logged in as lee, library family") && kept.contains("logged in again as lee, library family"))
        assertFalse(kept.contains(CODE) || kept.contains("pc1_") || kept.contains("fd1_"))
    }

    private fun link(address: String) = AddPhoneLink(address, serverName(address), CODE)

    @Test
    fun `logging out takes the phone off the server, and works when the server is away`() = runBlocking {
        val real = real()
        accounts.logIn(real.address, RealServer.LOGIN, RealServer.PASSWORD)
        accounts.logOut()
        assertNull(store.account)
        assertNull(accounts.server())
        assertEquals(emptyList<String>(), real.devices)

        accounts.logIn(real.address, RealServer.LOGIN, RealServer.PASSWORD)
        real.stop()
        accounts.logOut()
        assertNull(store.account)
    }

    @Test
    fun `an account with nowhere to send photos is told so and its device is taken back`() {
        val address = answers(
            discovery, device,
            json("""{"libraries":[{"library_id":"L","slug":"theirs","name":"Theirs","level":"reader","uploads":true,"dated":0,"undated":0,"trashed":0},
                {"library_id":"M","slug":"nas","name":"Nas","level":"owner","uploads":false,"dated":0,"undated":0,"trashed":0}]}"""),
            MockResponse(204),
        )
        refused<LoginProblem.NoLibrary> { accounts.logIn(address, "lee", "x") }
        assertNull(store.account)
        val asked = List(4) { fake.takeRequest() }
        assertEquals("DELETE", asked.last().method)
        assertEquals("/" + devicePath("D1"), asked.last().url.encodedPath)
        assertEquals("Bearer fd1_x", asked.last().headers["Authorization"])
    }

    @Test
    fun `a phone that cannot keep a token does not log in, and one that fails to save takes its device back`() {
        val real = real()
        store.works = false
        refused<LoginProblem.PhoneCannotKeepIt> { accounts.logIn(real.address, RealServer.LOGIN, RealServer.PASSWORD) }
        store.works = true
        store.refusesToSave = true
        refused<LoginProblem.PhoneCannotKeepIt> { accounts.logIn(real.address, RealServer.LOGIN, RealServer.PASSWORD) }
        assertEquals(emptyList<String>(), real.devices)
        assertNull(log.ledger().lastReached())
    }

    @Test
    fun `an address the app may not use is refused before anything is sent`() {
        val asked = mutableListOf<String>()
        val accounts = Accounts(store, log, "Test phone") { address -> Server.at(address).also { asked += address } }
        for (address in listOf("http://example.com", "example.com", "", "ftp://192.168.1.2", "https://")) {
            refused<LoginProblem.Address> { accounts.logIn(address, "lee", "x") }
        }
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `what answers in place of a fotela server is named for what it is`() {
        val address = answers(
            MockResponse(200, headersOf(), "<html>a router</html>"),
            MockResponse(404, headersOf(), "not here"),
            json("""{"versions":[2],"features":["uploads"]}"""),
            MockResponse(302, headersOf("Location", "https://elsewhere.example/")),
            discovery, MockResponse(429, headersOf("Retry-After", "30"), """{"error":"wait","code":"too_many_attempts"}"""),
            discovery, json("""{"error":"this account has 50 devices","code":"too_many_devices"}""", 409),
        )
        val login: suspend () -> Unit = { accounts.logIn(address, "lee", "x") }
        refused<LoginProblem.NotFotela>(login)
        refused<LoginProblem.NotFotela>(login)
        refused<LoginProblem.OtherVersion>(login)
        assertEquals("https://elsewhere.example/", refused<LoginProblem.Redirected>(login).to)
        assertEquals(30L, refused<LoginProblem.TooManyTries>(login).waitSeconds)
        assertEquals("this account has 50 devices", refused<LoginProblem.Refused>(login).error)

        val nobody = ServerSocket(0).use { it.localPort }
        refused<LoginProblem.NoAnswer> { accounts.logIn("http://127.0.0.1:$nobody", "lee", "x") }
        assertNull(store.account)
    }

    @Test
    fun `a login given up halfway is taken back`() = runBlocking {
        val address = answers(discovery, device, MockResponse.Builder().headersDelay(1, java.util.concurrent.TimeUnit.MINUTES).build(), MockResponse(204))
        val login = async(kotlinx.coroutines.Dispatchers.IO) { accounts.logIn(address, "lee", "x") }
        repeat(3) { fake.takeRequest() }
        login.cancelAndJoin()
        assertTrue(login.isCancelled)
        assertEquals("DELETE", fake.takeRequest().method)
        assertNull(store.account)
        assertFalse(File(folder.root, "log.jsonl").exists())
    }

    @Test
    fun `each login and library on each server has a record of its own, and gets it back`() {
        val log = eventLogs(File(folder.root, "logs")) { store.account }
        val file = PhoneFile("1", "1", "one.jpg", java.time.Instant.EPOCH, "Camera")
        val lee = Account("https://one.example/", "lee", "D1", "family", "Family")
        store.account = lee
        log.add("app", EventKind.SENT, file, outcome = "imported", isFinal = true)
        assertFalse(log.ledger().wanted(file.key))
        // Another server, another login, and another library chosen to send to: all still want it.
        for (other in listOf(lee.copy(server = "https://two.example/"), lee.copy(login = "kim"), lee.copy(library = "other", libraryName = "Other"))) {
            store.account = other
            assertTrue(log.ledger().wanted(file.key))
        }
        // Logged out and in again (another device), or the first library chosen again.
        for (again in listOf(lee.copy(deviceId = "D2"), lee.copy(libraryName = "Family renamed"))) {
            store.account = again
            assertFalse(log.ledger().wanted(file.key))
        }
    }
}
