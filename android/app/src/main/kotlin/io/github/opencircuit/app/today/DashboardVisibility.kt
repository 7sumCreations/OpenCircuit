package io.github.opencircuit.app.today

/**
 * What the wearer has hidden from Today: whole sections and single tiles. The hero is not here and
 * cannot be: it is always shown. Hiding never deletes data, it only stops a card drawing.
 */
data class DashboardHidden(
    val sections: Set<DashboardSection> = emptySet(),
    val tiles: Set<TodayTile.Metric> = emptySet(),
) {
    /**
     * What the "N hidden" hint counts: each hidden section, and each hidden tile unless the whole
     * tiles section is hidden already (then it is one thing hidden, not nine).
     */
    val count: Int get() = sections.size + if (DashboardSection.METRICS in sections) 0 else tiles.size

    /** [section] hidden or shown again. */
    fun withSection(section: DashboardSection, hidden: Boolean): DashboardHidden =
        copy(sections = if (hidden) sections + section else sections - section)

    /** [metric]'s tile hidden or shown again. */
    fun withTile(metric: TodayTile.Metric, hidden: Boolean): DashboardHidden =
        copy(tiles = if (hidden) tiles + metric else tiles - metric)
}

/**
 * The hidden set as saved (`today.hidden.v1`): comma-separated ids, `section:<id>` for a section
 * (its id in the section order) and `tile:<id>` for a tile (its id in the tile order). Forward-safe
 * like the order codecs: nothing saved, a damaged value or a value of another kind hides nothing;
 * an id this build does not have is dropped (so is the hero's, which can never be hidden); and a
 * section or tile added by a later release is not in an old saved set, so it shows.
 */
object DashboardVisibility {
    private const val SECTION = "section:"
    private const val TILE = "tile:"

    fun decode(raw: String?): DashboardHidden {
        var hidden = DashboardHidden()
        for (id in raw.orEmpty().split(",")) {
            when {
                id.startsWith(SECTION) -> DashboardSection.entries.firstOrNull { it.rawValue == id.removePrefix(SECTION) }
                    ?.let { hidden = hidden.withSection(it, hidden = true) }
                id.startsWith(TILE) -> TodayTile.Metric.entries.firstOrNull { TileOrder.idOf(it) == id.removePrefix(TILE) }
                    ?.let { hidden = hidden.withTile(it, hidden = true) }
            }
        }
        return hidden
    }

    /** Sections in section order, then tiles in tile order: the same set always writes the same string. */
    fun encode(hidden: DashboardHidden): String =
        (
            DashboardSection.entries.filter { it in hidden.sections }.map { SECTION + it.rawValue } +
                TodayTile.Metric.entries.filter { it in hidden.tiles }.map { TILE + TileOrder.idOf(it) }
            ).joinToString(",")
}
