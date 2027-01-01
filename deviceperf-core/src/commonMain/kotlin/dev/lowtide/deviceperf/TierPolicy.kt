package dev.lowtide.deviceperf

import dev.lowtide.deviceperf.internal.isPartlyRead

/**
 * Decides a [DeviceTier] from [DeviceSignals]. Must not throw: a classifier that catches a throwing
 * policy decides with [DefaultTierPolicy] instead, and nothing in the profile says so.
 *
 * A classifier may ask more than once: when callers race for the first profile, and when cores that
 * were offline answer later (see [DeviceClassifier]). Decide from the arguments alone.
 */
public fun interface TierPolicy {
    public fun decide(signals: DeviceSignals, config: TierConfig): TierDecision
}

private const val BYTES_PER_GIB = 1024L * 1024L * 1024L

/** The marketed RAM sizes the OS is compared against; ascending. */
private val RAM_CLASSES_GB = intArrayOf(1, 2, 3, 4, 6, 8, 10, 12, 16, 18, 24)

/**
 * Rounds reported RAM up to the marketed size: the OS reports less than physical RAM, so pick the
 * smallest class in [RAM_CLASSES_GB] that is >= the reported GiB (3.54 -> 4, 6.98 -> 8, 13 -> 16).
 * Above the largest class the value is simply rounded up to a whole GiB (24.5 -> 25).
 *
 * The comparison is done on exact byte counts so no rounding happens first, and it never adds to
 * [totalRamBytes], so large inputs cannot overflow.
 */
internal fun ramClassGb(totalRamBytes: Long): Int {
    if (totalRamBytes <= 0L) return 1
    for (cls in RAM_CLASSES_GB) {
        if (totalRamBytes <= cls.toLong() * BYTES_PER_GIB) return cls
    }
    val whole = totalRamBytes / BYTES_PER_GIB
    val ceil = if (totalRamBytes % BYTES_PER_GIB == 0L) whole else whole + 1
    return ceil.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

/**
 * [ramClassGb], or `null` for unknown RAM. Zero and negative readings are unknown too: a device
 * that reports 0 bytes must not fall into class 1 and be classified Low.
 */
internal fun ramClassOrNull(totalRamBytes: Long?): Int? =
    if (totalRamBytes == null || totalRamBytes <= 0L) null else ramClassGb(totalRamBytes)

/**
 * The lowest media performance class that says "fast". Android 17 added classes 1, 10 and 20 for
 * modest devices, and class 30 (Android 11) is also found on slow chips such as the Helio G96, so
 * those leave the decision to the CPU and RAM.
 */
private const val MIN_HIGH_PERFORMANCE_CLASS = 31

/** The built-in rules: overrides, platform flags, then the RAM and CPU thresholds. */
public object DefaultTierPolicy : TierPolicy {
    override fun decide(signals: DeviceSignals, config: TierConfig): TierDecision {
        config.overrides[signals.deviceModel]?.let {
            return TierDecision(it, TierReason.Override(signals.deviceModel))
        }
        signals.socModel?.let { soc ->
            val key = "soc:$soc"
            config.overrides[key]?.let { return TierDecision(it, TierReason.Override(key)) }
        }
        if (signals.isLowRamDevice == true) {
            return TierDecision(DeviceTier.Low, TierReason.LowRamFlag)
        }
        val mpc = signals.mediaPerformanceClass
        if (mpc != null && mpc >= MIN_HIGH_PERFORMANCE_CLASS) {
            return TierDecision(DeviceTier.High, TierReason.MediaPerformanceClass(mpc))
        }
        val thresholds = when (signals.platform) {
            Platform.Android -> config.android
            Platform.Ios -> config.ios
        }
        return byThresholds(
            ram = ramClassOrNull(signals.totalRamBytes),
            cpu = signals.estimateCpu(),
            isCpuPartlyRead = isPartlyRead(signals.cpuClusters),
            t = thresholds,
        )
    }

    /** A partly read CPU is rated without its offline cores: that can show it is fast, never that it is slow. */
    private fun byThresholds(
        ram: Int?,
        cpu: CpuEstimate?,
        isCpuPartlyRead: Boolean,
        t: TierThresholds,
    ): TierDecision {
        val (tier, limitedBy) = when {
            ram == null && cpu == null -> DeviceTier.Mid to "no-signals"
            ram != null && ram <= t.lowMaxRamGb -> DeviceTier.Low to "ram"
            cpu != null && !isCpuPartlyRead && cpu.singleCore < t.lowSingleCoreBelow -> DeviceTier.Low to "cpu"
            ram == null -> DeviceTier.Mid to "ram-unknown"
            ram < t.highMinRamGb -> DeviceTier.Mid to "ram"
            cpu == null -> DeviceTier.Mid to "cpu-unknown"
            cpu.singleCore < t.highSingleCoreMin || cpu.multiCore < t.highMultiCoreMin ->
                DeviceTier.Mid to if (isCpuPartlyRead) "cpu-unknown" else "cpu"
            else -> DeviceTier.High to null
        }
        return TierDecision(tier, TierReason.Heuristic(ram, limitedBy))
    }
}
