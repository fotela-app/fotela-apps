package app.fotela.android.ui.photos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.LibrariesState
import app.fotela.android.data.Library
import app.fotela.android.data.PhonePhoto
import app.fotela.android.ui.Full
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.colours
import app.fotela.android.ui.rememberLibrary
import app.fotela.sync.PhotoAccess
import java.io.IOException
import uniffi.fotela_app_core.TimelineItem

/** The Photos tab: the phone's own photos, or a library of the server once there is one. */
@Composable
fun PhotosPlace(
    open: (String) -> Unit,
    openPhoto: (List<PhonePhoto>, PhonePhoto) -> Unit,
    openItem: (List<TimelineItem>, TimelineItem) -> Unit,
    onBar: ((@Composable () -> Unit)?) -> Unit,
) {
    val app = LocalContext.current.app
    val state by app.libraries.state.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    val library: Library? = rememberLibrary()
    if (state.onPhone || library == null) {
        PhoneTimelineScreen(
            onOpen = openPhoto, onSource = if (library == null) null else ({ choosing = true }),
            onSetUp = { open(Full.LOGIN) }, onSync = { open(Full.SYNC) },
        )
    } else {
        LibraryTimelineScreen(library, onOpen = openItem, onSource = { choosing = true }, onSync = { open(Full.SYNC) }, onBar = onBar)
    }
    if (choosing) {
        val access by app.permission.state.collectAsStateWithLifecycle()
        val onPhone by produceState<Int?>(null, access) {
            value = if (access.access == PhotoAccess.All || access.access == PhotoAccess.Some) {
                try {
                    app.photos.photos().size
                } catch (_: IOException) {
                    null
                }
            } else null
        }
        SourceSheet(
            state, onPhone,
            onPick = { slug ->
                choosing = false
                if (slug == null) app.libraries.showPhone() else app.libraries.show(slug)
            },
            onClose = { choosing = false },
        )
    }
}

/** Which photos to show. [onPick] is given a library's slug, or null for this phone's. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceSheet(state: LibrariesState, phoneCount: Int?, onPick: (String?) -> Unit, onClose: () -> Unit) = ModalBottomSheet(onClose) {
    Column(Modifier.verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 16.dp)) {
        Text(
            stringResource(R.string.source_title), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        SourceRow(stringResource(R.string.timeline_source), phoneCount?.let { count(it) }, Icons.Phone, state.onPhone) { onPick(null) }
        state.client?.let { Heading(stringResource(R.string.source_on_server, it.server.base.host)) }
        for (library in state.all) {
            val count = count((library.dated + library.undated).toInt())
            SourceRow(
                library.name, if (library.level == "owner") count else stringResource(R.string.source_shared, count), Icons.Photos,
                !state.onPhone && library.slug == state.shown?.slug,
            ) { onPick(library.slug) }
        }
    }
}

@Composable
private fun count(items: Int) = pluralStringResource(R.plurals.timeline_items, items, items)

@Composable
private fun SourceRow(name: String, detail: String?, icon: ImageVector, chosen: Boolean, onClick: () -> Unit) = ListRow(
    name, (if (chosen) Modifier.background(colours.tint) else Modifier).semantics { selected = chosen }, detail, icon = icon, onClick = onClick,
) { if (chosen) Icon(Icons.Check, contentDescription = null, tint = colours.accent) }
