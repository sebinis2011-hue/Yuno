package com.yuno

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/**
 * Heavy rounded face for titles (header, section titles, video titles). Pixel ships a
 * rounded sans; other devices fall back to the regular sans at the same weight.
 */
val RoundedHeavy = FontFamily(
    Font(DeviceFontFamilyName("sans-serif-rounded"), weight = FontWeight.ExtraBold),
    Font(DeviceFontFamilyName("sans-serif-rounded"), weight = FontWeight.Bold),
    Font(DeviceFontFamilyName("sans-serif"), weight = FontWeight.ExtraBold),
    Font(DeviceFontFamilyName("sans-serif"), weight = FontWeight.Bold),
)

/**
 * SF Pro Display with Yuno's weight mapping: the regular file carries W400 and W500,
 * the medium cut W600, semibold W700 and bold W800.
 */
val SfProDisplay = FontFamily(
    Font(R.font.sf_pro_display_regular, FontWeight.W400),
    Font(R.font.sf_pro_display_regular, FontWeight.W500),
    Font(R.font.sf_pro_display_medium, FontWeight.W600),
    Font(R.font.sf_pro_display_semibold, FontWeight.W700),
    Font(R.font.sf_pro_display_bold, FontWeight.W800),
)

/** Applies [family] to every style in the scale. */
private fun Typography.withFamily(family: FontFamily) = Typography(
    displayLarge = displayLarge.copy(fontFamily = family),
    displayMedium = displayMedium.copy(fontFamily = family),
    displaySmall = displaySmall.copy(fontFamily = family),
    headlineLarge = headlineLarge.copy(fontFamily = family),
    headlineMedium = headlineMedium.copy(fontFamily = family),
    headlineSmall = headlineSmall.copy(fontFamily = family),
    titleLarge = titleLarge.copy(fontFamily = family),
    titleMedium = titleMedium.copy(fontFamily = family),
    titleSmall = titleSmall.copy(fontFamily = family),
    bodyLarge = bodyLarge.copy(fontFamily = family),
    bodyMedium = bodyMedium.copy(fontFamily = family),
    bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family),
    labelMedium = labelMedium.copy(fontFamily = family),
    labelSmall = labelSmall.copy(fontFamily = family),
)

/** The default type scale, drawn in SF Pro Display rather than the system face. */
private val AppTypography = Typography().withFamily(SfProDisplay)

/**
 * BitChord's type scale (artist pages, settings), drawn in this app's face.
 * Display 34/800/−0.5, headline 22/700, title 16/600, body 16 and 14 at 400.
 */
internal val BitChordTypography = Typography(
    displayLarge = TextStyle(fontWeight = FontWeight.W800, fontSize = 34.sp, letterSpacing = (-0.5).sp),
    headlineLarge = TextStyle(fontWeight = FontWeight.W800, fontSize = 30.sp, letterSpacing = (-0.4).sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.W700, fontSize = 22.sp, letterSpacing = (-0.25).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.W700, fontSize = 20.sp, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.W600, fontSize = 16.sp, letterSpacing = 0.05.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.W400, fontSize = 16.sp, letterSpacing = 0.2.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.W400, fontSize = 14.sp, letterSpacing = 0.3.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.W600, fontSize = 12.sp, letterSpacing = 0.25.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.W600, fontSize = 11.sp, letterSpacing = 0.3.sp),
).withFamily(SfProDisplay)

/**
 * Fixed dark and light schemes: white on black, black on white.
 * No wallpaper colors and no named palettes. The container steps are the same
 * grays, so cards, sheets and the nav stay apart without taking on a tint.
 */
/**
 * Yuno Fusion palette: Aurora supplies the cool, adaptive-feeling cyan;
 * Pulse contributes a clear active-state accent; Nebula keeps the surfaces
 * deep and quiet. Surfaces stay close to neutral so thumbnails remain vivid.
 * The palette is deliberately static and cheap to resolve on low-memory devices.
 */
