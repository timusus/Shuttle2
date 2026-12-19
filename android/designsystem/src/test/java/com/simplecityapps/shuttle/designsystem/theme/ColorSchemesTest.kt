package com.simplecityapps.shuttle.designsystem.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.materialkolor.PaletteStyle
import com.materialkolor.ktx.contrastRatio
import com.materialkolor.ktx.toHct
import io.kotest.assertions.withClue
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Test

class ColorSchemesTest {
    private val warm = Color(0xFFD9542B)
    private val grey = Color(0xFF888888)

    @Test
    fun `seeded primary keeps the seed hue`() {
        val scheme = seedColorScheme(warm, isDark = false)
        scheme.primary.toHct().hue shouldBe (warm.toHct().hue plusOrMinus 15.0)
    }

    @Test
    fun `dark schemes have dark surfaces and light schemes light ones`() {
        seedColorScheme(warm, isDark = true).surface.luminance() shouldBeLessThan 0.1f
        seedColorScheme(warm, isDark = false).surface.luminance() shouldBeGreaterThan 0.8f
    }

    @Test
    fun `high contrast raises text contrast against the surface`() {
        val default = seedColorScheme(warm, isDark = false, contrast = S2Contrast.Default)
        val high = seedColorScheme(warm, isDark = false, contrast = S2Contrast.High)
        high.onSurfaceVariant.contrastRatio(high.surface) shouldBeGreaterThan
            default.onSurfaceVariant.contrastRatio(default.surface)
    }

    @Test
    fun `every accent generates a distinct primary`() {
        val primaries = S2Accent.entries.map { accentColorScheme(it, isDark = false).primary }
        primaries.toSet().size shouldBe S2Accent.entries.size
    }

    @Test
    fun `the unset accent is neutral chrome, not the stock M3 purple`() {
        for (isDark in listOf(false, true)) {
            for (contrast in S2Contrast.entries) {
                val scheme = accentColorScheme(S2Accent.Neutral, isDark, contrast)
                scheme.primary shouldNotBe Color(0xFF6750A4)
                // A colour accent's primary is chroma 45 and up; the neutral one stays a soft slate
                scheme.primary.toHct().chroma shouldBeLessThan 16.0
                scheme.primaryContainer.toHct().chroma shouldBeLessThan 16.0
                scheme.secondaryContainer.toHct().chroma shouldBeLessThan 12.0
                scheme.surfaceContainerHigh.toHct().chroma shouldBeLessThan 6.0
            }
        }
    }

    @Test
    fun `shuttle blue is a lively blue, not a muted steel blue`() {
        // Tonal spot, the old accent style, holds primary to chroma 32 whatever the seed (#496)
        accentColorScheme(S2Accent.Blue, isDark = false).primary.toHct().chroma shouldBeGreaterThan 45.0
        accentColorScheme(S2Accent.Blue, isDark = true).primary.toHct().chroma shouldBeGreaterThan 32.0
        accentColorScheme(S2Accent.Blue, isDark = false).primaryContainer.toHct().chroma shouldBeGreaterThan 55.0
    }

    @Test
    fun `every accent keeps accessible text contrast on its accent roles at every contrast level`() {
        for (accent in S2Accent.entries) {
            for (isDark in listOf(false, true)) {
                for (contrast in S2Contrast.entries) {
                    val scheme = accentColorScheme(accent, isDark, contrast)
                    scheme.onPrimary.contrastRatio(scheme.primary) shouldBeGreaterThan 4.5
                    scheme.onPrimaryContainer.contrastRatio(scheme.primaryContainer) shouldBeGreaterThan 4.5
                    scheme.onSecondaryContainer.contrastRatio(scheme.secondaryContainer) shouldBeGreaterThan 4.5
                    scheme.primary.contrastRatio(scheme.surface) shouldBeGreaterThan 4.5
                    scheme.onSurfaceVariant.contrastRatio(scheme.surface) shouldBeGreaterThan 4.5
                }
            }
        }
    }

    @Test
    fun `a grey seed falls back`() {
        isUsableSeed(grey) shouldBe false
        artworkColorScheme(grey, isDark = false).shouldBeNull()
    }

    @Test
    fun `a chromatic seed generates an artwork scheme`() {
        isUsableSeed(warm) shouldBe true
        artworkColorScheme(warm, isDark = false).shouldNotBeNull()
    }

    @Test
    fun `the detail style keeps a deep cover's hue at more chroma than tonal spot`() {
        // A deep cobalt cover, whose tonal spot Play read as dusty slate (#736)
        val cobalt = Color(0xFF1F3FA8)
        for (isDark in listOf(true, false)) {
            val detail = artworkColorScheme(cobalt, isDark)!!
            val tonalSpot = seedColorScheme(cobalt, isDark, PaletteStyle.TonalSpot)
            detail.primary.toHct().hue shouldBe (cobalt.toHct().hue plusOrMinus 15.0)
            detail.primary.toHct().chroma shouldBeGreaterThan tonalSpot.primary.toHct().chroma
            detail.primaryContainer.toHct().chroma shouldBeGreaterThan tonalSpot.primaryContainer.toHct().chroma
            detail.onPrimary.contrastRatio(detail.primary) shouldBeGreaterThan 4.5
        }
    }

