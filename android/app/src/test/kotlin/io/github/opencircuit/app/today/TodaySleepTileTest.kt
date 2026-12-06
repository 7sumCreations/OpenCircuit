package io.github.opencircuit.app.today

import io.github.opencircuit.ringkit.SleepEdit
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Today's sleep tile names when the night began and ended — the in-bed range, "22:00 → 06:00" — on
 * top of how long it was, and a tap on it opens that night on the Sleep tab. The range belongs to the
 * night the tile's number is for: the newest in the window on today, the picked day's own on a past
 * day; no night, no usable window, no range.
 */
class TodaySleepTileTest {

    private val zone: ZoneId = ZoneOffset.UTC
    private val now: Instant = Instant.parse("2026-09-30T10:00:00Z")
    private val today: LocalDate = LocalDate.parse("2026-09-30")
    private fun day(offset: Int): Instant = today.plusDays(offset.toLong()).atStartOfDay(zone).toInstant()

    /** A night keyed on [offset] days from today, in bed 22:00 to 06:00 the same wake day. */
    private fun night(offset: Int, asleep: Int = 420, bed: Instant? = null, end: Instant? = null): TodayNight {
        val wake = day(offset).plusSeconds(6 * 3_600L)
        return TodayNight(day(offset), asleep, 80, 30, 0.0, bed ?: wake.minusSeconds(8 * 3_600L), end ?: wake)
    }

    private fun dashboard(nights: List<TodayNight>, shown: LocalDate = today): DashboardUi =
        TodayDashboard.present(TodayTrends.of(TodayWindowInputs(nights = nights), zone), shown, now, zone, lastSyncAt = now)

    private fun sleepTile(ui: DashboardUi) = ui.tiles.single { it.metric == TodayTile.Metric.SLEEP }

    @Test
    fun theSleepTileShowsTheInBedRangeOfLastNightBesideItsDuration() {
        val tile = sleepTile(dashboard((-3..0).map { night(it) }))
        assertEquals("7 h 00 m", tile.value)
        assertEquals("22:00 → 06:00", tile.window)
    }

    @Test
    fun theSpokenTileNamesTheRangeAndSaysItOpensTheNight() {
        val tile = sleepTile(dashboard((-3..0).map { night(it) }))
        assertTrue("In bed 22:00 to 06:00" in tile.description, tile.description)
        assertTrue(tile.description.endsWith("Opens that night in Sleep."), tile.description)
    }

    @Test
    fun aPastDayShowsThatNightsOwnRangeNotTheNewestOnes() {
        val nights = listOf(night(-2, bed = day(-3).plusSeconds(23 * 3_600L), end = day(-2).plusSeconds(7 * 3_600L)), night(-1), night(0))
        val tile = sleepTile(dashboard(nights, shown = today.minusDays(2)))
        assertEquals("23:00 → 07:00", tile.window)
    }

    @Test
    fun aNightWithNoUsableInBedWindowHasNoRangeRatherThanAnInventedOne() {
        val broken = night(0, bed = SleepEdit.DISTANT_PAST, end = SleepEdit.DISTANT_PAST)
        assertNull(sleepTile(dashboard(listOf(night(-1), broken))).window)
    }

    @Test
    fun noNightMeansNoRangeAndNoOpenSleepPromiseOnAnEmptyTile() {
        val tile = sleepTile(dashboard(emptyList()))
        assertNull(tile.window)
        assertNull(tile.value)
        assertTrue(!tile.description.contains("In bed"), tile.description)
    }

    @Test
    fun theTileOpensTheWakeDayOfTheNightItShowsEvenWhenThatIsNotTheShownDay() {
        // Just after midnight: the newest night woke yesterday, today has none yet.
        val justAfterMidnight = today.plusDays(1).atStartOfDay(zone).toInstant().plusSeconds(58 * 60L)
        val trends = TodayTrends.of(TodayWindowInputs(nights = (-3..0).map { night(it) }), zone)
        val ui = TodayDashboard.present(trends, today.plusDays(1), justAfterMidnight, zone, lastSyncAt = justAfterMidnight)
        assertEquals(today, sleepTile(ui).openDay)
    }

    @Test
    fun theTileOpensItsOwnNightInTheAfternoonAndOnAPastDay() {
        assertEquals(today, sleepTile(dashboard((-3..0).map { night(it) })).openDay)
        val past = sleepTile(dashboard((-3..0).map { night(it) }, shown = today.minusDays(2)))
        assertEquals(today.minusDays(2), past.openDay)
    }

    @Test
    fun anEmptyTileOpensNothing() {
        assertNull(sleepTile(dashboard(emptyList())).openDay)
    }

    @Test
    fun anEmptySleepTileSaysItOpensTheTrendBecauseThatIsWhatItDoes() {
        val tile = sleepTile(dashboard(emptyList()))
        assertTrue(tile.description.endsWith("Opens trend."), tile.description)
    }

    @Test
    fun noOtherTileEverCarriesARange() {
        val others = dashboard((-3..0).map { night(it) }).tiles.filter { it.metric != TodayTile.Metric.SLEEP }
        assertTrue(others.all { it.window == null })
        assertTrue(others.all { it.description.endsWith("Opens trend.") }, "the other tiles still open their trend")
    }
}
