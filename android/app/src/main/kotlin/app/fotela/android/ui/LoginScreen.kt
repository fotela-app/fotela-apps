package app.fotela.android.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.account.LoginProblem
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Session
import javax.net.ssl.SSLException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val HTTPS = "https://"

/**
 * What is typed, the problem and the running login. It outlives the activity, so that turning the
 * phone neither loses the fields nor sends twice. Nothing here is saved with the instance state.
 */
internal class LoginModel(private val session: Session, val again: Boolean) : ViewModel() {
    var address by mutableStateOf(HTTPS)
        private set
    var login by mutableStateOf("")
        private set
    var password by mutableStateOf("")
        private set
    var problem by mutableStateOf<LoginProblem?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var finished by mutableStateOf(false)
        private set

    private var running: Job? = null

    val ready get() = password.isNotEmpty() && (again || (address != HTTPS && address.isNotBlank() && login.isNotBlank()))

    fun typeAddress(text: String) { address = text; problem = null }
    fun typeLogin(text: String) { login = text; problem = null }
    fun typePassword(text: String) { password = text; problem = null }

    fun submit() {
        if (busy || !ready) return
        busy = true
        problem = null
        running = viewModelScope.launch {
            try {
                if (again) session.logInAgain(password) else session.logIn(address, login, password)
                password = ""
                finished = true
            } catch (e: LoginProblem) {
                problem = e
            } finally {
                busy = false
            }
        }
    }

    fun cancel() { running?.cancel() }
}

/** Logging this phone in to a server for the first time. */
@Composable
fun LoginScreen(onClose: () -> Unit, onDone: () -> Unit) = Login(again = false, onClose, onDone)

/** Logging in again with the password only, after the server stopped accepting this phone. */
@Composable
fun LoginAgainScreen(onClose: () -> Unit, onDone: () -> Unit) = Login(again = true, onClose, onDone)

@Composable
private fun Login(again: Boolean, onClose: () -> Unit, onDone: () -> Unit) {
    val session = LocalContext.current.app.session
    val model = viewModel(key = if (again) "login-again" else "login") { LoginModel(session, again) }
    LaunchedEffect(model.finished) { if (model.finished) onDone() }
    Page(title = "", onClose = { model.cancel(); onClose() }) { LoginPage(model) }
}

@Composable
private fun LoginPage(model: LoginModel) {
    val who by LocalContext.current.app.session.who.collectAsState()
    // The page scrolls, so the note at its foot needs the height of the window to sit at the foot.
    val insets = WindowInsets.systemBars.asPaddingValues()
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val room = window - insets.calculateTopPadding() - insets.calculateBottomPadding() - TOP_BAR

    Column(
        Modifier.imePadding().heightIn(min = room).padding(horizontal = 24.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Mark()
            Text(
                stringResource(if (model.again) R.string.log_in_again else R.string.set_up_sync),
                style = MaterialTheme.typography.headlineLarge,
            )
            val account = who?.account
            val lead = if (model.again) {
                stringResource(R.string.log_in_again_lead, account?.login.orEmpty(), account?.server?.let { it.toUri().host }.orEmpty())
            } else {
                stringResource(R.string.set_up_sync_lead)
            }
            Text(lead, color = colours.muted, style = MaterialTheme.typography.bodyLarge)
            if (!model.again) {
                Field(model.address, model::typeAddress, R.string.login_server_address, null, KeyboardType.Uri, ImeAction.Next)
                Field(model.login, model::typeLogin, R.string.login_name, ContentType.Username, KeyboardType.Text, ImeAction.Next)
            }
            Field(model.password, model::typePassword, R.string.login_password, ContentType.Password, KeyboardType.Password, ImeAction.Done, secret = true, onDone = model::submit)
            if (!model.again) Text(stringResource(R.string.login_key_note), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
            model.problem?.let {
                val seen = remember { BringIntoViewRequester() }
                // The keyboard would cover the answer to what was just sent.
                val keyboard = LocalSoftwareKeyboardController.current
                LaunchedEffect(it) {
                    keyboard?.hide()
                    seen.bringIntoView()
                }
                Text(
                    it.sentence(),
                    Modifier.bringIntoViewRequester(seen).semantics { liveRegion = LiveRegionMode.Polite },
                    color = colours.danger, style = MaterialTheme.typography.bodyMedium,
                )
            }
            Button(
                model::submit,
                Modifier.align(Alignment.End).widthIn(min = 120.dp).heightIn(min = 48.dp),
                enabled = model.ready && !model.busy,
            ) { Text(stringResource(if (model.busy) R.string.login_busy else R.string.login_button)) }
        }
        if (!model.again) {
            Text(
                stringResource(R.string.talks_to_one_server),
                Modifier.fillMaxWidth().padding(top = 24.dp),
                color = colours.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private val TOP_BAR = 64.dp

/** The app's mark. White in the dark too: its colours are drawn for white. */
@Composable
internal fun Mark() = Box(
    Modifier.size(64.dp).shadow(2.dp, CircleShape).clip(CircleShape).background(Color.White),
    contentAlignment = Alignment.Center,
) {
    // The drawable has a wide empty margin: at 108 dp the mark itself is about 34 dp across.
    Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, Modifier.requiredSize(108.dp))
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: Int,
    content: ContentType?,
    keyboard: KeyboardType,
    ime: ImeAction,
    secret: Boolean = false,
    onDone: () -> Unit = {},
) = OutlinedTextField(
    value, onChange,
    Modifier.fillMaxWidth().semantics { content?.let { contentType = it } },
    label = { Text(stringResource(label)) },
    singleLine = true,
    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = keyboard, imeAction = ime),
    keyboardActions = KeyboardActions(onDone = { onDone() }),
)

@Composable
private fun LoginProblem.sentence(): String = when (this) {
    is LoginProblem.Address -> stringResource(R.string.problem_address, why.trim().trimEnd('.').let { if (it.startsWith("http")) it else it.replaceFirstChar(Char::uppercaseChar) })
    is LoginProblem.NoAnswer ->
        if (cause is SSLException) stringResource(R.string.problem_certificate) else stringResource(R.string.problem_no_answer)
    is LoginProblem.NotFotela -> stringResource(R.string.problem_not_fotela)
    is LoginProblem.OtherVersion -> stringResource(R.string.problem_other_version)
    is LoginProblem.Redirected -> if (to != null) stringResource(R.string.problem_redirected_to, to!!) else stringResource(R.string.problem_redirected)
    is LoginProblem.WrongLogin -> stringResource(R.string.problem_wrong_login)
    is LoginProblem.TooManyTries ->
        waitSeconds?.let { pluralStringResource(R.plurals.problem_too_many_tries_wait, it.toInt(), it.toInt()) }
            ?: stringResource(R.string.problem_too_many_tries)
    is LoginProblem.CodeDoesNotWork -> stringResource(R.string.problem_code_does_not_work)
    is LoginProblem.TooManyDevices -> stringResource(R.string.problem_too_many_devices)
    is LoginProblem.NoAccount -> stringResource(R.string.problem_no_account)
    is LoginProblem.OtherServer -> stringResource(R.string.problem_other_server, there, here)
    is LoginProblem.OtherAccount -> stringResource(R.string.problem_other_account, whose, login)
    is LoginProblem.NoLibrary -> if (name == null) stringResource(R.string.problem_no_library) else stringResource(R.string.problem_no_library_named, name!!)
    is LoginProblem.PhoneCannotKeepIt -> stringResource(R.string.problem_phone_cannot_keep_it)
    is LoginProblem.Refused -> error
}
