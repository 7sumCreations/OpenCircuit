package io.github.opencircuit.app.sleep

/** Where the night strip starts so the picked night sits in the middle of the cells in view. */
object StripCentre {
    /** The cells in view on a phone, about. */
    const val VISIBLE = 7

    /**
     * The index of the first cell to show so that [selected] is in the middle of [visible] cells;
     * never before the first cell. A [selected] outside `0 until count` centres the last cell.
     */
    fun firstIndex(selected: Int, count: Int, visible: Int = VISIBLE): Int {
        if (count <= 0) return 0
        val centred = if (selected in 0 until count) selected else count - 1
        return (centred - visible / 2).coerceAtLeast(0)
    }
}
