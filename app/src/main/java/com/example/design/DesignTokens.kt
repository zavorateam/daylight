package com.example.design

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.ThemeMode
import com.example.domain.ThemePaletteId

@Immutable
data class DaylightColorTokens(
    val id: ThemePaletteId,
    val displayName: String,
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surface2: Color,
    val surface3: Color,
    val text: Color,
    val muted: Color,
    val border: Color,
    val accent: Color,
    val accentText: Color,
    val secondary: Color,
    val secondaryText: Color,
    val teal: Color,
    val warning: Color,
    val danger: Color,
    val shadow: Color
)

@Immutable
data class DaylightShapeTokens(
    val screenCornerRadius: Dp = 28.dp
) {
    /** Single source of truth: DownMenuRadius always equals screenCornerRadius. */
    val downMenuRadius: Dp get() = screenCornerRadius
    val cardRadius: Dp get() = screenCornerRadius.coerceIn(0.dp, 36.dp)
    val innerRadius: Dp get() = (screenCornerRadius * 0.65f).coerceIn(0.dp, 22.dp)
    val chipRadius: Dp get() = 999.dp
}

@Immutable
data class DaylightScaleTokens(
    val cardScale: Float = 1f,
    val timeScale: Float = 1f,
    val surfaceOpacity: Float = 1f,
    val reduceMotion: Boolean = false,
    val hapticsEnabled: Boolean = true
)

data class DaylightPalettePair(
    val id: ThemePaletteId,
    val displayName: String,
    @StringRes val displayNameRes: Int,
    val dark: DaylightColorTokens,
    val light: DaylightColorTokens
) {
    fun resolve(useDark: Boolean): DaylightColorTokens = if (useDark) dark else light
}

object DaylightPalettes {
    val PlumCoralDark = DaylightColorTokens(
        id = ThemePaletteId.MIDNIGHT_PLUM,
        displayName = "Plum & Coral",
        isDark = true,
        background = Color(0xFF150A19),
        surface = Color(0xFF1E1025),
        surface2 = Color(0xFF281431),
        surface3 = Color(0xFF38203F),
        text = Color(0xFFFFF1FB),
        muted = Color(0xFFC0AABE),
        border = Color(0xFF4B3154),
        accent = Color(0xFFFF8296),
        accentText = Color(0xFF451020),
        secondary = Color(0xFFC5A4F2),
        secondaryText = Color(0xFF24133E),
        teal = Color(0xFF8BD8C8),
        warning = Color(0xFFF2C27D),
        danger = Color(0xFFFF8E89),
        shadow = Color(0x8C07020C)
    )

    val PlumCoralLight = DaylightColorTokens(
        id = ThemePaletteId.MIDNIGHT_PLUM,
        displayName = "Plum & Coral",
        isDark = false,
        background = Color(0xFFFBF0E9),
        surface = Color(0xFFFFF8F3),
        surface2 = Color(0xFFF4E3DC),
        surface3 = Color(0xFFEAD2CB),
        text = Color(0xFF39242A),
        muted = Color(0xFF806A6D),
        border = Color(0xFFE5C9C3),
        accent = Color(0xFFED7180),
        accentText = Color(0xFFFFF9F7),
        secondary = Color(0xFFC07D50),
        secondaryText = Color(0xFFFFF8F3),
        teal = Color(0xFF317D76),
        warning = Color(0xFFA66D28),
        danger = Color(0xFFB84C4A),
        shadow = Color(0x1F562B2B)
    )

    val OceanDark = DaylightColorTokens(
        id = ThemePaletteId.OCEAN,
        displayName = "Ocean",
        isDark = true,
        background = Color(0xFF101C28),
        surface = Color(0xFF172737),
        surface2 = Color(0xFF20364A),
        surface3 = Color(0xFF2A455C),
        text = Color(0xFFEAF7FF),
        muted = Color(0xFFA5C0CF),
        border = Color(0xFF2F5066),
        accent = Color(0xFF6BD7E5),
        accentText = Color(0xFF062B33),
        secondary = Color(0xFF9AAFFF),
        secondaryText = Color(0xFF192746),
        teal = Color(0xFF83DDC4),
        warning = Color(0xFFEFC078),
        danger = Color(0xFFFF9D9D),
        shadow = Color(0x80000812)
    )

