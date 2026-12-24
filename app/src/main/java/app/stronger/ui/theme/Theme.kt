package app.stronger.ui.theme

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.graphics.ColorUtils
import app.stronger.R
import kotlin.math.hypot
import kotlin.math.min

/**
 * Google Sans Flex, pre-instanced (see README) at full roundness for brand styles and half for
 * plain text, so type feels as soft as the shapes around it.
 */
private val Brand = FontFamily(
    Font(R.font.gsf_r100_w400, FontWeight.W400),
    Font(R.font.gsf_r100_w500, FontWeight.W500),
    Font(R.font.gsf_r100_w600, FontWeight.W600),
    Font(R.font.gsf_r100_w700, FontWeight.W700),
    Font(R.font.gsf_r100_w800, FontWeight.W800),
)

private val Plain = FontFamily(
    Font(R.font.gsf_r50_w400, FontWeight.W400),
    Font(R.font.gsf_r50_w500, FontWeight.W500),
    Font(R.font.gsf_r50_w600, FontWeight.W600),
    Font(R.font.gsf_r50_w700, FontWeight.W700),
    Font(R.font.gsf_r50_w800, FontWeight.W800),
)

private fun TextStyle.brand() = copy(fontFamily = Brand)
private fun TextStyle.plain() = copy(fontFamily = Plain)

// M3 Expressive emphasized weights: Medium for display/headline/title large/body, Bold for title
// medium/small and labels. The library defaults put everything at Medium, so set them here.
private fun TextStyle.medium() = copy(fontWeight = FontWeight.Medium)
private fun TextStyle.bold() = copy(fontWeight = FontWeight.Bold)

private val AppTypography = Typography().let { t ->
    t.copy(
        displayLarge = t.displayLarge.brand(), displayMedium = t.displayMedium.brand(), displaySmall = t.displaySmall.brand(),
        headlineLarge = t.headlineLarge.brand(), headlineMedium = t.headlineMedium.brand(), headlineSmall = t.headlineSmall.brand(),
        titleLarge = t.titleLarge.brand(), titleMedium = t.titleMedium.plain(), titleSmall = t.titleSmall.plain(),
        bodyLarge = t.bodyLarge.plain(), bodyMedium = t.bodyMedium.plain(), bodySmall = t.bodySmall.plain(),
        labelLarge = t.labelLarge.plain(), labelMedium = t.labelMedium.plain(), labelSmall = t.labelSmall.plain(),
        displayLargeEmphasized = t.displayLargeEmphasized.brand().medium(), displayMediumEmphasized = t.displayMediumEmphasized.brand().medium(),
        displaySmallEmphasized = t.displaySmallEmphasized.brand().medium(), headlineLargeEmphasized = t.headlineLargeEmphasized.brand().medium(),
        headlineMediumEmphasized = t.headlineMediumEmphasized.brand().medium(), headlineSmallEmphasized = t.headlineSmallEmphasized.brand().medium(),
        titleLargeEmphasized = t.titleLargeEmphasized.brand().medium(), titleMediumEmphasized = t.titleMediumEmphasized.plain().bold(),
        titleSmallEmphasized = t.titleSmallEmphasized.plain().bold(), bodyLargeEmphasized = t.bodyLargeEmphasized.plain().medium(),
        bodyMediumEmphasized = t.bodyMediumEmphasized.plain().medium(), bodySmallEmphasized = t.bodySmallEmphasized.plain().medium(),
        labelLargeEmphasized = t.labelLargeEmphasized.plain().bold(), labelMediumEmphasized = t.labelMediumEmphasized.plain().bold(),
        labelSmallEmphasized = t.labelSmallEmphasized.plain().bold(),
    )
}

/** Material's usual tones (0 black, 100 white) for a container and what's on it in the dark. */
private const val DARK_CONTAINER = 30.0
private const val ON_DARK_CONTAINER = 90.0

/** Containers up to this tone are dark enough to leave as the phone made them. */
private const val LIGHTEST_DARK_CONTAINER = 45.0

/** The usual tones for a button or progress ring in the dark, and for what's on it. */
private const val DARK_ACCENT = 80.0
private const val ON_DARK_ACCENT = 20.0
private const val LIGHTEST_DARK_ACCENT = 84.0

private fun Color.tone(): Double = DoubleArray(3).also { ColorUtils.colorToLAB(toArgb(), it) }[0]

/** The same hue at another tone, less colourful where the screen couldn't show that much at it. */
private fun Color.atTone(tone: Double): Color {
    val lab = DoubleArray(3).also { ColorUtils.colorToLAB(toArgb(), it) }
    val keep = min(1.0, 40 / hypot(lab[1], lab[2]).coerceAtLeast(1.0))
    return Color(ColorUtils.LABToColor(tone, lab[1] * keep, lab[2] * keep))
}

/**
 * Newer Android versions follow Material's 2025 colours, whose dark schemes have light, vivid containers:
 * the tertiary one nearly always, the primary one with some wallpaper styles. They fill whole cards and
 * screens here, so too light ones are brought down to the tone dark containers had before. The accents
 * can be nearly white, which glares on a big button, so those come down to their earlier tone too.
 */
internal fun ColorScheme.properlyDark(): ColorScheme {
    fun pair(container: Color, on: Color) =
        if (container.tone() <= LIGHTEST_DARK_CONTAINER) container to on else container.atTone(DARK_CONTAINER) to container.atTone(ON_DARK_CONTAINER)
    fun accent(accent: Color, on: Color) =
        if (accent.tone() <= LIGHTEST_DARK_ACCENT) accent to on else accent.atTone(DARK_ACCENT) to accent.atTone(ON_DARK_ACCENT)
    val (primaryAccent, onPrimaryAccent) = accent(primary, onPrimary)
    val (secondaryAccent, onSecondaryAccent) = accent(secondary, onSecondary)
    val (tertiaryAccent, onTertiaryAccent) = accent(tertiary, onTertiary)
    val (primaryFill, onPrimaryFill) = pair(primaryContainer, onPrimaryContainer)
    val (secondaryFill, onSecondaryFill) = pair(secondaryContainer, onSecondaryContainer)
    val (tertiaryFill, onTertiaryFill) = pair(tertiaryContainer, onTertiaryContainer)
    val (errorFill, onErrorFill) = pair(errorContainer, onErrorContainer)
    return copy(
        primary = primaryAccent, onPrimary = onPrimaryAccent,
        secondary = secondaryAccent, onSecondary = onSecondaryAccent,
        tertiary = tertiaryAccent, onTertiary = onTertiaryAccent,
        primaryContainer = primaryFill, onPrimaryContainer = onPrimaryFill,
        secondaryContainer = secondaryFill, onSecondaryContainer = onSecondaryFill,
        tertiaryContainer = tertiaryFill, onTertiaryContainer = onTertiaryFill,
        errorContainer = errorFill, onErrorContainer = onErrorFill,
    )
}

/** Where the phone's dark colours come from. Tests swap it, since Robolectric only has an old, dark palette. */
@VisibleForTesting internal var phoneDarkScheme: (Context) -> ColorScheme = ::dynamicDarkColorScheme

@Composable
fun StrongerTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scheme = if (isSystemInDarkTheme()) phoneDarkScheme(context).properlyDark() else dynamicLightColorScheme(context)
    MaterialExpressiveTheme(
        colorScheme = scheme,
        motionScheme = MotionScheme.expressive(),
        typography = AppTypography,
        content = content,
    )
}
