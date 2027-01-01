package dev.lowtide.deviceperf

import kotlin.test.Test
import kotlin.test.assertEquals

internal fun gib(value: Double): Long = (value * 1024.0 * 1024.0 * 1024.0).toLong()

class RamClassTest {
    @Test fun reported3_54_is4() = assertEquals(4, ramClassGb(gib(3.54)))
    @Test fun reported6_98_is8() = assertEquals(8, ramClassGb(gib(6.98)))
    @Test fun reported5_5_is6() = assertEquals(6, ramClassGb(gib(5.5)))
    @Test fun exact4_is4() = assertEquals(4, ramClassGb(gib(4.0)))
    @Test fun under1_is1() = assertEquals(1, ramClassGb(gib(0.9)))
    @Test fun big30_is30() = assertEquals(30, ramClassGb(gib(30.0)))

    @Test fun reported11_is12() = assertEquals(12, ramClassGb(gib(11.0)))
    @Test fun reported13_is16() = assertEquals(16, ramClassGb(gib(13.0)))
    @Test fun reported14_is16() = assertEquals(16, ramClassGb(gib(14.0)))
    @Test fun reported17_is18() = assertEquals(18, ramClassGb(gib(17.0)))
    @Test fun reported18_5_is24() = assertEquals(24, ramClassGb(gib(18.5)))
    @Test fun reported22_is24() = assertEquals(24, ramClassGb(gib(22.0)))
    @Test fun reported24_5_isCeiled25() = assertEquals(25, ramClassGb(gib(24.5)))
}
