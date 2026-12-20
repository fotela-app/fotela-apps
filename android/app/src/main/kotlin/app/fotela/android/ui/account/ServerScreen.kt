package app.fotela.android.ui.account

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.fotela.android.R
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.Read
import app.fotela.android.ui.StatusCard
import app.fotela.android.ui.colours
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.rememberReading
import app.fotela.library.serverState
import app.fotela.server.ServerException
import uniffi.fotela_app_core.LibraryCounts
import uniffi.fotela_app_core.ServerResources
import uniffi.fotela_app_core.ServerState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Test tags of the parts a test looks at. */
const val SERVER_BAR_TAG = "server-bar"
const val SERVER_LOAD_TAG = "server-load"
const val SERVER_LOAD_BUSY_TAG = "server-load-busy"

/** How the server is, for an administrator: its version and time up, what it takes of its computer, what fotela's data takes, and its libraries. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerScreen(account: ServerAccount, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reading = rememberReading(account, "server/state") { it.serverState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var refreshing by remember { mutableStateOf(false) }
    val again: suspend () -> Unit = { reading.read { account.client.serverState() } }
    // Read again every 10 seconds, and only while the screen is started.
    LaunchedEffect(account.client) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(10_000)
                again()
            }
        }
    }
    // A refusal is said alone: what was read before is not the server's now.
    val refused = (reading.problem as? ServerException)?.status
    Scaffold(
        containerColor = colours.bg,
        topBar = {
            TopAppBar(
                title = { Text(account.client.server.base.host, Modifier.semantics { heading() }) },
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
            when (refused) {
                403 -> Explain(stringResource(R.string.not_read_title), stringResource(R.string.server_only_administrator), Icons.Server)
                404 -> Explain(stringResource(R.string.not_read_title), stringResource(R.string.server_newer_needed), Icons.Server)
                else -> Read(reading, again) { state -> Content(state, context) }
            }
        }
    }
}

@Composable
private fun Content(state: ServerState, context: Context) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        StatusCard(Icons.Server, stringResource(R.string.server_version, state.version), uptime(state.uptimeSeconds), Modifier.padding(top = 16.dp))
        Heading(stringResource(R.string.server_computer))
        Processor(state.resources)
        Gauge(
            stringResource(R.string.server_memory), usedOf(context, state.resources.memoryTotal, state.resources.memoryAvailable),
            usage(state.resources.memoryTotal, state.resources.memoryAvailable),
            stringResource(R.string.server_memory_uses, sizeOf(context, state.resources.processMemory)),
        )
        Gauge(
            stringResource(R.string.server_disk), usedOf(context, state.resources.diskTotal, state.resources.diskAvailable),
            usage(state.resources.diskTotal, state.resources.diskAvailable),
            stringResource(R.string.server_disk_available, sizeOf(context, state.resources.diskAvailable)),
        )
        Heading(stringResource(R.string.server_data))
        val none = stringResource(R.string.server_nothing)
        ListRow(stringResource(R.string.server_originals), end = { Text(state.resources.originalsBytes?.let { size(context, it) } ?: none, color = colours.muted) })
        ListRow(stringResource(R.string.server_thumbnails), end = { Text(state.resources.thumbnailsBytes?.let { size(context, it) } ?: none, color = colours.muted) })
        ListRow(stringResource(R.string.server_index), end = { Text(state.resources.indexBytes?.let { size(context, it) } ?: none, color = colours.muted) })
        Heading(stringResource(R.string.server_libraries))
        if (state.libraries.isEmpty()) {
            Text(stringResource(R.string.server_no_library), Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = colours.muted)
        }
        state.libraries.forEach { LibraryRow(it, context) }
    }
}

/** The server's time up, in its largest unit only. */
@Composable
private fun uptime(seconds: ULong): String {
    val s = seconds.toLong()
    return when {
        s >= 86_400 -> (s / 86_400).toCount().let { pluralStringResource(R.plurals.server_up_days, it, it) }
        s >= 3_600 -> (s / 3_600).toCount().let { pluralStringResource(R.plurals.server_up_hours, it, it) }
        s >= 60 -> (s / 60).toCount().let { pluralStringResource(R.plurals.server_up_minutes, it, it) }
        else -> s.toCount().let { pluralStringResource(R.plurals.server_up_seconds, it, it) }
    }
}

