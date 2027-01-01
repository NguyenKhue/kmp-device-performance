package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.CpuCluster
import dev.lowtide.deviceperf.CpuEstimate
import dev.lowtide.deviceperf.EstimateBasis
import kotlin.math.pow
import kotlin.math.roundToInt

/** Who designed the core, as the CPU reports it (`CPU implementer` in `/proc/cpuinfo`). */
private const val ARM = 0x41
private const val HISILICON = 0x48
private const val QUALCOMM = 0x51
private const val SAMSUNG = 0x53

private const val KHZ_PER_GHZ = 1_000_000.0

/** Below this a "maximum clock" is a broken file, not a slow core. */
private const val MIN_PLAUSIBLE_KHZ = 300_000L

/**
 * Geekbench 6 points one core of this design scores per GHz.
 *
 * [slower] is set for Qualcomm's Oryon, whose fast and slow cores report the same part number: it
 * applies to every cluster but the device's fastest one.
 */
private class CoreSpeed(val perGhz: Int, val slower: Int = perGhz)

/**
 * Fitted on the Geekbench 6 single- and multi-core scores of 254 Android chips (published
 * Notebookcheck and cputronic figures); see `docs/design/2026-12-24-v2-capability.md`. Efficiency
 * cores are never a chip's fastest core, so their values come from the multi-core fit alone.
 */
private val CORE_SPEEDS: Map<Int, CoreSpeed> = mapOf(
    key(ARM, 0xd04) to CoreSpeed(68), // Cortex-A35
    key(ARM, 0xd03) to CoreSpeed(91), // Cortex-A53
    key(ARM, 0xd05) to CoreSpeed(132), // Cortex-A55
    key(ARM, 0xd08) to CoreSpeed(119), // Cortex-A72
    key(ARM, 0xd09) to CoreSpeed(161), // Cortex-A73
    key(ARM, 0xd0a) to CoreSpeed(213), // Cortex-A75
    key(ARM, 0xd0b) to CoreSpeed(332), // Cortex-A76
    key(ARM, 0xd0d) to CoreSpeed(412), // Cortex-A77
    key(ARM, 0xd41) to CoreSpeed(407), // Cortex-A78
    key(ARM, 0xd4b) to CoreSpeed(407), // Cortex-A78C
    key(ARM, 0xd44) to CoreSpeed(511), // Cortex-X1
    key(ARM, 0xd4c) to CoreSpeed(511), // Cortex-X1C
    key(ARM, 0xd46) to CoreSpeed(179), // Cortex-A510
    key(ARM, 0xd47) to CoreSpeed(451), // Cortex-A710
    key(ARM, 0xd48) to CoreSpeed(563), // Cortex-X2
    key(ARM, 0xd4d) to CoreSpeed(412), // Cortex-A715
    key(ARM, 0xd4e) to CoreSpeed(584), // Cortex-X3
    key(ARM, 0xd80) to CoreSpeed(149), // Cortex-A520
    key(ARM, 0xd81) to CoreSpeed(471), // Cortex-A720
    key(ARM, 0xd82) to CoreSpeed(654), // Cortex-X4
    key(ARM, 0xd87) to CoreSpeed(482), // Cortex-A725
    key(ARM, 0xd85) to CoreSpeed(712), // Cortex-X925
    key(ARM, 0xd8a) to CoreSpeed(158), // C1-Nano
    key(ARM, 0xd8b) to CoreSpeed(465), // C1-Pro; C2-Pro reports the same number
    key(ARM, 0xd90) to CoreSpeed(612), // C1-Premium
    key(ARM, 0xd8c) to CoreSpeed(767), // C1-Ultra
    key(ARM, 0xd96) to CoreSpeed(760), // C2-Ultra
    key(QUALCOMM, 0x200) to CoreSpeed(159), // Kryo (820/821)
    key(QUALCOMM, 0x201) to CoreSpeed(159),
    key(QUALCOMM, 0x205) to CoreSpeed(159),
    key(QUALCOMM, 0x211) to CoreSpeed(159),
    key(QUALCOMM, 0x800) to CoreSpeed(161), // Kryo 2xx Gold (A73)
    key(QUALCOMM, 0x801) to CoreSpeed(91), // Kryo 2xx Silver (A53)
    key(QUALCOMM, 0x802) to CoreSpeed(213), // Kryo 3xx Gold (A75)
    key(QUALCOMM, 0x803) to CoreSpeed(132), // Kryo 3xx Silver (A55)
    key(QUALCOMM, 0x804) to CoreSpeed(332), // Kryo 4xx Gold (A76)
    key(QUALCOMM, 0x805) to CoreSpeed(132), // Kryo 4xx/5xx Silver (A55)
    key(QUALCOMM, 0x001) to CoreSpeed(701, slower = 446), // Oryon, Snapdragon 8 Elite
    key(QUALCOMM, 0x002) to CoreSpeed(764, slower = 469), // Oryon, Snapdragon 8 Elite Gen 5
    key(QUALCOMM, 0x003) to CoreSpeed(824, slower = 483), // Oryon, Snapdragon 8 Elite Gen 6
    key(SAMSUNG, 0x001) to CoreSpeed(150), // Exynos M1/M2: one part number, 122 and 185
    key(SAMSUNG, 0x002) to CoreSpeed(230), // Exynos M3
    key(SAMSUNG, 0x003) to CoreSpeed(315), // Exynos M4
    key(SAMSUNG, 0x004) to CoreSpeed(447), // Exynos M5
    key(HISILICON, 0xd40) to CoreSpeed(332), // Cortex-A76 (Kirin 980/990)
    key(HISILICON, 0xd41) to CoreSpeed(412), // Cortex-A77 (Kirin 9000)
    key(HISILICON, 0xd02) to CoreSpeed(466), // Kirin 9000S big
    key(HISILICON, 0xd42) to CoreSpeed(548), // Kirin 9000S/9010 mid
    key(HISILICON, 0xd03) to CoreSpeed(631), // Kirin 9010 big
    key(HISILICON, 0xd05) to CoreSpeed(516), // Kirin 9020 big
    key(HISILICON, 0xd46) to CoreSpeed(571), // Kirin 9020 mid
    key(HISILICON, 0xd23) to CoreSpeed(216), // Kirin 9020 little
    key(HISILICON, 0xd06) to CoreSpeed(568), // Kirin 9030 big
    key(HISILICON, 0xd47) to CoreSpeed(576), // Kirin 9030 mid
    key(HISILICON, 0xd24) to CoreSpeed(234), // Kirin 9030 little
)

