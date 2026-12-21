package app.fotela.android.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.ui.colours
import app.fotela.library.currentPassword
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import uniffi.fotela_app_core.CurrentPasswordFailure

/**
 * The person's own password, which the server wants again before it gives somebody power over it.
 * The app asks for it once the server has: an older server refuses a request with a password in it,
 * and one without logins has none. What is typed is here and nowhere else, and gone with the answer.
 */
class OwnPassword : ViewModel() {
    var asking by mutableStateOf(false)
        private set
    var typed by mutableStateOf("")
        private set

    /** Why the password typed last was not taken. */
    var refused by mutableStateOf<CurrentPasswordFailure?>(null)
        private set

    /** The password is on its way to the server. */
    var sending by mutableStateOf(false)
        private set
    private var answer: CompletableDeferred<String?>? = null

    /**
     * Does [what] without a password, and with the one the person types when the server wants it, until
     * it is taken. Ends as cancelled when the person gives up: the server then did nothing.
     */
    suspend fun <T> with(what: suspend (current: String?) -> T): T {
        var current: String? = null
        try {
            while (true) {
                try {
                    return what(current)
                } catch (e: IOException) {
                    val why = e.currentPassword() ?: throw e
                    if (current == null && why != CurrentPasswordFailure.CurrentNeeded) throw e
                    refused = why.takeIf { current != null }
                }
                current = ask() ?: throw CancellationException("the person gave up")
            }
        } finally {
            asking = false
            sending = false
            refused = null
            typed = ""
        }
    }

    private suspend fun ask(): String? {
        val waiting = CompletableDeferred<String?>()
        answer = waiting
        typed = ""
        sending = false
        asking = true
        return waiting.await()
    }

    fun type(text: String) {
        typed = text
        refused = null
    }

    fun send() {
        if (typed.isEmpty() || sending) return
        sending = true
        answer?.complete(typed)
    }

    fun giveUp() {
        if (!sending) answer?.complete(null)
    }
}

@Composable
fun rememberOwnPassword(name: String): OwnPassword = viewModel(key = "own-password/$name") { OwnPassword() }

/** Asks for the password while [OwnPassword.with] waits for it. [yes] says what is done with it. */
@Composable
fun OwnPassword.Question(title: String, text: String, yes: String) {
    if (!asking) return
    val focus = remember { FocusRequester() }
    // The field is placed a frame after the dialog is there; asked before, it has nothing to focus.
    LaunchedEffect(Unit) {
        withFrameNanos { }
        focus.requestFocus()
    }
    AlertDialog(
        onDismissRequest = ::giveUp,
        // With large text and the keyboard there is little room: the text scrolls, and the buttons stay in view.
        modifier = Modifier.imePadding().padding(vertical = 16.dp),
        properties = DialogProperties(decorFitsSystemWindows = false),
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
                Text(text)
                val wrong = refused?.let { currentPasswordText(it) }
                OutlinedTextField(
                    typed, ::type,
                    Modifier.fillMaxWidth().focusRequester(focus).semantics { contentType = ContentType.Password },
                    label = { Text(stringResource(R.string.own_password_yours)) },
                    supportingText = wrong?.let { { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colours.danger) } },
                    isError = wrong != null, readOnly = sending, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { send() }),
                )
            }
        },
        confirmButton = { TextButton(::send, enabled = typed.isNotEmpty() && !sending) { Text(yes) } },
        dismissButton = { TextButton(::giveUp, enabled = !sending) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Why a person's current password was not taken, or that it is wanted. */
@Composable
fun currentPasswordText(why: CurrentPasswordFailure): String? = when (why) {
    CurrentPasswordFailure.CurrentNeeded -> stringResource(R.string.own_password_needed)
    CurrentPasswordFailure.CurrentWrong -> stringResource(R.string.own_password_wrong)
    is CurrentPasswordFailure.Wait ->
        why.seconds?.let { pluralStringResource(R.plurals.problem_too_many_tries_wait, it.toInt(), it.toInt()) } ?: stringResource(R.string.problem_too_many_tries)
    CurrentPasswordFailure.Other -> null
}
