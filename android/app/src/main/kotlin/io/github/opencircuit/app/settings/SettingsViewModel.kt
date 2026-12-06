package io.github.opencircuit.app.settings

import androidx.lifecycle.ViewModel
import io.github.opencircuit.app.data.Appearance
import io.github.opencircuit.app.health.HealthAccessState
import io.github.opencircuit.app.health.HealthCardInput
import io.github.opencircuit.app.health.HealthCardPresenter
import io.github.opencircuit.app.health.HealthCardSources
import io.github.opencircuit.app.health.HealthCardUi
import io.github.opencircuit.app.health.HealthFlushState
import io.github.opencircuit.app.health.HealthSwitch
import io.github.opencircuit.app.ring.everyMinute
import io.github.opencircuit.app.sleep.SleepSchedule
import io.github.opencircuit.app.sleep.SleepScheduleStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.util.Locale

/** Everything the Settings tab shows. */
data class SettingsUiState(
    /** "Send to Health Connect" is ON. */
    val healthOn: Boolean = false,
    /** The line under the switch, saying what ON or OFF means now. */
    val healthLine: String = SettingsPresenter.OFF_LINE,
    /** The Health Connect card; null while the switch is OFF (nothing of it is drawn). */
    val healthCard: HealthCardUi? = null,
    /** What the last change could not save, and what that means; null when it was saved. */
    val saveError: String? = null,
    /** The Sleep schedule card. */
    val schedule: ScheduleUi = ScheduleUi(),
    /** The Appearance card's choice. */
    val appearance: Appearance = Appearance.SYSTEM,
)

/** The cards of the Settings tab, in the order [ORDER] draws them. */
enum class SettingsCard {
    /** Appearance (System / Light / Dark); the card itself arrives later, its place is held here. */
    APPEARANCE,

    /** The wearer's manual sleep schedule. */
    SLEEP_SCHEDULE,

    /** "Send to Health Connect" and the Health Connect card. */
    HEALTH_CONNECT,
    ;

    companion object {
        /** Top to bottom. */
        val ORDER: List<SettingsCard> = listOf(APPEARANCE, SLEEP_SCHEDULE, HEALTH_CONNECT)
    }
}

/**
 * The Sleep schedule card: the switch, and the bedtime and wake time as "HH:mm" text with their
 * minutes since midnight (what the time pickers start from). The times stay drawn while the
 * schedule is off; the screen shows them as unavailable. [saveError] says what a refused save means.
 */
data class ScheduleUi(
    val enabled: Boolean = false,
    val bed: String = time(SleepSchedule.DEFAULT_BED_MINUTES),
    val wake: String = time(SleepSchedule.DEFAULT_WAKE_MINUTES),
    val bedMinutes: Int = SleepSchedule.DEFAULT_BED_MINUTES,
    val wakeMinutes: Int = SleepSchedule.DEFAULT_WAKE_MINUTES,
    val saveError: String? = null,
) {
    companion object {
        /** The card for [schedule]; [saveError] is what the last refused change said. */
        fun of(schedule: SleepSchedule, saveError: String?): ScheduleUi = ScheduleUi(
            enabled = schedule.enabled,
            bed = time(schedule.bedMinutes),
            wake = time(schedule.wakeMinutes),
            bedMinutes = schedule.bedMinutes,
            wakeMinutes = schedule.wakeMinutes,
            saveError = saveError,
        )

        /** Minutes since midnight as "HH:mm". */
        fun time(minutes: Int): String = String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)

        /** What a refused change says. */
        const val NOT_SAVED = "Could not save the sleep schedule, so it stays as it was. Try again."
    }
}

/** What the user can do on the Settings tab. */
sealed interface SettingsAction {
    /** Turned "Send to Health Connect" [on] or off. */
    data class SetHealthWrite(val on: Boolean) : SettingsAction

    /** Tapped Connect Health Connect: Health Connect's own permission screen (the activity's). */
    data object ConnectHealth : SettingsAction

    /** Tapped Open Health Connect settings or Change in Health Connect: Health Connect's page for this app (the activity's). */
    data object OpenHealthSettings : SettingsAction

    /** Tapped Write to Health Connect now. */
    data object WriteHealthNow : SettingsAction

    /** Turned the sleep schedule [on] or off. */
    data class SetScheduleEnabled(val on: Boolean) : SettingsAction

    /** Chose a bedtime, [minutes] since local midnight. */
    data class SetBedTime(val minutes: Int) : SettingsAction

    /** Chose a wake time, [minutes] since local midnight. */
    data class SetWakeTime(val minutes: Int) : SettingsAction

    /** Chose how the app is drawn: System, Light or Dark. */
    data class SetAppearance(val choice: Appearance) : SettingsAction
}

