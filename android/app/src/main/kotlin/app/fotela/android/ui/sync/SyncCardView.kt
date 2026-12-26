package app.fotela.android.ui.sync

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.PhonePhotos
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Tone
import app.fotela.android.ui.colours
import app.fotela.android.ui.ground
import app.fotela.android.ui.ink
import app.fotela.sync.Hold
import app.fotela.sync.PhotoAccess
import app.fotela.sync.SyncCard
import java.text.NumberFormat
import java.time.Instant
import java.util.Date
import kotlinx.coroutines.delay

/** What each button of the card does. A null one is a button this screen leaves out. */
class SyncCardActions(
    val onSendMissing: () -> Unit,
    val onResume: () -> Unit,
    val onLogInAgain: () -> Unit,
    val onChoose: () -> Unit,
    val onAllow: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onSeeFailed: (() -> Unit)? = null,
)

private class Face(val icon: ImageVector, val tone: Tone, val title: String, val detail: String, val button: Pair<String, (() -> Unit)?>? = null)

internal fun count(n: Int): String = NumberFormat.getIntegerInstance().format(n)

@Composable
internal fun waiting(n: Int) = if (n == 0) stringResource(R.string.sync_nothing_waiting) else stringResource(R.string.sync_waiting_count, count(n))

@Composable
private fun ago(t: Instant, now: Long): String {
    val ms = t.toEpochMilli()
    return if (now - ms < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.sync_just_now)
    else DateUtils.getRelativeTimeSpanString(ms, now, DateUtils.MINUTE_IN_MILLIS).toString()
}

/** Where sync stands, in one card; [libraryName] is the library the photos go to, when known. */
@Composable
fun SyncCardView(card: SyncCard, libraryName: String?, actions: SyncCardActions, modifier: Modifier = Modifier) {
    // Relative times are read again every minute.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            now = System.currentTimeMillis()
        }
    }
    val context = LocalContext.current
    val face = faceOf(card, libraryName, actions, now, context)
    val sending = card as? SyncCard.Sending
    Card(
        modifier.fillMaxWidth().padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(containerColor = colours.surface),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).background(face.tone.ground, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(face.icon, contentDescription = null, tint = face.tone.ink)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        face.title,
                        // Not while the count goes down, or TalkBack would say it for every photo.
                        if (sending == null) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                        fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyLarge,
                    )
                    if (face.detail.isNotEmpty()) Text(face.detail, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (sending != null) {
                val total = sending.done + sending.left
                LinearProgressIndicator(
                    progress = { if (total == 0) 0f else sending.done.toFloat() / total },
                    Modifier.fillMaxWidth().height(4.dp),
                    color = colours.accent, trackColor = colours.line,
                )
                Text(
                    stringResource(R.string.sync_done_of, count(sending.done), count(total)),
                    color = colours.muted, style = MaterialTheme.typography.bodyMedium,
                )
            }
            val button = face.button
            if (button?.second != null) {
                FilledTonalButton(button.second!!, Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text(button.first) }
            }
        }
    }
}

