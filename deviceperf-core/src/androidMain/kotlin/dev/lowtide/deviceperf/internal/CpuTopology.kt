package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.CpuCluster
import dev.lowtide.deviceperf.CpuFeature

/** Where the kernel describes each online core: its designer, its design and its instructions. */
internal const val CPU_INFO_PATH: String = "/proc/cpuinfo"

/** What `/proc/cpuinfo` says about one core. */
internal data class CoreId(val implementer: Int, val part: Int)

/** The parts of `/proc/cpuinfo` this library uses. */
internal class CpuInfo(
    /** The design of each listed core, by core number. Offline cores are not listed. */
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
                core = value.toIntOrNull()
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
    return CpuInfo(cores, features)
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
 * While a whole cluster is offline the kernel refuses to read its clock, or removes its files. It is
 * then listed without a clock, so that the CPU is not taken for only the cores that are awake.
 */
internal fun cpuClusters(
    policies: List<String>,
    cpus: List<Int>,
    info: CpuInfo?,
    readFile: (String) -> String?,
): List<CpuCluster> {
    val ids = info?.cores.orEmpty()
    val fromPolicies = policies.mapNotNull { policy ->
        val members = readFile(policyCoresPath(policy))
            ?.trim()?.split(' ')?.mapNotNull { it.toIntOrNull() }.orEmpty()
        if (members.isEmpty()) return@mapNotNull null
        val id = members.firstNotNullOfOrNull { ids[it] }
        CpuCluster(members.size, readKhz(policyFreqPath(policy), readFile), id?.implementer, id?.part)
    }
    val clusters = if (fromPolicies.any { it.maxFreqKhz != null }) {
        val left = cpus.size - fromPolicies.sumOf { it.cores }
        if (left > 0) fromPolicies + CpuCluster(left, null) else fromPolicies
    } else {
        val groups = cpus.groupBy { cpu -> ids[cpu] to readKhz(cpuFreqPath(cpu), readFile) }
        val anyClock = groups.keys.any { (_, khz) -> khz != null }
        groups.filterKeys { (id, khz) -> id != null || khz != null || anyClock }
            .map { (key, members) ->
                val (id, khz) = key
                CpuCluster(members.size, khz, id?.implementer, id?.part)
            }
    }
    return clusters.sortedBy { it.maxFreqKhz ?: 0L }
}
