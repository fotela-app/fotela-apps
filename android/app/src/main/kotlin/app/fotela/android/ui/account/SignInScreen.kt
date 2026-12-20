package app.fotela.android.ui.account

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.text.htmlEncode
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.ui.Icons
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.photos.Explain
import app.fotela.library.LibraryClient
import app.fotela.library.answerSignIn
import app.fotela.library.lookAtSignIn
import app.fotela.server.ServerException
import java.io.IOException
import java.util.Date
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import uniffi.fotela_app_core.CoreException
import uniffi.fotela_app_core.SignInAsking
import uniffi.fotela_app_core.SignInLink
import uniffi.fotela_app_core.readSignInLink
import uniffi.fotela_app_core.sameServer

/**
 * The sign-in link the app was opened with. Its code signs a browser in, so it lives in memory only:
 * after Android ended the app it is gone, and the browser shows a new one.
 */
class OpenedLink : ViewModel() {
    class Opened(val number: Int, val text: String)

    var opened by mutableStateOf<Opened?>(null)
        private set
    private var count = 0

    fun open(text: String) {
        opened = Opened(++count, text)
    }

    fun close() {
        opened = null
    }
}

/** Whom a browser would be signed in as. */
sealed interface Signer {
    /** Nobody is logged in on this phone. */
    data object Nobody : Signer

    /** The server no longer knows this phone, so it cannot speak for anybody. */
    data object NeedsLogin : Signer
    class Person(val client: LibraryClient, val login: String) : Signer
}

/** Where a sign-in stands. It outlives the activity, so turning the phone answers nothing twice. */
internal class SignInModel(link: String) : ViewModel() {
    sealed interface Phase {
        data object Looking : Phase
        class Asking(val what: SignInAsking) : Phase
        data object Sending : Phase
        data object SignedIn : Phase

        /** [late]: the browser had given up before. */
        class Refused(val late: Boolean) : Phase
        data object WrongNumber : Phase
        data object Ended : Phase
        class OtherServer(val there: String, val here: String) : Phase
        data object NotALink : Phase

        /** [again]: nothing was asked for yet, so it may be tried again. */
        class Failed(val problem: IOException, val again: Boolean) : Phase
    }

    private val link: SignInLink? = try {
        readSignInLink(link)
    } catch (_: CoreException) {
        null
    }
    var phase by mutableStateOf(if (this.link == null) Phase.NotALink else Phase.Looking)
        private set

    /** What came of the screen lock, when it was not the owner. */
    var notOwner by mutableStateOf<Owner?>(null)
        private set
    private var looked = false
    private var chosen: UInt? = null

    fun look(client: LibraryClient, again: Boolean = false) {
        val link = link ?: return
        if (looked && !again) return
        looked = true
        phase = Phase.Looking
        viewModelScope.launch {
            phase = try {
                Phase.Asking(client.lookAtSignIn(link.code))
            } catch (e: IOException) {
                val here = client.server.base
                when {
                    !ended(e) -> Phase.Failed(e, again = true)
                    sameServer(link.origin, here.toString()) -> Phase.Ended
                    else -> Phase.OtherServer(link.origin.toHttpUrlOrNull()?.host ?: link.origin, here.host)
                }
            }
        }
    }

    fun choose(number: UInt) {
        chosen = number
        notOwner = null
    }

    fun owner(client: LibraryClient, answer: Owner) {
        // Gone when Android ended the app behind its lock screen: then nothing was chosen here.
        val number = chosen ?: return
        chosen = null
        if (answer == Owner.Proved) answer(client, number) else notOwner = answer
    }

    fun refuse(client: LibraryClient) = answer(client, null)

    private fun answer(client: LibraryClient, number: UInt?) {
        val link = link ?: return
        if (phase !is Phase.Asking) return
        phase = Phase.Sending
        viewModelScope.launch {
            phase = try {
                client.answerSignIn(link.code, number)
                if (number == null) Phase.Refused(late = false) else Phase.SignedIn
            } catch (e: IOException) {
                when {
                    e is ServerException && e.status == 403 && e.code == "wrong_number" -> Phase.WrongNumber
                    ended(e) -> if (number == null) Phase.Refused(late = true) else Phase.Ended
                    else -> Phase.Failed(e, again = false)
                }
            }
        }
    }

    private fun ended(e: IOException) = e is ServerException && e.status == 404
}

/**
 * A browser asks this phone to sign it in: which browser, from where, and which of three numbers it
 * shows. The screen lock comes before the number is sent.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignInScreen(
    opened: OpenedLink.Opened,
    /** Null until it is known. */
    signer: Signer?,
    onClose: () -> Unit,
    ownerCheck: OwnerCheck = ScreenLock,
) = Scaffold(
    containerColor = colours.bg,
    topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.sign_in_title), Modifier.semantics { heading() }) },
            navigationIcon = { IconButton(onClose) { Icon(Icons.Close, stringResource(R.string.close)) } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
        )
    },
) { inner ->
    // By its number and not by the link: a key is easily written down.
    val model = viewModel(key = "sign-in/${opened.number}") { SignInModel(opened.text) }
    Box(Modifier.padding(inner).fillMaxSize()) {
        when {
            model.phase == SignInModel.Phase.NotALink -> Ended(R.string.sign_in_no_link, R.string.sign_in_no_link_detail, onClose)
            signer == null -> Waiting()
            signer == Signer.Nobody -> Ended(R.string.no_server_yet, R.string.sign_in_nobody, onClose)
            signer == Signer.NeedsLogin -> Ended(R.string.sign_in_not_now, R.string.server_log_in_again, onClose)
            signer is Signer.Person -> {
                LaunchedEffect(model, signer.client) { model.look(signer.client) }
                Standing(model, signer, onClose, ownerCheck)
            }
        }
    }
}