// No `else`: a new kind of card must be given its words here.
@Composable
private fun faceOf(card: SyncCard, library: String?, a: SyncCardActions, now: Long, context: Context): Face = when (card) {
    is SyncCard.UpToDate -> Face(Icons.CloudDone, Tone.Fine, stringResource(R.string.sync_up_to_date), stringResource(R.string.sync_last_synced, ago(card.lastReached, now)))
    SyncCard.NothingYet -> Face(
        Icons.CloudUp, Tone.Fine, stringResource(R.string.sync_nothing_yet),
        if (library != null) stringResource(R.string.sync_photos_go_to, library) else stringResource(R.string.sync_photos_go_to_server),
    )
    SyncCard.Reading -> Face(Icons.CloudUp, Tone.Fine, stringResource(R.string.sync_reading), "")
    is SyncCard.Sending -> Face(
        if (card.hot) Icons.Hot else Icons.CloudUp,
        if (card.hot) Tone.Warn else Tone.Fine,
        pluralStringResource(R.plurals.sync_photos_left, card.left, count(card.left)),
        when {
            card.hot -> stringResource(R.string.sync_hot)
            card.checking -> stringResource(R.string.sync_checking)
            else -> stringResource(R.string.sync_sending_detail, count(card.atOnce), android.text.format.Formatter.formatShortFileSize(context, card.sentBytes))
        },
    )
    is SyncCard.Held -> when (card.by) {
        Hold.WaitingForWifi -> Face(Icons.NoNetwork, Tone.Warn, stringResource(R.string.sync_waiting_wifi), stringResource(R.string.sync_waiting_wifi_detail, waiting(card.waiting)))
        Hold.NoNetwork -> Face(Icons.NoNetwork, Tone.Warn, stringResource(R.string.sync_waiting_network), waiting(card.waiting))
        Hold.BatterySaver -> Face(
            Icons.Battery, Tone.Warn, stringResource(R.string.sync_held_back, count(card.waiting)), stringResource(R.string.sync_battery_saver),
            stringResource(R.string.sync_button_send_missing) to a.onSendMissing,
        )
        // Sending while hot is a Sending card: the hold is the phone's heat, not a wait.
        Hold.Hot -> Face(Icons.Hot, Tone.Warn, stringResource(R.string.sync_hot), "")
    }
    is SyncCard.Silent -> Face(
        Icons.NoNetwork, Tone.Warn, stringResource(R.string.sync_silent),
        stringResource(R.string.sync_silent_detail, DateFormat.getTimeFormat(context).format(Date.from(card.since)), waiting(card.waiting)),
    )
    is SyncCard.NoSpace -> Face(
        Icons.CloudBad, Tone.Warn, stringResource(R.string.sync_no_space), stringResource(R.string.sync_no_space_detail, waiting(card.waiting)),
        stringResource(R.string.sync_button_send_missing) to a.onSendMissing,
    )
    is SyncCard.Refused -> Face(
        Icons.CloudBad, Tone.Bad, stringResource(R.string.sync_refused), card.why ?: stringResource(R.string.sync_refused_unsaid),
        stringResource(R.string.sync_button_send_missing) to a.onSendMissing,
    )
    is SyncCard.Broken -> Face(
        Icons.CloudBad, Tone.Bad, stringResource(R.string.sync_broken), stringResource(R.string.sync_broken_detail, waiting(card.waiting)),
        stringResource(R.string.sync_button_send_missing) to a.onSendMissing,
    )
    is SyncCard.Paused -> Face(Icons.Pause, Tone.Warn, stringResource(R.string.sync_paused), waiting(card.waiting), stringResource(R.string.sync_button_resume) to a.onResume)
    is SyncCard.Stopped -> Face(
        Icons.Lock, Tone.Bad, stringResource(R.string.sync_stopped), stringResource(R.string.sync_stopped_detail, waiting(card.waiting)),
        stringResource(R.string.sync_button_log_in_again) to a.onLogInAgain,
    )
    is SyncCard.Failed -> Face(
        Icons.CloudBad, Tone.Bad, pluralStringResource(R.plurals.sync_failed, card.count, count(card.count)), stringResource(R.string.sync_failed_detail),
        stringResource(R.string.sync_button_see_failed) to a.onSeeFailed,
    )
    SyncCard.Choose -> Face(Icons.Photos, Tone.Warn, stringResource(R.string.sync_choose), stringResource(R.string.sync_choose_detail), stringResource(R.string.sync_button_choose) to a.onChoose)
    SyncCard.AskAccess -> Face(Icons.Photos, Tone.Warn, stringResource(R.string.sync_ask_access), stringResource(R.string.sync_ask_access_detail), stringResource(R.string.sync_button_allow) to a.onAllow)
    SyncCard.NoAccess -> Face(Icons.Photos, Tone.Bad, stringResource(R.string.sync_no_access), stringResource(R.string.sync_no_access_detail), stringResource(R.string.sync_button_open_settings) to a.onOpenSettings)
    is SyncCard.NeedsLocations -> Face(Icons.Place, Tone.Warn, stringResource(R.string.sync_needs_locations), stringResource(R.string.sync_needs_locations_detail), stringResource(R.string.sync_button_allow) to a.onAllow)
}

internal tailrec fun Context.activity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** Android's page for this app, where photos can be allowed once it has stopped asking. */
internal fun openAppSettings(context: Context) {
    context.startActivity(
        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

/** What "Allow" does: asks Android, and sends the person to its settings when it no longer asks. */
@Composable
internal fun rememberAllow(): () -> Unit {
    val context = LocalContext.current
    val app = context.app
    val notAskedBefore = remember { BooleanArray(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val firstTime = notAskedBefore[0]
        app.permission.answered()
        val state = app.permission.state.value
        val refused = state.access == PhotoAccess.None || !state.locations
        val activity = context.activity()
        // The first refusal also says "no rationale": only a second one means Android has stopped asking.
        val stopped = activity != null && PhonePhotos.toAsk().none { activity.shouldShowRequestPermissionRationale(it) }
        if (refused && stopped && !firstTime) openAppSettings(context)
    }
    return {
        notAskedBefore[0] = app.permission.state.value.access == PhotoAccess.NotAsked
        launcher.launch(PhonePhotos.toAsk())
    }
}

/**
 * Asks for notifications where Android has a question for it, and calls [onAnswer] whatever the
 * answer; at once where it has none. With [orSettings] the person is sent to Android's settings
 * when it does not ask, or no longer does.
 */
@Composable
internal fun rememberAskForNotices(orSettings: Boolean, onAnswer: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val app = context.app
    val now = rememberUpdatedState(onAnswer)
    val refusedBefore = remember { BooleanArray(1) }
    fun explains() = Build.VERSION.SDK_INT >= 33 && context.activity()?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { given ->
        app.says.read()
        // Refused without Android having asked: it has stopped asking.
        if (orSettings && !given && !refusedBefore[0] && !explains()) openNoticeSettings(context)
        now.value()
    }
    return {
        if (Build.VERSION.SDK_INT >= 33 && app.says.asksForNotices()) {
            refusedBefore[0] = explains()
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            if (orSettings) openNoticeSettings(context)
            now.value()
        }
    }
}

private fun openNoticeSettings(context: Context) = context.startActivity(
    Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName),
)
