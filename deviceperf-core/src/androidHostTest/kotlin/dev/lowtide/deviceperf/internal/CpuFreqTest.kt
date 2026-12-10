package dev.lowtide.deviceperf.internal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CpuFreqTest {

    @Test
    fun maxFreq_takesFastestCore() {
        val files = listOf("1800000", "1800000", "2841600", "2400000")

        assertEquals(2_841_600L, maxCpuFreqKhz(files.size, readerOf(files)))
    }

    @Test
    fun maxFreq_ignoresUnreadableCores() {
        val files = listOf(null, "2000000", "garbage", null)

        assertEquals(2_000_000L, maxCpuFreqKhz(files.size, readerOf(files)))
    }

    @Test
    fun maxFreq_allUnreadable_isNull() {
        val files = listOf(null, "garbage")

        assertNull(maxCpuFreqKhz(files.size, readerOf(files)))
    }

    @Test
    fun maxFreq_trimsWhitespace() {
        assertEquals(2_803_200L, maxCpuFreqKhz(1, readerOf(listOf("2803200\n"))))
    }

    @Test
    fun maxFreq_ignoresNonPositiveReadings() {
        assertEquals(1_800_000L, maxCpuFreqKhz(3, readerOf(listOf("0", "-5", "1800000"))))
        assertNull(maxCpuFreqKhz(1, readerOf(listOf("0"))))
    }

    @Test
    fun maxFreq_ignoresImplausiblyLowReadings() {
        // The Android emulator writes "2" into cpuinfo_max_freq.
        assertNull(maxCpuFreqKhz(4, readerOf(listOf("2", "2", "2", "2"))))
        assertEquals(1_000_000L, maxCpuFreqKhz(2, readerOf(listOf("299999", "1000000"))))
        // The boundary is inclusive: 300 MHz exactly is still a plausible clock.
        assertEquals(300_000L, maxCpuFreqKhz(1, readerOf(listOf("300000"))))
    }
}

/**
 * Serves [contents] as the per-core files and fails on any other path, so a parser that asks for
 * the wrong file cannot pass silently.
 */
private fun readerOf(contents: List<String?>): (String) -> String? {
    val paths = contents.indices.map { "/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq" }
    return { path ->
        val core = paths.indexOf(path)
        if (core < 0) throw AssertionError("unexpected path: $path")
        contents[core]
    }
}
