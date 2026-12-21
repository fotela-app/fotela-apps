package app.fotela.android.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Asked
import app.fotela.android.ui.Asking
import app.fotela.android.ui.Icons
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.rememberAsking
import app.fotela.library.currentPassword
import app.fotela.library.devices
import app.fotela.library.setNewPassword
import app.fotela.server.ServerException
import java.io.IOException
import uniffi.fotela_app_core.CurrentPasswordFailure
import uniffi.fotela_app_core.checkNewPassword
import uniffi.fotela_app_core.needsCurrentPassword

private const val SET = "set"

/**
 * What is typed, and where the screen lock stands. The passwords are here and nowhere else: not in
 * the saved state, and gone once the new one is set. It outlives the activity, so turning the phone
 * neither loses them nor sends them twice.
 */
internal class PasswordModel : ViewModel() {
    /** Whether the server wants the password there is now, which it does of a phone added by a code. */
    var needsCurrent by mutableStateOf(false)
    var current by mutableStateOf("")
        private set
    var new by mutableStateOf("")
        private set
    var again by mutableStateOf("")
        private set
    var done by mutableStateOf(false)
        private set

    /** What came of the screen lock, when it was not the owner. */
    var notOwner by mutableStateOf<Owner?>(null)
        private set
    private var asked = false

    fun typeCurrent(text: String) { current = text }
    fun typeNew(text: String) { new = text }
    fun typeAgain(text: String) { again = text }

    fun askOwner() {
        asked = true
        notOwner = null
    }

    fun owner(answer: Owner, send: (new: String, current: String?) -> Unit) {
        // Gone when Android ended the app behind its lock screen: then nothing was asked here.
        if (!asked) return
        asked = false
        if (answer == Owner.Proved) send(new, current.takeIf { needsCurrent }) else notOwner = answer
    }

    fun finish() {
        current = ""
        new = ""
        again = ""
        done = true
    }
}

/**
 * A new password. A phone that logged in with the password sets it without the one before, for who
 * forgot it; any other asks for that one too. The screen lock comes before it is sent.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewPasswordScreen(account: ServerAccount, login: String, thisDevice: String, onDone: () -> Unit, ownerCheck: OwnerCheck = ScreenLock) = Scaffold(
    containerColor = colours.bg,
    topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.own_password_title), Modifier.semantics { heading() }) },
            navigationIcon = { IconButton(onDone) { Icon(Icons.Back, stringResource(R.string.back)) } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
        )
    },
) { inner ->
    val model = viewModel { PasswordModel() }
    val asking = rememberAsking("new-password")
    asking.Asked(SET, model::finish)
    LaunchedEffect(account.client, thisDevice) {
        try {
            if (needsCurrentPassword(account.client.devices(), thisDevice)) model.needsCurrent = true
        } catch (_: IOException) {
            // The server then says it when the new password comes without the current one.
        }
    }
    val refused = asking.problemOf(SET)?.currentPassword()
    LaunchedEffect(refused) { if (refused == CurrentPasswordFailure.CurrentNeeded) model.needsCurrent = true }
    // Before the phases, so that it is there when Android's lock screen comes back.
    val check = ownerCheck { answer ->
        model.owner(answer) { new, current -> asking.ask(SET) { account.change { it.setNewPassword(new, current) } } }
    }
    Box(Modifier.padding(inner).fillMaxSize()) {
        if (model.done) {
            Explain(stringResource(R.string.own_password_done), stringResource(R.string.own_password_done_detail), Icons.Check) {
                FilledTonalButton(onDone, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.own_done)) }
            }
        } else {
            Form(model, asking, login, ownerText(model.notOwner), askOwner = { model.askOwner(); check })
        }
    }
}

@Composable
private fun Form(model: PasswordModel, asking: Asking, login: String, notOwner: String?, askOwner: () -> (String) -> Unit) {
    val title = stringResource(R.string.own_password_lock_title)
    val refusal = checkNewPassword(model.new, model.again)
    val both = model.new.isNotEmpty() && model.again.isNotEmpty()
    val ready = refusal == null && asking.working == null && (!model.needsCurrent || model.current.isNotEmpty())
    val problem = asking.problemOf(SET)?.let { it.currentPassword()?.let { why -> currentPasswordText(why) } ?: if (it is ServerException && it.status == 400) stringResource(R.string.own_password_refused) else failureText(it) }
    val send = { askOwner()(title) }
    Column(
        Modifier.verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 24.dp, vertical = 16.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        // A password manager files the new password under the login. The field has no size and says nothing to TalkBack.
        if (login.isNotEmpty()) {
            BasicTextField(remember(login) { TextFieldState(login) }, Modifier.size(0.dp).clearAndSetSemantics { contentType = ContentType.Username }, readOnly = true)
        }
        if (model.needsCurrent) Field(
            model.current, model::typeCurrent, R.string.own_password_current, ImeAction.Next, hint = R.string.own_password_forgotten, content = ContentType.Password,
        )
        Field(model.new, model::typeNew, R.string.own_password_new, ImeAction.Next, hint = R.string.own_password_hint)
        Field(model.again, model::typeAgain, R.string.own_password_again, ImeAction.Done, onDone = { if (ready) send() })
        if (both && refusal != null) Message(refusal)
        Text(stringResource(R.string.own_password_warning), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
        if (notOwner != null) Message(notOwner)
        if (problem != null) Message(problem)
        Button(send, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = ready) {
            Text(stringResource(R.string.own_password_set))
        }
    }
}

@Composable
private fun Message(text: String) = Text(
    text, Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    color = colours.danger, style = MaterialTheme.typography.bodyMedium,
)

@Composable
private fun Field(
    value: String, onChange: (String) -> Unit, label: Int, ime: ImeAction, hint: Int? = null, content: ContentType = ContentType.NewPassword, onDone: () -> Unit = {},
) = OutlinedTextField(
    value, onChange,
    Modifier.fillMaxWidth().semantics { contentType = content },
    label = { Text(stringResource(label)) },
    supportingText = hint?.let { { Text(stringResource(it)) } },
    singleLine = true,
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ime),
    keyboardActions = KeyboardActions(onDone = { onDone() }),
)
