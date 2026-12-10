package dev.lowtide.deviceperf.internal

import java.io.File

/**
 * Any real phone CPU tops out far above 300 MHz (the first Android phone ran at 528 MHz); a lower
 * reading is a broken file.
 */
private const val MIN_PLAUSIBLE_KHZ = 300_000L

/** The sysfs file where the kernel publishes one core's maximum frequency, in kHz. */
private fun cpuFreqPath(core: Int): String =
    "/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq"

/**
 * Reads a sysfs file as text, or `null` when it cannot be read.
 *
 * The file is simply absent on cores whose driver does not publish a frequency, and on a locked
 * down kernel the read can be refused outright, so "missing" is an ordinary answer here, not a
 * failure worth propagating.
 */
internal fun readSysFile(path: String): String? =
    try {
        File(path).readText()
    } catch (e: Throwable) {
        null
    }

/**
 * The highest `cpuinfo_max_freq` over the first [cpuCount] cores, in kHz, or `null` when no core
 * reported a number.
 *
 * The fastest core decides: on big.LITTLE chips the little cores run far slower, and the policy
 * compares the device's best core against its own thresholds. Cores whose file is missing, empty
 * or not a number are skipped, so one unreadable core does not hide the others.
 *
 * [readFile] is a parameter rather than a direct `File` read so the parsing can be tested without
 * a real `/sys` tree.
 */
internal fun maxCpuFreqKhz(cpuCount: Int, readFile: (String) -> String?): Long? {
    var fastest: Long? = null
    for (core in 0 until cpuCount) {
        // The file is newline-terminated and some kernels pad it, so trim before parsing.
        // Below a plausible phone clock the file is broken, not slow: the Android emulator
        // reports "2" here, and taking that as 2 kHz would rate any emulator Low.
        val khz = readFile(cpuFreqPath(core))?.trim()?.toLongOrNull()
            ?.takeIf { it >= MIN_PLAUSIBLE_KHZ } ?: continue
        val previous = fastest
        fastest = if (previous == null || khz > previous) khz else previous
    }
    return fastest
}
