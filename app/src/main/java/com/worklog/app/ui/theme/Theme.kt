package com.worklog.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

data class WorkLogExtraColors(
    /** Strong brand surface for the hero card and the invoice header. */
    val topBar: Color,
    val onTopBar: Color,
    val card: Color,
    val cardBorder: Color,
    val accent: Color,
    val onAccent: Color,
    val accentSoft: Color,
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val neutralContainer: Color,
    val onNeutralContainer: Color,
    val secondaryText: Color,
    val background: Color,
    /** Second stop of the hero gradient (first stop is [topBar]). */
    val heroEnd: Color = topBar,
    /** Highlight text and icons placed on the dark hero surface. */
    val heroAccent: Color = accent,
    /** Soft brand tint for the selected bottom tab and similar quiet highlights. */
    val brandSoft: Color = accentSoft,
    val onBrandSoft: Color = onAccent,
    /** Muted background/text pairs for name avatars, picked by name so a client keeps its colour. */
    val avatars: List<Pair<Color, Color>> = emptyList(),
)

private val LightExtraColors = WorkLogExtraColors(
    topBar = Color(0xFF0E2338),
    onTopBar = Color(0xFFFFFFFF),
    card = Color(0xFFFFFFFF),
    cardBorder = Color(0xFFE4E9EF),
    accent = Color(0xFF0B7F5E),
    onAccent = Color(0xFFFFFFFF),
    accentSoft = Color(0xFFEAF1F7),
    success = Color(0xFF12805F),
    successContainer = Color(0xFFDDF4EA),
    onSuccessContainer = Color(0xFF0A4A37),
    warningContainer = Color(0xFFFFF1D2),
    onWarningContainer = Color(0xFF6B4A00),
    neutralContainer = Color(0xFFEDF1F5),
    onNeutralContainer = Color(0xFF3A4B5C),
    secondaryText = Color(0xFF5A6B7C),
    background = Color(0xFFF5F7FA),
    heroEnd = Color(0xFF1B4C72),
    heroAccent = Color(0xFF8FE6C2),
    brandSoft = Color(0xFFDCF2E8),
    onBrandSoft = Color(0xFF0B6B50),
    avatars = listOf(
        Color(0xFFDCE8F5) to Color(0xFF1D4A78),
        Color(0xFFDCF2E8) to Color(0xFF0B6B50),
        Color(0xFFF6E7D8) to Color(0xFF7A4210),
        Color(0xFFEBE3F5) to Color(0xFF51318A),
        Color(0xFFF7E1E4) to Color(0xFF8A2639),
        Color(0xFFE0EFF1) to Color(0xFF155E66),
    ),
)

private val DarkExtraColors = WorkLogExtraColors(
    topBar = Color(0xFF173A5C),
    onTopBar = Color(0xFFF2F6FA),
    card = Color(0xFF14212E),
    cardBorder = Color(0xFF243444),
    accent = Color(0xFF4FD1A5),
    onAccent = Color(0xFF062A1D),
    accentSoft = Color(0xFF1B2D3D),
    success = Color(0xFF6ED9B3),
    successContainer = Color(0xFF113B30),
    onSuccessContainer = Color(0xFFC9F8E6),
    warningContainer = Color(0xFF45380F),
    onWarningContainer = Color(0xFFFFE3A0),
    neutralContainer = Color(0xFF1E2E3D),
    onNeutralContainer = Color(0xFFC3D2DF),
    secondaryText = Color(0xFF9FB1C1),
    background = Color(0xFF0C1621),
    heroEnd = Color(0xFF0F5A57),
    heroAccent = Color(0xFF9BEFC7),
    brandSoft = Color(0xFF16392F),
    onBrandSoft = Color(0xFF9BEFC7),
    avatars = listOf(
        Color(0xFF1E3550) to Color(0xFFB9D5F2),
        Color(0xFF16392F) to Color(0xFF9BEFC7),
        Color(0xFF3D2E1E) to Color(0xFFF2CFA8),
        Color(0xFF2E2742) to Color(0xFFD6C6F2),
        Color(0xFF41242B) to Color(0xFFF2B8C2),
        Color(0xFF173A3E) to Color(0xFFA6E0E6),
    ),
)

val LocalWorkLogColors = staticCompositionLocalOf { LightExtraColors }

private val LightColors = lightColorScheme(
    primary = Color(0xFF0E2338),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE6F0),
    onPrimaryContainer = Color(0xFF0E2338),
    secondary = Color(0xFF1B4C72),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3ECF5),
    onSecondaryContainer = Color(0xFF0E2338),
    tertiary = Color(0xFF0B7F5E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDCF2E8),
    onTertiaryContainer = Color(0xFF063B2B),
    background = Color(0xFFF5F7FA),
    onBackground = Color(0xFF13212F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF13212F),
    surfaceVariant = Color(0xFFF0F3F7),
    onSurfaceVariant = Color(0xFF5A6B7C),
    outline = Color(0xFFCBD3DC),
    outlineVariant = Color(0xFFE4E9EF),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFBE2DF),
    onErrorContainer = Color(0xFF5C1410),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE8EDF2),
    surfaceContainerLow = Color(0xFFF7F9FB),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceTint = Color(0xFFFFFFFF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9BEFC7),
    onPrimary = Color(0xFF062A1D),
    primaryContainer = Color(0xFF173A5C),
    onPrimaryContainer = Color(0xFFDCEBF8),
    secondary = Color(0xFFA9C8E6),
    onSecondary = Color(0xFF0A2236),
    secondaryContainer = Color(0xFF1E3550),
    onSecondaryContainer = Color(0xFFDCEBF8),
    tertiary = Color(0xFF4FD1A5),
    onTertiary = Color(0xFF062A1D),
    tertiaryContainer = Color(0xFF113B30),
    onTertiaryContainer = Color(0xFFC9F8E6),
    background = Color(0xFF0C1621),
    onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF14212E),
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF1B2D3D),
    onSurfaceVariant = Color(0xFFB4C3D1),
    outline = Color(0xFF3A4D60),
    outlineVariant = Color(0xFF243444),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5E1715),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceContainer = Color(0xFF14212E),
    surfaceContainerHigh = Color(0xFF1B2D3D),
    surfaceContainerHighest = Color(0xFF223547),
    surfaceContainerLow = Color(0xFF111C27),
    surfaceContainerLowest = Color(0xFF0A131C),
    surfaceTint = Color(0xFF14212E),
)

private val WorkLogTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum",
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.4).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum",
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum",
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum",
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 23.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum",
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum",
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 23.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum",
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum",
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum",
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum",
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontFeatureSettings = "tnum",
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    ),
)

private val WorkLogShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
)

@Composable
fun WorkLogTheme(themeKey: String, content: @Composable () -> Unit) {
    val dark = when (themeKey) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val colors = if (dark) DarkColors else LightColors
    val extra = if (dark) DarkExtraColors else LightExtraColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findActivity() ?: return@SideEffect
            val window = activity.window
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }

    CompositionLocalProvider(LocalWorkLogColors provides extra) {
        MaterialTheme(
            colorScheme = colors,
            typography = WorkLogTypography,
            shapes = WorkLogShapes,
            content = content,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
