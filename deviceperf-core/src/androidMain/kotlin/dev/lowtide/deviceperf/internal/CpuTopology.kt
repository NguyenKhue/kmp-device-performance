package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.CpuCluster
import dev.lowtide.deviceperf.CpuFeature

/** Where the kernel describes each online core: its designer, its design and its instructions. */
internal const val CPU_INFO_PATH: String = "/proc/cpuinfo"

/** What `/proc/cpuinfo` says about one core. */
internal data class CoreId(val implementer: Int, val part: Int)

/** The parts of `/proc/cpuinfo` this library uses. */
internal class CpuInfo(
    /** The cores the file lists: those online. Some kernels list them without telling their design. */
    val listed: Set<Int>,
    /** The design of each listed core, by core number. */
    val cores: Map<Int, CoreId>,
    /** The known instructions the CPU has, or `null` when the file lists none at all. */
    val features: Set<CpuFeature>?,
)

/** The kernel's names for the instructions in [CpuFeature]. */
private val FEATURE_NAMES: Map<String, CpuFeature> = mapOf(
    "asimddp" to CpuFeature.DotProd,
    "i8mm" to CpuFeature.I8mm,
    "bf16" to CpuFeature.Bf16,
    "sve2" to CpuFeature.Sve2,
    "sme2" to CpuFeature.Sme2,
)

/**
 * Parses `/proc/cpuinfo` on Arm: one block per online core, each starting with `processor`. A core
 * whose designer or part is missing or malformed is left out. A feature counts only when every
 * core that lists features has it, because a thread can be moved to any of them.
 */
internal fun parseCpuInfo(text: String): CpuInfo {
    val listed = mutableSetOf<Int>()
    val cores = mutableMapOf<Int, CoreId>()
    var common: Set<String>? = null
    var lastFeatures: String? = null
    var core: Int? = null
    var implementer: Int? = null
    for (line in text.lineSequence()) {
        val colon = line.indexOf(':')
        if (colon < 0) continue
        val value = line.substring(colon + 1).trim()
        when (line.substring(0, colon).trim()) {
            "processor" -> {
                core = value.toIntOrNull()?.also { listed += it }
                implementer = null
            }
            // Nearly always the same text for every core, so it is taken apart only once.
            "Features" -> if (value != lastFeatures) {
                lastFeatures = value
                val names = value.split(' ').toSet()
                common = common?.intersect(names) ?: names
            }
            "CPU implementer" -> implementer = parseHex(value)
            "CPU part" -> {
                val part = parseHex(value)
                if (core != null && implementer != null && part != null) {
                    cores[core] = CoreId(implementer, part)
                }
            }
        }
    }
    val features = common?.let { names ->
        FEATURE_NAMES.filterKeys { it in names }.values.toSet()
    }
    return CpuInfo(listed, cores, features)
}

private fun parseHex(value: String): Int? = value.removePrefix("0x").toIntOrNull(radix = 16)

/** The file listing the cores of the cluster [policy] names, online or not, as `0 1 2 3`. */
internal fun policyCoresPath(policy: String): String = "$CPUFREQ_DIR/$policy/related_cpus"

/**
 * The CPU's core groups, slowest first, or an empty list when the kernel does not describe them.
 *
 * Clusters come from the kernel's frequency [policies]. Where those cannot be read, the [cpus] are
 * grouped by design and clock instead. A cluster's design is taken from any of its cores that
 * [info] lists, since a parked core is missing there while its siblings are not.
 *
 * A cluster that is offline as a whole is listed without a clock, so that the CPU is not rated by
 * only the cores that are awake. Since version 6.1 the kernel refuses to read such a cluster's
 * clock, and very old ones remove its files. Those between still tell the clock, but nothing tells
 * the design, and a clock alone rates a fast core far too low; so [info] has the last word.
 */
internal fun cpuClusters(
    policies: List<String>,
    cpus: List<Int>,
    info: CpuInfo?,
    readFile: (String) -> String?,
): List<CpuCluster> {
    val ids = info?.cores.orEmpty()
    val fromPolicies = policies.mapNotNull { policy ->
        val members = parseCores(readFile(policyCoresPath(policy)))
        if (members.isEmpty()) return@mapNotNull null
        val id = members.firstNotNullOfOrNull { ids[it] }
        val khz = if (members.all { info.isOffline(it) }) null else readKhz(policyFreqPath(policy), readFile)
        CpuCluster(members.size, khz, id?.implementer, id?.part)
    }
    val clusters = if (fromPolicies.any { it.maxFreqKhz != null }) {
        val left = cpus.size - fromPolicies.sumOf { it.cores }
        if (left > 0) fromPolicies + CpuCluster(left, null) else fromPolicies
    } else {
        clustersByCore(cpus, info, readFile)
    }
    return clusters.sortedBy { it.maxFreqKhz ?: 0L }
}

/** Groups [cpus] by design and clock. An offline core counts with a sibling that is awake. */
private fun clustersByCore(cpus: List<Int>, info: CpuInfo?, readFile: (String) -> String?): List<CpuCluster> {
    val ids = info?.cores.orEmpty()
    val clocks = cpus.associateWith { if (info.isOffline(it)) null else readKhz(cpuFreqPath(it), readFile) }
    val awake = cpus.filter { clocks[it] != null }
    // Asked only while some cores do not answer: it takes one more file per core.
    val siblings = if (awake.size == cpus.size) {
        emptyMap()
    } else {
        awake.flatMap { core -> parseCores(readFile(cpuRelatedPath(core))).map { it to core } }.toMap()
    }
    return cpus
        .groupBy { cpu ->
            val answering = if (clocks[cpu] != null) cpu else siblings[cpu] ?: cpu
            ids[answering] to clocks[answering]
        }
        .filterKeys { (id, khz) -> id != null || khz != null || awake.isNotEmpty() }
        .map { (key, members) ->
            val (id, khz) = key
            CpuCluster(members.size, khz, id?.implementer, id?.part)
        }
}

/** Whether `/proc/cpuinfo` lists other cores but not [core]. A file that lists none says nothing. */
private fun CpuInfo?.isOffline(core: Int): Boolean =
    this != null && listed.isNotEmpty() && core !in listed

private fun parseCores(text: String?): List<Int> =
    text?.trim()?.split(' ')?.mapNotNull { it.toIntOrNull() }.orEmpty()
