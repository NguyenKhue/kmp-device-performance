package dev.lowtide.deviceperf

/** The numbers each core design identifies itself with, by the short names the fixtures use. */
private val CORE_IDS: Map<String, Pair<Int, Int>> = mapOf(
    "A53" to (0x41 to 0xd03), "A55" to (0x41 to 0xd05), "A73" to (0x41 to 0xd09),
    "A75" to (0x41 to 0xd0a), "A76" to (0x41 to 0xd0b), "A77" to (0x41 to 0xd0d),
    "A78" to (0x41 to 0xd41), "X1" to (0x41 to 0xd44), "A510" to (0x41 to 0xd46),
    "A710" to (0x41 to 0xd47), "X2" to (0x41 to 0xd48), "A715" to (0x41 to 0xd4d),
    "X3" to (0x41 to 0xd4e), "A520" to (0x41 to 0xd80), "A720" to (0x41 to 0xd81),
    "X4" to (0x41 to 0xd82), "X925" to (0x41 to 0xd85), "A725" to (0x41 to 0xd87),
    "C1-Pro" to (0x41 to 0xd8b), "C1-Ultra" to (0x41 to 0xd8c), "C1-Premium" to (0x41 to 0xd90),
    "OryonG2" to (0x51 to 0x001), "OryonG3" to (0x51 to 0x002), "OryonG4" to (0x51 to 0x003),
    "Taishan-d05" to (0x48 to 0xd05), "Taishan-d46" to (0x48 to 0xd46),
    "Taishan-d23" to (0x48 to 0xd23),
)

/** Reads a CPU written as spec sheets do: `1xX4@3.3+5xA720@3.15` (count, core, GHz). */
internal fun clusters(spec: String): List<CpuCluster> = spec.split('+').map { cluster ->
    val (count, rest) = cluster.split('x', limit = 2)
    val (core, ghz) = rest.split('@')
    // Oryon's fast (-L) and slow (-M) cores report one part number, as on a real device.
    val (implementer, part) = CORE_IDS.getValue(core.removeSuffix("-L").removeSuffix("-M"))
    CpuCluster(count.toInt(), (ghz.toDouble() * 1_000_000).toLong(), implementer, part)
}

/**
 * An Android device with [ramGiB] of reported RAM and the CPU [spec] describes. [parked] more cores
 * are offline as a whole cluster, so the kernel tells neither their clock nor their design.
 */
internal fun androidDevice(
    spec: String,
    ramGiB: Double? = 7.4,
    lowRam: Boolean? = false,
    mpc: Int = 0,
    soc: String? = null,
    model: String = "X",
    features: Set<CpuFeature>? = null,
    is64Bit: Boolean? = true,
    osVersion: String = "14",
    parked: Int = 0,
): DeviceSignals = androidDevice(
    clusters = (if (parked > 0) listOf(CpuCluster(parked, null)) else emptyList()) +
        (if (spec.isEmpty()) emptyList() else clusters(spec)),
    ramGiB, lowRam, mpc, soc, model, features, is64Bit, osVersion,
)

/** The same, with the CPU as the reader lists it. */
internal fun androidDevice(
    clusters: List<CpuCluster>,
    ramGiB: Double? = 7.4,
    lowRam: Boolean? = false,
    mpc: Int = 0,
    soc: String? = null,
    model: String = "X",
    features: Set<CpuFeature>? = null,
    is64Bit: Boolean? = true,
    osVersion: String = "14",
): DeviceSignals = DeviceSignals(
    platform = Platform.Android,
    totalRamBytes = ramGiB?.let { gib(it) },
    cpuCores = clusters.sumOf { it.cores }.takeIf { it > 0 },
    maxCpuFreqKhz = clusters.mapNotNull { it.maxFreqKhz }.maxOrNull(),
    isLowRamDevice = lowRam,
    mediaPerformanceClass = mpc,
    socModel = soc,
    deviceModel = model,
    manufacturer = "M",
    osVersion = osVersion,
    cpuClusters = clusters,
    cpuFeatures = features,
    is64BitProcess = is64Bit,
)

internal fun appleDevice(model: String, ramGiB: Double?): DeviceSignals = DeviceSignals(
    platform = Platform.Ios,
    totalRamBytes = ramGiB?.let { gib(it) },
    cpuCores = 6,
    maxCpuFreqKhz = null,
    isLowRamDevice = null,
    mediaPerformanceClass = null,
    socModel = null,
    deviceModel = model,
    manufacturer = "Apple",
    osVersion = "26.2",
    is64BitProcess = true,
)

/** The profile the built-in rules give [this] device. */
internal fun DeviceSignals.profile(config: TierConfig = TierConfig()): DeviceProfile {
    val decision = DefaultTierPolicy.decide(this, config)
    return DeviceProfile(decision.tier, this, decision.reason)
}