    val OceanLight = DaylightColorTokens(
        id = ThemePaletteId.OCEAN,
        displayName = "Ocean",
        isDark = false,
        background = Color(0xFFEDF6FA),
        surface = Color(0xFFF7FCFF),
        surface2 = Color(0xFFDCECF4),
        surface3 = Color(0xFFCBE2EE),
        text = Color(0xFF152A38),
        muted = Color(0xFF537184),
        border = Color(0xFFBDD6E3),
        accent = Color(0xFF1289A7),
        accentText = Color(0xFFFFFFFF),
        secondary = Color(0xFF4A6FB5),
        secondaryText = Color(0xFFFFFFFF),
        teal = Color(0xFF1B8A7F),
        warning = Color(0xFFA66B1F),
        danger = Color(0xFFB9434E),
        shadow = Color(0x1E0D3650)
    )

    val LavenderDark = DaylightColorTokens(
        id = ThemePaletteId.LAVENDER,
        displayName = "Lavender",
        isDark = true,
        background = Color(0xFF181224),
        surface = Color(0xFF221A33),
        surface2 = Color(0xFF2D2242),
        surface3 = Color(0xFF3A2D54),
        text = Color(0xFFF5F0FF),
        muted = Color(0xFFB9ACC9),
        border = Color(0xFF4B3D68),
        accent = Color(0xFFBEA0F6),
        accentText = Color(0xFF251242),
        secondary = Color(0xFFE59BB8),
        secondaryText = Color(0xFF3E1C2D),
        teal = Color(0xFF8BD8CE),
        warning = Color(0xFFF0C684),
        danger = Color(0xFFFF96AA),
        shadow = Color(0x880B0416)
    )

    val LavenderLight = DaylightColorTokens(
        id = ThemePaletteId.LAVENDER,
        displayName = "Lavender",
        isDark = false,
        background = Color(0xFFF3EFFB),
        surface = Color(0xFFFBF9FF),
        surface2 = Color(0xFFEAE3F7),
        surface3 = Color(0xFFDDD3EF),
        text = Color(0xFF2F2741),
        muted = Color(0xFF776D89),
        border = Color(0xFFD5C9E6),
        accent = Color(0xFF8562CC),
        accentText = Color(0xFFFFFFFF),
        secondary = Color(0xFFBD6C8C),
        secondaryText = Color(0xFFFFFFFF),
        teal = Color(0xFF3E8780),
        warning = Color(0xFFA47A40),
        danger = Color(0xFFC65F78),
        shadow = Color(0x1F3A2553)
    )

    val GraphiteDark = DaylightColorTokens(
        id = ThemePaletteId.GRAPHITE,
        displayName = "Graphite",
        isDark = true,
        background = Color(0xFF14171B),
        surface = Color(0xFF1D2228),
        surface2 = Color(0xFF272D35),
        surface3 = Color(0xFF323943),
        text = Color(0xFFEDF0F3),
        muted = Color(0xFFAAB2BC),
        border = Color(0xFF3B444D),
        accent = Color(0xFFC4D0DF),
        accentText = Color(0xFF1B232E),
        secondary = Color(0xFF91A5BB),
        secondaryText = Color(0xFF17212B),
        teal = Color(0xFF91C6B8),
        warning = Color(0xFFE6C17B),
        danger = Color(0xFFE49C99),
        shadow = Color(0x6B000000)
    )

