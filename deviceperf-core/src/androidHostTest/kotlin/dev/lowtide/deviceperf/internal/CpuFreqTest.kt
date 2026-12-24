package dev.lowtide.deviceperf.internal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CpuFreqTest {

    @Test
    fun readKhz_readsPaddedNumbers_andRejectsBrokenOnes() {
        fun read(text: String?) = readKhz("file") { text }

        assertEquals(2_803_200L, read("2803200\n"))
        // The boundary is inclusive: 300 MHz exactly is still a plausible clock.
        assertEquals(300_000L, read("300000"))
        // The Android emulator writes "2" into cpuinfo_max_freq.
        for (broken in listOf(null, "", "garbage", "0", "-5", "2", "299999")) assertNull(read(broken))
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
