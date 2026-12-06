package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreDatabase
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.openInMemory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What the Sleep tab says of a night after the wearer edited it, read back through the real store:
 * the night is tagged as edited, and for a night whose recording is no longer held (the whole
 * window is the wearer's own word) the notice says so — all of the sleep shown is the wearer's
 * account — and names Health Connect only while the app is writing sleep there.
 */
class SleepEditedNoticeTest {

    private val zone = ZoneOffset.UTC
    private val bed = Instant.parse("2026-06-18T22:00:00Z")
    private val wake = Instant.parse("2026-06-19T06:00:00Z")
    private val key = Instant.parse("2026-06-19T00:00:00Z")
    private val now = Instant.parse("2026-06-19T09:00:00Z")

    private fun withLegacyNight(block: suspend (StoreDatabase, SleepEditing) -> Unit) = runBlocking {
        val db = StoreFactory.openInMemory()
        try {
            // A night with no stage timeline of its own: the shape of a night staged before timelines were kept.
            SleepStore(db).saveSleepSummary(
                io.github.opencircuit.ringkit.SleepStaging.Summary(
                    inBed = java.time.Duration.between(bed, wake), awake = java.time.Duration.ofMinutes(30), rem = java.time.Duration.ofMinutes(90),
                    light = java.time.Duration.ofMinutes(240), deep = java.time.Duration.ofMinutes(100),
                ),
                key, bed, wake, bed.plusSeconds(1_800), wake.minusSeconds(900), now = now.minusSeconds(7_200), zone = zone,
            )
            block(db, SleepEditor({ db }, { emptyList() }, { now }, {}, { true }, {}, Dispatchers.Unconfined))
        } finally {
            db.close()
        }
    }

    private suspend fun noticeAfterEdit(db: StoreDatabase, editor: SleepEditing, writesToHealth: Boolean): SleepNotice {
        val opened = assertNotNull(editor.openNight(key, zone))
        assertEquals(SleepEditSource.Base.WHOLE_WINDOW_ASSERTED, opened.base)
        val saved = assertIs<NightSave.Saved>(editor.saveNight(key, SleepEdit.Times(bed, bed.plusSeconds(1_800), wake.plusSeconds(1_800)), opened, zone))
        assertEquals(SleepEditSource.Base.WHOLE_WINDOW_ASSERTED, saved.base)

        val stored = SleepRepository({ db }).load(null, zone)
        val shown = assertNotNull(stored.night)
        assertTrue(shown.isEdited, "the night is tagged as edited")
        val result = SleepNotices.compute(
            SleepNoticeInput(
                night = shown, coverage = null, isNewest = true, schedule = SleepSchedule(), now = now, lastSyncAt = now,
                nightsWaiting = 0, writesSleepToHealthConnect = writesToHealth, zone = zone,
            ),
        )
        return assertNotNull(result.rows.singleOrNull { it.kind == NoticeKind.EDITED }, "the edited notice: ${result.rows}")
    }

    @Test
    fun aNightWhoseRecordingIsGoneSaysTheWholeWindowIsTheWearersAccount() = withLegacyNight { db, editor ->
        val notice = noticeAfterEdit(db, editor, writesToHealth = true)

        assertTrue("We kept the times you set." in notice.text, notice.text)
        assertTrue("all " in notice.text && "is your account, not a measurement." in notice.text, notice.text)
        assertTrue("Health Connect" in notice.text, "it names where the night is written: ${notice.text}")
        assertFalse("Apple Health" in notice.text)
    }

    @Test
    fun withTheSwitchOffTheNoticeDropsTheHealthSentence() = withLegacyNight { db, editor ->
        val notice = noticeAfterEdit(db, editor, writesToHealth = false)

        assertTrue("is your account, not a measurement." in notice.text, notice.text)
        assertFalse("Health Connect" in notice.text, notice.text)
    }
}
