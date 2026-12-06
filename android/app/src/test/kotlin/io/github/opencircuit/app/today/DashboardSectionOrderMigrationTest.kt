package io.github.opencircuit.app.today

import io.github.opencircuit.app.today.DashboardSection.CALORIES
import io.github.opencircuit.app.today.DashboardSection.GOALS
import io.github.opencircuit.app.today.DashboardSection.METRICS
import io.github.opencircuit.app.today.DashboardSection.READINESS
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Goals sit right under readiness, above the tiles, by default. The first layout this app saved was
 * readiness, tiles, calories, goals; an install that still has exactly that saved never chose it, so it
 * moves to the new default, while any order the wearer arranged is kept. Typed literals throughout:
 * the expected orders are written out, never read from the enum.
 */
class DashboardSectionOrderMigrationTest {

    @Test
    fun theDefaultPutsGoalsUnderReadinessAboveTheTiles() {
        assertEquals(listOf(READINESS, GOALS, METRICS, CALORIES), DashboardSectionOrder.decode(""))
        assertEquals(listOf(READINESS, GOALS, METRICS, CALORIES), DashboardSection.entries.toList())
        assertEquals("readiness,goals,metrics,calories", DashboardSectionOrder.encode(DashboardSectionOrder.decode("")))
    }

    @Test
    fun aSavedOrderEqualToTheOldDefaultMovesToTheNewDefault() {
        assertEquals(listOf(READINESS, GOALS, METRICS, CALORIES), DashboardSectionOrder.decode("readiness,metrics,calories,goals"))
    }

    @Test
    fun theOldDefaultWithRetiredAndRepeatedIdsStillMoves() {
        assertEquals(
            listOf(READINESS, GOALS, METRICS, CALORIES),
            DashboardSectionOrder.decode("readiness,vitals,metrics,metrics,calories,sync,goals"),
        )
    }

    @Test
    fun aCustomisedOrderIsKept() {
        assertEquals(listOf(GOALS, READINESS, METRICS, CALORIES), DashboardSectionOrder.decode("goals,readiness,metrics,calories"))
        assertEquals(listOf(READINESS, CALORIES, METRICS, GOALS), DashboardSectionOrder.decode("readiness,calories,metrics,goals"))
        assertEquals(listOf(METRICS, READINESS, CALORIES, GOALS), DashboardSectionOrder.decode("metrics,readiness,calories,goals"))
    }

    @Test
    fun theNewDefaultSavedIsKeptAsIs() {
        assertEquals(listOf(READINESS, GOALS, METRICS, CALORIES), DashboardSectionOrder.decode("readiness,goals,metrics,calories"))
    }

    @Test
    fun unknownAndRepeatedIdsAreDroppedAndMissingSectionsAreAppendedInCanonicalOrder() {
        assertEquals(
            listOf(CALORIES, GOALS, READINESS, METRICS),
            DashboardSectionOrder.decode("calories,zzz,calories,goals,,"),
            "calories then goals as saved; readiness appended, the tiles go under it",
        )
        assertEquals(listOf(GOALS, READINESS, METRICS, CALORIES), DashboardSectionOrder.decode("goals"))
    }

    @Test
    fun aDamagedValueGivesTheNewDefault() {
        for (damaged in listOf("{\"a\":1}", "   ", ",,,", "héart")) {
            assertEquals(listOf(READINESS, GOALS, METRICS, CALORIES), DashboardSectionOrder.decode(damaged), damaged)
        }
    }
}
