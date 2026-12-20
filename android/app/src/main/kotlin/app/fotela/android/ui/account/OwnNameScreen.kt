package app.fotela.android.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Page
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.family.MemberAvatar
import app.fotela.android.ui.rememberAsking
import app.fotela.android.ui.Asked
import app.fotela.library.setOwnName
import app.fotela.server.ServerException
import uniffi.fotela_app_core.checkName

private const val SAVE = "save"

/** This account's name, as everyone on the server sees it. */
@Composable
fun OwnNameScreen(account: ServerAccount, onDone: () -> Unit) {
    val asking = rememberAsking("own-name")
    val present = account.account?.name?.trim()
    // Null until the account is known; what the person typed before that is never replaced.
    var typed by rememberSaveable { mutableStateOf<String?>(null) }
    var touched by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(present != null) { if (typed == null && present != null) typed = present }
    asking.Asked(SAVE, onDone)

    val name = typed.orEmpty()
    val refusal = checkName(name)
    val ready = typed != null && refusal == null && name.trim() != present && asking.working == null
    val save = {
        val sent = name.trim()
        asking.ask(SAVE) { account.change { it.setOwnName(sent) } }
    }

    Page(
        stringResource(R.string.own_name_title), onBack = onDone,
        actions = {
            TextButton(save, Modifier.heightIn(min = 48.dp).padding(end = 8.dp), enabled = ready) { Text(stringResource(R.string.own_save)) }
        },
    ) {
        Column(Modifier.imePadding().padding(horizontal = 24.dp, vertical = 16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            MemberAvatar(account, name, 96.dp)
            OutlinedTextField(
                name, { typed = it; touched = true; asking.forget() },
                Modifier.fillMaxWidth().semantics { contentType = ContentType.PersonFullName },
                label = { Text(stringResource(R.string.own_name_label)) },
                supportingText = { Text(stringResource(R.string.own_name_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (ready) save() }),
            )
            val why = if (touched || name.isNotEmpty()) refusal else null
            val problem = asking.problemOf(SAVE)?.let { if (it is ServerException && it.status == 400) stringResource(R.string.own_name_refused) else failureText(it) }
            for (text in listOfNotNull(why, problem)) {
                Text(
                    text, Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    color = colours.danger, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
