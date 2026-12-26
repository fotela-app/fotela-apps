package app.fotela.android.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.account.Account
import app.fotela.account.LoginProblem
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Session
import app.fotela.android.ui.account.OpenedLink
import app.fotela.android.ui.scan.AndroidCameraCheck
import app.fotela.android.ui.scan.CameraAnswer
import app.fotela.android.ui.scan.CameraCheck
import app.fotela.android.ui.scan.CodeCamera
import app.fotela.android.ui.scan.PhoneCamera
import app.fotela.android.ui.scan.Scanner
import app.fotela.android.ui.scan.WrongCode
import app.fotela.android.ui.scan.mayUseCamera
import app.fotela.android.ui.sync.openAppSettings
import javax.net.ssl.SSLException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.AddPhoneLink
import uniffi.fotela_app_core.FotelaLink
import uniffi.fotela_app_core.readFotelaLink

private const val HTTPS = "https://"

/** A login by code that did not happen, and the [server] it was for. */
internal class CodeProblem(val why: LoginProblem, val server: String)

/**
 * What is typed, a code that was read, the problem and the running login. It outlives the activity,
 * so that turning the phone neither loses the fields nor sends twice. Nothing here is saved with the
 * instance state.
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

    /** The scanner is over the page. */
    var scanning by mutableStateOf(false)
        private set

    /** What the scanner read last, when it logs no phone in. */
    var wrongCode by mutableStateOf<WrongCode?>(null)
        private set

    /** Why there is no scanner; null when nothing is known against it. */
    var noCamera by mutableStateOf<CameraAnswer?>(null)
        private set

    /** Waits for the person's yes. The code is here and nowhere else, and gone with the answer. */
    var question by mutableStateOf<AddPhoneLink?>(null)
        private set

    /** The server a code is being used at. */
    var usingCodeAt by mutableStateOf<String?>(null)
        private set
    var codeProblem by mutableStateOf<CodeProblem?>(null)
        private set

    private var running: Job? = null
    private var looking: Job? = null

    val ready get() = password.isNotEmpty() && (again || (address != HTTPS && address.isNotBlank() && login.isNotBlank()))

    fun typeAddress(text: String) { address = text; problem = null }
    fun typeLogin(text: String) { login = text; problem = null }
    fun typePassword(text: String) { password = text; problem = null }

    fun submit() {
        if (!ready) return
        run({ problem = it }) {
            if (again) session.logInAgain(password) else session.logIn(address, login, password)
            password = ""
        }
    }

    fun camera(answer: CameraAnswer) {
        noCamera = answer.takeIf { it != CameraAnswer.Allowed }
        if (answer != CameraAnswer.Allowed || busy) return
        codeProblem = null
        wrongCode = null
        scanning = true
    }

    /** It was allowed meanwhile, in Android's settings. */
    fun cameraIsAllowed() { noCamera = null }

    fun closeScanner() {
        looking?.cancel()
        scanning = false
        question = null
    }

    /** What the camera reads. It goes on reading while the person is asked, which changes nothing. */
    fun read(text: String) {
        if (!scanning || question != null || looking?.isActive == true) return
        when (val link = readFotelaLink(text)) {
            is FotelaLink.Phone -> offer(link.link)
            is FotelaLink.SignIn -> wrongCode = WrongCode.SignsIn
            FotelaLink.Other -> wrongCode = WrongCode.Other
        }
    }

    /** Asks the person about a code, scanned or opened, unless it cannot be used anyway. */
    fun offer(link: AddPhoneLink) {
        if (busy) return
        looking?.cancel()
        looking = viewModelScope.launch {
            problem = null
            codeProblem = null
            wrongCode = null
            try {
                session.check(link, again)
                question = link
            } catch (e: LoginProblem) {
                scanning = false
                codeProblem = CodeProblem(e, link.serverName)
            }
        }
    }

    fun useCode() {
        val link = question ?: return
        closeScanner()
        run({ codeProblem = CodeProblem(it, link.serverName) }) {
            usingCodeAt = link.serverName
            if (again) session.logInAgain(link) else session.logIn(link)
        }
    }

    private fun run(onProblem: (LoginProblem) -> Unit, logIn: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        codeProblem = null
        running = viewModelScope.launch {
            try {
                logIn()
                finished = true
            } catch (e: LoginProblem) {
                onProblem(e)
            } finally {
                busy = false
                usingCodeAt = null
            }
        }
    }

    fun cancel() {
        closeScanner()
        running?.cancel()
    }
}

/** Logging this phone in to a server for the first time. A link [opened] for that is asked about at once. */
@Composable
fun LoginScreen(opened: OpenedLink, onClose: () -> Unit, onDone: () -> Unit, cameraCheck: CameraCheck = AndroidCameraCheck, camera: CodeCamera = PhoneCamera) =
    Login(again = false, opened, onClose, onDone, cameraCheck, camera)

/** Logging in again, with a code or the password only, after the server stopped accepting this phone. */
@Composable
fun LoginAgainScreen(opened: OpenedLink, onClose: () -> Unit, onDone: () -> Unit, cameraCheck: CameraCheck = AndroidCameraCheck, camera: CodeCamera = PhoneCamera) =
    Login(again = true, opened, onClose, onDone, cameraCheck, camera)