@Composable
private fun Processor(r: ServerResources) {
    val cores = r.cpuCores.toInt()
    val load = r.loadAverage?.takeIf { it.isNotEmpty() }
    // Over the number of cores, tasks wait for one another.
    val busy = (load?.first() ?: 0.0) > cores
    val locale = LocalLocale.current.platformLocale
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.server_processor), style = MaterialTheme.typography.bodyLarge)
            Text(pluralStringResource(R.plurals.server_cores, cores, cores), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
        }
        load?.let {
            val text = stringResource(R.string.server_load, it.joinToString(" · ") { v -> String.format(locale, "%.2f", v) })
            Text(
                text, Modifier.testTag(if (busy) SERVER_LOAD_BUSY_TAG else SERVER_LOAD_TAG),
                color = if (busy) colours.warnInk else colours.muted, style = MaterialTheme.typography.bodyMedium,
            )
        }
        r.processCpuPercent?.let {
            Text(
                stringResource(R.string.server_processor_uses, String.format(locale, "%.1f", it)),
                color = colours.muted, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** A part of the computer that fills up: how much is used of how much, a bar, and a line below. A total of 0 is one the server could not read. */
@Composable
private fun Gauge(title: String, value: String, usage: Double?, note: String) {
    val percent = usage?.let { (it * 100).toInt() }
    val percentUsed = percent?.let { pluralStringResource(R.plurals.server_percent_used, it, it) }
    Column(
        Modifier.fillMaxWidth()
            .semantics(mergeDescendants = true) { percentUsed?.let { stateDescription = it } }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(value, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
        }
        if (usage != null) Bar(usage)
        Text(note, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Four pixels high, as the iPhone's; from 90 per cent the fill is the danger colour. */
@Composable
private fun Bar(fraction: Double) {
    val full = fraction.toFloat().coerceIn(0f, 1f)
    Box(Modifier.fillMaxWidth().height(4.dp).testTag(SERVER_BAR_TAG).background(colours.tint, CircleShape)) {
        Box(Modifier.fillMaxWidth(full).fillMaxHeight().background(if (fraction >= 0.9) colours.danger else colours.accent, CircleShape))
    }
}

@Composable
private fun LibraryRow(library: LibraryCounts, context: Context) {
    val parts = mutableListOf(pluralStringResource(R.plurals.server_items, count(library.assets), count(library.assets)))
    if (library.trashed > 0uL) parts += stringResource(R.string.server_in_trash, count(library.trashed))
    parts += pluralStringResource(R.plurals.server_albums, count(library.albums), count(library.albums))
    ListRow(library.name, detail = parts.joinToString(" · "), end = { Text(size(context, library.bytes), color = colours.muted) })
}

/** The share of a total that is used, or null when the total is 0. */
private fun usage(total: ULong, available: ULong): Double? =
    if (total == 0uL) null else (total - available.coerceAtMost(total)).toDouble() / total.toDouble()

/** How much is used of a total, or the dash when the total could not be read. */
@Composable
private fun usedOf(context: Context, total: ULong, available: ULong): String =
    if (total == 0uL) stringResource(R.string.server_nothing)
    else stringResource(R.string.server_used_of, size(context, total - available.coerceAtMost(total)), size(context, total))

@Composable
private fun sizeOf(context: Context, bytes: ULong?): String = bytes?.let { size(context, it) } ?: stringResource(R.string.server_nothing)

private fun size(context: Context, bytes: ULong): String = Formatter.formatShortFileSize(context, bytes.toLong())

private fun count(n: ULong): Int = n.coerceAtMost(Int.MAX_VALUE.toULong()).toInt()

private fun Long.toCount(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
