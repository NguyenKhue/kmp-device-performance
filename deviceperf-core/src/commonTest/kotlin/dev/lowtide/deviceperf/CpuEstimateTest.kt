package dev.lowtide.deviceperf

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CpuEstimateTest {

    private fun estimate(vararg clusters: CpuCluster): CpuEstimate? =
        dev.lowtide.deviceperf.internal.estimateCpu(clusters.toList())

    @Test
    fun coreDesign_mattersMoreThanTheClock() {
        // Snapdragon 685 runs faster clocks than the 778G and is less than half as fast.
        val a73 = assertNotNull(androidDevice("4xA73@2.8+4xA53@1.9").estimateCpu())
        val a78 = assertNotNull(androidDevice("4xA78@2.4+4xA55@1.8").estimateCpu())
        assertTrue(a78.singleCore > a73.singleCore * 2, "$a73 $a78")
        assertEquals(EstimateBasis.CoreDesign, a78.basis)
    }

    @Test
    fun unknownCore_isRatedByItsClock_andSaysSo() {
        val unknown = assertNotNull(estimate(CpuCluster(2, 4_500_000, 0x41, 0xfff), CpuCluster(6, 2_000_000)))
        assertEquals(EstimateBasis.Frequency, unknown.basis)
        // A core newer than the table must not be mistaken for a slow one.
        assertTrue(unknown.singleCore > 3000, "$unknown")
    }

    @Test
    fun clockOnly_worksWithoutClusters() {
        val signals = DeviceSignals(
            Platform.Android, gib(7.4), 8, 2_000_000, false, 0, null, "X", "M", "8",
        )
        val estimate = assertNotNull(signals.estimateCpu())
        assertEquals(EstimateBasis.Frequency, estimate.basis)
        assertEquals(DeviceTier.Low, signals.profile().tier)
    }

    @Test
    fun noReadableClock_isUnknown() {
        assertNull(estimate())
        assertNull(estimate(CpuCluster(8, null, 0x41, 0xd41)))
        // The Android emulator reports a clock of 2 kHz.
        assertNull(estimate(CpuCluster(4, 2, 0x61, 0x000)))
    }

    @Test
    fun clusterWithoutAClock_isLeftOut() {
        assertEquals(
            estimate(CpuCluster(4, 1_800_000, 0x41, 0xd05)),
            estimate(CpuCluster(4, 1_800_000, 0x41, 0xd05), CpuCluster(4, null, 0x41, 0xd41)),
        )
    }

    @Test
    fun oryon_withAParkedCluster_isNotTakenForTheFastOne() {
        // A Galaxy S25 Ultra's slow cores report the part number of its fast ones, which are offline.
        val slowOnly = assertNotNull(androidDevice("6xOryonG2-M@3.53", parked = 2).estimateCpu())
        assertEquals(1574, slowOnly.singleCore)
        assertEquals(3136, assertNotNull(androidDevice("2xOryonG2-L@4.4736+6xOryonG2-M@3.5328").estimateCpu()).singleCore)
    }

    @Test
    fun unknownCore_isNotRatedAboveAKnownOneThatRunsFaster() {
        val known = CpuCluster(2, 4_550_000, 0x41, 0xd96) // C2-Ultra
        val alone = assertNotNull(estimate(known))
        val both = assertNotNull(estimate(CpuCluster(6, 4_350_000, 0x41, 0xfff), known))
        assertEquals(alone.singleCore, both.singleCore)
        assertEquals(EstimateBasis.CoreDesign, both.basis)
        // One that runs faster than every known core may be a new design, and keeps its own rating.
        val newer = assertNotNull(estimate(CpuCluster(1, 4_900_000, 0x41, 0xfff), known))
        assertTrue(newer.singleCore > alone.singleCore, "$newer")
        assertEquals(EstimateBasis.Frequency, newer.basis)
    }
}
