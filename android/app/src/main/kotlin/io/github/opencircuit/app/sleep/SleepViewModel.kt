package io.github.opencircuit.app.sleep

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import io.github.opencircuit.app.ring.everyMinute
import io.github.opencircuit.app.today.DashboardFacts
import io.github.opencircuit.app.today.TodaySession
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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the user can do on the Sleep tab. */
sealed interface SleepAction {
    /** Show the night keyed on [day] (its wake day), e.g. from Today's sleep tile. */
    data class SelectNight(val day: LocalDate) : SleepAction

    /** Back to the newest stored night. */
    data object ShowLatest : SleepAction

    /** The strip reached its earlier end: load a month further back. */
    data object LoadEarlier : SleepAction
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
) : ViewModel(scope) {

    /** The Sleep tab's state. */
    val uiState: StateFlow<SleepUiState>

    /** How many days before the night shown the strip loads; widened a month at a time, back to the default on the latest night. */
    private val stripBack = MutableStateFlow(SleepRepository.STRIP_BACK_DAYS)

    fun onAction(action: SleepAction) {
        when (action) {
            is SleepAction.SelectNight -> saved[PICKED_DAY] = action.day.toEpochDay()
            // Set to null, never removed: a removed key stops updating the flow already handed out.
            SleepAction.ShowLatest -> {
                saved[PICKED_DAY] = null
                stripBack.value = SleepRepository.STRIP_BACK_DAYS
            }
            SleepAction.LoadEarlier -> stripBack.value += SleepRepository.STRIP_BACK_DAYS
        }
    }

    init {
        val ticks = clockTicks.shareIn(scope, SharingStarted.Eagerly, replay = 1)
        val picked: Flow<LocalDate?> = saved.getStateFlow<Long?>(PICKED_DAY, null).map { it?.let(LocalDate::ofEpochDay) }.distinctUntilChanged()
        // One load per revision, picked night and strip reach; a new request cancels the one it replaces.
        // Until a load lands the previous one stays, so a reload never blanks the screen.
        val stored: Flow<SleepStored?> = combine(source?.revisions() ?: flowOf(0L), picked, stripBack) { _, day, back -> day to back }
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
        uiState = combine(loads, facts, ticks, notices) { s, f, _, n ->
            SleepPresenter.present(SleepInput(s, f.lastSyncAt, f.syncKnown, wallClock(), zone(), n))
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
    }
}
