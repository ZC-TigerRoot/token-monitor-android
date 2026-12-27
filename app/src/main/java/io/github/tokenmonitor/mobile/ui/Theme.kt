package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import io.github.tokenmonitor.mobile.model.Appearance
import io.github.tokenmonitor.mobile.model.ThemeColor

/** Bright highlights sit on the dark overview card. Text on pale surfaces uses a deeper tone. */
internal class MonitorPalette(
    val swatch: Color,
    primary: Color, container: Color,
    nightPrimary: Color, nightContainer: Color,
    val ink: Color, glow: Color, val highlight: Color,
    warm: Boolean = false,
) {
    private fun tinted(neutral: Long, amount: Float) = swatch.copy(alpha = amount).compositeOver(Color(neutral))

    private val text = tinted(0xFF191B1D, .10f)
    private val nightText = tinted(0xFFF9F9F9, .025f)
    private val nightSurface = tinted(0xFF1C1D20, .06f)
    val muted = highlight.copy(alpha = .28f).compositeOver(Color(0xFFDDDDDD))
    val hero = Brush.linearGradient(listOf(ink, glow, ink))
    val boardPanel = Brush.linearGradient(listOf(glow, ink, tinted(0xFF141619, .09f)))

    val day = lightColorScheme(
        primary = primary, onPrimary = white, surfaceTint = primary,
        primaryContainer = container, onPrimaryContainer = primary,
        secondary = primary, secondaryContainer = container, onSecondaryContainer = primary,
        background = tinted(0xFFF8F8F8, .026f), onBackground = text,
        surface = white, onSurface = text, surfaceVariant = tinted(0xFFF4F4F4, .04f),
        onSurfaceVariant = tinted(0xFF5C6066, .09f),
        surfaceContainerLow = white, surfaceContainer = tinted(0xFFF7F7F7, .03f),
        surfaceContainerHigh = white, surfaceContainerHighest = tinted(0xFFF3F3F3, .04f),
        outline = tinted(0xFFAFB0B1, .07f), outlineVariant = tinted(0xFFEBEBEB, .03f),
        error = if (warm) Color(0xFFB42339) else Color(0xFFAD461E),
        errorContainer = if (warm) Color(0xFFFFE9ED) else Color(0xFFFFEEE4),
        onErrorContainer = if (warm) Color(0xFF91152A) else Color(0xFF8F371A),
        inversePrimary = nightPrimary,
    )

    val night = darkColorScheme(
        primary = nightPrimary, onPrimary = ink, surfaceTint = nightPrimary,
        primaryContainer = nightContainer, onPrimaryContainer = highlight,
        secondary = nightPrimary, secondaryContainer = nightContainer, onSecondaryContainer = highlight,
        background = tinted(0xFF111316, .035f), onBackground = nightText,
        surface = nightSurface, onSurface = nightText, surfaceVariant = tinted(0xFF2C2E31, .075f),
        onSurfaceVariant = tinted(0xFFBDBFC1, .10f),
        surfaceContainerLow = nightSurface, surfaceContainer = tinted(0xFF28292C, .06f),
        surfaceContainerHigh = tinted(0xFF26282B, .07f), surfaceContainerHighest = tinted(0xFF36383C, .08f),
        outline = tinted(0xFF686B70, .09f), outlineVariant = tinted(0xFF36383C, .095f),
        error = if (warm) Color(0xFFFF9FAB) else Color(0xFFFFAB82),
        errorContainer = if (warm) Color(0xFF51242F) else Color(0xFF45291E),
        onErrorContainer = if (warm) Color(0xFFFFDEE4) else Color(0xFFFFD8C3),
        inversePrimary = primary,
    )

    val board = night.copy(
        background = tinted(0xFF090B0D, .025f), surface = tinted(0xFF16181B, .06f),
        primary = highlight, onPrimaryContainer = highlight,
    )
}

private val palettes = mapOf(
    ThemeColor.GPT to MonitorPalette(
        Color(0xFF10A37F), Color(0xFF007761), Color(0xFFDCF5EB),
        Color(0xFF76E4BD), Color(0xFF1F453A),
        Color(0xFF0C342F), Color(0xFF14473D), Color(0xFF8CF6C6),
    ),
    ThemeColor.CLAUDE to MonitorPalette(
        Color(0xFFE57745), Color(0xFFA84317), Color(0xFFFFE8D9),
        Color(0xFFFFB48A), Color(0xFF5D3322),
        Color(0xFF42241C), Color(0xFF68341F), Color(0xFFFFBE93), warm = true,
    ),
    ThemeColor.DEEPSEEK to MonitorPalette(
        Color(0xFF4976F5), Color(0xFF2953C4), Color(0xFFE1EBFF),
        Color(0xFF9EBFFF), Color(0xFF1F3A69),
        Color(0xFF102650), Color(0xFF1F4080), Color(0xFFACD3FF),
    ),
    ThemeColor.GROK to MonitorPalette(
        Color(0xFFFFCE27), Color(0xFF795600), Color(0xFFFFF1B5),
        Color(0xFFFFD858), Color(0xFF504019),
        Color(0xFF302918), Color(0xFF534217), Color(0xFFFFE065), warm = true,
    ),
)

internal val ThemeColor.palette get() = palettes.getValue(this)
internal val LocalAppearance = staticCompositionLocalOf { Appearance() }
internal val palette @Composable get() = LocalAppearance.current.theme.palette

@Composable
internal fun MonitorTheme(appearance: Appearance = Appearance(), content: @Composable () -> Unit) {
    val choice = appearance.theme.palette
    CompositionLocalProvider(LocalAppearance provides appearance) {
        MaterialTheme(colorScheme = if (isSystemInDarkTheme()) choice.night else choice.day, content = content)
    }
}
