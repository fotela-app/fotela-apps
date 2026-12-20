package app.fotela.android.ui.photos

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Tone
import app.fotela.android.ui.colours
import app.fotela.android.ui.ground
import app.fotela.android.ui.ink
import app.fotela.sync.SyncCard
import app.fotela.sync.SyncChoice
import app.fotela.sync.syncCard

/** What the top bar and the tiles show of sync. */
sealed interface SyncPart {
    /** Not worked out yet, a moment after the app starts. */
    data object Unknown : SyncPart

    /** Before there is an account. */
    data object NoAccount : SyncPart
    data class Account(val card: SyncCard, val choice: SyncChoice?, val onServer: Set<String>) : SyncPart
}

@Composable
fun rememberSyncPart(): SyncPart {
    val app = LocalContext.current.app
    val who by app.session.who.collectAsStateWithLifecycle()
    val status by app.sync.status.collectAsStateWithLifecycle()
    val settings by app.store.settings.collectAsStateWithLifecycle()
    val permission by app.permission.state.collectAsStateWithLifecycle()
    return remember(who, status, settings, permission) {
        val now = who
        when {
            now == null -> SyncPart.Unknown
            now.account == null -> SyncPart.NoAccount
            else -> SyncPart.Account(syncCard(status, settings, now.needsLogin, permission.access, permission.locations), settings.choice, status.onServer)
        }
    }
}

/**
 * The name of what is shown with a line under it, how sync stands, and [end]. Pressing the name
 * chooses other photos; [onSource] is null while there is nothing else to choose.
 */
@Composable
fun TimelineTopBar(
    title: String,
    subtitle: String,
    sync: SyncPart,
    onSource: (() -> Unit)?,
    onSetUp: () -> Unit,
    onSync: () -> Unit,
    end: @Composable () -> Unit = {},
) {
    val described = stringResource(R.string.timeline_source_description, title, subtitle)
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .then(
                    if (onSource == null) Modifier.semantics(mergeDescendants = true) { heading() }
                    else Modifier.clickable(role = Role.Button, onClick = onSource).clearAndSetSemantics {
                        contentDescription = described
                        role = Role.Button
                        onClick { onSource(); true }
                    },
                )
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f, fill = false), color = colours.ink, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (onSource != null) Icon(Icons.Down, contentDescription = null, Modifier.padding(start = 4.dp).size(20.dp), tint = colours.muted)
            }
            Text(subtitle, color = colours.muted, fontSize = 13.sp)
        }
        Box(Modifier.padding(start = 8.dp), contentAlignment = Alignment.CenterEnd) {
            when (sync) {
                SyncPart.Unknown -> {}
                SyncPart.NoAccount -> FilledTonalButton(onSetUp) { Text(stringResource(R.string.set_up_sync)) }
                is SyncPart.Account -> SyncButton(sync.card, onSync)
            }
        }
        end()
    }
}

private class SyncLook(val icon: ImageVector, val tone: Tone?, val description: String)

@Composable
private fun syncLook(card: SyncCard): SyncLook = when (card) {
    is SyncCard.UpToDate -> SyncLook(Icons.CloudDone, null, stringResource(R.string.timeline_sync_up_to_date))
    SyncCard.NothingYet -> SyncLook(Icons.CloudDone, null, stringResource(R.string.timeline_sync_nothing_yet))
    SyncCard.Reading -> SyncLook(Icons.CloudDone, null, stringResource(R.string.timeline_sync))
    is SyncCard.Sending -> SyncLook(Icons.CloudUp, null, pluralStringResource(R.plurals.timeline_sync_sending, card.left, card.left))
    is SyncCard.Paused, is SyncCard.Held, is SyncCard.Silent, SyncCard.AskAccess, SyncCard.Choose, is SyncCard.NeedsLocations, is SyncCard.NoSpace ->
        SyncLook(Icons.CloudOff, Tone.Warn, stringResource(R.string.timeline_sync_waiting))
    is SyncCard.Failed -> SyncLook(Icons.CloudBad, Tone.Bad, stringResource(R.string.timeline_sync_failed))
    is SyncCard.Stopped, SyncCard.NoAccess, is SyncCard.Refused, is SyncCard.Broken -> SyncLook(Icons.CloudBad, Tone.Bad, stringResource(R.string.timeline_sync_stopped))
}

@Composable
private fun SyncButton(card: SyncCard, onSync: () -> Unit) {
    val look = syncLook(card)
    IconButton(onSync, Modifier.size(48.dp).semantics { contentDescription = look.description }) {
        val ground = if (look.tone == null) Modifier else Modifier.background(look.tone.ground, CircleShape)
        Box(Modifier.size(40.dp).then(ground), contentAlignment = Alignment.Center) {
            Icon(look.icon, contentDescription = null, tint = look.tone?.ink ?: colours.accent)
        }
    }
}

/** A line across the screen on something the person should know, under the top bar. */
@Composable
fun Banner(icon: ImageVector, text: String, tone: Tone, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).background(tone.ground, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, contentDescription = null, Modifier.size(20.dp), tint = tone.ink)
    Text(text, Modifier.weight(1f), color = tone.ink, style = MaterialTheme.typography.bodyMedium)
}

/** What stands in place of the photos: a picture, what is the matter, and what to do about it if anything. */
@Composable
fun Explain(title: String, detail: String, icon: ImageVector = Icons.Photos, action: (@Composable () -> Unit)? = null) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 40.dp, vertical = 16.dp),
    Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    Alignment.CenterHorizontally,
) {
    Box(Modifier.size(64.dp).background(colours.tint, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = colours.tintInk)
    }
    Text(title, Modifier.semantics { heading() }, color = colours.ink, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    if (detail.isNotEmpty()) Text(detail, color = colours.muted, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    action?.invoke()
}
