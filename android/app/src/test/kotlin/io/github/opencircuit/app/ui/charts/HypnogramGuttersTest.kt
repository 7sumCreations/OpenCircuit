package io.github.opencircuit.app.ui.charts

import kotlin.test.Test
import kotlin.test.assertEquals

/** The hypnogram's label gutter and time axis grow with the font, so a large font never pushes the labels onto the blocks. */
class HypnogramGuttersTest {

    @Test
    fun theGuttersKeepTheirDesignedSizeAtTheDefaultFontAndBelow() {
        assertEquals(44f, HypnogramGutters.leftDp(1f))
        assertEquals(22f, HypnogramGutters.bottomDp(1f))
        assertEquals(44f, HypnogramGutters.leftDp(0.85f))
        assertEquals(22f, HypnogramGutters.bottomDp(0.85f))
    }

    @Test
    fun theGuttersGrowWithALargerFont() {
        assertEquals(88f, HypnogramGutters.leftDp(2f))
        assertEquals(44f, HypnogramGutters.bottomDp(2f))
    }
}
