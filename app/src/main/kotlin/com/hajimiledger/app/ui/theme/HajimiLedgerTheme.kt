package com.hajimiledger.app.ui.theme

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.hajimiledger.app.data.AppThemeStyle

@Immutable
data class HajimiExtendedColors(
    val expenseText: Color,
    val incomeText: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val chartPalette: List<Color>,
    val hasCustomBackground: Boolean = false
)

val LocalHajimiColors = staticCompositionLocalOf {
    HajimiExtendedColors(
        expenseText = Color(0xFFB84A39),
        incomeText = Color(0xFF4D8B55),
        warningContainer = Color(0xFFFDECC8),
        onWarningContainer = Color(0xFF9A5B13),
        chartPalette = listOf(
            Color(0xFFC26D3A),
            Color(0xFFE09F3E),
            Color(0xFF4D8B55),
            Color(0xFF8C6D62),
            Color(0xFFD4A373),
            Color(0xFF6B705C)
        )
    )
}

// Scheme B: Warm Cream Catgirl (Hajimi signature)
private val WarmCreamScheme = lightColorScheme(
    primary = Color(0xFFC26D3A),
    onPrimary = Color(0xFFFFFDF9),
    primaryContainer = Color(0xFFF6E3D2),
    onPrimaryContainer = Color(0xFF6E3210),
    secondary = Color(0xFF8C6D62),
    onSecondary = Color(0xFFFFFDF9),
    secondaryContainer = Color(0xFFF5ECE0),
    onSecondaryContainer = Color(0xFF4B372E),
    background = Color(0xFFFBF7F0),
    onBackground = Color(0xFF3B2F2F),
    surface = Color(0xFFFFFDF9),
    onSurface = Color(0xFF3B2F2F),
    surfaceVariant = Color(0xFFF4E9DC),
    onSurfaceVariant = Color(0xFF7B695B),
    outline = Color(0xFFE5D5C3),
    error = Color(0xFFB84A39),
    onError = Color(0xFFFFFFFF)
)

// Scheme D: Material You Lavender
private val MaterialYouScheme = lightColorScheme(
    primary = Color(0xFF6750A4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    secondary = Color(0xFF625B71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8DEF8),
    onSecondaryContainer = Color(0xFF1D192B),
    background = Color(0xFFFAF8FF),
    onBackground = Color(0xFF1D1B20),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1D1B20),
    surfaceVariant = Color(0xFFF3EDF7),
    onSurfaceVariant = Color(0xFF625B71),
    outline = Color(0xFFE0D7E8),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

// Scheme A: Minimal Clean White
private val MinimalWhiteScheme = lightColorScheme(
    primary = Color(0xFF111827),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE5E7EB),
    onPrimaryContainer = Color(0xFF111827),
    secondary = Color(0xFF059669),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEEF2F6),
    onSecondaryContainer = Color(0xFF1F2937),
    background = Color(0xFFF6F7F9),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFEEF2F6),
    onSurfaceVariant = Color(0xFF6B7280),
    outline = Color(0xFFE5E7EB),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF)
)

// Scheme C: Geek AMOLED Dark
private val AmoledDarkScheme = darkColorScheme(
    primary = Color(0xFF2DD4BF),
    onPrimary = Color(0xFF06201E),
    primaryContainer = Color(0xFF133836),
    onPrimaryContainer = Color(0xFF5EEAD4),
    secondary = Color(0xFF60A5FA),
    onSecondary = Color(0xFF0B192C),
    secondaryContainer = Color(0xFF1E2733),
    onSecondaryContainer = Color(0xFFCBD5E1),
    background = Color(0xFF0B0F14),
    onBackground = Color(0xFFF3F4F6),
    surface = Color(0xFF151B23),
    onSurface = Color(0xFFF3F4F6),
    surfaceVariant = Color(0xFF1E2733),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF243040),
    error = Color(0xFFFB7185),
    onError = Color(0xFF2B0710)
)

@Composable
fun HajimiLedgerTheme(
    themeStyle: AppThemeStyle = AppThemeStyle.WARM_CREAM,
    useDynamicColor: Boolean = false,
    hasCustomBackground: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when (themeStyle) {
        AppThemeStyle.WARM_CREAM -> WarmCreamScheme
        AppThemeStyle.MATERIAL_YOU -> {
            if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dynamicLightColorScheme(context)
            } else {
                MaterialYouScheme
            }
        }
        AppThemeStyle.MINIMAL_WHITE -> MinimalWhiteScheme
        AppThemeStyle.AMOLED_DARK -> AmoledDarkScheme
    }

    val extended = when (themeStyle) {
        AppThemeStyle.WARM_CREAM -> HajimiExtendedColors(
            expenseText = Color(0xFFB84A39),
            incomeText = Color(0xFF4D8B55),
            warningContainer = Color(0xFFFDECC8),
            onWarningContainer = Color(0xFF9A5B13),
            chartPalette = listOf(
                Color(0xFFC26D3A), Color(0xFFE09F3E), Color(0xFF4D8B55),
                Color(0xFF8C6D62), Color(0xFFD4A373), Color(0xFF6B705C)
            ),
            hasCustomBackground = hasCustomBackground
        )
        AppThemeStyle.MATERIAL_YOU -> HajimiExtendedColors(
            expenseText = Color(0xFFB3261E),
            incomeText = Color(0xFF1E8E3E),
            warningContainer = Color(0xFFFFF0C2),
            onWarningContainer = Color(0xFF7D5700),
            chartPalette = listOf(
                Color(0xFF6750A4), Color(0xFF386A20), Color(0xFF0061A4),
                Color(0xFFB3261E), Color(0xFF7D5260), Color(0xFF006A6A)
            ),
            hasCustomBackground = hasCustomBackground
        )
        AppThemeStyle.MINIMAL_WHITE -> HajimiExtendedColors(
            expenseText = Color(0xFF111827),
            incomeText = Color(0xFF059669),
            warningContainer = Color(0xFFFEF3C7),
            onWarningContainer = Color(0xFF92400E),
            chartPalette = listOf(
                Color(0xFF111827), Color(0xFF059669), Color(0xFF3B82F6),
                Color(0xFFF59E0B), Color(0xFF6B7280), Color(0xFF8B5CF6)
            ),
            hasCustomBackground = hasCustomBackground
        )
        AppThemeStyle.AMOLED_DARK -> HajimiExtendedColors(
            expenseText = Color(0xFFFB7185),
            incomeText = Color(0xFF34D399),
            warningContainer = Color(0xFF3A2812),
            onWarningContainer = Color(0xFFFBBF24),
            chartPalette = listOf(
                Color(0xFF2DD4BF), Color(0xFF60A5FA), Color(0xFFFB7185),
                Color(0xFFFBBF24), Color(0xFFA78BFA), Color(0xFF34D399)
            ),
            hasCustomBackground = hasCustomBackground
        )
    }

    CompositionLocalProvider(LocalHajimiColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}

/**
 * Renders the app root background: either the theme's solid background color or the user's
 * locally picked custom wallpaper with a theme-aware readability scrim.
 */
@Composable
fun HajimiWallpaperBox(
    customBackgroundPath: String?,
    overlayPercent: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var wallpaperBitmap by remember(customBackgroundPath) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(customBackgroundPath) {
        wallpaperBitmap = CustomBackgroundStorage.loadBitmapSafely(customBackgroundPath)?.asImageBitmap()
    }

    val scrimAlpha = (overlayPercent.coerceIn(30, 92) / 100f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        wallpaperBitmap?.let { bmp ->
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = scrimAlpha))
            )
        }
        content()
    }
}