    val GraphiteLight = DaylightColorTokens(
        id = ThemePaletteId.GRAPHITE,
        displayName = "Graphite",
        isDark = false,
        background = Color(0xFFF1F4F7),
        surface = Color(0xFFFFFFFF),
        surface2 = Color(0xFFE4E9EF),
        surface3 = Color(0xFFD6DEE7),
        text = Color(0xFF1E2630),
        muted = Color(0xFF5D6B7A),
        border = Color(0xFFC8D2DD),
        accent = Color(0xFF3A4E66),
        accentText = Color(0xFFFFFFFF),
        secondary = Color(0xFF5E7794),
        secondaryText = Color(0xFFFFFFFF),
        teal = Color(0xFF2E7C73),
        warning = Color(0xFF9A6A22),
        danger = Color(0xFFB54848),
        shadow = Color(0x1C14202C)
    )

    // Backwards-compatible named aliases
    val MidnightPlum: DaylightColorTokens get() = PlumCoralDark
    val Sunrise: DaylightColorTokens get() = PlumCoralLight
    val Ocean: DaylightColorTokens get() = OceanDark
    val Lavender: DaylightColorTokens get() = LavenderLight
    val Graphite: DaylightColorTokens get() = GraphiteDark

    val PlumCoralPair = DaylightPalettePair(ThemePaletteId.MIDNIGHT_PLUM, "Plum & Coral", R.string.palette_plum_coral, PlumCoralDark, PlumCoralLight)
    val OceanPair = DaylightPalettePair(ThemePaletteId.OCEAN, "Ocean", R.string.palette_ocean, OceanDark, OceanLight)
    val LavenderPair = DaylightPalettePair(ThemePaletteId.LAVENDER, "Lavender", R.string.palette_lavender, LavenderDark, LavenderLight)
    val GraphitePair = DaylightPalettePair(ThemePaletteId.GRAPHITE, "Graphite", R.string.palette_graphite, GraphiteDark, GraphiteLight)

    /** Exactly 4 orthogonal color palettes; light/dark polarity comes strictly from ThemeMode. */
    val pairs: List<DaylightPalettePair> = listOf(
        PlumCoralPair,
        OceanPair,
        LavenderPair,
        GraphitePair
    )

    val all: List<DaylightColorTokens> = pairs.map { it.dark }

    fun normalizeId(id: ThemePaletteId): ThemePaletteId = when (id) {
        ThemePaletteId.MIDNIGHT_PLUM, ThemePaletteId.SUNRISE -> ThemePaletteId.MIDNIGHT_PLUM
        ThemePaletteId.OCEAN -> ThemePaletteId.OCEAN
        ThemePaletteId.LAVENDER -> ThemePaletteId.LAVENDER
        ThemePaletteId.GRAPHITE, ThemePaletteId.AMOLED_BLACK -> ThemePaletteId.GRAPHITE
    }

    fun pairById(id: ThemePaletteId): DaylightPalettePair = when (normalizeId(id)) {
        ThemePaletteId.MIDNIGHT_PLUM -> PlumCoralPair
        ThemePaletteId.OCEAN -> OceanPair
        ThemePaletteId.LAVENDER -> LavenderPair
        ThemePaletteId.GRAPHITE -> GraphitePair
        else -> PlumCoralPair
    }

    fun byId(id: ThemePaletteId, useDark: Boolean = true): DaylightColorTokens =
        pairById(id).resolve(useDark)
}

val TimeDisplayFontFamily: FontFamily = FontFamily(
    Font(R.font.abel, FontWeight.ExtraLight),
    Font(R.font.abel, FontWeight.Light),
    Font(R.font.abel, FontWeight.Normal)
)

val UiBodyFontFamily: FontFamily = FontFamily.SansSerif

val DaylightTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = TimeDisplayFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 84.sp,
        lineHeight = 80.sp,
        letterSpacing = (-2).sp,
        fontFeatureSettings = "tnum, lnum"
    ),
    headlineMedium = TextStyle(
        fontFamily = UiBodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleLarge = TextStyle(
        fontFamily = UiBodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 22.sp
    ),
    titleMedium = TextStyle(
        fontFamily = UiBodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    titleSmall = TextStyle(
        fontFamily = UiBodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = UiBodyFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = UiBodyFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    bodySmall = TextStyle(
        fontFamily = UiBodyFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = UiBodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = UiBodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 15.sp
    ),
    labelSmall = TextStyle(
        fontFamily = UiBodyFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 13.sp
    )
)

val LocalDaylightColors = staticCompositionLocalOf { DaylightPalettes.MidnightPlum }
val LocalDaylightShapes = staticCompositionLocalOf { DaylightShapeTokens() }
val LocalDaylightScale = staticCompositionLocalOf { DaylightScaleTokens() }

object DaylightTheme {
    val colors: DaylightColorTokens
        @Composable get() = LocalDaylightColors.current
    val shapes: DaylightShapeTokens
        @Composable get() = LocalDaylightShapes.current
    val scale: DaylightScaleTokens
        @Composable get() = LocalDaylightScale.current
}

@Composable
fun DaylightClockTheme(
    paletteId: ThemePaletteId = ThemePaletteId.MIDNIGHT_PLUM,
    themeMode: ThemeMode = ThemeMode.DARK,
    dynamicColor: Boolean = false,
    screenCornerRadius: Dp = 28.dp,
    cardScale: Float = 1f,
    timeScale: Float = 1f,
    surfaceOpacity: Float = 1f,
    reduceMotion: Boolean = false,
    hapticsEnabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.SCHEDULED -> {
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            hour < 7 || hour >= 19
        }
    }

    val effectiveTokens = DaylightPalettes.byId(paletteId, useDark)

    val resolvedColors = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val ctx = LocalContext.current
        val dyn = if (effectiveTokens.isDark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        effectiveTokens.copy(
            background = dyn.background,
            surface = dyn.surfaceContainerLow,
            surface2 = dyn.surfaceContainer,
            surface3 = dyn.surfaceContainerHigh,
            text = dyn.onSurface,
            muted = dyn.onSurfaceVariant,
            border = dyn.outlineVariant,
            accent = dyn.primary,
            accentText = dyn.onPrimary,
            secondary = dyn.secondary,
            secondaryText = dyn.onSecondary
        )
    } else {
        effectiveTokens
    }

    val shapeTokens = DaylightShapeTokens(screenCornerRadius = screenCornerRadius)
    val scaleTokens = DaylightScaleTokens(
        cardScale = cardScale,
        timeScale = timeScale,
        surfaceOpacity = surfaceOpacity,
        reduceMotion = reduceMotion,
        hapticsEnabled = hapticsEnabled
    )

    val colorScheme = if (resolvedColors.isDark) {
        darkColorScheme(
            primary = resolvedColors.accent,
            onPrimary = resolvedColors.accentText,
            secondary = resolvedColors.secondary,
            onSecondary = resolvedColors.secondaryText,
            background = resolvedColors.background,
            onBackground = resolvedColors.text,
            surface = resolvedColors.surface,
            onSurface = resolvedColors.text,
            surfaceVariant = resolvedColors.surface2,
            onSurfaceVariant = resolvedColors.muted,
            outline = resolvedColors.border,
            error = resolvedColors.danger
        )
    } else {
        lightColorScheme(
            primary = resolvedColors.accent,
            onPrimary = resolvedColors.accentText,
            secondary = resolvedColors.secondary,
            onSecondary = resolvedColors.secondaryText,
            background = resolvedColors.background,
            onBackground = resolvedColors.text,
            surface = resolvedColors.surface,
            onSurface = resolvedColors.text,
            surfaceVariant = resolvedColors.surface2,
            onSurfaceVariant = resolvedColors.muted,
            outline = resolvedColors.border,
            error = resolvedColors.danger
        )
    }

    val shapes = Shapes(
        small = RoundedCornerShape(shapeTokens.innerRadius),
        medium = RoundedCornerShape(shapeTokens.cardRadius),
        large = RoundedCornerShape(shapeTokens.downMenuRadius)
    )

    CompositionLocalProvider(
        LocalDaylightColors provides resolvedColors,
        LocalDaylightShapes provides shapeTokens,
        LocalDaylightScale provides scaleTokens
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = DaylightTypography,
            shapes = shapes,
            content = content
        )
    }
}