@Composable
private fun Login(again: Boolean, opened: OpenedLink, onClose: () -> Unit, onDone: () -> Unit, cameraCheck: CameraCheck, camera: CodeCamera) {
    val context = LocalContext.current
    val session = context.app.session
    val who by session.who.collectAsState()
    val model = viewModel(key = if (again) "login-again" else "login") { LoginModel(session, again) }
    LaunchedEffect(model.finished) { if (model.finished) onDone() }
    LaunchedEffect(opened.phone) {
        val link = opened.phone ?: return@LaunchedEffect
        opened.close()
        model.offer(link)
    }
    LifecycleResumeEffect(model) {
        if (mayUseCamera(context)) model.cameraIsAllowed()
        onPauseOrDispose {}
    }
    val scan = cameraCheck(model::camera)
    if (model.scanning) {
        Scanner(model.wrongCode, model::read, model::closeScanner, camera)
    } else {
        Page(title = "", onClose = { model.cancel(); onClose() }) { LoginPage(model, who?.account, scan) }
    }
    model.question?.let {
        Confirm(
            stringResource(R.string.code_question, it.serverName),
            if (again) stringResource(R.string.code_question_again_detail, who?.account?.login.orEmpty()) else stringResource(R.string.code_question_detail),
            stringResource(R.string.login_button), onYes = model::useCode, onNo = model::closeScanner,
        )
    }
}

@Composable
private fun LoginPage(model: LoginModel, account: Account?, onScan: () -> Unit) {
    // The page scrolls, so the note at its foot needs the height of the window to sit at the foot.
    val insets = WindowInsets.systemBars.asPaddingValues()
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val room = window - insets.calculateTopPadding() - insets.calculateBottomPadding() - TOP_BAR

    Column(
        Modifier.imePadding().heightIn(min = room).padding(horizontal = 24.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Mark()
            Text(
                stringResource(if (model.again) R.string.log_in_again else R.string.set_up_sync),
                style = MaterialTheme.typography.headlineLarge,
            )
            val lead = if (model.again) {
                stringResource(R.string.log_in_again_lead, account?.login.orEmpty(), account?.server?.let { it.toUri().host }.orEmpty())
            } else {
                stringResource(R.string.set_up_sync_lead)
            }
            Text(lead, color = colours.muted, style = MaterialTheme.typography.bodyLarge)
            ByCode(model, onScan)
            Text(
                stringResource(if (model.again) R.string.login_or_type_password else R.string.login_or_type),
                Modifier.padding(top = 8.dp), color = colours.muted, style = MaterialTheme.typography.bodyMedium,
            )
            if (!model.again) {
                Field(model.address, model::typeAddress, R.string.login_server_address, null, KeyboardType.Uri, ImeAction.Next)
                Field(model.login, model::typeLogin, R.string.login_name, ContentType.Username, KeyboardType.Text, ImeAction.Next)
            }
            Field(model.password, model::typePassword, R.string.login_password, ContentType.Password, KeyboardType.Password, ImeAction.Done, secret = true, onDone = model::submit)
            model.problem?.let { Problem(it, it.sentence()) }
            FilledTonalButton(
                model::submit,
                Modifier.align(Alignment.End).widthIn(min = 120.dp).heightIn(min = 48.dp),
                enabled = model.ready && !model.busy,
            ) { Text(stringResource(if (model.busy && model.usingCodeAt == null) R.string.login_busy else R.string.login_button)) }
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

/** The way that needs no typing, and what came of it. */
@Composable
private fun ByCode(model: LoginModel, onScan: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Button(onScan, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = !model.busy) {
        Icon(Icons.Scan, contentDescription = null, Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.login_scan), fontSize = 16.sp)
    }
    val server = model.usingCodeAt
    Text(
        if (server == null) stringResource(R.string.login_scan_where) else stringResource(R.string.login_with_code_busy, server),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colours.muted, style = MaterialTheme.typography.bodyMedium,
    )
    model.codeProblem?.let { Problem(it, it.sentence()) }
    val noCamera = when (model.noCamera) {
        CameraAnswer.Refused -> R.string.camera_refused
        CameraAnswer.InSettings -> R.string.camera_in_settings
        CameraAnswer.NoCamera -> R.string.camera_none
        CameraAnswer.Allowed, null -> null
    }
    if (noCamera != null) Problem(noCamera, stringResource(noCamera))
    if (model.noCamera == CameraAnswer.InSettings) {
        val context = LocalContext.current
        FilledTonalButton({ openAppSettings(context) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sync_button_open_settings)) }
    }
}

/** Says [text], and brings it into view when [of] is new. */
@Composable
private fun Problem(of: Any, text: String) {
    val seen = remember { BringIntoViewRequester() }
    // The keyboard would cover the answer to what was just sent.
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(of) {
        keyboard?.hide()
        seen.bringIntoView()
    }
    Text(
        text,
        Modifier.bringIntoViewRequester(seen).semantics { liveRegion = LiveRegionMode.Polite },
        color = colours.danger, style = MaterialTheme.typography.bodyMedium,
    )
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

/** A code gives the address, so what was wrong with it is said by its name. */
@Composable
private fun CodeProblem.sentence(): String =
    if (why is LoginProblem.NoAnswer && why.cause !is SSLException) stringResource(R.string.problem_code_no_answer, server) else why.sentence()

@Composable
private fun LoginProblem.sentence(): String = when (this) {
    is LoginProblem.Address -> stringResource(R.string.problem_address, why.trim().trimEnd('.').let { if (it.startsWith("http")) it else it.replaceFirstChar(Char::uppercaseChar) })
    is LoginProblem.NoAnswer ->
        if (cause is SSLException) stringResource(R.string.problem_certificate) else stringResource(R.string.problem_no_answer)
    is LoginProblem.NotFotela -> stringResource(R.string.problem_not_fotela)
    is LoginProblem.OtherVersion -> stringResource(R.string.problem_other_version)
    is LoginProblem.Redirected -> if (to != null) stringResource(R.string.problem_redirected_to, to!!) else stringResource(R.string.problem_redirected)
    is LoginProblem.WrongLogin ->
        service?.let { stringResource(R.string.problem_wrong_login_service, it) } ?: stringResource(R.string.problem_wrong_login)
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