@Composable
private fun Standing(model: SignInModel, signer: Signer.Person, onClose: () -> Unit, ownerCheck: OwnerCheck) {
    // Before the phases, so that it is there when Android's lock screen comes back.
    val check = ownerCheck { model.owner(signer.client, it) }
    when (val phase = model.phase) {
        SignInModel.Phase.Looking, SignInModel.Phase.Sending -> Waiting()
        is SignInModel.Phase.Asking -> {
            val title = stringResource(R.string.sign_in_lock_title)
            Question(
                phase.what, signer.login, ownerText(model.notOwner),
                onNumber = { model.choose(it); check(title) }, onNotMe = { model.refuse(signer.client) },
            )
        }
        SignInModel.Phase.SignedIn -> Ended(R.string.sign_in_done, R.string.sign_in_done_detail, onClose, R.string.sign_in_finish)
        is SignInModel.Phase.Refused ->
            Ended(R.string.sign_in_refused, if (phase.late) R.string.sign_in_refused_late else R.string.sign_in_refused_detail, onClose, R.string.sign_in_finish)
        SignInModel.Phase.WrongNumber -> Ended(R.string.sign_in_wrong_number, R.string.sign_in_start_again, onClose)
        SignInModel.Phase.Ended -> Ended(R.string.sign_in_ended, R.string.sign_in_start_again, onClose)
        SignInModel.Phase.NotALink -> Unit
        is SignInModel.Phase.OtherServer ->
            Ended(stringResource(R.string.sign_in_other_server), stringResource(R.string.sign_in_other_server_detail, phase.there, phase.here), onClose)
        is SignInModel.Phase.Failed -> if (phase.again) {
            Explain(stringResource(R.string.sign_in_not_now), failureText(phase.problem), Icons.NoNetwork) {
                FilledTonalButton({ model.look(signer.client, again = true) }) { Text(stringResource(R.string.try_again)) }
            }
        } else {
            Ended(stringResource(R.string.sign_in_not_now), failureText(phase.problem), onClose)
        }
    }
}

@Composable
private fun Question(asking: SignInAsking, login: String, notOwner: String?, onNumber: (UInt) -> Unit, onNotMe: () -> Unit) = Column(Modifier.fillMaxSize()) {
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(56.dp).background(colours.tint, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Server, contentDescription = null, tint = colours.tintInk)
        }
        val time = DateFormat.getTimeFormat(LocalContext.current).format(Date(asking.started * 1000))
        // The browser says itself what it is called, so nothing in it may be read as markup.
        Text(
            AnnotatedString.fromHtml(stringResource(R.string.sign_in_question, asking.browser.htmlEncode(), asking.address.htmlEncode(), login.htmlEncode(), time.htmlEncode())),
            color = colours.ink, style = MaterialTheme.typography.titleLarge,
        )
        Text(stringResource(R.string.sign_in_only_you), color = colours.muted, style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.sign_in_which_number), Modifier.padding(top = 16.dp).semantics { heading() },
            color = colours.ink, style = MaterialTheme.typography.titleMedium,
        )
        // Three do not fit beside each other in large text.
        if (LocalDensity.current.fontScale > 1.5f) {
            for (number in asking.choices) Number(number, Modifier.fillMaxWidth(), onNumber)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { for (number in asking.choices) Number(number, Modifier.weight(1f), onNumber) }
        }
        if (notOwner != null) {
            Text(
                notOwner, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colours.danger, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    OutlinedButton(onNotMe, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp).heightIn(min = 48.dp)) {
        Text(stringResource(R.string.sign_in_not_me))
    }
}

@Composable
private fun Number(number: UInt, modifier: Modifier, onNumber: (UInt) -> Unit) {
    val name = stringResource(R.string.sign_in_number, number.toInt())
    FilledTonalButton({ onNumber(number) }, modifier.heightIn(min = 88.dp).semantics { contentDescription = name }, shape = RoundedCornerShape(20.dp)) {
        Text(number.toString(), fontSize = 36.sp, fontWeight = FontWeight.Normal)
    }
}

@Composable
private fun Waiting() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(36.dp)) }

@Composable
private fun Ended(title: Int, detail: Int, onClose: () -> Unit, button: Int = R.string.close) =
    Ended(stringResource(title), stringResource(detail), onClose, button)

@Composable
private fun Ended(title: String, detail: String, onClose: () -> Unit, button: Int = R.string.close) =
    Explain(title, detail, if (button == R.string.sign_in_finish) Icons.Check else Icons.Info) {
        FilledTonalButton(onClose) { Text(stringResource(button)) }
    }
