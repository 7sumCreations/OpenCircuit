package io.github.opencircuit.app

import io.github.opencircuit.app.settings.SettingsCard
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The order of the cards on the Settings tab, typed out: Appearance, then Sleep schedule, then
 * Health Connect. The screen draws its cards by walking this list, so the order here is the order
 * on the phone (the device test reads the positions back from the drawn screen).
 */
class SettingsOrderTest {

    @Test
    fun theCardsComeInTheOrderAppearanceSleepScheduleHealthConnect() {
        assertEquals(listOf("APPEARANCE", "SLEEP_SCHEDULE", "HEALTH_CONNECT"), SettingsCard.ORDER.map { it.name })
    }

    @Test
    fun everyCardIsInTheOrderExactlyOnce() {
        assertEquals(SettingsCard.entries.toSet(), SettingsCard.ORDER.toSet())
        assertEquals(SettingsCard.entries.size, SettingsCard.ORDER.size)
    }
}
