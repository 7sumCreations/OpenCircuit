package io.github.opencircuit.app.sleep

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import io.github.opencircuit.app.ring.everyMinute
import io.github.opencircuit.app.today.DashboardFacts
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.SleepEdit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** What the user can do on the Sleep tab. */
sealed interface SleepAction {
    /** Show the night keyed on [day] (its wake day), e.g. from Today's sleep tile. */
    data class SelectNight(val day: LocalDate) : SleepAction

    /** Back to the newest stored night. */
    data object ShowLatest : SleepAction

    /** The strip reached its earlier end: load a month further back. */
    data object LoadEarlier : SleepAction

    /** Open the edit sheet over the night shown. */
    data object OpenEditNight : SleepAction

    /** Save the times chosen in the open edit sheet. */
    data class SaveNight(val times: SleepEdit.Times) : SleepAction

    /** Open the add-nap sheet over the day shown. */
    data object OpenAddNap : SleepAction

    /** Open the edit sheet of the nap the store knows as [key]. */
    data class OpenEditNap(val key: Instant) : SleepAction

    /** Save the window chosen in the open nap sheet. */
    data class SaveNap(val start: Instant, val end: Instant) : SleepAction

    /** Rate the night shown 1 to 9. */
    data class Rate(val score: Int) : SleepAction

    /** Close whatever sheet is open without saving. */
    data object CloseSheet : SleepAction

    /** Show the trend cards over [days]: 1, 14 or 30; any other number is ignored. */
    data class SetTrendRange(val days: Int) : SleepAction
}

