package dev.lowtide.deviceperf.internal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CpuFreqTest {

    @Test
    fun maxFreq_takesFastestCore() {
        val files = listOf("1800000", "1800000", "2841600", "2400000")

        assertEquals(2_841_600L, perCore(files))
    }

    @Test
    fun maxFreq_ignoresUnreadableCores() {
        assertEquals(2_000_000L, perCore(listOf(null, "2000000", "garbage", null)))
    }

    @Test
    fun maxFreq_allUnreadable_isNull() {
        assertNull(perCore(listOf(null, "garbage")))
    }

    @Test
    fun maxFreq_trimsWhitespace() {
        assertEquals(2_803_200L, perCore(listOf("2803200\n")))
    }

    @Test
    fun maxFreq_ignoresNonPositiveReadings() {
        assertEquals(1_800_000L, perCore(listOf("0", "-5", "1800000")))
        assertNull(perCore(listOf("0")))
    }

    @Test
    fun maxFreq_ignoresImplausiblyLowReadings() {
        // The Android emulator writes "2" into cpuinfo_max_freq.
        assertNull(perCore(listOf("2", "2", "2", "2")))
        assertEquals(1_000_000L, perCore(listOf("299999", "1000000")))
        // The boundary is inclusive: 300 MHz exactly is still a plausible clock.
        assertEquals(300_000L, perCore(listOf("300000")))
    }

    @Test
    fun maxFreq_prefersClusterPolicies_andSkipsPerCoreFiles() {
        // Galaxy M21 (Exynos 9611): a 1.742 GHz little cluster and a 2.314 GHz big one.
        val files = mapOf(
            policyFreqPath("policy0") to "1742000\n",
            policyFreqPath("policy4") to "2314000\n",
        )

        // Any per-core read would fail the fake: the two policy files are all it needs.
        assertEquals(2_314_000L, maxCpuFreqKhz(listOf("policy0", "policy4"), 0..7, files))
    }

    @Test
    fun maxFreq_unreadablePolicies_fallBackToPerCoreFiles() {
        val files = mapOf(
            policyFreqPath("policy0") to null,
            cpuFreqPath(0) to "1800000",
            cpuFreqPath(1) to "2400000",
        )

        assertEquals(2_400_000L, maxCpuFreqKhz(listOf("policy0"), 0..1, files))
    }

    @Test
    fun maxFreq_asksEveryPresentCore_notOnlyTheFirstOnes() {
        // Only cpu0-3 are online, so the runtime counts 4 cores; the parked big cores 4-7 are
        // still present, and their files are what show the device's real top clock.
        val files = (0..7).associate { core ->
            cpuFreqPath(core) to if (core < 4) "1800000" else "2840000"
        }

        assertEquals(2_840_000L, maxCpuFreqKhz(emptyList(), 0..7, files))
    }

    @Test
    fun parseCpuList_readsRangesAndSingles() {
        assertEquals((0..7).toList(), parseCpuList("0-7\n"))
        assertEquals(listOf(0, 1, 2, 3, 6, 8, 9), parseCpuList("0-3,6,8-9"))
        assertEquals(listOf(0), parseCpuList("0"))
    }

    @Test
    fun parseCpuList_rejectsGarbage() {
        assertNull(parseCpuList(""))
        assertNull(parseCpuList("abc"))
        assertNull(parseCpuList("3-1"))
        assertNull(parseCpuList("0-2-4"))
        assertNull(parseCpuList("0-100000"))
    }

    @Test
    fun parseCpuList_overlap_countsEachCpuOnce() {
        assertEquals((0..5).toList(), parseCpuList("0-3,2-5"))
        assertEquals((0..7).toList(), parseCpuList("0-7,7"))
    }

    @Test
    fun coreCount_takesTheLargerOfRuntimeAndPresent() {
        // Big cores parked: the runtime sees 4, the kernel lists 8 present.
        assertEquals(8, coreCount(runtime = 4, present = (0..7).toList()))
        // A present list that misses cores never lowers the runtime's count.
        assertEquals(8, coreCount(runtime = 8, present = listOf(0, 1)))
        assertEquals(6, coreCount(runtime = 6, present = null))
        assertEquals(4, coreCount(runtime = 0, present = (0..3).toList()))
    }

    @Test
    fun coreCount_nothingKnown_isNull() {
        assertNull(coreCount(runtime = 0, present = null))
        assertNull(coreCount(runtime = -1, present = null))
    }

    @Test
    fun coresToAsk_prefersPresentList_elseFirstCores() {
        assertEquals(listOf(0, 1, 4, 5), coresToAsk(present = listOf(0, 1, 4, 5), cores = 8))
        assertEquals((0..5).toList(), coresToAsk(present = null, cores = 6))
        assertEquals(emptyList(), coresToAsk(present = null, cores = null))
    }
}

/** The per-core layout only: [contents] are cpu0, cpu1, ... and there are no policy files. */
private fun perCore(contents: List<String?>): Long? =
    maxCpuFreqKhz(
        emptyList(),
        contents.indices.toList(),
        contents.withIndex().associate { (core, text) -> cpuFreqPath(core) to text },
    )

private fun maxCpuFreqKhz(policies: List<String>, cpus: IntRange, files: Map<String, String?>) =
    maxCpuFreqKhz(policies, cpus.toList(), files)

/**
 * Serves [files] and fails on any other path, so a parser that asks for the wrong file — or for
 * one it should not need — cannot pass silently.
 */
private fun maxCpuFreqKhz(policies: List<String>, cpus: List<Int>, files: Map<String, String?>) =
    maxCpuFreqKhz(policies, cpus) { path ->
        if (path !in files) throw AssertionError("unexpected path: $path")
        files[path]
    }
