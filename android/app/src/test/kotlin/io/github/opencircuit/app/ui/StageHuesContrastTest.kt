package io.github.opencircuit.app.ui

import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The four sleep-stage hues, held to the same graphics bar as the rest of the palette: each at
 * least 3:1 against the page, the card and the tonal surface in light and dark, and far enough
 * apart from each other to tell at a glance (the chart also labels every row, so colour is never
 * the only cue). The surfaces are read from the palette the theme is built from.
 */
class StageHuesContrastTest {

    private fun channel(c: Int): Double {
        val s = c / 255.0
        return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    private fun luminance(argb: Int): Double =
        0.2126 * channel(argb shr 16 and 0xFF) + 0.7152 * channel(argb shr 8 and 0xFF) + 0.0722 * channel(argb and 0xFF)

    private fun contrast(a: Int, b: Int): Double {
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    /** CIE L*a*b* of an sRGB colour (D65), for a perceptual distance between two hues. */
    private fun lab(argb: Int): Triple<Double, Double, Double> {
        val r = channel(argb shr 16 and 0xFF)
        val g = channel(argb shr 8 and 0xFF)
        val b = channel(argb and 0xFF)
        val x = (0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047
        val y = 0.2126 * r + 0.7152 * g + 0.0722 * b
        val z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883
        fun f(t: Double) = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116
        return Triple(116 * f(y) - 16, 500 * (f(x) - f(y)), 200 * (f(y) - f(z)))
    }

    private fun distance(a: Int, b: Int): Double {
        val (l1, a1, b1) = lab(a)
        val (l2, a2, b2) = lab(b)
        return sqrt((l1 - l2).pow(2) + (a1 - a2).pow(2) + (b1 - b2).pow(2))
    }

    private fun failures(mode: String, hues: StageTones, surfaces: Tones): List<String> {
        val out = mutableListOf<String>()
        for ((stage, colour) in hues.all) {
            for ((name, surface) in listOf("page" to surfaces.page, "card" to surfaces.card, "tonal" to surfaces.tonal)) {
                val c = contrast(colour, surface)
                if (c < 3.0) out += "$mode $stage on $name: ${"%.2f".format(java.util.Locale.ROOT, c)} < 3.0"
            }
        }
        val pairs = hues.all
        for (i in pairs.indices) for (j in i + 1 until pairs.size) {
            val d = distance(pairs[i].second, pairs[j].second)
            if (d < 30.0) out += "$mode ${pairs[i].first} vs ${pairs[j].first}: ${"%.1f".format(java.util.Locale.ROOT, d)} apart < 30"
        }
        return out
    }

    @Test
    fun everyStageHueMeetsThreeToOneOnEverySurfaceAndIsSeparableInLightAndDark() {
        assertEquals(emptyList(), failures("light", StageHues.LIGHT, Palette.LIGHT) + failures("dark", StageHues.DARK, Palette.DARK))
    }

    /** The check can fail: a pale hue and two near-identical hues are both caught. */
    @Test
    fun aPaleOrTwinHueFailsTheCheck() {
        val pale = StageHues.LIGHT.copy(light = 0xFFBFE3DE.toInt())
        assertTrue(failures("light", pale, Palette.LIGHT).any { it.startsWith("light light on") })
        val twin = StageHues.DARK.copy(rem = StageHues.DARK.deep)
        assertTrue(failures("dark", twin, Palette.DARK).any { it.contains("REM vs deep") })
    }

    /**
     * The exact values the palette validator passed (its all-checks-pass result against the page,
     * card and tonal surfaces of both modes, every pair, colour-vision simulation included). Typed
     * here so a drift in the constants is a test failure, not a quiet change.
     */
    @Test
    fun theHuesAreExactlyTheOnesThePaletteValidatorPassed() {
        fun hex(c: Int) = "%06X".format(java.util.Locale.ROOT, c and 0xFFFFFF)
        assertEquals(listOf("C27405", "684182", "11957C", "2D6FBE"), StageHues.LIGHT.all.map { hex(it.second) })
        assertEquals(listOf("C87A15", "8861A4", "079279", "3186E9"), StageHues.DARK.all.map { hex(it.second) })
    }

    @Test
    fun theHuesAreTheOnesTheDesignNamedAwakeOrangeRemPurpleLightTealDeepIndigo() {
        // Typed literals, not read back from the constants: orange has red above green above blue,
        // purple more blue than green with red above green, teal more green and blue than red, indigo mostly blue.
        for (t in listOf(StageHues.LIGHT, StageHues.DARK)) {
            fun r(c: Int) = c shr 16 and 0xFF
            fun g(c: Int) = c shr 8 and 0xFF
            fun b(c: Int) = c and 0xFF
            assertTrue(r(t.awake) > g(t.awake) && g(t.awake) > b(t.awake), "awake is orange")
            assertTrue(b(t.rem) > g(t.rem) && r(t.rem) > g(t.rem), "REM is purple")
            assertTrue(g(t.light) > r(t.light) && b(t.light) > r(t.light), "light is teal")
            assertTrue(b(t.deep) > r(t.deep) && b(t.deep) > g(t.deep), "deep is indigo")
        }
    }
}
