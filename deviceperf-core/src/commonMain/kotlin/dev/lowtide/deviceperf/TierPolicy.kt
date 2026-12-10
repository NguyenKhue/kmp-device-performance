package dev.lowtide.deviceperf

/** Decides a [DeviceTier] from [DeviceSignals]. Must not throw. */
public fun interface TierPolicy {
    public fun decide(signals: DeviceSignals, config: TierConfig): TierDecision
}

private const val BYTES_PER_GIB = 1024L * 1024L * 1024L

/**
 * Rounds reported RAM to the marketed size: the OS reports less than physical RAM, so round up to
 * whole GiB, and above 4 GiB to the next even number (5.5 -> 6, 6.98 -> 8).
 */
internal fun ramClassGb(totalRamBytes: Long): Int {
    val gib = ((totalRamBytes + BYTES_PER_GIB - 1) / BYTES_PER_GIB).toInt().coerceAtLeast(1)
    return if (gib > 4 && gib % 2 == 1) gib + 1 else gib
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

        val ram = signals.totalRamBytes?.let { ramClassGb(it) }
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

    private fun isLowSoc(soc: String?, lowSocModels: Set<String>): Boolean {
        if (soc == null) return false
        val upper = soc.uppercase()
        return lowSocModels.any { it.uppercase() == upper }
    }

    private fun decideIos(signals: DeviceSignals, t: IosThresholds): TierDecision {
        val ram = signals.totalRamBytes?.let { ramClassGb(it) }
            ?: return TierDecision(DeviceTier.Mid, TierReason.Heuristic(null, "no-signals"))
        return when {
            ram <= t.lowMaxRamGb -> TierDecision(DeviceTier.Low, TierReason.Heuristic(ram, "ram"))
            ram >= t.highMinRamGb -> TierDecision(DeviceTier.High, TierReason.Heuristic(ram, null))
            else -> TierDecision(DeviceTier.Mid, TierReason.Heuristic(ram, "ram"))
        }
    }
}