    @Test
    fun `a dark seed gives tinted containers, not near-black ones`() {
        // Phase Garden's cover: a dark violet
        val dark = Color(0xFF1F1530)
        for (isDark in listOf(true, false)) {
            val scheme = artworkColorScheme(dark, isDark)!!
            scheme.primaryContainer.toHct().tone shouldBeGreaterThan 15.0
            scheme.primaryContainer.toHct().chroma shouldBeGreaterThan 15.0
            scheme.primaryContainer.toHct().hue shouldBe (dark.toHct().hue plusOrMinus 15.0)
            scheme.primary.toHct().tone shouldBeGreaterThan 15.0
            scheme.onPrimaryContainer.contrastRatio(scheme.primaryContainer) shouldBeGreaterThan 4.5
        }
    }

    @Test
    fun `a saturated cover's container keeps its chroma in both themes`() {
        val cobalt = Color(0xFF1F3FA8)
        for (isDark in listOf(true, false)) {
            artworkColorScheme(cobalt, isDark)!!.primaryContainer.toHct().chroma shouldBeGreaterThan 40.0
        }
    }

    @Test
    fun `the player's artwork ground keeps AA text contrast at default contrast`() {
        // Default only: artworkRole keeps the root roles at Medium and High contrast, whose containers leave the surface tones.
        // Covers across hue and tone: Blue Hours, Night Bus Frequencies, Phase Garden, and brights
        val seeds = listOf(0xFF1F3FA8, 0xFF0B3D40, 0xFF00B8D4, 0xFF1F1530, 0xFFD9542B, 0xFFE6B800, 0xFF3FA34D, 0xFFF2A0C8, 0xFFFF2D95).map(::Color)
        for (seed in seeds) {
            for (isDark in listOf(false, true)) {
                val scheme = artworkColorScheme(seed, isDark)!!
                // Now Playing's ground fades from primaryContainer into the sheet colour, behind whatever the layout puts there (PlayerGround)
                val sheet = if (isDark) scheme.surfaceContainerHigh else scheme.surfaceContainer
                withClue("seed ${seed.toHct().hue.toInt()}/${seed.toHct().tone.toInt()} dark=$isDark") {
                    val top = scheme.legibleGroundTop(sheet)
                    for (step in 0..20) {
                        val ground = lerp(top, sheet, step / 20f)
                        scheme.onSurface.contrastRatio(ground) shouldBeGreaterThan 4.5
                        scheme.onSurfaceVariant.contrastRatio(ground) shouldBeGreaterThan 4.5
                        // The seek bar and controls are icons and a track: 3:1
                        scheme.primary.contrastRatio(ground) shouldBeGreaterThan 3.0
                    }
                }
            }
        }
    }

    @Test
    fun `a dark theme's player ground starts at a dark tone whatever the cover`() {
        val seeds = listOf(0xFF1F3FA8, 0xFF00B8D4, 0xFFE6B800, 0xFFF2A0C8, 0xFFFF2D95).map(::Color)
        for (seed in seeds) {
            val scheme = artworkColorScheme(seed, isDark = true)!!
            val tone = scheme.legibleGroundTop(scheme.surfaceContainerHigh).toHct().tone
            withClue("seed ${seed.toHct().hue.toInt()} tone $tone") { tone shouldBeLessThan 40.0 }
        }
    }

    @Test
    fun `an artwork scheme keeps a vivid accent over quiet neutrals`() {
        val cyan = Color(0xFF00B8D4)
        val yellow = Color(0xFFE6B800)
        val magenta = Color(0xFFFF2D95)
        for (seed in listOf(cyan, yellow, magenta)) {
            for (isDark in listOf(false, true)) {
                val scheme = artworkColorScheme(seed, isDark)!!
                withClue("seed ${seed.toHct().hue.toInt()} dark=$isDark") {
                    scheme.primary shouldBe seedColorScheme(seed, isDark, PaletteStyle.Vibrant).primary
                    scheme.primaryContainer shouldBe seedColorScheme(seed, isDark, PaletteStyle.Vibrant).primaryContainer
                    scheme.surfaceContainer.toHct().chroma shouldBeLessThan 8.0
                    scheme.surfaceContainerHigh.toHct().chroma shouldBeLessThan 8.0
                    scheme.surface.toHct().chroma shouldBeLessThan 8.0
                }
            }
        }
    }

    @Test
    fun `the player ground's top stays within its chroma cap`() {
        for (seed in listOf(Color(0xFF00B8D4), Color(0xFFE6B800), Color(0xFFFF2D95))) {
            for (isDark in listOf(false, true)) {
                val scheme = artworkColorScheme(seed, isDark)!!
                val sheet = if (isDark) scheme.surfaceContainerHigh else scheme.surfaceContainer
                val top = scheme.legibleGroundTop(sheet).toHct()
                // A cap of 20 / 28, plus 1.5 for sRGB rounding of the HCT colour
                withClue("seed ${seed.toHct().hue.toInt()} dark=$isDark") { top.chroma shouldBeLessThan (if (isDark) 29.5 else 21.5) }
            }
        }
    }

    @Test
    fun `system contrast maps onto levels`() {
        S2Contrast.fromSystemContrast(-1f) shouldBe S2Contrast.Default
        S2Contrast.fromSystemContrast(0f) shouldBe S2Contrast.Default
        S2Contrast.fromSystemContrast(0.5f) shouldBe S2Contrast.Medium
        S2Contrast.fromSystemContrast(1f) shouldBe S2Contrast.High
    }
}
