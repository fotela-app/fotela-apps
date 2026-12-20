package app.fotela.android.ui.sync

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.PhoneSays
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.Opens
import app.fotela.android.ui.Page
import app.fotela.android.ui.SwitchRow
import app.fotela.android.ui.Tone
import app.fotela.android.ui.colours
import app.fotela.android.ui.ground
import app.fotela.android.ui.ink
import app.fotela.sync.SyncCard
import app.fotela.sync.SyncSettings
import app.fotela.sync.syncCard
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.librariesPath
import uniffi.fotela_app_core.readLibraries

/** A library the server lets this account send photos to. */
data class SendTarget(val slug: String, val name: String)

/** The state of sync as the connected screens work it out. */
@Composable
internal fun rememberSyncCard(): SyncCard {
    val app = LocalContext.current.app
    val status by app.sync.status.collectAsStateWithLifecycle()
    val settings by app.store.settings.collectAsStateWithLifecycle()
    val who by app.session.who.collectAsStateWithLifecycle()
    val permission by app.permission.state.collectAsStateWithLifecycle()
    return syncCard(status, settings, who?.needsLogin == true, permission.access, permission.locations)
}

@Composable
internal fun rememberCardActions(onLogInAgain: () -> Unit, onChoose: () -> Unit, onSeeFailed: (() -> Unit)?): SyncCardActions {
    val context = LocalContext.current
    val app = context.app
    val allow = rememberAllow()
    return SyncCardActions(
        onSendMissing = { app.scope.launch { app.sync.sendMissing() } },
        onResume = { app.scope.launch(Dispatchers.IO) { app.store.change { it.copy(paused = false) } } },
        onLogInAgain = onLogInAgain, onChoose = onChoose, onAllow = allow,
        onOpenSettings = { openAppSettings(context) },
        onSeeFailed = onSeeFailed,
    )
}

/** A row that opens a menu; with [enabled] false it only shows. */
@Composable
private fun MenuRow(title: String, detail: String, enabled: Boolean = true, menu: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ListRow(
            title,
            if (enabled) Modifier else Modifier.alpha(0.5f).semantics { disabled() },
            detail = detail, onClick = if (enabled) ({ open = true }) else null,
        ) { Icon(Icons.Down, contentDescription = null, tint = colours.muted) }
        DropdownMenu(open, onDismissRequest = { open = false }) { menu { open = false } }
    }
}

@Composable
private fun Choice(text: String, chosen: Boolean, onPick: () -> Unit) = DropdownMenuItem(
    text = { Text(text) }, onClick = onPick,
    trailingIcon = if (chosen) ({ Icon(Icons.Check, contentDescription = null) }) else null,
)

/**
 * Sync at a glance, and what can be set. The card is all there is before the person has chosen
 * what to sync.
 */
@Composable
fun SyncPage(
    card: SyncCard,
    settings: SyncSettings,
    librarySlug: String?,
    libraryName: String?,
    folderNames: List<String>,
    /** Null while the server does not answer. */
    targets: List<SendTarget>?,
    waiting: Int,
    failed: Int,
    phone: PhoneSays.State,
    actions: SyncCardActions,
    onNotices: () -> Unit,
    onUnlimited: (Boolean) -> Unit,
    onChange: ((SyncSettings) -> SyncSettings) -> Unit,
    onPickLibrary: (SendTarget) -> Unit,
    onBack: () -> Unit,
    onFolders: () -> Unit,
    onNotSent: () -> Unit,
) = Page(stringResource(R.string.sync_title), onBack = onBack) {
    SyncCardView(card, libraryName, actions, Modifier.padding(bottom = 8.dp))
    val choice = settings.choice ?: return@Page
    val context = LocalContext.current
    if (!phone.notices) NoticesOff(onNotices)
    SwitchRow(
        stringResource(R.string.sync_background), settings.background, { on -> onChange { it.copy(background = on) } },
        detail = stringResource(R.string.sync_background_detail),
    )
    SwitchRow(stringResource(R.string.sync_no_limits), phone.unlimited, onUnlimited, detail = stringResource(R.string.sync_no_limits_detail))
    MenuRow(
        stringResource(R.string.sync_which_photos),
        if (choice.everything) stringResource(R.string.setup_everything)
        else stringResource(
            R.string.sync_taken_from,
            DateUtils.formatDateTime(context, choice.since.toEpochMilli(), DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH),
        ),
    ) { close ->
        Choice(stringResource(R.string.setup_everything), choice.everything) {
            close()
            onChange { s -> s.choice?.let { s.copy(choice = it.copy(everything = true)) } ?: s }
        }
        Choice(stringResource(R.string.setup_from_now_on), !choice.everything) {
            close()
            onChange { s -> s.choice?.let { s.copy(choice = it.copy(everything = false, since = Instant.now())) } ?: s }
        }
    }
    ListRow(
        stringResource(R.string.sync_folders),
        detail = folderNames.joinToString(", ").ifEmpty { stringResource(R.string.sync_no_folders) },
        onClick = onFolders,
    ) { Opens() }
    MenuRow(stringResource(R.string.sync_into_library), libraryName.orEmpty(), enabled = targets != null) { close ->
        for (target in targets.orEmpty()) Choice(target.name, target.slug == librarySlug) {
            close()
            if (target.slug != librarySlug) onPickLibrary(target)
        }
        Text(
            stringResource(R.string.sync_stays_where_it_is),
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.muted, style = MaterialTheme.typography.bodyMedium,
        )
    }
    ListRow(
        stringResource(R.string.sync_not_sent),
        detail = if (failed > 0) stringResource(R.string.sync_not_sent_failed, count(failed)) else waiting(waiting),
        detailColour = if (failed > 0) colours.danger else colours.muted,
        onClick = onNotSent,
    ) { Opens() }
    Heading(stringResource(R.string.sync_while_sending))
    SwitchRow(
        stringResource(R.string.sync_mobile_data), settings.mobileData, { on -> onChange { it.copy(mobileData = on) } },
        detail = stringResource(R.string.sync_mobile_data_detail),
    )
    SwitchRow(
        stringResource(R.string.sync_keep_screen_on), settings.keepScreenOn, { on -> onChange { it.copy(keepScreenOn = on) } },
        detail = stringResource(R.string.sync_keep_screen_on_detail),
    )
    if (card !is SyncCard.Paused && card !is SyncCard.Stopped) {
        ListRow(stringResource(R.string.sync_pause), icon = Icons.Pause, onClick = { onChange { it.copy(paused = true) } })
    }
}

