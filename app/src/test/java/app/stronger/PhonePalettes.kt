package app.stronger

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Dark palettes as current Android versions make them from the wallpaper (Material's 2025 colours, from
 * Google's material-color-utilities 0.4.0), with light tertiary and sometimes primary containers. Robolectric
 * only has an older palette, whose dark containers are all dark. Assign one to `phoneDarkScheme` to use it.
 */
val phonePalettes = mapOf(
    // The default style (tonal spot), as on the Pixel 9 whose full-screen timer came out pink.
    "purple" to darkColorScheme(
        primary = Color(0xFFCEC0EC), onPrimary = Color(0xFF453A5F), primaryContainer = Color(0xFF584C72), onPrimaryContainer = Color(0xFFEADEFF),
        inversePrimary = Color(0xFF65597F), secondary = Color(0xFFCCC2DB), onSecondary = Color(0xFF433D51), secondaryContainer = Color(0xFF3E384C),
        onSecondaryContainer = Color(0xFFC5BBD4), tertiary = Color(0xFFFFDBF1), onTertiary = Color(0xFF6F4663), tertiaryContainer = Color(0xFFFDC7EB),
        onTertiaryContainer = Color(0xFF663E5B), background = Color(0xFF0F0D12), onBackground = Color(0xFFEAE3EF), surface = Color(0xFF0F0D12),
        onSurface = Color(0xFFEAE3EF), surfaceVariant = Color(0xFF27242D), onSurfaceVariant = Color(0xFFAFA9B4), surfaceTint = Color(0xFFCEC0EC),
        inverseSurface = Color(0xFFFDF7FE), inverseOnSurface = Color(0xFF575459), error = Color(0xFFF97386), onError = Color(0xFF490013),
        errorContainer = Color(0xFF871C34), onErrorContainer = Color(0xFFFF97A3), outline = Color(0xFF78737E), outlineVariant = Color(0xFF4A4650),
        scrim = Color(0xFF000000), surfaceBright = Color(0xFF2E2B34), surfaceDim = Color(0xFF0F0D12), surfaceContainer = Color(0xFF1B181F),
        surfaceContainerHigh = Color(0xFF211E26), surfaceContainerHighest = Color(0xFF27242D), surfaceContainerLow = Color(0xFF141218), surfaceContainerLowest = Color(0xFF000000),
    ),
    "vibrantCyan" to darkColorScheme(
        primary = Color(0xFF89EFFF), onPrimary = Color(0xFF005963), primaryContainer = Color(0xFF00E7FE), onPrimaryContainer = Color(0xFF004F58),
        inversePrimary = Color(0xFF006975), secondary = Color(0xFF00D5FD), onSecondary = Color(0xFF004553), secondaryContainer = Color(0xFF00677C),
        onSecondaryContainer = Color(0xFFEDFAFF), tertiary = Color(0xFF78B0FF), onTertiary = Color(0xFF002F5C), tertiaryContainer = Color(0xFF5BA2FE),
        onTertiaryContainer = Color(0xFF002347), background = Color(0xFF001116), onBackground = Color(0xFFBAEEFF), surface = Color(0xFF001116),
        onSurface = Color(0xFFBAEEFF), surfaceVariant = Color(0xFF002A34), onSurfaceVariant = Color(0xFF7FB3C4), surfaceTint = Color(0xFF89EFFF),
        inverseSurface = Color(0xFFF1FBFF), inverseOnSurface = Color(0xFF255C6B), error = Color(0xFFFF716C), onError = Color(0xFF490006),
        errorContainer = Color(0xFF9F0519), onErrorContainer = Color(0xFFFFA8A3), outline = Color(0xFF497D8C), outlineVariant = Color(0xFF144E5D),
        scrim = Color(0xFF000000), surfaceBright = Color(0xFF00313C), surfaceDim = Color(0xFF001116), surfaceContainer = Color(0xFF001D24),
        surfaceContainerHigh = Color(0xFF00232C), surfaceContainerHighest = Color(0xFF002A34), surfaceContainerLow = Color(0xFF00161C), surfaceContainerLowest = Color(0xFF000000),
    ),
    "expressiveGreen" to darkColorScheme(
        primary = Color(0xFFEBFFE7), onPrimary = Color(0xFF366A3E), primaryContainer = Color(0xFFC0F9C2), onPrimaryContainer = Color(0xFF2E6137),
        inversePrimary = Color(0xFF366A3E), secondary = Color(0xFFE5BFA9), onSecondary = Color(0xFF543A2B), secondaryContainer = Color(0xFF372012),
        onSecondaryContainer = Color(0xFFC09D88), tertiary = Color(0xFFFFB692), onTertiary = Color(0xFF6F2C00), tertiaryContainer = Color(0xFFFFA272),
        onTertiaryContainer = Color(0xFF5F2500), background = Color(0xFF031108), onBackground = Color(0xFFC9EED4), surface = Color(0xFF031108),
        onSurface = Color(0xFFC9EED4), surfaceVariant = Color(0xFF0A2C1B), onSurfaceVariant = Color(0xFF90B39B), surfaceTint = Color(0xFFEBFFE7),
        inverseSurface = Color(0xFFEAFEEE), inverseOnSurface = Color(0xFF48594D), error = Color(0xFFFE7453), onError = Color(0xFF450900),
        errorContainer = Color(0xFF881F05), onErrorContainer = Color(0xFFFF9B82), outline = Color(0xFF5B7D67), outlineVariant = Color(0xFF2F4F3B),
        scrim = Color(0xFF000000), surfaceBright = Color(0xFF0D331F), surfaceDim = Color(0xFF031108), surfaceContainer = Color(0xFF061E11),
        surfaceContainerHigh = Color(0xFF082516), surfaceContainerHighest = Color(0xFF0A2C1B), surfaceContainerLow = Color(0xFF04170C), surfaceContainerLowest = Color(0xFF000000),
    ),
)
