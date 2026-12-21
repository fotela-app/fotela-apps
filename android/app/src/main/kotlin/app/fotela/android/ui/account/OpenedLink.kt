package app.fotela.android.ui.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import app.fotela.account.Account
import app.fotela.android.R
import app.fotela.android.ui.Note
import uniffi.fotela_app_core.AddPhoneLink
import uniffi.fotela_app_core.FotelaLink
import uniffi.fotela_app_core.SignInLink
import uniffi.fotela_app_core.readFotelaLink
import uniffi.fotela_app_core.serverName

/**
 * What the link was that the app was opened with. Its code signs a browser or this phone in, so it
 * lives in memory only: after Android ended the app it is gone, and the page shows a new one.
 */
class OpenedLink : ViewModel() {
    class Browser(val number: Int, val link: SignInLink)

    /** Why a link did nothing. */
    sealed interface Refusal {
        data object NotOurs : Refusal
        class LoggedInAlready(val account: Account) : Refusal
    }

    /** The browser to sign in. */
    var browser by mutableStateOf<Browser?>(null)
        private set

    /** This phone is to be logged in. */
    var phone by mutableStateOf<AddPhoneLink?>(null)
        private set
    var refusal by mutableStateOf<Refusal?>(null)
        private set
    private var count = 0

    fun open(text: String) {
        close()
        when (val link = readFotelaLink(text)) {
            is FotelaLink.SignIn -> browser = Browser(++count, link.link)
            is FotelaLink.Phone -> phone = link.link
            FotelaLink.Other -> refusal = Refusal.NotOurs
        }
    }

    fun refuse(why: Refusal) {
        close()
        refusal = why
    }

    fun close() {
        browser = null
        phone = null
        refusal = null
    }
}

/** Says why a link did nothing. */
@Composable
fun OpenedLink.Told() {
    when (val why = refusal) {
        null -> Unit
        OpenedLink.Refusal.NotOurs -> Note(stringResource(R.string.link_not_ours), stringResource(R.string.link_not_ours_detail), ::close)
        is OpenedLink.Refusal.LoggedInAlready -> Note(
            stringResource(R.string.link_already), stringResource(R.string.link_already_detail, why.account.login, serverName(why.account.server)), ::close,
        )
    }
}