/** Android does not let the app show notifications, so it could not say that sync has stopped. */
@Composable
private fun NoticesOff(onTurnOn: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).background(Tone.Warn.ground, RoundedCornerShape(12.dp))
        .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Icon(Icons.Info, contentDescription = null, Modifier.size(20.dp), tint = Tone.Warn.ink)
    Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.sync_notices_off), color = Tone.Warn.ink, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.sync_notices_off_detail), color = Tone.Warn.ink, style = MaterialTheme.typography.bodyMedium)
    }
    TextButton(onTurnOn, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sync_notices_turn_on), color = Tone.Warn.ink) }
}

/**
 * "No battery limits": Android's own question for on, and its list of apps for off, since an app
 * cannot give it up itself. The switch shows what Android says afterwards.
 */
@SuppressLint("BatteryLife") // The person's own choice on a switch; it is never asked for otherwise.
private fun askForUnlimited(context: Context, on: Boolean) {
    val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    try {
        context.startActivity(if (on) Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()) else list)
    } catch (_: ActivityNotFoundException) {
        openAppSettings(context)
    }
}

/** The libraries this account may send to, or null when the server does not answer. */
@Composable
private fun rememberTargets(): List<SendTarget>? {
    val app = LocalContext.current.app
    val who by app.session.who.collectAsState()
    val server = who?.server
    return produceState<List<SendTarget>?>(null, server?.base) {
        value = try {
            server?.let {
                readLibraries(it.get(librariesPath()))
                    .filter { l -> l.uploads && l.level != "reader" }
                    .map { l -> SendTarget(l.slug, l.name) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }.value
}

@Composable
fun SyncScreen(onBack: () -> Unit, onLogInAgain: () -> Unit, onFolders: () -> Unit, onNotSent: () -> Unit, onChoose: () -> Unit) {
    val app = LocalContext.current.app
    val settings by app.store.settings.collectAsStateWithLifecycle()
    val status by app.sync.status.collectAsStateWithLifecycle()
    val folders = rememberFolders()
    val phone by app.says.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The account's library name is read from the phone, so that a change of library shows at once.
    val account = remember(settings) { app.store.account }
    SyncPage(
        card = rememberSyncCard(), settings = settings,
        librarySlug = account?.library, libraryName = account?.libraryName,
        folderNames = folders.orEmpty().filter { it.id in settings.choice?.folders.orEmpty() }.map { it.name },
        targets = rememberTargets(), waiting = status.waiting, failed = status.failures.size, phone = phone,
        actions = rememberCardActions(onLogInAgain, onChoose, onSeeFailed = onNotSent),
        onNotices = rememberAskForNotices(orSettings = true) {},
        onUnlimited = { on -> askForUnlimited(context, on) },
        onChange = { how -> app.scope.launch(Dispatchers.IO) { app.store.change(how) } },
        onPickLibrary = { target ->
            app.scope.launch(Dispatchers.IO) {
                app.store.sendTo(target.slug, target.name)
                app.session.read()
            }
        },
        onBack = onBack, onFolders = onFolders, onNotSent = onNotSent,
    )
}
