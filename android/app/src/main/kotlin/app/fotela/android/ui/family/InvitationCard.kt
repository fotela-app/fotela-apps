package app.fotela.android.ui.family

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.library.Ends
import java.io.IOException
import java.time.format.DateTimeFormatter
import uniffi.fotela_app_core.Invitation

/**
 * An invitation that can still be used: its code and link, and taking it back. [link] holds the
 * token, which lives only in the memory of the screen that shows this.
 */
@Composable
fun InvitationCard(
    invitation: Invitation,
    link: String,
    working: Boolean,
    problem: IOException?,
    onTakeBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** It cannot be opened again with its link. */
    shownOnce: Boolean = false,
) {
    Column(modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        Text(
            stringResource(R.string.invitation_title, invitation.name),
            Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
        )
        LinkCode(link, 220.dp)
        Text(
            stringResource(R.string.invitation_scan, invitation.name),
            color = colours.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
        )
        LinkButtons(link)
        if (shownOnce) Text(
            stringResource(R.string.invitation_shown_once), color = colours.ink, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
        )
        invitation.ends?.let { ends -> longDay(ends)?.let { Text(stringResource(R.string.invitation_ends, it), color = colours.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall) } }
        TakeBack(invitation, working, problem, onTakeBack)
    }
}

/** An invitation that can still be used, and whose link the server no longer gives out. */
@Composable
fun InvitationHeld(invitation: Invitation, working: Boolean, problem: IOException?, onTakeBack: () -> Unit, modifier: Modifier = Modifier) = Column(
    modifier.verticalScroll(rememberScrollState()).fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally,
) {
    Text(
        stringResource(R.string.invitation_title, invitation.name),
        Modifier.semantics { heading() }, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge,
    )
    Text(stringResource(R.string.invitation_held, invitation.name), color = colours.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
    invitation.ends?.let { ends -> longDay(ends)?.let { Text(stringResource(R.string.invitation_ends, it), color = colours.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall) } }
    TakeBack(invitation, working, problem, onTakeBack)
}

@Composable
private fun TakeBack(invitation: Invitation, working: Boolean, problem: IOException?, onTakeBack: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    problem?.let { Text(failureText(it), color = colours.danger, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium) }
    TextButton({ confirming = true }, Modifier.heightIn(min = 48.dp), enabled = !working) {
        Text(stringResource(R.string.invitation_take_back), color = if (working) colours.muted else colours.danger)
    }
    if (confirming) {
        Confirm(
            stringResource(R.string.invitation_take_back_question, invitation.name), stringResource(R.string.invitation_take_back_text),
            stringResource(R.string.invitation_take_back), onYes = { confirming = false; onTakeBack() }, onNo = { confirming = false }, dangerous = true,
        )
    }
}

/** `26 December 2026` in the phone's language; null for an end that is no time. */
@Composable
private fun longDay(ends: String): String? {
    val locale = LocalLocale.current.platformLocale
    return remember(ends, locale) {
        Ends.day(ends)?.let { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMMMy"), locale).format(it) }
    }
}
