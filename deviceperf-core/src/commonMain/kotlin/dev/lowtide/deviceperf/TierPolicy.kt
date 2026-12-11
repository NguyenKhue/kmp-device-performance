package dev.lowtide.deviceperf

/**
 * Decides a [DeviceTier] from [DeviceSignals]. Must not throw: a classifier that catches a throwing
 * policy decides with [DefaultTierPolicy] instead, and nothing in the profile says so.
 */
public fun interface TierPolicy {
    public fun decide(signals: DeviceSignals, config: TierConfig): TierDecision
}

private const val BYTES_PER_GIB = 1024L * 1024L * 1024L

/** The marketed RAM sizes the OS is compared against; ascending. */
private val RAM_CLASSES_GB = intArrayOf(1, 2, 3, 4, 6, 8, 10, 12, 16, 24)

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

/** The built-in rules: overrides, platform flags, then RAM / CPU thresholds. */
public object DefaultTierPolicy : TierPolicy {
    override fun decide(signals: DeviceSignals, config: TierConfig): TierDecision {
        config.overrides[signals.deviceModel]?.let {
            return TierDecision(it, TierReason.Override(signals.deviceModel))
        }
        signals.socModel?.let { soc ->
            val key = "soc:$soc"
            config.overrides[key]?.let { return TierDecision(it, TierReason.Override(key)) }
        }
        return when (signals.platform) {
            Platform.Android -> decideAndroid(signals, config.android)
            Platform.Ios -> decideIos(signals, config.ios)
        }
    }

    private fun decideAndroid(signals: DeviceSignals, t: AndroidThresholds): TierDecision {
        if (signals.isLowRamDevice == true) {
            return TierDecision(DeviceTier.Low, TierReason.LowRamFlag)
        }
        val mpc = signals.mediaPerformanceClass
        if (mpc != null && mpc > 0) {
            return TierDecision(DeviceTier.High, TierReason.MediaPerformanceClass(mpc))
        }

        val ram = ramClassOrNull(signals.totalRamBytes)
        val cores = signals.cpuCores
        val freq = signals.maxCpuFreqKhz

        if (ram == null && cores == null && freq == null) {
            return TierDecision(DeviceTier.Mid, TierReason.Heuristic(null, "no-signals"))
        }

        val lowBy = when {
            ram != null && ram <= t.lowMaxRamGb -> "ram"
            cores != null && cores <= t.lowMaxCores -> "cores"
            freq != null && freq < t.lowCpuFreqBelowKhz -> "cpu-freq"
            isLowSoc(signals.socModel, t.lowSocModels) -> "soc"
            else -> null
        }
        if (lowBy != null) {
            return TierDecision(DeviceTier.Low, TierReason.Heuristic(ram, lowBy))
        }

        val limitedBy = when {
            ram == null -> "ram-unknown"
            ram < t.highMinRamGb -> "ram"
            freq == null -> "cpu-freq-unknown"
            freq < t.highCpuFreqMinKhz -> "cpu-freq"
            else -> null
        }
        val tier = if (limitedBy == null) DeviceTier.High else DeviceTier.Mid
        return TierDecision(tier, TierReason.Heuristic(ram, limitedBy))
    }

    /**
     * Null and non-positive readings both mean "unknown RAM": a device that reports 0 bytes must
     * not fall into class 1 and be classified Low.
     */
    private fun ramClassOrNull(totalRamBytes: Long?): Int? =
        if (totalRamBytes == null || totalRamBytes <= 0L) null else ramClassGb(totalRamBytes)

    private fun isLowSoc(soc: String?, lowSocModels: Set<String>): Boolean {
        if (soc == null) return false
        val upper = soc.uppercase()
        return lowSocModels.any { matchesSoc(upper, it.uppercase()) }
    }

    /**
     * [soc] is [listed], or [listed] plus a variant suffix: OEMs report `MT6765V/CB` for an
     * MT6765. A digit right after the listed name means a different chip (`MT67650`), not a
     * variant, so it does not match.
     */
    private fun matchesSoc(soc: String, listed: String): Boolean {
        if (listed.isEmpty() || !soc.startsWith(listed)) return false
        return soc.length == listed.length || !soc[listed.length].isDigit()
    }

    private fun decideIos(signals: DeviceSignals, t: IosThresholds): TierDecision {
        val ram = ramClassOrNull(signals.totalRamBytes)
            ?: return TierDecision(DeviceTier.Mid, TierReason.Heuristic(null, "no-signals"))
        return when {
            ram <= t.lowMaxRamGb -> TierDecision(DeviceTier.Low, TierReason.Heuristic(ram, "ram"))
            ram >= t.highMinRamGb -> TierDecision(DeviceTier.High, TierReason.Heuristic(ram, null))
            else -> TierDecision(DeviceTier.Mid, TierReason.Heuristic(ram, "ram"))
        }
    }
}