/**
 * Hosts the Sleep tab's state: the stored night (reloaded on each [SleepSource.revisions]), the
 * last sync from the ring session, and the clock, through [SleepPresenter]. [scope] becomes the
 * view model's scope (the app passes a main-thread scope; tests pass a virtual-time one).
 *
 * The state starts loading and leaves it after the first load; from then on a reload never blanks
 * the screen: while one runs, or when one fails, the last values stay. The picked night lives in
 * [saved], so it survives the activity being recreated.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SleepViewModel(
    private val source: SleepSource?,
    session: Flow<TodaySession> = flowOf(TodaySession()),
    scope: CoroutineScope,
    /** The phone's wall clock, for "Last night". */
    private val wallClock: () -> Instant = Instant::now,
    /** The phone's time zone, for the dates and times shown. */
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** Re-reads [wallClock]: "Last night" turns over at local midnight. */
    clockTicks: Flow<Unit> = everyMinute(),
    private val log: (String) -> Unit = {},
    /** Where the picked night lives, so it survives the activity being recreated and the process being killed. */
    private val saved: SavedStateHandle,
    /** The wearer's sleep schedule, for the capture hint and the missed-night judgement. */
    schedule: Flow<SleepSchedule> = flowOf(SleepSchedule()),
    /** Whether the app writes sleep to Health Connect now (the edited notice's health sentence). */
    private val writesSleepToHealthConnect: () -> Boolean = { false },
    /** Where the notices are worked out: off the main thread by default. */
    private val noticeContext: CoroutineContext = Dispatchers.Default,
    /** Works out one night's notices; a seam so a test can hold a computation open. */
    private val computeNotices: suspend (SleepNoticeInput) -> SleepNoticeResult = { SleepNotices.compute(it) },
    /** The writes behind the sheets; null opens none. */
    private val editing: SleepEditing? = null,
    /** Whether the Send to Health Connect switch is on, for the nap sheets' footers. */
    private val healthSwitchOn: () -> Boolean = { false },
) : ViewModel(scope) {

    /** The Sleep tab's state. */
    val uiState: StateFlow<SleepUiState>

    /** How many days before the night shown the strip loads; widened a month at a time, back to the default on the latest night. */
    private val stripBack = MutableStateFlow(SleepRepository.STRIP_BACK_DAYS)

    /** The sheet open over the screen. */
    private val sheet = MutableStateFlow<SleepSheetUi?>(null)

    /** The trend cards' range in days: a fortnight until the wearer picks another. */
    private val trendRange = MutableStateFlow(DEFAULT_TREND_DAYS)

    /** Where the writes run: the view model's own scope. */
    private val work: CoroutineScope = scope

    /** The last load, for the night a sheet opens on. */
    private lateinit var latestLoad: () -> SleepStored?

    fun onAction(action: SleepAction) {
        when (action) {
            is SleepAction.SelectNight -> {
                sheet.value = null
                saved[PICKED_DAY] = action.day.toEpochDay()
            }
            // Set to null, never removed: a removed key stops updating the flow already handed out.
            SleepAction.ShowLatest -> {
                sheet.value = null
                saved[PICKED_DAY] = null
                stripBack.value = SleepRepository.STRIP_BACK_DAYS
            }
            SleepAction.LoadEarlier -> stripBack.value += SleepRepository.STRIP_BACK_DAYS
            SleepAction.OpenEditNight -> openEditNight()
            is SleepAction.SaveNight -> saveNight(action.times)
            SleepAction.OpenAddNap -> openNap(editing = null)
            is SleepAction.OpenEditNap -> openNap(editing = action.key)
            is SleepAction.SaveNap -> saveNap(action.start, action.end)
            is SleepAction.Rate -> rate(action.score)
            SleepAction.CloseSheet -> sheet.value = null
            is SleepAction.SetTrendRange -> if (action.days in SleepTrends.RANGES) trendRange.value = action.days
        }
    }

    private fun openEditNight() {
        val editor = editing ?: return
        val night = latestLoad()?.night ?: return
        val zone = zone()
        work.launch {
            val opened = try {
                editor.openNight(night.night, zone)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("Sleep could not open the edit: ${e::class.java.simpleName}")
                null
            } ?: return@launch
            // The night shown may have changed while the sheet was being worked out.
            if (latestLoad()?.night?.night != night.night) return@launch
            val onset = if (night.onset.isAfter(SleepEdit.DISTANT_PAST)) night.onset else night.inBedStart
            sheet.value = SleepSheetUi.EditNight(night.night, opened, SleepEdit.Times(night.inBedStart, onset, night.wake), zone, healthOn = healthSwitchOn())
        }
    }

    /**
     * Opens the nap sheet over the day shown: a new nap (35 minutes up to now on today, else a
     * midday slot of that day) or the nap [editing] names, judged against the night shown and the
     * day's other naps.
     */
    private fun openNap(editing: Instant?) {
        if (this.editing == null) return
        val stored = latestLoad() ?: return
        val night = stored.night ?: return
        val naps = stored.detail?.naps.orEmpty()
        val zone = zone()
        val now = wallClock()
        val target = editing?.let { key -> naps.firstOrNull { it.key == key } ?: return }
        val window = if (target != null) {
            target.start to target.end
        } else {
            val day = LocalDate.ofInstant(night.night, zone)
            if (day == LocalDate.ofInstant(now, zone)) {
                val end = now.truncatedTo(ChronoUnit.MINUTES)
                end.minus(NEW_NAP) to end
            } else {
                val start = day.atTime(MIDDAY_HOUR, 0).atZone(zone).toInstant()
                start to start.plus(NEW_NAP)
            }
        }
        val usable = night.inBedStart.isAfter(SleepEdit.DISTANT_PAST) && night.inBedEnd.isAfter(night.inBedStart)
        sheet.value = SleepSheetUi.Nap(
            editing = editing,
            initialStart = window.first,
            initialEnd = window.second,
            zone = zone,
            night = if (usable) DateInterval(night.inBedStart, night.inBedEnd) else null,
            otherNaps = naps.filter { it.key != editing }.map { DateInterval(it.start, it.end) },
            now = now,
            healthOn = healthSwitchOn(),
        )
    }

    private fun saveNap(start: Instant, end: Instant) {
        val editor = editing ?: return
        val open = sheet.value as? SleepSheetUi.Nap ?: return
        if (open.saving) return
        sheet.value = open.copy(saving = true, error = null)
        work.launch {
            val result = try {
                if (open.editing == null) editor.addNap(start, end, open.zone) else editor.editNap(open.editing, start, end, open.zone)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NapSave.Failed(e::class.java.simpleName)
            }
            val current = sheet.value as? SleepSheetUi.Nap
            if (current?.editing != open.editing || current == null) return@launch
            when (result) {
                is NapSave.Saved -> sheet.value = null
                NapSave.Refused -> sheet.value = current.copy(saving = false, error = "This nap overlaps a night or another nap, so it was not saved.")
                is NapSave.Failed -> {
                    log("Sleep could not save the nap: ${result.kind}")
                    sheet.value = current.copy(saving = false, error = "The nap could not be saved. Nothing was changed.")
                }
            }
        }
    }

    /** Stores [score] (1 to 9) as the wearer's rating of the night shown; the reload that follows redraws the dots. */
    private fun rate(score: Int) {
        val editor = editing ?: return
        val night = latestLoad()?.night ?: return
        if (score !in 1..RatingDots.COUNT) return
        val zone = zone()
        work.launch {
            try {
                editor.rate(night.night, score, zone)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("Sleep could not save the rating: ${e::class.java.simpleName}")
            }
        }
    }

    private fun saveNight(times: SleepEdit.Times) {
        val editor = editing ?: return
        val open = sheet.value as? SleepSheetUi.EditNight ?: return
        if (open.saving) return
        sheet.value = open.copy(saving = true, error = null)
        work.launch {
            val result = try {
                editor.saveNight(open.night, times, open.opened, open.zone)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NightSave.Failed(e::class.java.simpleName)
            }
            val current = sheet.value as? SleepSheetUi.EditNight
            if (current?.night != open.night) return@launch
            when (result) {
                is NightSave.Saved, NightSave.Unchanged, NightSave.NoNight -> sheet.value = null
                is NightSave.Rejected -> sheet.value = current.copy(saving = false, error = SleepEditWords.night(result.reason, open.opened.bounds, open.zone))
                NightSave.NothingStaged -> sheet.value = current.copy(saving = false, error = "This window leaves no sleep to record. Nothing was changed.")
                is NightSave.Failed -> {
                    log("Sleep could not save the edit: ${result.kind}")
                    sheet.value = current.copy(saving = false, error = "The edit could not be saved. Nothing was changed.")
                }
            }
        }
    }

    init {
        val ticks = clockTicks.shareIn(scope, SharingStarted.Eagerly, replay = 1)
        val picked: Flow<LocalDate?> = saved.getStateFlow<Long?>(PICKED_DAY, null).map { it?.let(LocalDate::ofEpochDay) }.distinctUntilChanged()
        // One load per revision, picked night and strip reach; a new request cancels the one it replaces.
        // Until a load lands the previous one stays, so a reload never blanks the screen.
        val revisions = (source?.revisions() ?: flowOf(0L)).shareIn(scope, SharingStarted.Eagerly, replay = 1)
        val stored: Flow<SleepStored?> = combine(revisions, picked, stripBack) { _, day, back -> day to back }
            .transformLatest<Pair<LocalDate?, Int>, SleepStored?> { (day, back) ->
                if (source == null) {
                    emit(SleepStored(night = null, newestNight = null, day = day))
                } else {
                    try {
                        emit(source.load(day, zone(), back))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // The last values stay on screen; the next revision tries again.
                        log("Sleep could not read the store: ${e::class.java.simpleName}")
                    }
                }
            }
            .catch { e -> log("Sleep stopped watching the store: ${e::class.java.simpleName}") }
            .onStart { emit(null) }
        val loads = stored.shareIn(scope, SharingStarted.Eagerly, replay = 1)
        latestLoad = { loads.replayCache.lastOrNull() }
        val sharedSession = session.shareIn(scope, SharingStarted.Eagerly, replay = 1)
        val facts = sharedSession.map(DashboardFacts::of).distinctUntilChanged()
        val waiting = sharedSession.map { it.log.lastOrNull()?.nightsWaiting ?: 0 }.distinctUntilChanged()
        // The notices are worked out apart from the render path and carry their night's key: the
        // screen shows a result only under the night it was made for, so a slow one never paints a
        // night that has since changed. While one is being worked out the last result stays.
        val notices: Flow<SleepNoticeResult?> = combine(loads, facts, waiting, schedule, ticks) { s, f, w, sch, _ ->
            noticeInput(s, f, w, sch)
        }
            .transformLatest<SleepNoticeInput?, SleepNoticeResult?> { input ->
                if (input == null) {
                    emit(null)
                } else {
                    try {
                        emit(withContext(noticeContext) { computeNotices(input) })
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        log("Sleep could not work out its notices: ${e::class.java.simpleName}")
                    }
                }
            }
            .onStart { emit(null) }
        // The trends are read once for the longest range, again on each store change, and kept when a
        // read fails; the range only chooses how many of the days are drawn.
        val trendData: Flow<SleepTrendsData?> = revisions
            .transformLatest<Long, SleepTrendsData?> {
                if (source != null) {
                    try {
                        emit(source.trends(zone()))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        log("Sleep could not read its trends: ${e::class.java.simpleName}")
                    }
                }
            }
            .onStart { emit(null) }
        val trends: Flow<SleepTrendsUi?> = combine(trendData, trendRange) { data, days ->
            data?.let { SleepTrends.present(it, days, zone()) }
        }
        val extras = combine(sheet, trends) { open, t -> open to t }
        uiState = combine(loads, facts, ticks, notices, extras) { s, f, _, n, (open, t) ->
            SleepPresenter.present(SleepInput(s, f.lastSyncAt, f.syncKnown, wallClock(), zone(), n)).copy(sheet = open, trends = t)
        }.stateIn(scope, SharingStarted.Eagerly, SleepUiState())
    }

    private fun noticeInput(stored: SleepStored?, facts: DashboardFacts, waiting: Int, schedule: SleepSchedule): SleepNoticeInput? {
        val night = stored?.night ?: return null
        return SleepNoticeInput(
            night = night,
            coverage = stored.detail?.coverage,
            isNewest = stored.newestNight == night.night,
            schedule = schedule,
            now = wallClock(),
            lastSyncAt = facts.lastSyncAt,
            nightsWaiting = waiting,
            writesSleepToHealthConnect = writesSleepToHealthConnect(),
            zone = zone(),
        )
    }

    private companion object {
        /** The picked night's wake day as an epoch day in the saved state; null for the newest night. */
        const val PICKED_DAY = "sleep.day"

        /** The trend cards start on a fortnight. */
        const val DEFAULT_TREND_DAYS = 14

        /** A new nap starts this long (a short afternoon nap) before its end. */
        val NEW_NAP: Duration = Duration.ofMinutes(35)

        /** On a day other than today a new nap starts at midday. */
        const val MIDDAY_HOUR = 13
    }
}
