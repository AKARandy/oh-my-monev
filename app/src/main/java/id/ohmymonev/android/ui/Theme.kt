package id.ohmymonev.android.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

// Calm, high-contrast base: near-white grouped background, white surfaces,
// one accent, hairline outlines. Color carries meaning, not decoration.
private val LightColors = lightColorScheme(
    primary = Color(0xFF0A6BFF),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7F0FF),
    onPrimaryContainer = Color(0xFF0A3D91),
    secondary = Color(0xFF0A3D91),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE7F0FF),
    onSecondaryContainer = Color(0xFF101215),
    tertiary = Color(0xFFE88D67),
    onTertiary = Color(0xFF0A3D91),
    tertiaryContainer = Color(0xFFFFF3E0),
    onTertiaryContainer = Color(0xFF5C3200),
    background = Color(0xFFF5F8FF),
    onBackground = Color(0xFF101215),
    surface = Color(0xFFFFFFFF),
    surfaceTint = Color(0xFF0A6BFF),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF5F8FF),
    surfaceContainer = Color(0xFFF5F8FF),
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE7F0FF),
    onSurface = Color(0xFF101215),
    surfaceVariant = Color(0xFFF6F7F9),
    onSurfaceVariant = Color(0xFF5F6570),
    outline = Color(0xFFC9CDD4),
    outlineVariant = Color(0xFFE6E8EC),
    error = Color(0xFFDB162F),
    onError = Color.White,
    errorContainer = Color(0xFFFCE8E6),
    onErrorContainer = Color(0xFF7A1210),
)

// Neutral obsidian dark theme: #070708 canvas, #131416 cards, crisp white headings,
// and darker surfaceVariant (#0D0E10) so disabled cards recede visually.
private val DarkColors = darkColorScheme(
    primary = Color(0xFF5B9DFF),
    onPrimary = Color(0xFF061A3A),
    primaryContainer = Color(0xFF172A45),
    onPrimaryContainer = Color(0xFFD6E6FF),
    secondary = Color(0xFFF2F2F5),
    onSecondary = Color(0xFF131416),
    secondaryContainer = Color(0xFF1E2024),
    onSecondaryContainer = Color(0xFFF2F2F5),
    tertiary = Color(0xFFEFA17D),
    onTertiary = Color(0xFF471E09),
    tertiaryContainer = Color(0xFF2B1C14),
    onTertiaryContainer = Color(0xFFFFDEC8),
    background = Color(0xFF070708),
    onBackground = Color(0xFFF2F2F5),
    surface = Color(0xFF131416),
    surfaceTint = Color(0xFF5B9DFF),
    surfaceContainerLowest = Color(0xFF070708),
    surfaceContainerLow = Color(0xFF0D0E10),
    surfaceContainer = Color(0xFF131416),
    surfaceContainerHigh = Color(0xFF1C1D21),
    surfaceContainerHighest = Color(0xFF25262B),
    onSurface = Color(0xFFF2F2F5),
    surfaceVariant = Color(0xFF0D0E10),
    onSurfaceVariant = Color(0xFF9A9CA3),
    outline = Color(0xFF3A3C44),
    outlineVariant = Color(0xFF25262B),
    error = Color(0xFFFF7B89),
    onError = Color(0xFF56000D),
    errorContainer = Color(0xFF38141A),
    onErrorContainer = Color(0xFFFFD9DD),
)

internal data class StatusColors(
    val checking: Color,
    val success: Color,
    val missing: Color,
    val neutral: Color,
    val loginRequired: Color,
    val warning: Color,
    val logError: Color,
    val logUnknown: Color,
)

private val LightStatusColors = StatusColors(
    checking = Color(0xFF0A3D91),
    success = Color(0xFF17613A),
    missing = Color(0xFFAA182E),
    neutral = Color(0xFF5F6570),
    loginRequired = Color(0xFF634197),
    warning = Color(0xFF815300),
    logError = Color(0xFFDB162F),
    logUnknown = Color(0xFF8A8F98),
)

private val DarkStatusColors = StatusColors(
    checking = Color(0xFF7CB4FF),
    success = Color(0xFF6AD999),
    missing = Color(0xFFFF7B89),
    neutral = Color(0xFF9A9CA3),
    loginRequired = Color(0xFFC5A3FF),
    warning = Color(0xFFF5BC5B),
    logError = Color(0xFFFF7B89),
    logUnknown = Color(0xFF8C8E96),
)

internal val LocalStatusColors = staticCompositionLocalOf { LightStatusColors }
internal val LocalDarkTheme = staticCompositionLocalOf { false }

private fun appTypography(colorScheme: ColorScheme): Typography = Typography().let { base ->
    base.copy(
        headlineMedium = base.headlineMedium.copy(
            color = colorScheme.secondary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 28.sp,
            lineHeight = 34.sp,
            letterSpacing = (-0.6).sp,
        ),
        titleLarge = base.titleLarge.copy(
            color = colorScheme.secondary,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.2).sp,
        ),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
        titleSmall = base.titleSmall.copy(fontSize = 16.sp, lineHeight = 22.sp),
        bodyLarge = base.bodyLarge.copy(fontSize = 17.sp, lineHeight = 24.sp),
        labelLarge = base.labelLarge.copy(fontSize = 15.sp, lineHeight = 20.sp),
        labelMedium = base.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 16.sp, lineHeight = 24.sp),
        bodySmall = base.bodySmall.copy(fontSize = 15.sp, lineHeight = 22.sp),
        labelSmall = base.labelSmall.copy(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
    )
}

private val LightTypography = appTypography(LightColors)
private val DarkTypography = appTypography(DarkColors)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun OhMyMonevTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    val typography = if (darkTheme) DarkTypography else LightTypography
    val statusColors = if (darkTheme) DarkStatusColors else LightStatusColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            if (Build.VERSION.SDK_INT < 35) {
                @Suppress("DEPRECATION")
                window.statusBarColor = colorScheme.background.toArgb()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = colorScheme.surface.toArgb()
                }
            }
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    CompositionLocalProvider(
        LocalStatusColors provides statusColors,
        LocalDarkTheme provides darkTheme,
    ) {
        MaterialTheme(colorScheme = colorScheme, typography = typography, content = content)
    }
}
