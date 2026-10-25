package com.hashim.notepad.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.hashim.notepad.R

/*
 * Folio — the NotePad design language.
 *
 * Neutral canvas, clear sans-serif hierarchy and monochrome graphite actions.
 * Geist for app chrome; bundled Arabic-script fonts keep titles reliable offline.
 * Paper is an optional reading theme, never the default look of the workspace.
 *
 * Rules (see docs/DESIGN-SYSTEM.md):
 *  - The accent marks *the* primary action, the active tool, selection and recording. Nothing else.
 *  - Text colours: ink (primary), ink2 (secondary, labels), ink3 (meta/placeholder only).
 *  - Surfaces stack bg -> surface -> surface2 -> surface3; never invent new greys in a screen.
 */

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark"), SEPIA("Paper") }

object Settings {
    private const val PREFS = "notepad"
    private const val NEUTRAL_ACCENT_MIGRATED = "neutral_accent_v1"
    fun themeMode(context: Context): ThemeMode = runCatching { ThemeMode.valueOf(context.getSharedPreferences(PREFS, 0).getString("theme", "SYSTEM")!!) }.getOrDefault(ThemeMode.SYSTEM)
    fun setThemeMode(context: Context, mode: ThemeMode) { context.getSharedPreferences(PREFS, 0).edit().putString("theme", mode.name).apply() }
    fun useDynamicColor(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, 0)
        // Apply the requested neutral look once, even if an older build used a blue wallpaper accent.
        // Wallpaper accents remain available if the user explicitly enables them again later.
        if (!prefs.getBoolean(NEUTRAL_ACCENT_MIGRATED, false)) {
            prefs.edit().putBoolean("dynamic", false).putBoolean(NEUTRAL_ACCENT_MIGRATED, true).apply()
        }
        return prefs.getBoolean("dynamic", false)
    }
    fun setUseDynamicColor(context: Context, v: Boolean) { context.getSharedPreferences(PREFS, 0).edit().putBoolean("dynamic", v).apply() }
}

val LocalThemeMode = compositionLocalOf { ThemeMode.SYSTEM }

/** Paper colours a notebook can choose; stored in notebooks.cover_color as #RRGGBB. */
val PAPER_COLORS = listOf("#FFFFFF" to "White", "#FBF6E9" to "Cream", "#F1EFE6" to "Ivory", "#E8F0F2" to "Mist", "#1F1F22" to "Black")

/** Subject / folder colours: muted, print-like tones that sit well on warm paper in both themes. */
val SUBJECT_COLORS = listOf(
    "#C2532B" to "Persimmon", "#B7862C" to "Ochre", "#5F8A4E" to "Sage", "#2F7E7A" to "Teal",
    "#3E6FB0" to "Cobalt", "#6D5BB0" to "Iris", "#B0517A" to "Rose", "#6B655A" to "Graphite",
)

/* ------------------------------------------------------------------ colour */

@Immutable
data class Tokens(
    /** Window canvas. */
    val bg: Color,
    /** Raised surfaces: cards, sheets, dialogs, floating pills. */
    val surface: Color,
    /** Muted fill: chips, fields, selected rows, segmented tracks. */
    val surface2: Color,
    /** Hairline separators and outlines. */
    val border: Color,
    val page: Color,
    val pageInk: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val accent: Color,
    val onAccent: Color,
    val accentSoft: Color,
    val shadow: Color,
    val isDark: Boolean,
    /** Warm the rendered PDF bitmap toward the paper colour (Paper) or dim it (Dark). */
    val pageTint: Color?,
    /** Pressed / strongest neutral fill. */
    val surface3: Color = surface2,
    /** Stronger outline for focused fields and selected outlines. */
    val borderStrong: Color = border,
    /** Accent used as text on bg/surface (meets 4.5:1). */
    val accentInk: Color = accent,
    val success: Color = Color(0xFF2E7D4F),
    val successSoft: Color = Color(0x1F2E7D4F),
    val warning: Color = Color(0xFFA86A12),
    val warningSoft: Color = Color(0x1FA86A12),
    val danger: Color = Color(0xFFB42318),
    val dangerSoft: Color = Color(0x1AB42318),
    /** Sidebar / secondary-pane canvas (slightly deeper than bg). */
    val sidebar: Color = bg,
    /** Canvas behind pages in the editor and reader. */
    val desk: Color = bg,
    val scrim: Color = Color(0x66000000),
)

