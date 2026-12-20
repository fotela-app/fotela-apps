package app.fotela.account

import app.fotela.server.RedirectException
import app.fotela.server.Server
import app.fotela.server.ServerException
import app.fotela.sync.EventLog
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import uniffi.fotela_app_core.CoreException
import uniffi.fotela_app_core.EventKind
import uniffi.fotela_app_core.LibraryInfo
import uniffi.fotela_app_core.deviceLoginBody
import uniffi.fotela_app_core.devicePath
import uniffi.fotela_app_core.devicesPath
import uniffi.fotela_app_core.discoveryPath
import uniffi.fotela_app_core.librariesPath
import uniffi.fotela_app_core.readDeviceLogin
import uniffi.fotela_app_core.readLibraries
import uniffi.fotela_app_core.serverTakesUploads

/** Who is logged in on this phone, and where its photos go. */
data class Account(
    val server: String,
    val login: String,
    /** This phone, as the server knows it. */
    val deviceId: String,
    /** The slug of the library the phone's photos go to. */
    val library: String,
    val libraryName: String,
)

/** Where the phone keeps its account and token. */
interface AccountStore {
    val account: Account?

    /** Null when logged out, and also when the phone lost it: the account is then still there. */
    val token: String?

    /** Throws an [IOException] when this phone cannot keep a token. */
    fun check()

    /** Keeps both or neither. */
    fun save(account: Account, token: String)

    /** Forgets the account, the token and every choice about sync. */
    fun remove()
}

/** Why a login did not happen. The screen has a sentence for each. */
sealed class LoginProblem(cause: Throwable? = null) : IOException(cause?.message, cause) {
    /** Not an address, or plain `http` outside the person's own network. [why] is the core's sentence. */
    class Address(val why: String) : LoginProblem()

    class NoAnswer(cause: IOException) : LoginProblem(cause)

    /** Something answers there, but not a fotela server. */
    class NotFotela(cause: Throwable) : LoginProblem(cause)

    /** A fotela server that this app cannot send photos to. */
    class OtherVersion : LoginProblem()

    class Redirected(val to: String?) : LoginProblem()

    class WrongLogin : LoginProblem()

    class TooManyTries(val waitSeconds: Long?) : LoginProblem()

    /** Logged in, but there is no library to send to: none at all, or no longer the one called [name]. */
    class NoLibrary(val name: String?) : LoginProblem()

    class PhoneCannotKeepIt(cause: IOException) : LoginProblem(cause)

    /** Any other answer. [error] is the server's sentence. */
    class Refused(val error: String) : LoginProblem()
}

/** Logging this phone in and out. A login is a device on the server, with a token of its own. */
class Accounts(
    private val store: AccountStore,
    private val log: EventLog,
    private val deviceName: String,
    private val connect: (String) -> Server = { Server.at(it) },
) {
    /** The server as this phone is logged in to it; null when it is not. */
    fun server(): Server? {
        val account = store.account ?: return null
        return connect(account.server).withToken(store.token ?: return null)
    }

    suspend fun logIn(address: String, login: String, password: String): Account {
        val name = login.trim()
        return logIn(address, name, password, "logged in as $name", null) { it.firstOrNull(::takesPhotos) }
    }

    /**
     * A new token for the same server, login and library. What was chosen, what is waiting and the
     * event log stay, so what was taken in the meantime is still sent.
     */
    suspend fun logInAgain(password: String): Account {
        val old = checkNotNull(store.account) { "nobody was logged in" }
        val new = logIn(old.server, old.login, password, "logged in again as ${old.login}", old.libraryName) { all ->
            all.firstOrNull { it.slug == old.library && takesPhotos(it) }
        }
        // Most likely the server has dropped the old device already; if not, it goes now.
        server()?.let { drop(it, old.deviceId) }
        return new
    }

    /** Logs out here whether or not the server can be told. */
    suspend fun logOut() {
        val account = store.account ?: return
        server()?.let { drop(it, account.deviceId) }
        withContext(NonCancellable + Dispatchers.IO) {
            log.add("app", EventKind.NOTE, "logged out")
            store.remove()
        }
    }

    private fun takesPhotos(library: LibraryInfo) = library.uploads && library.level != "reader"

    private suspend fun logIn(
        address: String,
        login: String,
        password: String,
        line: String,
        libraryName: String?,
        choose: (List<LibraryInfo>) -> LibraryInfo?,
    ): Account = try {
        // Before anything else: a failure after the login would leave a device on the server.
        withContext(Dispatchers.IO) {
            try {
                store.check()
            } catch (e: IOException) {
                throw LoginProblem.PhoneCannotKeepIt(e)
            }
        }
        val server = try {
            connect(address.trim())
        } catch (e: CoreException.Invalid) {
            throw LoginProblem.Address(e.reason)
        } catch (e: IllegalArgumentException) {
            throw LoginProblem.Address(e.message ?: "not an address")
        }
        discover(server)
        val device = readDeviceLogin(server.post(devicesPath(), deviceLoginBody(login, password, deviceName)))
        val loggedIn = server.withToken(device.token)
        var kept = false
        try {
            val library = choose(readLibraries(loggedIn.get(librariesPath()))) ?: throw LoginProblem.NoLibrary(libraryName)
            val account = Account(server.base.toString(), login, device.deviceId, library.slug, library.name)
            withContext(NonCancellable + Dispatchers.IO) {
                try {
                    store.save(account, device.token)
                } catch (e: IOException) {
                    throw LoginProblem.PhoneCannotKeepIt(e)
                }
                kept = true
                log.add("app", EventKind.LOGGED_IN, "$line, library ${library.slug}")
            }
            account
        } finally {
            // Also when the person closed the screen meanwhile.
            if (!kept) drop(loggedIn, device.deviceId)
        }
    } catch (e: LoginProblem) {
        throw e
    } catch (e: RedirectException) {
        throw LoginProblem.Redirected(e.location)
    } catch (e: ServerException) {
        throw when (e.code) {
            "wrong_login" -> LoginProblem.WrongLogin()
            "too_many_attempts" -> LoginProblem.TooManyTries(e.retryAfterSeconds)
            else -> LoginProblem.Refused(e.error ?: e.message.orEmpty())
        }
    } catch (e: CoreException) {
        throw LoginProblem.NotFotela(e)
    } catch (e: IOException) {
        throw LoginProblem.NoAnswer(e)
    }

    private suspend fun discover(server: Server) {
        val answer = try {
            server.get(discoveryPath())
        } catch (e: ServerException) {
            // A fotela server answers this to anyone, with a code when it does refuse.
            throw if (e.code == null) LoginProblem.NotFotela(e) else e
        }
        if (!serverTakesUploads(answer)) throw LoginProblem.OtherVersion()
    }

    private suspend fun drop(server: Server, device: String) {
        withContext(NonCancellable) {
            withTimeoutOrNull(DROP_WITHIN_MS) { runCatching { server.delete(devicePath(device)) } }
        }
    }

    private companion object {
        const val DROP_WITHIN_MS = 10_000L
    }
}
