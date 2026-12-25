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
)

private val LightExtraColors = WorkLogExtraColors(
    topBar = Color(0xFF102F46),
    onTopBar = Color(0xFFFFFFFF),
    card = Color(0xFFFFFFFF),
    cardBorder = Color(0xFFE1E8EC),
    accent = Color(0xFF9BEFC7),
    onAccent = Color(0xFF102F46),
    accentSoft = Color(0xFFE1F1F6),
    success = Color(0xFF168263),
    successContainer = Color(0xFFD9F5EA),
    onSuccessContainer = Color(0xFF0A4737),
    warningContainer = Color(0xFFFFF4CC),
    onWarningContainer = Color(0xFF6B5200),
    neutralContainer = Color(0xFFE6EFF2),
    onNeutralContainer = Color(0xFF33505E),
    secondaryText = Color(0xFF526B78),
    background = Color(0xFFF4F7F9),
)

private val DarkExtraColors = WorkLogExtraColors(
    topBar = Color(0xFF16405C),
    onTopBar = Color(0xFFE8F4F7),
    card = Color(0xFF102F46),
    cardBorder = Color(0xFF2B4A5E),
    accent = Color(0xFF9BEFC7),
    onAccent = Color(0xFF082A1D),
    accentSoft = Color(0xFF163B53),
    success = Color(0xFF6ED9B3),
    successContainer = Color(0xFF103C33),
    onSuccessContainer = Color(0xFFC9F8E6),
    warningContainer = Color(0xFF4A3D12),
    onWarningContainer = Color(0xFFFFE7A3),
    neutralContainer = Color(0xFF1B3F55),
    onNeutralContainer = Color(0xFFC5D9E2),
    secondaryText = Color(0xFFA7C1CF),
    background = Color(0xFF0B1C28),
)

val LocalWorkLogColors = staticCompositionLocalOf { LightExtraColors }

private val LightColors = lightColorScheme(
    primary = Color(0xFF102F46),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E8EF),
    onPrimaryContainer = Color(0xFF102F46),
    secondary = Color(0xFF163B53),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCEBEF),
    onSecondaryContainer = Color(0xFF102F46),
    tertiary = Color(0xFF168263),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC9F3E4),
    onTertiaryContainer = Color(0xFF063B2B),
    background = Color(0xFFF4F7F9),
    onBackground = Color(0xFF173546),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF173546),
    surfaceVariant = Color(0xFFF1F7F9),
    onSurfaceVariant = Color(0xFF526B78),
    outline = Color(0xFFC7D9DF),
    outlineVariant = Color(0xFFDCE7EB),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE3EEF1),
    surfaceContainerLow = Color(0xFFF4F9FA),
    surfaceContainerLowest = Color(0xFFFFFFFF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9BEFC7),
    onPrimary = Color(0xFF062A1D),
    primaryContainer = Color(0xFF16404F),
    onPrimaryContainer = Color(0xFFD7F8EA),
    secondary = Color(0xFF9FC7DB),
    onSecondary = Color(0xFF062433),
    secondaryContainer = Color(0xFF163B53),
    onSecondaryContainer = Color(0xFFD7EDF6),
    tertiary = Color(0xFF9BEFC7),
    onTertiary = Color(0xFF062A1D),
    tertiaryContainer = Color(0xFF103C33),
    onTertiaryContainer = Color(0xFFC9F8E6),
    background = Color(0xFF0B1C28),
    onBackground = Color(0xFFE4F0F4),
    surface = Color(0xFF102F46),
    onSurface = Color(0xFFE4F0F4),
    surfaceVariant = Color(0xFF163B53),
    onSurfaceVariant = Color(0xFFB8CEDA),
    outline = Color(0xFF3E5D70),
    outlineVariant = Color(0xFF2B4A5E),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5E1715),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceContainer = Color(0xFF102F46),
    surfaceContainerHigh = Color(0xFF163B53),
    surfaceContainerHighest = Color(0xFF1C4359),
    surfaceContainerLow = Color(0xFF0E293D),
    surfaceContainerLowest = Color(0xFF091D2B),
)

private val WorkLogTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 23.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 23.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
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
