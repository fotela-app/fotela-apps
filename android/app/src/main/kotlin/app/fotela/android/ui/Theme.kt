package app.fotela.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The app's colours: warm neutrals and one green accent, the same values as the server's web page
 * and the iPhone app. The phone's own colours (from its wallpaper) are not used.
 */
@Immutable
data class Palette(
    val bg: Color, val surface: Color, val field: Color, val hover: Color, val nav: Color,
    val ink: Color, val muted: Color, val line: Color, val edge: Color, val tile: Color,
    val accent: Color, val onAccent: Color, val tint: Color, val tintInk: Color,
    val danger: Color, val onDanger: Color, val bad: Color, val badInk: Color,
    val warn: Color, val warnInk: Color, val attention: Color,
)

private val light = Palette(
    bg = Color(0xfff6f5f2), surface = Color(0xffffffff), field = Color(0xfff0eee9), hover = Color(0xffeceae4),
    nav = Color(0xffefede8), ink = Color(0xff1d1c1a), muted = Color(0xff65625c), line = Color(0xffdedbd4),
    edge = Color(0xff8a867e), tile = Color(0xffe7e4dd), accent = Color(0xff2f5d50), onAccent = Color(0xffffffff),
    tint = Color(0xffdde7e2), tintInk = Color(0xff1f4439), danger = Color(0xffb3261e), onDanger = Color(0xffffffff),
    bad = Color(0xfff9dedc), badInk = Color(0xff8c1d18), warn = Color(0xfff6ead0), warnInk = Color(0xff5c4310),
    attention = Color(0xffc98a1b),
)

private val dark = Palette(
    bg = Color(0xff151514), surface = Color(0xff1e1d1c), field = Color(0xff272624), hover = Color(0xff2b2a27),
    nav = Color(0xff1e1d1c), ink = Color(0xffecebe7), muted = Color(0xffa8a49c), line = Color(0xff33312e),
    edge = Color(0xff7d7972), tile = Color(0xff272624), accent = Color(0xff8fc7b3), onAccent = Color(0xff10211b),
    tint = Color(0xff26352f), tintInk = Color(0xffbfe0d3), danger = Color(0xfff2a39b), onDanger = Color(0xff1e1d1c),
    bad = Color(0xff3b1b18), badInk = Color(0xfff2b8b5), warn = Color(0xff3a2f17), warnInk = Color(0xfff0d9a6),
    attention = Color(0xffc98a1b),
)

/** Every role Material 3 parts ask for, so that none falls back to Material's own purple. */
private fun Palette.scheme(isDark: Boolean): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent, onPrimary = onAccent, primaryContainer = tint, onPrimaryContainer = tintInk,
        inversePrimary = tint,
        secondary = accent, onSecondary = onAccent, secondaryContainer = tint, onSecondaryContainer = tintInk,
        tertiary = accent, onTertiary = onAccent, tertiaryContainer = tint, onTertiaryContainer = tintInk,
        background = bg, onBackground = ink, surface = bg, onSurface = ink,
        surfaceVariant = field, onSurfaceVariant = muted, surfaceTint = Color.Transparent,
        inverseSurface = ink, inverseOnSurface = bg,
        error = danger, onError = onDanger, errorContainer = bad, onErrorContainer = badInk,
        outline = edge, outlineVariant = line,
        surfaceBright = surface, surfaceDim = field,
        surfaceContainerLowest = surface, surfaceContainerLow = surface, surfaceContainer = nav,
        surfaceContainerHigh = surface, surfaceContainerHighest = field,
    )
}

/** Cards have corners of 16; the rest is Material's. Sizes of text are Material's too. */
private val shapes = Shapes(medium = RoundedCornerShape(16.dp))

private val LocalPalette = staticCompositionLocalOf { light }

/** The colours in force. */
val colours: Palette
    @Composable get() = LocalPalette.current

@Composable
fun FotelaTheme(isDark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val palette = if (isDark) dark else light
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = palette.scheme(isDark), shapes = shapes, content = content)
    }
}