/** Modern Light — white and soft grey surfaces, graphite actions. */
val LightTokens = Tokens(
    bg = Color(0xFFF7F7F7), surface = Color.White, surface2 = Color(0xFFF0F0F0), border = Color(0xFFDFDFDF),
    page = Color.White, pageInk = Color(0xFF1C1C1C),
    ink = Color(0xFF1C1C1C), ink2 = Color(0xFF525252), ink3 = Color(0xFF686868),
    accent = Color(0xFF242424), onAccent = Color.White, accentSoft = Color(0xFFE7E7E7),
    shadow = Color(0x1F000000), isDark = false, pageTint = null,
    surface3 = Color(0xFFE3E3E3), borderStrong = Color(0xFFB1B1B1), accentInk = Color(0xFF242424),
    sidebar = Color(0xFFF1F1F1), desk = Color(0xFFEAEAEA), scrim = Color(0x66000000),
)

/** Folio Paper — soft ivory paper, warm-charcoal ink, PDF pages tinted to the paper. */
val PaperTokens = Tokens(
    bg = Color(0xFFF4F0E7), surface = Color(0xFFFBF9F3), surface2 = Color(0xFFEDE8DD), border = Color(0xFFDAD4C8),
    page = Color(0xFFFCFAF4), pageInk = Color(0xFF2A2925),
    ink = Color(0xFF2F2D28), ink2 = Color(0xFF625E55), ink3 = Color(0xFF7C776D),
    accent = Color(0xFF514B42), onAccent = Color(0xFFFFFDF7), accentSoft = Color(0xFFE5E0D6),
    shadow = Color(0x26332D24), isDark = false, pageTint = Color(0xFFFCFAF4),
    surface3 = Color(0xFFE3DED3), borderStrong = Color(0xFFBEB7A9), accentInk = Color(0xFF443F37),
    sidebar = Color(0xFFEEE9DE), desk = Color(0xFFE9E4DA), scrim = Color(0x5429231C),
)

/** Modern Dark — charcoal surfaces, soft white text and neutral selections. */
val DarkTokens = Tokens(
    bg = Color(0xFF141414), surface = Color(0xFF1E1E1E), surface2 = Color(0xFF292929), border = Color(0xFF383838),
    page = Color(0xFF202020), pageInk = Color(0xFFDCDCDC),
    ink = Color(0xFFF3F3F3), ink2 = Color(0xFFBBBBBB), ink3 = Color(0xFFA1A1A1),
    accent = Color(0xFFECECEC), onAccent = Color(0xFF171717), accentSoft = Color(0xFF333333),
    shadow = Color(0x66000000), isDark = true, pageTint = Color(0xFFD8D8D8),
    surface3 = Color(0xFF363636), borderStrong = Color(0xFF6E6E6E), accentInk = Color(0xFFF0F0F0),
    success = Color(0xFF6CC58F), successSoft = Color(0x266CC58F),
    warning = Color(0xFFE2B15C), warningSoft = Color(0x26E2B15C),
    danger = Color(0xFFF2877B), dangerSoft = Color(0x26F2877B),
    sidebar = Color(0xFF191919), desk = Color(0xFF101010), scrim = Color(0x99000000),
)

val LocalTokens = staticCompositionLocalOf { LightTokens }

/** Shorthand used by every screen: `val t = NotePadTheme.tokens`. */
object NotePadTheme {
    val tokens: Tokens @Composable @ReadOnlyComposable get() = LocalTokens.current
}

