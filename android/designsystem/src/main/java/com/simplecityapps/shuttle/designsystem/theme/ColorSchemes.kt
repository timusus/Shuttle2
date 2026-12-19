package com.simplecityapps.shuttle.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.hct.Hct
import com.materialkolor.ktx.contrastRatio
import com.materialkolor.ktx.toColor
import com.materialkolor.ktx.toHct

/**
 * Seeds below this HCT chroma are too grey to carry a hue, so they fall back to the root accent
 * scheme rather than produce a grey one.
 *
 * Provisional: the value still has to be picked on the catalogue's low-chroma seed.
 */
const val MIN_SEED_CHROMA = 5.0

/** Whether [seed] has enough chroma to generate a scheme from. */
fun isUsableSeed(seed: Color): Boolean = seed.toHct().chroma >= MIN_SEED_CHROMA

/**
 * Generates a scheme from [seed] with the 2025 spec, so root accent and artwork schemes share one
 * role structure.
 */
fun seedColorScheme(
    seed: Color,
    isDark: Boolean,
    style: PaletteStyle = PaletteStyle.TonalSpot,
    contrast: S2Contrast = S2Contrast.Default,
): ColorScheme = dynamicColorScheme(
    seedColor = seed,
    isDark = isDark,
    style = style,
    contrastLevel = contrast.materialKolor.value,
    specVersion = ColorSpec.SpecVersion.SPEC_2025,
)

/** The root scheme for [accent]; a colour accent uses Fidelity, which keeps the seed's chroma where TonalSpot would mute it. */
fun accentColorScheme(
    accent: S2Accent,
    isDark: Boolean,
    contrast: S2Contrast = S2Contrast.Default,
): ColorScheme = seedColorScheme(accent.seed, isDark, accent.style, contrast)

/**
 * The scheme for an artwork [seed], or null when it's too grey. Accent roles are Vibrant, which keeps the seed's hue at
 * full chroma so the play disc and seek fill read as the cover's colour; neutral roles are TonalSpot's, because Vibrant's
 * surfaces carry chroma 14-38 in a light theme and tint the whole screen louder than the cover.
 */
fun artworkColorScheme(
    seed: Color,
    isDark: Boolean,
    contrast: S2Contrast = S2Contrast.Default,
): ColorScheme? {
    if (!isUsableSeed(seed)) return null
    val vibrant = seedColorScheme(seed, isDark, PaletteStyle.Vibrant, contrast)
    val quiet = seedColorScheme(seed, isDark, PaletteStyle.TonalSpot, contrast)
    return vibrant.copy(
        background = quiet.background,
        onBackground = quiet.onBackground,
        surface = quiet.surface,
        onSurface = quiet.onSurface,
        surfaceVariant = quiet.surfaceVariant,
        onSurfaceVariant = quiet.onSurfaceVariant,
        inverseSurface = quiet.inverseSurface,
        inverseOnSurface = quiet.inverseOnSurface,
        outline = quiet.outline,
        outlineVariant = quiet.outlineVariant,
        scrim = quiet.scrim,
        surfaceBright = quiet.surfaceBright,
        surfaceDim = quiet.surfaceDim,
        surfaceContainer = quiet.surfaceContainer,
        surfaceContainerHigh = quiet.surfaceContainerHigh,
        surfaceContainerHighest = quiet.surfaceContainerHighest,
        surfaceContainerLow = quiet.surfaceContainerLow,
        surfaceContainerLowest = quiet.surfaceContainerLowest,
    )
}

/**
 * [container]'s hue pulled to a quiet ground tone and chroma: tone 88 and at most chroma 20 in a light scheme, tone 22
 * and at most 28 in a dark one. Vibrant containers sit at mid tone and full chroma, which makes the ground louder than
 * the cover; the accent roles carry the boldness instead.
 */
fun ColorScheme.quietGround(container: Color): Color {
    val hct = container.toHct()
    val dark = surface.luminance() < 0.5f
    val tone = if (dark) DarkGroundTone else LightGroundTone
    val chroma = minOf(hct.chroma, if (dark) DarkGroundChroma else LightGroundChroma)
    return Hct.from(hct.hue, chroma, tone).toColor()
}

/**
 * The top of a gradient from the scheme's [ColorScheme.primaryContainer] down to [sheet]: the container as
 * [quietGround], eased toward [sheet] just far enough that onSurface and onSurfaceVariant (4.5:1) and primary
 * (3:1) hold over it. Text, the seek bar and the controls then stay legible wherever the fade has reached, and the
 * status bar's icons, drawn in onSurface's direction, match the colour behind them.
 */
fun ColorScheme.legibleGroundTop(sheet: Color): Color {
    val container = quietGround(primaryContainer)
    fun legible(ground: Color) = onSurface.contrastRatio(ground) >= 4.5 &&
        onSurfaceVariant.contrastRatio(ground) >= 4.5 &&
        primary.contrastRatio(ground) >= 3.0
    return (0..GroundEaseSteps).firstNotNullOfOrNull { step ->
        lerp(container, sheet, step / GroundEaseSteps.toFloat()).takeIf(::legible)
    } ?: sheet
}

private const val LightGroundTone = 88.0
private const val LightGroundChroma = 20.0
private const val DarkGroundTone = 22.0
private const val DarkGroundChroma = 28.0
private const val GroundEaseSteps = 20
