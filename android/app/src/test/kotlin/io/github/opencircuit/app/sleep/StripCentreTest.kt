package io.github.opencircuit.app.sleep

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Where the night strip starts so the picked night sits in the middle of about seven visible
 * cells, never before the first cell, and a pick that is not in the strip falls back to the end.
 */
class StripCentreTest {

    @Test
    fun theSelectedNightIsThreeCellsFromTheStartOfSevenVisible() {
        assertEquals(27, StripCentre.firstIndex(selected = 30, count = 31))
    }

    @Test
    fun anEarlyNightStartsAtTheFirstCell() {
        assertEquals(0, StripCentre.firstIndex(selected = 2, count = 31))
        assertEquals(0, StripCentre.firstIndex(selected = 0, count = 31))
    }

    @Test
    fun aPickNotInTheStripCentresTheLastCellInstead() {
        assertEquals(27, StripCentre.firstIndex(selected = -1, count = 31))
    }

    @Test
    fun anEmptyStripStartsAtZero() {
        assertEquals(0, StripCentre.firstIndex(selected = -1, count = 0))
    }

    @Test
    fun aWiderViewShiftsTheStartByHalfItsCells() {
        assertEquals(26, StripCentre.firstIndex(selected = 30, count = 31, visible = 9))
    }
}