private fun Tokens.toScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent, onPrimary = onAccent, primaryContainer = accentSoft.compositeOver(surface), onPrimaryContainer = accentInk,
        secondary = ink, onSecondary = bg, secondaryContainer = surface2, onSecondaryContainer = ink,
        tertiary = accent, onTertiary = onAccent, tertiaryContainer = accentSoft.compositeOver(surface), onTertiaryContainer = accentInk,
        background = bg, onBackground = ink,
        surface = surface, onSurface = ink,
        surfaceVariant = surface2, onSurfaceVariant = ink2,
        surfaceContainerLowest = surface, surfaceContainerLow = surface, surfaceContainer = surface,
        surfaceContainerHigh = surface, surfaceContainerHighest = surface2,
        surfaceBright = surface, surfaceDim = surface2,
        surfaceTint = Color.Transparent,
        outline = borderStrong, outlineVariant = border,
        error = danger, onError = if (isDark) Color(0xFF2A0B07) else Color.White,
        errorContainer = dangerSoft.compositeOver(surface), onErrorContainer = danger,
        inverseSurface = ink, inverseOnSurface = bg, inversePrimary = accent,
        scrim = Color.Black,
    )
}

/* ------------------------------------------------------------------ shape */

val NotePadShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Corner radii, named by role so every screen rounds the same things the same way. */
object Radius {
    val xs = 6.dp
    val sm = 10.dp
    val md = 14.dp
    val lg = 20.dp
    val xl = 26.dp
    val sheet = 28.dp
    val cover = 12.dp
    val field = 14.dp
    val card = 20.dp
}

/** 4 dp spacing scale. */
object Space {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val xxxl = 32.dp
    val huge = 48.dp
}

/* ------------------------------------------------------------------ type */

/** Geist — every control, label and body string. */
val SansFamily = FontFamily(
    Font(R.font.geist_regular, FontWeight.Normal),
    Font(R.font.geist_medium, FontWeight.Medium),
    Font(R.font.geist_semibold, FontWeight.SemiBold),
    Font(R.font.geist_bold, FontWeight.Bold),
)

/** Compatibility alias for older chrome call sites: all interface titles now use Geist. */
val SerifFamily = SansFamily

val DisplayFamily = SansFamily

private val arabicTitle = FontFamily(
    Font(R.font.noto_naskh_arabic, FontWeight.Normal),
    Font(R.font.noto_naskh_arabic, FontWeight.Bold),
)

private fun String.hasArabicScript() = any { it in '\u0600'..'\u06FF' || it in '\u0750'..'\u077F' || it in '\u08A0'..'\u08FF' }

/** Sans for interface titles; Arabic-script titles get a bundled Naskh face without network requests. */
fun titleFontFamily(text: String): FontFamily = if (text.hasArabicScript()) arabicTitle else SansFamily

/** Sans equivalent of [titleFontFamily] for compact rows. */
fun sansTitleFontFamily(text: String): FontFamily = if (text.hasArabicScript()) arabicTitle else SansFamily

private val tight = LineHeightStyle(alignment = LineHeightStyle.Alignment.Center, trim = LineHeightStyle.Trim.None)
private fun sans(weight: FontWeight, size: Int, line: Int, tracking: Double = 0.0) = TextStyle(
    fontFamily = SansFamily, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false), lineHeightStyle = tight,
)
/**
 * Compact sans-serif hierarchy: titles identify the workspace without displacing note content.
 */
