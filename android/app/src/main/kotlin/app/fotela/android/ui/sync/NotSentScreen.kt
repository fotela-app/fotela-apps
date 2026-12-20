package app.fotela.android.ui.sync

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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.PhonePhoto
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Page
import app.fotela.android.ui.colours
import app.fotela.sync.PURGED
import app.fotela.sync.SyncCard
import app.fotela.sync.UNREADABLE
import coil3.compose.AsyncImage
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** More rows than this help nobody, and a page makes all its rows at once. */
private const val SHOWN = 100

/** A photo that was not sent, with what the log says of it; [photo] is null when it is not on the phone any more. */
data class NotSent(val name: String, val detail: String?, val photo: PhonePhoto?)

@Composable
private fun NotSent.reason(): String = when {
    detail == PURGED -> stringResource(R.string.not_sent_purged)
    detail?.startsWith(UNREADABLE) == true -> stringResource(R.string.not_sent_unreadable)
    else -> detail.orEmpty()
}

/** What could not be sent, and why. */
@Composable
fun NotSentPage(
    card: SyncCard,
    libraryName: String?,
    failures: List<NotSent>,
    actions: SyncCardActions,
    onBack: () -> Unit,
) = Page(stringResource(R.string.not_sent_title), onBack = onBack) {
    SyncCardView(card, libraryName, actions)
    if (failures.isNotEmpty()) {
        Heading(stringResource(R.string.not_sent_what_failed))
        for (failure in failures.take(SHOWN)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = 16.dp, end = 24.dp, top = 8.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Thumbnail(failure.photo)
                Column(Modifier.weight(1f)) {
                    Text(failure.name.ifEmpty { stringResource(R.string.not_sent_unnamed) }, style = MaterialTheme.typography.bodyLarge)
                    val reason = failure.reason()
                    if (reason.isNotEmpty()) Text(reason, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        val more = failures.size - SHOWN
        if (more > 0) {
            Text(
                stringResource(R.string.not_sent_more, count(more)),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.muted, style = MaterialTheme.typography.bodyMedium,
            )
        }
        FilledTonalButton(
            actions.onSendMissing,
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.sync_button_send_missing)) }
    }
}

@Composable
private fun Thumbnail(photo: PhonePhoto?) {
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.size(48.dp).clip(shape).background(colours.tile), contentAlignment = Alignment.Center) {
        if (photo == null) Icon(Icons.File, contentDescription = null, tint = colours.muted)
        else AsyncImage(photo, contentDescription = null, Modifier.size(48.dp), contentScale = ContentScale.Crop)
    }
}

@Composable
fun NotSentScreen(onBack: () -> Unit, onLogInAgain: () -> Unit, onChoose: () -> Unit) {
    val app = LocalContext.current.app
    val status by app.sync.status.collectAsStateWithLifecycle()
    val settings by app.store.settings.collectAsStateWithLifecycle()
    val on by produceState<Map<String, PhonePhoto>>(emptyMap(), status.failures) {
        value = withContext(Dispatchers.Default) {
            try {
                val wanted = status.failures.mapNotNull { it.asset }.toSet()
                app.photos.photos().filter { it.file.asset in wanted }.associateBy { it.file.asset }
            } catch (_: IOException) {
                emptyMap()
            }
        }
    }
    NotSentPage(
        card = rememberSyncCard(),
        libraryName = remember(settings) { app.store.account?.libraryName },
        failures = status.failures.map { NotSent(it.name.orEmpty(), it.detail, on[it.asset]) },
        actions = rememberCardActions(onLogInAgain, onChoose, onSeeFailed = null),
        onBack = onBack,
    )
}