/** The Settings tab's state from the switch and the Health Connect card's sources. Pure. */
object SettingsPresenter {
    const val ON_LINE = "On. After each sync, a copy of your readings goes to Health Connect so other apps you allow can use it."
    const val OFF_LINE = "Off. Your readings stay only in this app. Turn it on to send a copy to Health Connect after each sync."

    /** An ON that could not be saved: the switch stayed OFF. */
    const val ON_NOT_SAVED = "Could not save the setting, so it stays off. Try again."

    /** An OFF that could not be saved: writing stopped now, but the saved ON would come back at the next launch. */
    const val OFF_NOT_SAVED = "Could not save the setting. Sending is off for now, but may turn back on when the app restarts. Try again."

    fun present(on: Boolean, access: HealthAccessState, flush: HealthFlushState, now: Instant, saveError: String?): SettingsUiState =
        SettingsUiState(
            healthOn = on,
            healthLine = if (on) ON_LINE else OFF_LINE,
            // The Health Connect card exists only while the switch is ON. Until Health Connect has been
            // read since it went ON, it says so and offers no button: a Connect drawn from "not read
            // yet" could open the permission screen again over a grant that is already there.
            healthCard = when {
                !on -> null
                access.available == null -> CHECKING
                else -> HealthCardPresenter.present(HealthCardInput(access, flush, now))
            },
            saveError = saveError,
        )

    private val CHECKING = HealthCardUi(headline = "Checking Health Connect…")
}

/**
 * Hosts the Settings tab's state: the switch ([HealthSwitch]) and, while it is ON, the Health
 * Connect card from [health] ("Last written" moves on with [clockTicks]). [scope] becomes the view
 * model's scope (the app passes a main-thread scope; tests pass a virtual-time one).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel(
    private val switch: HealthSwitch,
    private val health: HealthCardSources,
    scope: CoroutineScope,
    private val wallClock: () -> Instant = Instant::now,
    clockTicks: Flow<Unit> = everyMinute(),
    /** The wearer's sleep schedule; null shows the defaults and changes nothing. */
    private val schedule: SleepScheduleStore? = null,
    /** How the app is drawn; null shows System and changes nothing. */
    private val appearance: AppearanceStore? = null,
) : ViewModel(scope) {

    private val saveError = MutableStateFlow<String?>(null)

    /** What the last refused sleep schedule change said; null when the last change was saved. */
    private val scheduleError = MutableStateFlow<String?>(null)

    /** The minute clock only while ON: with the switch OFF there is no card and nothing that ages. */
    private val ticks: Flow<Unit> = switch.enabled.flatMapLatest { on -> if (on) clockTicks else flowOf(Unit) }

    /** The Settings tab's state. */
    val uiState: StateFlow<SettingsUiState> = combine(
        combine(switch.enabled, health.access, health.flush, saveError, ticks) { on, access, flush, error, _ ->
            SettingsPresenter.present(on, access, flush, wallClock(), error)
        },
        schedule?.schedule ?: flowOf(SleepSchedule()),
        scheduleError,
        appearance?.appearance ?: flowOf(Appearance.SYSTEM),
    ) { state, sleep, error, look -> state.copy(schedule = ScheduleUi.of(sleep, error), appearance = look) }.stateIn(
        scope,
        SharingStarted.Eagerly,
        SettingsPresenter.present(switch.isOn(), health.access.value, health.flush.value, wallClock(), saveError = null)
            .copy(
                schedule = ScheduleUi.of(schedule?.schedule?.value ?: SleepSchedule(), saveError = null),
                appearance = appearance?.appearance?.value ?: Appearance.SYSTEM,
            ),
    )

    /** Handles a Settings action; the permission screen and Health Connect's settings page are the activity's. */
    fun onAction(action: SettingsAction) {
        when (action) {
            is SettingsAction.SetHealthWrite -> saveError.value = when {
                switch.set(action.on) -> null
                action.on -> SettingsPresenter.ON_NOT_SAVED
                else -> SettingsPresenter.OFF_NOT_SAVED
            }
            // Write now is the card's, and the card is there only while ON; asked anyway (the flush asks too).
            SettingsAction.WriteHealthNow -> if (switch.isOn()) health.writeNow()
            SettingsAction.ConnectHealth, SettingsAction.OpenHealthSettings -> Unit
            is SettingsAction.SetScheduleEnabled -> changed { it.setEnabled(action.on) }
            is SettingsAction.SetBedTime -> changed { it.setBed(action.minutes) }
            is SettingsAction.SetWakeTime -> changed { it.setWake(action.minutes) }
            is SettingsAction.SetAppearance -> appearance?.set(action.choice)
        }
    }

    /** Applies a schedule change; a refused one is said in words until a later one is saved. */
    private fun changed(change: (SleepScheduleStore) -> Boolean) {
        val store = schedule ?: return
        scheduleError.value = if (change(store)) null else ScheduleUi.NOT_SAVED
    }
}
