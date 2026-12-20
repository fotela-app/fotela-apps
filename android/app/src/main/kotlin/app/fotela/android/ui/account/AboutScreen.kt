package app.fotela.android.ui.account

import android.content.Context
import androidx.compose.runtime.Composable
import app.fotela.android.ui.Page

/** The version people are shown, `0.1.0`. */
fun appVersion(context: Context): String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

/** The licence texts About opens: the app's own, and those of what is inside it. */
enum class Licence { App, Inside }

/** What the app is: its version, where its source and privacy policy are, and the licences. */
@Composable
fun AboutScreen(onLicence: (Licence) -> Unit, onBack: () -> Unit) = Page("", onBack = onBack) {}

@Composable
fun LicenceScreen(licence: Licence, onBack: () -> Unit) = Page("", onBack = onBack) {}
