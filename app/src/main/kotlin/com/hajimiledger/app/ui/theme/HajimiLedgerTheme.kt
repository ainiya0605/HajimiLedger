package com.hajimiledger.app.ui.theme

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.hajimiledger.app.data.AppPreferences
import com.hajimiledger.app.data.AppThemeStyle
import com.hajimiledger.app.data.BackgroundScaleMode

@Immutable
data class HajimiExtendedColors(
    val expenseText: Color,
    val incomeText: Color,
    val neutralAmountText: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val chartPalette: List<Color>,
    val hasCustomBackground: Boolean = false,
    val cardOpacity: Float = 1f
)

val LocalHajimiColors = staticCompositionLocalOf {
    HajimiExtendedColors(
        expenseText = Color(0xFFB84A39),
        incomeText = Color(0xFF3E7A47),
        neutralAmountText = Color(0xFF4A3D36),
        warningContainer = Color(0xFFFDECC8),
        onWarningContainer = Color(0xFF7D490D),
        chartPalette = listOf(
            Color(0xFFC26D3A),
            Color(0xFFD9902B),
            Color(0xFF4D8B55),
            Color(0xFF8C6D62),
            Color(0xFFC99562),
            Color(0xFF6B705C)
        )
    )
}

/**
 * Typography division per v0.2 UI spec:
 * - Serif/editorial warmth ONLY for page headlines and large titles
 * - Clean system sans-serif for body, labels, and captions
 * - Tabular numerals ("tnum") helper applied to every money value
 */
private val HajimiTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp
    )
)

/**
 * Helper for consistent tabular lining numerals across all currency values.
 */
fun TextStyle.tabularNums(): TextStyle = copy(fontFeatureSettings = "tnum")

// Scheme B: Warm Cream Catgirl — ALL surfaceContainer*, surfaceTint, and outlineVariant explicitly warm!
// Zero default Material 3 lavender bleed in AlertDialog, BottomSheet, NavigationBar, or Divider.
private val WarmCreamScheme = lightColorScheme(
    primary = Color(0xFFC26D3A),
    onPrimary = Color(0xFFFFFDF9),
    primaryContainer = Color(0xFFF6E3D2),
    onPrimaryContainer = Color(0xFF5C280B),
    secondary = Color(0xFF7D5F53),
    onSecondary = Color(0xFFFFFDF9),
    secondaryContainer = Color(0xFFF3E7D8),
    onSecondaryContainer = Color(0xFF3F2E26),
    tertiary = Color(0xFF4D8B55),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE0F0E2),
    onTertiaryContainer = Color(0xFF1F4D25),
    background = Color(0xFFFBF7F0),
    onBackground = Color(0xFF332622),
    surface = Color(0xFFFFFDF9),
    onSurface = Color(0xFF332622),
    surfaceVariant = Color(0xFFF3E8DA),
    onSurfaceVariant = Color(0xFF635147), // Contrast >= 6.5:1 on #FBF7F0 / #FFFDF9!
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFDF8F2),
    surfaceContainer = Color(0xFFF8F0E6),
    surfaceContainerHigh = Color(0xFFF3E8DA),
    surfaceContainerHighest = Color(0xFFEDE0CF),
    outline = Color(0xFFDCC9B5),
    outlineVariant = Color(0xFFE8D8C6),
    error = Color(0xFFB54130),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFCE4DF),
    onErrorContainer = Color(0xFF6B1E12)
)

// Scheme D: Material You Lavender — explicitly coherent tokens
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
    surfaceVariant = Color(0xFFF1ECF7),
    onSurfaceVariant = Color(0xFF4F485C),
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F4FC),
    surfaceContainer = Color(0xFFF1ECF7),
    surfaceContainerHigh = Color(0xFFECE5F4),
    surfaceContainerHighest = Color(0xFFE6DDEF),
    outline = Color(0xFFC9BFD6),
    outlineVariant = Color(0xFFE0D7EB),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B)
)

// Scheme A: Minimal Clean White — pure neutral grays, ZERO purple tint
private val MinimalWhiteScheme = lightColorScheme(
    primary = Color(0xFF18181B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE4E4E7),
    onPrimaryContainer = Color(0xFF18181B),
    secondary = Color(0xFF059669),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFECFDF5),
    onSecondaryContainer = Color(0xFF065F46),
    background = Color(0xFFF5F6F8),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFEEF0F3),
    onSurfaceVariant = Color(0xFF4B5563),
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF9FAFB),
    surfaceContainer = Color(0xFFF3F4F6),
    surfaceContainerHigh = Color(0xFFECEEF1),
    surfaceContainerHighest = Color(0xFFE5E7EB),
    outline = Color(0xFFD1D5DB),
    outlineVariant = Color(0xFFE5E7EB),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

// Scheme C: Geek AMOLED Dark — deep obsidian neutrals, ZERO purple tint
private val AmoledDarkScheme = darkColorScheme(
    primary = Color(0xFF2DD4BF),
    onPrimary = Color(0xFF06201E),
    primaryContainer = Color(0xFF133836),
    onPrimaryContainer = Color(0xFF5EEAD4),
    secondary = Color(0xFF60A5FA),
    onSecondary = Color(0xFF0B192C),
    secondaryContainer = Color(0xFF1E293B),
    onSecondaryContainer = Color(0xFFCBD5E1),
    background = Color(0xFF0B0F14),
    onBackground = Color(0xFFF3F4F6),
    surface = Color(0xFF151B23),
    onSurface = Color(0xFFF3F4F6),
    surfaceVariant = Color(0xFF1E2733),
    onSurfaceVariant = Color(0xFFA8B5C7),
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color(0xFF070A0E),
    surfaceContainerLow = Color(0xFF10151C),
    surfaceContainer = Color(0xFF151B23),
    surfaceContainerHigh = Color(0xFF1C2430),
    surfaceContainerHighest = Color(0xFF242E3D),
    outline = Color(0xFF334155),
    outlineVariant = Color(0xFF243040),
    error = Color(0xFFFB7185),
    onError = Color(0xFF2B0710),
    errorContainer = Color(0xFF4C1420),
    onErrorContainer = Color(0xFFFECDD3)
)