val NotePadTypography = Typography(
    displayLarge = sans(FontWeight.Bold, 36, 44, -0.8),
    displayMedium = sans(FontWeight.Bold, 32, 40, -0.7),
    displaySmall = sans(FontWeight.Bold, 28, 36, -0.6),
    headlineLarge = sans(FontWeight.SemiBold, 28, 36, -0.5),
    headlineMedium = sans(FontWeight.SemiBold, 24, 32, -0.4),
    headlineSmall = sans(FontWeight.SemiBold, 20, 28, -0.3),
    titleLarge = sans(FontWeight.SemiBold, 18, 24, -0.2),
    titleMedium = sans(FontWeight.SemiBold, 16, 22, -0.1),
    titleSmall = sans(FontWeight.SemiBold, 14, 20, 0.0),
    bodyLarge = sans(FontWeight.Normal, 16, 24, -0.1),
    bodyMedium = sans(FontWeight.Normal, 14, 20, 0.0),
    bodySmall = sans(FontWeight.Normal, 12, 17, 0.1),
    labelLarge = sans(FontWeight.Medium, 14, 18, 0.0),
    labelMedium = sans(FontWeight.Medium, 12, 16, 0.1),
    labelSmall = sans(FontWeight.Medium, 11, 14, 0.2),
)

/* ------------------------------------------------------------------ motion */

/** Motion tokens shared by every transition so the whole app moves with one personality. */
object Motion {
    val emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val emphasizedDecelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val emphasizedAccelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    val standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    const val short = 140
    const val medium = 220
    const val long = 320
    const val press = 90
    const val release = 220
    /** Tappable cards/tiles settle to this while pressed. */
    const val pressScale = 0.97f
    const val pressAlpha = 1f
    const val chrome = 220
    const val shared = 340
    /** Snappy, barely-bouncy spring for press feedback and selection capsules. */
    fun <T> snappy() = spring<T>(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
    /** Gentle spring for panels and sheets. */
    fun <T> gentle() = spring<T>(dampingRatio = 0.9f, stiffness = Spring.StiffnessLow)

    /** System animation scales are the Android accessibility/reduced-motion contract. */
    fun reducedMotion(context: Context): Boolean = runCatching {
        val resolver = context.contentResolver
        val animator = android.provider.Settings.Global.getFloat(
            resolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
        val transitions = android.provider.Settings.Global.getFloat(
            resolver,
            android.provider.Settings.Global.TRANSITION_ANIMATION_SCALE,
            1f,
        )
        animator == 0f || transitions == 0f
    }.getOrDefault(false)
}

@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { Motion.reducedMotion(context) }
}

/** Returns true when the active scheme is a dark one (so paper previews can pick contrasting defaults). */
val ColorScheme.isDark: Boolean get() = background.luminance() < 0.5f
private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

@Composable
fun NotePadTheme(mode: ThemeMode, dynamic: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; else -> false }
    val base = when {
        mode == ThemeMode.SEPIA -> PaperTokens
        dark -> DarkTokens
        else -> LightTokens
    }
    val tokens = remember(base, dynamic, dark) {
        if (dynamic && android.os.Build.VERSION.SDK_INT >= 31 && mode != ThemeMode.SEPIA) {
            val dyn = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            base.copy(accent = dyn.primary, onAccent = dyn.onPrimary, accentSoft = dyn.primary.copy(alpha = if (dark) 0.16f else 0.12f), accentInk = dyn.primary)
        } else base
    }
    val scheme = remember(tokens) { tokens.toScheme() }
    if (!view.isInEditMode) SideEffect {
        val activity = view.context.findActivity()
        activity?.window?.let { window ->
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            val lightBars = !tokens.isDark
            controller.isAppearanceLightStatusBars = lightBars
            controller.isAppearanceLightNavigationBars = lightBars
        }
    }
    CompositionLocalProvider(LocalThemeMode provides mode, LocalTokens provides tokens) {
        if (mode == ThemeMode.SEPIA) {
            PaperThemeSurface {
                MaterialTheme(colorScheme = scheme, shapes = NotePadShapes, typography = NotePadTypography, content = content)
            }
        } else {
            MaterialTheme(colorScheme = scheme, shapes = NotePadShapes, typography = NotePadTypography, content = content)
        }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}