private fun key(implementer: Int, part: Int): Int = (implementer shl 16) or part

/** One core's score from its clock alone: the best fit when nothing says what the core is. */
private fun scoreFromClock(ghz: Double): Double = 58.8 * ghz.pow(2.816)

/**
 * Estimates the CPU's speed from its clusters, or `null` when no cluster has a readable clock.
 *
 * The single-core score is the best core's; the multi-core score grows with the sum over all cores.
 * A core whose design is not in the table is rated by its clock, but not above a known core that
 * runs at least as fast: vendors give their fastest core the highest clock.
 *
 * A cluster that [isUnread] is left out, so the scores are then, as a rule, the least the CPU can do.
 * The exception is a core not in the table: the known core that would have capped it may be the one
 * left out.
 */
internal fun estimateCpu(clusters: List<CpuCluster>): CpuEstimate? {
    val rated = clusters.filter { it.cores > 0 && !it.isUnread }
    val fastestKhz = rated.maxOfOrNull { it.maxFreqKhz ?: 0L } ?: return null
    // With a cluster missing nobody knows whether the fastest one left is the device's fastest.
    val isWhole = rated.size == clusters.size

    fun knownScore(cluster: CpuCluster): Double? {
        val speed = speedOf(cluster) ?: return null
        val khz = cluster.maxFreqKhz ?: return null
        return (if (isWhole && khz == fastestKhz) speed.perGhz else speed.slower) * khz / KHZ_PER_GHZ
    }

    var best = 0.0
    var basis = EstimateBasis.Frequency
    var total = 0.0
    for (cluster in rated) {
        val khz = cluster.maxFreqKhz ?: continue
        val known = knownScore(cluster)
        val score = known ?: minOf(
            scoreFromClock(khz / KHZ_PER_GHZ),
            rated.filter { (it.maxFreqKhz ?: 0L) >= khz }.mapNotNull(::knownScore).maxOrNull()
                ?: Double.MAX_VALUE,
        )
        if (score > best || score == best && known != null) {
            best = score
            basis = if (known == null) EstimateBasis.Frequency else EstimateBasis.CoreDesign
        }
        total += cluster.cores * score
    }
    return CpuEstimate(
        singleCore = best.roundToInt(),
        multiCore = (0.506 * total.pow(1.024)).roundToInt(),
        basis = basis,
    )
}

/** The cluster has no usable clock. The Android reader lists it so while all of its cores are offline. */
private val CpuCluster.isUnread: Boolean
    get() = (maxFreqKhz ?: 0L) < MIN_PLAUSIBLE_KHZ

/** How many cores have a clock that could be read. */
internal fun readCores(clusters: List<CpuCluster>): Int = clusters.filterNot { it.isUnread }.sumOf { it.cores }

/**
 * Whether some clusters could be read and others not: cores that are offline right now and may
 * answer later. A device that tells no clock at all (the emulator) never will, and is not partly read.
 */
internal fun isPartlyRead(clusters: List<CpuCluster>): Boolean =
    clusters.any { it.isUnread } && clusters.any { !it.isUnread }

private fun speedOf(cluster: CpuCluster): CoreSpeed? {
    val implementer = cluster.implementer ?: return null
    val part = cluster.part ?: return null
    return CORE_SPEEDS[key(implementer, part)]
}