@Composable
fun HajimiLedgerTheme(
    themeStyle: AppThemeStyle = AppThemeStyle.WARM_CREAM,
    useDynamicColor: Boolean = false,
    hasCustomBackground: Boolean = false,
    cardOpacityPercent: Int = AppPreferences.DEFAULT_CARD_OPACITY_PERCENT,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val resolvedCardOpacity = if (hasCustomBackground) {
        cardOpacityPercent.coerceIn(
            AppPreferences.MIN_CARD_OPACITY_PERCENT,
            AppPreferences.MAX_CARD_OPACITY_PERCENT
        ) / 100f
    } else {
        1f
    }
    val colorScheme = when (themeStyle) {
        AppThemeStyle.WARM_CREAM -> WarmCreamScheme
        AppThemeStyle.MATERIAL_YOU -> {
            if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dynamicLightColorScheme(context).copy(surfaceTint = Color.Transparent)
            } else {
                MaterialYouScheme
            }
        }
        AppThemeStyle.MINIMAL_WHITE -> MinimalWhiteScheme
        AppThemeStyle.AMOLED_DARK -> AmoledDarkScheme
    }

    val extended = when (themeStyle) {
        AppThemeStyle.WARM_CREAM -> HajimiExtendedColors(
            expenseText = Color(0xFFB54130),
            incomeText = Color(0xFF3A7D44),
            neutralAmountText = Color(0xFF4A3D36),
            warningContainer = Color(0xFFFDECC8),
            onWarningContainer = Color(0xFF7D490D),
            chartPalette = listOf(
                Color(0xFFC26D3A), Color(0xFFD9902B), Color(0xFF4D8B55),
                Color(0xFF8C6D62), Color(0xFFC99562), Color(0xFF6B705C)
            ),
            hasCustomBackground = hasCustomBackground,
            cardOpacity = resolvedCardOpacity
        )
        AppThemeStyle.MATERIAL_YOU -> HajimiExtendedColors(
            expenseText = Color(0xFFB3261E),
            incomeText = Color(0xFF1E8E3E),
            neutralAmountText = Color(0xFF3C3647),
            warningContainer = Color(0xFFFFF0C2),
            onWarningContainer = Color(0xFF6D4A00),
            chartPalette = listOf(
                Color(0xFF6750A4), Color(0xFF386A20), Color(0xFF0061A4),
                Color(0xFFB3261E), Color(0xFF7D5260), Color(0xFF006A6A)
            ),
            hasCustomBackground = hasCustomBackground,
            cardOpacity = resolvedCardOpacity
        )
        AppThemeStyle.MINIMAL_WHITE -> HajimiExtendedColors(
            expenseText = Color(0xFF111827),
            incomeText = Color(0xFF059669),
            neutralAmountText = Color(0xFF4B5563),
            warningContainer = Color(0xFFFEF3C7),
            onWarningContainer = Color(0xFF78350F),
            chartPalette = listOf(
                Color(0xFF18181B), Color(0xFF059669), Color(0xFF2563EB),
                Color(0xFFD97706), Color(0xFF6B7280), Color(0xFF0891B2)
            ),
            hasCustomBackground = hasCustomBackground,
            cardOpacity = resolvedCardOpacity
        )
        AppThemeStyle.AMOLED_DARK -> HajimiExtendedColors(
            expenseText = Color(0xFFFB7185),
            incomeText = Color(0xFF34D399),
            neutralAmountText = Color(0xFFCBD5E1),
            warningContainer = Color(0xFF3A2812),
            onWarningContainer = Color(0xFFFCD34D),
            chartPalette = listOf(
                Color(0xFF2DD4BF), Color(0xFF60A5FA), Color(0xFFFB7185),
                Color(0xFFFBBF24), Color(0xFF818CF8), Color(0xFF34D399)
            ),
            hasCustomBackground = hasCustomBackground,
            cardOpacity = resolvedCardOpacity
        )
    }

    CompositionLocalProvider(LocalHajimiColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = HajimiTypography,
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
    scaleMode: BackgroundScaleMode = BackgroundScaleMode.FIT,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var wallpaperBitmap by remember(customBackgroundPath) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(customBackgroundPath) {
        wallpaperBitmap = CustomBackgroundStorage.loadBitmapSafely(customBackgroundPath)?.asImageBitmap()
    }

    val scrimAlpha = (overlayPercent.coerceIn(
        AppPreferences.MIN_BG_OVERLAY_PERCENT,
        AppPreferences.MAX_BG_OVERLAY_PERCENT
    ) / 100f)
    val contentScale = when (scaleMode) {
        BackgroundScaleMode.FIT -> ContentScale.Fit
        BackgroundScaleMode.CROP -> ContentScale.Crop
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        wallpaperBitmap?.let { bmp ->
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize()
            )
            if (scrimAlpha > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = scrimAlpha))
                )
            }
        }
        content()
    }
}
