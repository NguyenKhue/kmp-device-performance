package dev.lowtide.deviceperf

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Every iPhone and iPad since 2017 by chip, from Xcode 27.2's device database. */
private val DEVICES_BY_CHIP: Map<String, String> = mapOf(
    "A11" to "iPhone10,1 iPhone10,4 iPhone10,2 iPhone10,5 iPhone10,3 iPhone10,6",
    "A12" to "iPhone11,2 iPhone11,4 iPhone11,6 iPhone11,8 iPad11,1 iPad11,2 iPad11,3 iPad11,4 iPad11,6 iPad11,7",
    "A13" to "iPhone12,1 iPhone12,3 iPhone12,5 iPhone12,8 iPad12,1 iPad12,2",
    "A14" to "iPhone13,1 iPhone13,2 iPhone13,3 iPhone13,4 iPad13,1 iPad13,2 iPad13,18 iPad13,19",
    "A15" to "iPhone14,4 iPhone14,5 iPhone14,2 iPhone14,3 iPhone14,6 iPhone14,7 iPhone14,8 iPad14,1 iPad14,2",
    "A16" to "iPhone15,2 iPhone15,3 iPhone15,4 iPhone15,5 iPad15,7 iPad15,8",
    "A17 Pro" to "iPhone16,1 iPhone16,2 iPad16,1 iPad16,2",
    "A18 Pro" to "iPhone17,1 iPhone17,2",
    "A18" to "iPhone17,3 iPhone17,4 iPhone17,5",
    "A19 Pro" to "iPhone18,1 iPhone18,2 iPhone18,4",
    "A19" to "iPhone18,3 iPhone18,5",
    "A20 Pro" to "iPhone19,2 iPhone19,3 iPhone19,7 iPhone19,4 iPad19,1 iPad19,2",
    "A10" to "iPad7,5 iPad7,6 iPad7,11 iPad7,12",
    "A10X" to "iPad7,1 iPad7,2 iPad7,3 iPad7,4",
    "A12X" to "iPad8,1 iPad8,2 iPad8,3 iPad8,4 iPad8,5 iPad8,6 iPad8,7 iPad8,8",
    "A12Z" to "iPad8,9 iPad8,10 iPad8,11 iPad8,12",
    "M1" to "iPad13,4 iPad13,6 iPad13,5 iPad13,7 iPad13,8 iPad13,10 iPad13,9 iPad13,11 iPad13,16 iPad13,17",
    "M2" to "iPad14,3 iPad14,4 iPad14,5 iPad14,6 iPad14,8 iPad14,9 iPad14,10 iPad14,11",
    "M3" to "iPad15,3 iPad15,4 iPad15,5 iPad15,6",
    "M4" to "iPad16,3 iPad16,4 iPad16,5 iPad16,6 iPad16,8 iPad16,9 iPad16,10 iPad16,11",
    "M5" to "iPad17,1 iPad17,2 iPad17,3 iPad17,4",
)

class AppleChipTest {

    private fun chip(model: String) = dev.lowtide.deviceperf.internal.appleChip(model)

    @Test
    fun everyKnownDevice_hasItsChip() {
        for ((name, models) in DEVICES_BY_CHIP) {
            for (model in models.split(' ')) assertEquals(name, chip(model)?.name, model)
        }
    }

    @Test
    fun newerDevice_isAtLeastTheNewestKnownChip() {
        val newest = assertNotNull(chip("iPhone19,2")).estimate
        for (model in listOf("iPhone20,1", "iPhone27,4", "iPad20,1")) {
            assertEquals(newest.singleCore, chip(model)?.estimate?.singleCore, model)
        }
    }

    @Test
    fun mac_isRatedAsAppleSilicon_notAsAnOldTablet() {
        assertTrue(assertNotNull(chip("Mac")).estimate.singleCore >= 2300)
    }

    @Test
    fun unknownModels_haveNoChip() {
        for (model in listOf("unknown", "arm64", "iPhone", "iPhone17", "iPhone8,1", "AppleTV14,1", "")) {
            assertNull(chip(model), model)
        }
    }
}
