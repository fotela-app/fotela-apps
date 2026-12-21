package app.fotela.android.data

import app.fotela.account.Account
import app.fotela.account.Accounts
import app.fotela.server.Server
import app.fotela.sync.EventLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.AddPhoneLink

/** Who is logged in, as every screen sees it. */
data class Who(
    val account: Account?,
    /** Null when logged out, and when the phone lost its token. */
    val server: Server?,
    /** The server, or the phone, no longer has this phone's token: nothing is sent until a new login. */
    val needsLogin: Boolean,
)

/** Logging in and out, and what is known of it, for the whole app. */
class Session(private val accounts: Accounts, private val store: PhoneStore, private val log: EventLog, scope: CoroutineScope) {
    private val state = MutableStateFlow<Who?>(null)

    /** Null until it was read from the phone, a moment after the app starts. */
    val who: StateFlow<Who?> = state

    init {
        scope.launch { read() }
    }

    /** Reads it again: after a login, and when a request was refused for its token. */
    suspend fun read() = withContext(Dispatchers.IO) {
        val account = store.account
        val server = accounts.server()
        state.value = Who(account, server, account != null && (server == null || log.ledger().needsLogin() != null))
    }

    /** The server refused the token in [by]: sync stops and the screens say so, until a new login. */
    suspend fun refused(by: Server, code: String?) {
        val current = withContext(Dispatchers.IO) { store.token }
        // An answer to a question asked before a new login says nothing about that login.
        if (by.token != current) return
        withContext(Dispatchers.IO) { log.refused("app", code) }
        read()
    }

    suspend fun logIn(address: String, login: String, password: String) {
        accounts.logIn(address, login, password)
        read()
    }

    suspend fun logIn(link: AddPhoneLink) {
        accounts.logIn(link)
        read()
    }

    suspend fun logInAgain(password: String) {
        accounts.logInAgain(password)
        read()
    }

    suspend fun logInAgain(link: AddPhoneLink) {
        accounts.logInAgain(link)
        read()
    }

    /** What is wrong with a code before anybody is asked about it, as [Accounts.check]. */
    suspend fun check(link: AddPhoneLink, again: Boolean) = withContext(Dispatchers.IO) { accounts.check(link, again) }

    suspend fun logOut() {
        accounts.logOut()
        read()
    }
}
