package io.github.opencircuit.app.today

import io.github.opencircuit.app.details.LiveEventKind
import io.github.opencircuit.app.live.LiveMode
import io.github.opencircuit.app.session.SessionHost
import io.github.opencircuit.ble.LinkState

/** What Today's own actions do to the ring session. */
interface TodayCommands {
    /** Pull to refresh: sync now. */
    fun refresh()

    /** The hero's SpO₂ Measure. */
    fun measureSpO2()

    /** The hero's (and the heart-rate detail's) Measure heart rate. */
    fun measureHeartRate()

    /** The hero's Stop. */
    fun stopMeasure()

    companion object {
        /** No ring: nothing to do. */
        val NONE: TodayCommands = object : TodayCommands {
            override fun refresh() = Unit
            override fun measureSpO2() = Unit
            override fun measureHeartRate() = Unit
            override fun stopMeasure() = Unit
        }
    }
}

/**
 * Today's commands on the current ring session; each does nothing when there is none.
 * - [TodayCommands.refresh]: the automatic heart-rate measure stands down first (a sync never
 *   starts while a measure runs), then Sync now. A measure the user started is left alone, and
 *   the sync then refuses — the hero's Stop ends that measure.
 * - [TodayCommands.measureSpO2]: the user's SpO₂ measure; it takes the automatic heart rate over,
 *   which comes back when it ends.
 * - [TodayCommands.measureHeartRate]: the user's heart-rate measure; it takes the automatic heart
 *   rate over with a fresh warm-up. Their Stop on it holds automatic heart rate off until the next
 *   sync ([io.github.opencircuit.app.live.AutoLive.userHold]).
 * - Either Measure is refused, writing nothing, while a sync runs or the ring is not connected;
 *   [refused] notes each refusal for Connection details.
 */
fun todayCommands(
    sessions: SessionHost?,
    /** Notes a Measure tap the app refused (kind only; the caller adds the time), for Connection details. */
    refused: (LiveEventKind) -> Unit = {},
): TodayCommands {
    if (sessions == null) return TodayCommands.NONE
    return object : TodayCommands {
        override fun refresh() {
            sessions.current.value?.syncNow()
        }

        override fun measureSpO2() = measure(LiveMode.SPO2, LiveEventKind.SPO2_REFUSED_NOT_CONNECTED, LiveEventKind.SPO2_REFUSED_SYNCING)

        override fun measureHeartRate() =
            measure(LiveMode.HEART_RATE, LiveEventKind.HEART_RATE_REFUSED_NOT_CONNECTED, LiveEventKind.HEART_RATE_REFUSED_SYNCING)

        /**
         * The wearer's Measure: refused, writing nothing to the ring, with the link not
         * authenticated (every write would be refused) or while a sync holds the link (the
         * controller's claim refuses it, so a live command can never reach the ring mid-drain);
         * each refusal notes one line. Otherwise their measure starts, taking the automatic one over.
         */
        private fun measure(mode: LiveMode, notConnected: LiveEventKind, syncing: LiveEventKind) {
            val session = sessions.current.value ?: return
            when {
                session.state.value != LinkState.Authenticated -> refused(notConnected)
                !session.liveMeasure.start(mode) -> refused(syncing)
            }
        }

        override fun stopMeasure() {
            sessions.current.value?.liveMeasure?.stopUser()
        }
    }
}
