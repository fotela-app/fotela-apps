package app.fotela.android.ui.account

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Read
import app.fotela.android.ui.Tone
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.photos.Banner
import app.fotela.android.ui.rememberAsking
import app.fotela.android.ui.rememberReading
import app.fotela.android.ui.Asking
import app.fotela.library.devices
import app.fotela.library.removeDevice
import app.fotela.server.ServerException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.DeviceInfo

private const val REVOKE = "revoke/"
private const val LARGE_TEXT = 1.5f

/** The phones and programs logged in to this account. [thisPhone] is the id of this one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(account: ServerAccount, thisPhone: String, onBack: () -> Unit) {
    val reading = rememberReading(account, "own-devices") { it.devices() }
    val asking = rememberAsking("own-devices")
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var question by rememberSaveable { mutableStateOf<String?>(null) }
    val again: suspend () -> Unit = { account.change { } }
    Scaffold(
        containerColor = colours.bg,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.devices_title), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
            )
        },
    ) { inner ->
        PullToRefreshBox(
            refreshing,
            {
                scope.launch {
                    refreshing = true
                    try {
                        again()
                    } finally {
                        refreshing = false
                    }
                }
            },
            Modifier.padding(inner).fillMaxSize(),
        ) {
            Read(reading, again) { read ->
                val rows = read.filter { it.deviceId == thisPhone } + read.filter { it.deviceId != thisPhone }
                val asked = rows.find { it.deviceId == question && it.deviceId != thisPhone }
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Refused(asking)
                    if (rows.isEmpty()) {
                        Text(stringResource(R.string.devices_none), Modifier.padding(16.dp), color = colours.muted, style = MaterialTheme.typography.bodyLarge)
                    }
                    for (device in rows) Device(device, device.deviceId == thisPhone, asking) { question = device.deviceId }
                    Text(
                        stringResource(R.string.devices_footer), Modifier.padding(16.dp),
                        color = colours.muted, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (asked != null) {
                    Confirm(
                        stringResource(R.string.device_revoke_question, asked.name), stringResource(R.string.device_revoke_detail),
                        stringResource(R.string.device_revoke),
                        onYes = {
                            question = null
                            // A device that was gone already needs no word: the list is read again either way.
                            asking.ask(REVOKE + asked.deviceId) {
                                try {
                                    account.change { it.removeDevice(asked.deviceId) }
                                } catch (e: ServerException) {
                                    if (e.status != 404) throw e
                                }
                            }
                        },
                        onNo = { question = null },
                        dangerous = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun Refused(asking: Asking) {
    val problem = asking.problem
    if (problem != null && asking.failed?.startsWith(REVOKE) == true) {
        Banner(Icons.NoNetwork, failureText(problem), Tone.Bad, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
private fun Device(device: DeviceInfo, mine: Boolean, asking: Asking, onRevoke: () -> Unit) {
    val stacked = LocalDensity.current.fontScale >= LARGE_TEXT
    val end: @Composable () -> Unit = {
        when {
            mine -> Text(
                stringResource(R.string.device_this_phone),
                Modifier.background(colours.tint, CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
                color = colours.tintInk, style = MaterialTheme.typography.labelLarge,
            )
            asking.working == REVOKE + device.deviceId -> CircularProgressIndicator(Modifier.size(24.dp))
            else -> {
                val name = stringResource(R.string.device_revoke_named, device.name)
                TextButton(
                    onRevoke, Modifier.heightIn(min = 48.dp).semantics { contentDescription = name },
                    enabled = asking.working == null,
                    colors = ButtonDefaults.textButtonColors(contentColor = colours.danger),
                ) { Text(stringResource(R.string.device_revoke), style = MaterialTheme.typography.titleMedium) }
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Icon(if (mine) Icons.Phone else Icons.Devices, contentDescription = null, tint = colours.muted)
        Column(Modifier.weight(1f)) {
            Text(device.name, style = MaterialTheme.typography.bodyLarge)
            Text(whenText(device), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
            if (stacked) Column(Modifier.padding(top = 4.dp)) { end() }
        }
        if (!stacked) end()
    }
}

/** `Used 5 minutes ago · added 3 Dec`; the server gives UTC text. */
@Composable
private fun whenText(device: DeviceInfo): String {
    val now = remember(device.created, device.lastUsed) { Instant.now() }
    val seen = device.lastUsed
    val at = seen?.let { instantOf(it) }
    val ago = at?.let {
        // A server clock a little ahead would read as the future: under a minute is "just now".
        if (Duration.between(it, now) < Duration.ofMinutes(1)) stringResource(R.string.device_used_just_now)
        else DateUtils.getRelativeTimeSpanString(it.toEpochMilli(), now.toEpochMilli(), DateUtils.MINUTE_IN_MILLIS).toString()
    }
    val used = when {
        seen == null -> stringResource(R.string.device_never_used)
        ago != null -> stringResource(R.string.device_used, ago)
        else -> null
    }
    // Kept on one line when the row wraps.
    val added = addedText(device.created, now)?.let { stringResource(R.string.device_added, it.replace(' ', '\u00a0')) }
    return listOfNotNull(used, added).joinToString(" · ")
}

private fun instantOf(text: String): Instant? = try {
    Instant.parse(text)
} catch (_: DateTimeParseException) {
    null
}

/** The year only when it is not this one. */
private fun addedText(text: String, now: Instant, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String? {
    val day = instantOf(text)?.atZone(zone)?.toLocalDate() ?: return null
    val skeleton = if (day.year == now.atZone(zone).year) "dMMM" else "dMMMy"
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(day)
}
