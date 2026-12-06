package io.github.opencircuit.app.today

import io.github.opencircuit.app.today.DashboardSection.CALORIES
import io.github.opencircuit.app.today.DashboardSection.GOALS
import io.github.opencircuit.app.today.DashboardSection.METRICS
import io.github.opencircuit.app.today.DashboardSection.READINESS
import io.github.opencircuit.app.today.TodayTile.Metric
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The saved set of hidden sections and tiles: forward-safe like the order codecs. Nothing saved, a
 * damaged value or a value this build cannot read hides nothing; ids this build does not have are
 * dropped; a section or tile added by a later release is not in an old saved set, so it shows; and
 * the hero can never be hidden, whatever is stored. Expected strings are typed literals.
 */
class DashboardVisibilityCodecTest {

    @Test
    fun nothingSavedHidesNothing() {
        assertEquals(DashboardHidden(), DashboardVisibility.decode(null))
        assertEquals(DashboardHidden(), DashboardVisibility.decode(""))
    }

    @Test
    fun aSavedSetRoundTripsAsReadableIds() {
        val hidden = DashboardHidden(sections = setOf(GOALS, CALORIES), tiles = setOf(Metric.SKIN_TEMP, Metric.HEART_RATE))

        val written = DashboardVisibility.encode(hidden)

        assertEquals("section:goals,section:calories,tile:heart_rate,tile:skin_temp", written)
        assertEquals(hidden, DashboardVisibility.decode(written))
        assertEquals("", DashboardVisibility.encode(DashboardHidden()))
    }

    @Test
    fun unknownAndRepeatedIdsAreDropped() {
        assertEquals(
            DashboardHidden(sections = setOf(GOALS), tiles = setOf(Metric.STEPS)),
            DashboardVisibility.decode("section:goals,section:cycle,tile:strain,tile:steps,section:goals,tile:steps,,section:,tile:"),
        )
    }

    @Test
    fun anIdWithTheWrongKindIsNotAnotherKindsId() {
        // "metrics" is a section and "steps" a tile: neither means the other.
        assertEquals(DashboardHidden(), DashboardVisibility.decode("tile:metrics,section:steps,metrics,steps,goals"))
    }

    @Test
    fun theHeroIsNeverHiddenWhateverIsStored() {
        for (stored in listOf("hero", "section:hero", "tile:hero", "section:hero,tile:hero,hero")) {
            assertEquals(DashboardHidden(), DashboardVisibility.decode(stored), stored)
        }
        assertEquals(
            DashboardHidden(sections = setOf(READINESS)),
            DashboardVisibility.decode("section:hero,section:readiness"),
            "a stored hero id is ignored; the rest still reads",
        )
    }

    @Test
    fun aDamagedValueHidesNothing() {
        for (damaged in listOf("{\"hidden\":[1,2]}", "   ", ",,,", "héart_rate;steps", "section", ":", "section:goals;tile:steps", "SECTION:GOALS")) {
            assertEquals(DashboardHidden(), DashboardVisibility.decode(damaged), damaged)
        }
    }

    @Test
    fun aSectionAddedLaterIsNotHiddenByAnOldSavedSet() {
        // An old layout that hid only Calories: Readiness, Goals and the tiles (and any section a later release adds) show.
        val old = DashboardVisibility.decode("section:calories")
        assertEquals(setOf(CALORIES), old.sections)
        for (section in listOf(READINESS, GOALS, METRICS)) assertTrue(section !in old.sections, section.name)
    }

    @Test
    fun theHiddenCountIsWhatTheHintSaysAndNeverCountsATileUnderAHiddenTilesSection() {
        assertEquals(0, DashboardHidden().count)
        assertEquals(2, DashboardHidden(sections = setOf(GOALS, CALORIES)).count)
        assertEquals(3, DashboardHidden(tiles = setOf(Metric.SLEEP, Metric.STEPS, Metric.HRV)).count)
        assertEquals(2, DashboardHidden(sections = setOf(GOALS), tiles = setOf(Metric.SLEEP)).count)
        assertEquals(1, DashboardHidden(sections = setOf(METRICS), tiles = setOf(Metric.SLEEP, Metric.STEPS)).count, "the tiles section is already hidden whole: one thing hidden")
        assertEquals(Metric.entries.size, DashboardHidden(tiles = Metric.entries.toSet()).count, "every tile hidden")
    }

    @Test
    fun hidingAndShowingSwitchesOneIdAndLeavesTheRest() {
        val hidden = DashboardHidden().withSection(GOALS, hidden = true).withTile(Metric.SLEEP, hidden = true)
        assertEquals(DashboardHidden(sections = setOf(GOALS), tiles = setOf(Metric.SLEEP)), hidden)

        assertEquals(DashboardHidden(tiles = setOf(Metric.SLEEP)), hidden.withSection(GOALS, hidden = false))
        assertEquals(hidden, hidden.withSection(GOALS, hidden = true), "hiding what is hidden changes nothing")
        assertEquals(DashboardHidden(sections = setOf(GOALS)), hidden.withTile(Metric.SLEEP, hidden = false))
    }
}