private val DarkColors = darkColorScheme(
    primary = Color(0xFF9ADCF5),
    onPrimary = Color(0xFF06212B),
    primaryContainer = Color(0xFF153B4B),
    onPrimaryContainer = Color(0xFFD8F4FF),
    secondary = Color(0xFFC3B7FF),
    onSecondary = Color(0xFF28204D),
    secondaryContainer = Color(0xFF39305F),
    onSecondaryContainer = Color(0xFFE9E3FF),
    tertiary = Color(0xFFFFB9D5),
    onTertiary = Color(0xFF4B2036),
    tertiaryContainer = Color(0xFF633149),
    onTertiaryContainer = Color(0xFFFFD9E8),
    background = Color(0xFF080B12),
    onBackground = Color(0xFFF1F4FA),
    surface = Color(0xFF0E131D),
    onSurface = Color(0xFFF1F4FA),
    surfaceVariant = Color(0xFF192231),
    onSurfaceVariant = Color(0xFFB3C0D0),
    outline = Color(0xFF344355),
    outlineVariant = Color(0xFF263446),
    inverseSurface = Color(0xFFE9F1F8),
    inverseOnSurface = Color(0xFF17212C),
    inversePrimary = Color(0xFF17647E),
    surfaceDim = Color(0xFF080B12),
    surfaceBright = Color(0xFF303B4C),
    surfaceContainerLowest = Color(0xFF06080D),
    surfaceContainerLow = Color(0xFF0E131D),
    surfaceContainer = Color(0xFF141C29),
    surfaceContainerHigh = Color(0xFF1C2737),
    surfaceContainerHighest = Color(0xFF263346),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF176B87),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD5F1FA),
    onPrimaryContainer = Color(0xFF062B39),
    secondary = Color(0xFF6252A0),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9E2FF),
    onSecondaryContainer = Color(0xFF251B54),
    tertiary = Color(0xFF914D70),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFD9E8),
    onTertiaryContainer = Color(0xFF3D142A),
    background = Color(0xFFF7FAFD),
    onBackground = Color(0xFF151C27),
    surface = Color(0xFFF9FBFE),
    onSurface = Color(0xFF151C27),
    surfaceVariant = Color(0xFFEAF0F7),
    onSurfaceVariant = Color(0xFF465466),
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFDCE4ED),
    inverseSurface = Color(0xFF202B39),
    inverseOnSurface = Color(0xFFEAF1F8),
    inversePrimary = Color(0xFF9ADCF5),
    surfaceDim = Color(0xFFD9E2EC),
    surfaceBright = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF4F7FB),
    surfaceContainer = Color(0xFFEFF3F8),
    surfaceContainerHigh = Color(0xFFE7EDF4),
    surfaceContainerHighest = Color(0xFFDDE6F0),
)

/** System, Light or Dark, persisted; an older "amoled" choice reads as Dark. */
object ThemeSettings {
    private var prefs: SharedPreferences? = null

    var mode by mutableStateOf("dark")
        private set

    fun init(context: Context) {
        val p = context.getSharedPreferences("appearance", Context.MODE_PRIVATE).also { prefs = it }
        mode = when (val stored = p.getString("mode", "dark")) {
            "light", "system", "dark" -> stored
            else -> "dark"
        }
    }

    fun chooseMode(value: String) {
        mode = value
        prefs?.edit()?.putString("mode", value)?.apply()
    }
}

@Composable
fun isDarkTheme(): Boolean = when (ThemeSettings.mode) {
    "light" -> false
    "dark" -> true
    else -> isSystemInDarkTheme()
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YunoTheme(content: @Composable () -> Unit) {
    val dark = isDarkTheme()
    val scheme = if (dark) DarkColors else LightColors
    SystemBars(dark, scheme.background)
    MaterialTheme(colorScheme = scheme, shapes = ExpressiveShapes, typography = AppTypography) {
        CompositionLocalProvider(
            // No tap ripples anywhere: press feedback is the scale-down from Motion.kt.
            LocalRippleConfiguration provides null,
            // Text and icons without an explicit color follow the theme. Without this they
            // default to black, which vanished on dark surfaces (the dark-mode bug).
            LocalContentColor provides scheme.onSurface,
            // Text in its own direction, laid out as in English (see AndroidManifest's supportsRtl).
            LocalTextStyle provides LocalTextStyle.current.merge(OwnDirectionText),
            content = content,
        )
    }
}

/**
 * The layout is the English one on every phone (supportsRtl="false", Derek, 2026-10-30: nothing
 * moves on an Arabic phone), but each text runs in its own direction (Unicode's first strong
 * letter): an Arabic title right to left, so its punctuation lands where it belongs, still
 * left-aligned like the English. Compose's default gave every text the layout's direction, so an
 * Arabic title's full stop showed at its start. Every Text here reads [LocalTextStyle] (none passes
 * a typography style); text fields set the same two fields on their own [TextStyle].
 */
internal val OwnDirectionText = TextStyle(textDirection = TextDirection.Content, textAlign = TextAlign.Left)

/**
 * Whether the phone's language is written right to left (Arabic, Hebrew, Persian, Urdu…). The app's
 * layout ignores it (supportsRtl="false"), so this is read from the locale, not the layout direction.
 */
@Composable
fun rememberRtlLanguage(): Boolean {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) { android.text.TextUtils.getLayoutDirectionFromLocale(locale) == android.view.View.LAYOUT_DIRECTION_RTL }
}

/** True while the open player scrims the status bar over its video (icon colour follows the scrim). */
object StatusBarOverVideo {
    var on by mutableStateOf(false)
    /** The Shorts tab: video under both system bars, so both bars' icons go white. */
    var shorts by mutableStateOf(false)
}

/**
 * Status/navigation bar icon colors and the window background follow the app's mode,
 * not the phone's: with Light forced on a dark-mode phone the icons would otherwise be
 * white on white (from Ledgii's SystemBars).
 */
@Composable
private fun SystemBars(dark: Boolean, windowBg: Color) {
    val view = LocalView.current
    if (view.isInEditMode) return
    val navOverVideo = StatusBarOverVideo.shorts
    val videoTopTint = VideoTopSampler.topLuminance
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = when {
            StatusBarOverVideo.shorts -> false
            StatusBarOverVideo.on -> !videoStatusUsesLightIcons(videoTopTint)
            else -> !dark
        }
        controller.isAppearanceLightNavigationBars = !dark && !navOverVideo
    }
    DisposableEffect(windowBg) {
        (view.context as? Activity)?.window?.setBackgroundDrawable(ColorDrawable(windowBg.toArgb()))
        onDispose { }
    }
}
