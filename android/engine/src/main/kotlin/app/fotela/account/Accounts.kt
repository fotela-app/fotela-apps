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
import uniffi.fotela_app_core.AddPhoneLink
import uniffi.fotela_app_core.CoreException
import uniffi.fotela_app_core.DeviceCodeFailure
import uniffi.fotela_app_core.DeviceLogin
import uniffi.fotela_app_core.EventKind
import uniffi.fotela_app_core.LibraryInfo
import uniffi.fotela_app_core.deviceCodeBody
import uniffi.fotela_app_core.deviceCodeFailure
import uniffi.fotela_app_core.deviceLoginBody
import uniffi.fotela_app_core.devicePath
import uniffi.fotela_app_core.devicesPath
import uniffi.fotela_app_core.discoveryPath
import uniffi.fotela_app_core.librariesPath
import uniffi.fotela_app_core.readDeviceLogin
import uniffi.fotela_app_core.readLibraries
import uniffi.fotela_app_core.readSignInService
import uniffi.fotela_app_core.sameAccount
import uniffi.fotela_app_core.sameServer
import uniffi.fotela_app_core.serverName
import uniffi.fotela_app_core.serverTakesUploads
import uniffi.fotela_app_core.sessionPath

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

    /**
     * [service] is the sign-in service of the server, where there is one. Who it signs in has no
     * password here, and the server's answer to theirs is the same as to a wrong one.
     */
    class WrongLogin(val service: String? = null) : LoginProblem()

    class TooManyTries(val waitSeconds: Long?) : LoginProblem()

    /** The code is unknown, used, cancelled or too old: the page has to make a new one. */
    class CodeDoesNotWork : LoginProblem()

    /** The account has as many devices as it may. The code is used up all the same. */
    class TooManyDevices : LoginProblem()

    /** The server has no accounts at all. */
    class NoAccount : LoginProblem()

    /** To log in again, a code of the server at [there], and this phone's is [here]. Nothing was sent. */
    class OtherServer(val there: String, val here: String) : LoginProblem()

    /** To log in again, a code of someone else, [whose]. The phone is still logged in as it was, [login]. */
    class OtherAccount(val whose: String, val login: String) : LoginProblem()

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
        return logIn(address, null, { name }) { it.withPassword(name, password) }
    }

    /** With the code in [link], which this uses up. Ask the person first: nothing was sent to that server yet. */
    suspend fun logIn(link: AddPhoneLink): Account = logIn(link.origin, null, { it.account.login }) { it.withCode(link.code) }

    /**
     * A new token for the same server, login and library. What was chosen, what is waiting and the
     * event log stay, so what was taken in the meantime is still sent.
     */
    suspend fun logInAgain(password: String): Account = again { withPassword(it.login, password) }

    /** The same with a code, which has to be of the same server and account: anyone's can be shown to the camera. */
    suspend fun logInAgain(link: AddPhoneLink): Account {
        check(link, again = true)
        return again(byCode = true) { withCode(link.code) }
    }

    /**
     * What is wrong with a scanned or opened [link] before the person is asked about it, thrown as a
     * [LoginProblem]: an address the app may not use, or [again], another server. Sends nothing.
     */
    fun check(link: AddPhoneLink, again: Boolean) {
        serverAt(link.origin)
        val here = store.account?.server
        if (again && here != null && !sameServer(link.origin, here)) throw LoginProblem.OtherServer(link.serverName, serverName(here))
    }

    private suspend fun again(byCode: Boolean = false, trade: suspend Server.(Account) -> DeviceLogin): Account {
        val old = checkNotNull(store.account) { "nobody was logged in" }
        // The address and the login name stay as they were kept, and not as a code has them: with the
        // library they name the event log, which has what is waiting.
        val new = logIn(old.server, old, { device ->
            val answered = device.account
            if (byCode && !sameAccount(answered, old.login)) throw LoginProblem.OtherAccount(answered.name ?: answered.login, old.login)
            old.login
        }) { it.trade(old) }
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

    private fun serverAt(address: String): Server = try {
        connect(address.trim())
    } catch (e: CoreException.Invalid) {
        throw LoginProblem.Address(e.reason)
    } catch (e: IllegalArgumentException) {
        throw LoginProblem.Address(e.message ?: "not an address")
    }

    private suspend fun Server.withPassword(login: String, password: String): DeviceLogin = readDeviceLogin(
        try {
            post(devicesPath(), deviceLoginBody(login, password, deviceName))
        } catch (e: ServerException) {
            throw if (e.code == "wrong_login") LoginProblem.WrongLogin(signInService()) else e
        },
    )

    /** Null also when the server does not say: the login was refused either way. */
    private suspend fun Server.signInService(): String? = try {
        readSignInService(get(sessionPath()))
    } catch (_: IOException) {
        null
    } catch (_: CoreException) {
        null
    }

    private suspend fun Server.withCode(code: String): DeviceLogin = readDeviceLogin(
        try {
            post(devicesPath(), deviceCodeBody(code, deviceName))
        } catch (e: ServerException) {
            throw when (val why = deviceCodeFailure(e.status.toUShort(), e.code, e.retryAfterSeconds)) {
                DeviceCodeFailure.CodeDoesNotWork -> LoginProblem.CodeDoesNotWork()
                DeviceCodeFailure.TooManyDevices -> LoginProblem.TooManyDevices()
                DeviceCodeFailure.NoAccount -> LoginProblem.NoAccount()
                is DeviceCodeFailure.Wait -> LoginProblem.TooManyTries(why.seconds)
                DeviceCodeFailure.Other -> e
            }
        },
    )

    /**
     * [old] is the account to log in again; without one the phone gets an account and a library.
     * [login] is the name to keep, and may refuse the account that answered.
     */
    private suspend fun logIn(
        address: String,
        old: Account?,
        login: (DeviceLogin) -> String,
        trade: suspend (Server) -> DeviceLogin,
    ): Account = try {
        // Before anything else: a failure after the login would leave a device on the server.
        withContext(Dispatchers.IO) {
            try {
                store.check()
            } catch (e: IOException) {
                throw LoginProblem.PhoneCannotKeepIt(e)
            }
        }
        val server = serverAt(address)
        discover(server)
        val device = trade(server)
        val loggedIn = server.withToken(device.token)
        var kept = false
        try {
            val name = login(device)
            val library = readLibraries(loggedIn.get(librariesPath())).firstOrNull { takesPhotos(it) && (old == null || it.slug == old.library) }
                ?: throw LoginProblem.NoLibrary(old?.libraryName)
            val account = Account(server.base.toString(), name, device.deviceId, library.slug, library.name)
            withContext(NonCancellable + Dispatchers.IO) {
                try {
                    store.save(account, device.token)
                } catch (e: IOException) {
                    throw LoginProblem.PhoneCannotKeepIt(e)
                }
                kept = true
                log.add("app", EventKind.LOGGED_IN, "logged in ${if (old == null) "" else "again "}as ${account.login}, library ${library.slug}")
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
