package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.ThermalLevel
import kotlin.test.Test
import kotlin.test.assertEquals

class ThermalLevelTest {
    @Test
    fun androidStatuses_mapToFourLevels() {
        // THERMAL_STATUS_NONE (0) to THERMAL_STATUS_SHUTDOWN (6).
        val expected = listOf(
            ThermalLevel.Nominal,
            ThermalLevel.Fair,
            ThermalLevel.Fair,
            ThermalLevel.Serious,
            ThermalLevel.Critical,
            ThermalLevel.Critical,
            ThermalLevel.Critical,
        )
        assertEquals(expected, (0..6).map(::thermalLevel))
        assertEquals(null, thermalLevel(-1))
    }
}
