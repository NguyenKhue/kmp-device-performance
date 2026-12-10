package dev.lowtide.deviceperf

import kotlin.test.Test
import kotlin.test.assertTrue

class DeviceTierTest {

    @Test
    fun tiers_compare_lowest_first() {
        assertTrue(DeviceTier.Low < DeviceTier.Mid)
        assertTrue(DeviceTier.Mid < DeviceTier.High)
    }
}
