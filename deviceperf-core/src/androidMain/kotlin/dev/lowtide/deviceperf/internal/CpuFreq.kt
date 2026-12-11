package dev.lowtide.deviceperf.internal

import java.io.File

/**
 * Any real phone CPU tops out far above 300 MHz (the first Android phone ran at 528 MHz); a lower
 * reading is a broken file.
 */
private const val MIN_PLAUSIBLE_KHZ = 300_000L

/** Where the kernel publishes its CPUs. */
private const val CPU_DIR = "/sys/devices/system/cpu"

/** One directory per frequency domain (cluster): `policy0`, `policy4`, ... */
private const val CPUFREQ_DIR = "$CPU_DIR/cpufreq"

/** The CPUs physically present, online or not, as a kernel CPU list such as `0-7`. */
internal const val PRESENT_CPUS_PATH: String = "$CPU_DIR/present"

/** The largest CPU list this parser accepts; no phone comes close, a bigger one is garbage. */
private const val MAX_CPUS = 1024

/** The sysfs file where the kernel publishes one core's maximum frequency, in kHz. */
internal fun cpuFreqPath(core: Int): String = "$CPU_DIR/cpu$core/cpufreq/cpuinfo_max_freq"

/** The file holding the maximum frequency, in kHz, of the cluster [policy] names. */
internal fun policyFreqPath(policy: String): String = "$CPUFREQ_DIR/$policy/cpuinfo_max_freq"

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

/** The `policy*` directory names under the cpufreq directory, or empty when there are none. */
internal fun listCpufreqPolicies(): List<String> =
    try {
        File(CPUFREQ_DIR).list()?.filter { it.startsWith("policy") }.orEmpty()
    } catch (e: Throwable) {
        emptyList()
    }

/**
 * Parses a kernel CPU list (`0-3,6,8-9`, as in `/sys/devices/system/cpu/present`) into the CPU
 * indices it names, or `null` when the text is not such a list.
 */
internal fun parseCpuList(text: String): List<Int>? {
    val cpus = mutableListOf<Int>()
    for (part in text.trim().split(',')) {
        if (part.isBlank()) continue
        val bounds = part.split('-')
        if (bounds.size > 2) return null
        val first = bounds[0].trim().toIntOrNull() ?: return null
        val last = if (bounds.size == 2) bounds[1].trim().toIntOrNull() ?: return null else first
        if (first < 0 || last < first || last >= MAX_CPUS) return null
        for (cpu in first..last) cpus += cpu
    }
    // A kernel never lists a CPU twice, but an overlap must not count one core twice either.
    return cpus.distinct().sorted().ifEmpty { null }
}

/**
 * The core count, or `null` when it is unknown (0 would be nonsense).
 *
 * The larger of the [runtime] count and the kernel's [present] list: the runtime's count can leave
 * out cores that are offline or outside the app's cpuset at the moment of the read, and a device
 * would then be rated by the cores it happened to have awake.
 */
internal fun coreCount(runtime: Int, present: List<Int>?): Int? =
    maxOf(runtime, present?.size ?: 0).takeIf { it > 0 }

/** The cores whose frequency files to ask: every present core, or failing that list, the first [cores]. */
internal fun coresToAsk(present: List<Int>?, cores: Int?): List<Int> =
    present ?: (0 until (cores ?: 0)).toList()

/**
 * The device's highest maximum CPU frequency, in kHz, or `null` when nothing readable reported one.
 *
 * The fastest core decides: on big.LITTLE chips the little cores run far slower, and the policy
 * compares the device's best core against its own thresholds.
 *
 * The per-cluster [policies] files are read first: they are one file per cluster instead of one
 * per core, and they stay readable while some of a cluster's cores are offline, which the per-core
 * links may not. Only when no policy file gives a number are the per-core files of [cpus] read,
 * the layout of kernels older than the policy directories. [cpus] should list every *present* core,
 * not only the online ones, so a big core that is parked when the app starts is still asked.
 *
 * One limit no file can work around: while every core of a cluster is offline, the kernel refuses
 * to read that cluster's frequency, so it cannot count.
 *
 * Files that are missing, empty or not a number are skipped, so one unreadable file does not hide
 * the others. [readFile] is a parameter so the parsing can be tested without a real `/sys` tree.
 */
internal fun maxCpuFreqKhz(
    policies: List<String>,
    cpus: List<Int>,
    readFile: (String) -> String?,
): Long? =
    fastestOf(policies.map(::policyFreqPath), readFile)
        ?: fastestOf(cpus.map(::cpuFreqPath), readFile)

private fun fastestOf(paths: List<String>, readFile: (String) -> String?): Long? {
    var fastest: Long? = null
    for (path in paths) {
        // The file is newline-terminated and some kernels pad it, so trim before parsing.
        // Below a plausible phone clock the file is broken, not slow: the Android emulator
        // reports "2" here, and taking that as 2 kHz would rate any emulator Low.
        val khz = readFile(path)?.trim()?.toLongOrNull()
            ?.takeIf { it >= MIN_PLAUSIBLE_KHZ } ?: continue
        val previous = fastest
        fastest = if (previous == null || khz > previous) khz else previous
    }
    return fastest
}
