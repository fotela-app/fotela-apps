package app.fotela.android.ui.account

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import app.fotela.android.R
import app.fotela.android.ui.Icons
import app.fotela.android.ui.ListRow
import app.fotela.android.ui.Mark
import app.fotela.android.ui.Opens
import app.fotela.android.ui.Tone
import app.fotela.android.ui.colours
import app.fotela.android.ui.photos.Banner
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The version people are shown, `0.1.0`. */
fun appVersion(context: Context): String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

/** The licence texts About opens: the app's own, and those of what is inside it. */
enum class Licence { App, Inside }

private const val PRIVACY_ADDRESS = "https://fotela.app/privacy"
private const val SOURCE_ADDRESS = "https://github.com/fotela-app/fotela-apps"

/** Test tag of the list of a licence text. */
const val LICENCE_TAG = "licence-text"

/**
 * What the app is: its version, where its source and privacy policy are, and the licences. The
 * app asks nothing of the two addresses; [openAddress] gives false when there is no browser.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onLicence: (Licence) -> Unit, onBack: () -> Unit, openAddress: (String) -> Boolean = rememberOpenAddress()) {
    val context = LocalContext.current
    var noBrowser by rememberSaveable { mutableStateOf(false) }
    Scaffold(containerColor = colours.bg, topBar = { BackBar(stringResource(R.string.about_title), onBack) }) { inner ->
        Column(Modifier.padding(inner).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Mark()
                Text(stringResource(R.string.about_name), Modifier.padding(top = 12.dp), color = colours.ink, style = MaterialTheme.typography.titleLarge)
            }
            ListRow(stringResource(R.string.about_version), end = {
                SelectionContainer {
                    Text(
                        stringResource(R.string.about_version_number, appVersion(context), versionCode(context)),
                        color = colours.muted, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            })
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.line)
            ListRow(stringResource(R.string.about_privacy), onClick = { noBrowser = !openAddress(PRIVACY_ADDRESS) })
            ListRow(stringResource(R.string.about_source), detail = stringResource(R.string.about_source_address), onClick = { noBrowser = !openAddress(SOURCE_ADDRESS) })
            if (noBrowser) Banner(Icons.Info, stringResource(R.string.about_no_browser), Tone.Warn)
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.line)
            ListRow(stringResource(R.string.about_licence), detail = stringResource(R.string.about_licence_detail), onClick = { onLicence(Licence.App) }) { Opens() }
            ListRow(stringResource(R.string.about_open_source), onClick = { onLicence(Licence.Inside) }) { Opens() }
            Text(
                stringResource(R.string.about_copyright), Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                color = colours.muted, style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** One licence text, or two of them one after the other, a paragraph a row. Read off the main thread: they are long. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicenceScreen(licence: Licence, onBack: () -> Unit) {
    val context = LocalContext.current
    val files = when (licence) {
        Licence.App -> listOf("APP-STORE-PERMISSION", "LICENSE")
        Licence.Inside -> listOf("rust-crates", "android-libraries")
    }
    val paragraphs by produceState<List<String>?>(null, licence) { value = withContext(Dispatchers.IO) { paragraphsOf(context, files) } }
    val title = stringResource(if (licence == Licence.App) R.string.about_licence else R.string.about_open_source)
    Scaffold(containerColor = colours.bg, topBar = { BackBar(title, onBack) }) { inner ->
        val texts = paragraphs
        if (texts == null) {
            Box(Modifier.padding(inner).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(36.dp)) }
        } else {
            SelectionContainer(Modifier.padding(inner).fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize().testTag(LICENCE_TAG), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(texts) { text ->
                        Text(text, Modifier.fillMaxWidth(), color = colours.ink, style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackBar(title: String, onBack: () -> Unit) = TopAppBar(
    title = { Text(title, Modifier.semantics { heading() }) },
    navigationIcon = { IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
    colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
)

@Composable
private fun rememberOpenAddress(): (String) -> Boolean {
    val context = LocalContext.current
    return remember(context) { { address: String -> openInBrowser(context, address) } }
}

/** Opens [address] in the browser; false when the phone has none. */
private fun openInBrowser(context: Context, address: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, address.toUri()))
    true
} catch (_: ActivityNotFoundException) {
    false
}

private fun versionCode(context: Context): Long = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

/**
 * The paragraphs of the texts, in order. A text that is missing is one paragraph that says so. The
 * lines of nothing but dashes, the rules between the crates' texts, are left out.
 */
private fun paragraphsOf(context: Context, files: List<String>): List<String> = files.flatMap { file ->
    try {
        context.assets.open("licences/$file.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }
            .lines()
            .filterNot { line -> line.length >= 60 && line.all { it == '-' } }
            .joinToString("\n")
            .split("\n\n")
            .map { it.trim('\n') }
            .filter { it.isNotEmpty() }
    } catch (_: IOException) {
        listOf(context.getString(R.string.licence_missing))
    }
}
