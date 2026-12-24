package dev.lowtide.deviceperf

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Where the tiers begin. A device is [DeviceTier.Low] when its RAM or its single-core score is at
 * the low end, and [DeviceTier.High] only when RAM, single-core and multi-core all reach the top.
 *
 * RAM is the marketed size in GB ([DeviceProfile.ramClassGb]); the scores are on the Geekbench 6
 * scale ([CpuEstimate]). The defaults are the Android ones; see [TierConfig.ios] for iOS, which
 * needs less RAM for the same work.
 *
 * @property lowMaxRamGb devices with this much RAM or less are Low.
 * @property highMinRamGb the least RAM a High device has.
 * @property lowSingleCoreBelow a slower single core makes the device Low.
 * @property highSingleCoreMin the slowest single core of a High device.
 * @property highMultiCoreMin the slowest multi-core score of a High device.
 */
public class TierThresholds(
    public val lowMaxRamGb: Int = 4,
    public val highMinRamGb: Int = 8,
    public val lowSingleCoreBelow: Int = 550,
    public val highSingleCoreMin: Int = 1300,
    public val highMultiCoreMin: Int = 3200,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TierThresholds) return false
        return lowMaxRamGb == other.lowMaxRamGb &&
            highMinRamGb == other.highMinRamGb &&
            lowSingleCoreBelow == other.lowSingleCoreBelow &&
            highSingleCoreMin == other.highSingleCoreMin &&
            highMultiCoreMin == other.highMultiCoreMin
    }

    override fun hashCode(): Int {
        var result = lowMaxRamGb
        result = 31 * result + highMinRamGb
        result = 31 * result + lowSingleCoreBelow
        result = 31 * result + highSingleCoreMin
        result = 31 * result + highMultiCoreMin
        return result
    }

    override fun toString(): String =
        "TierThresholds(lowMaxRamGb=$lowMaxRamGb, highMinRamGb=$highMinRamGb, " +
            "lowSingleCoreBelow=$lowSingleCoreBelow, highSingleCoreMin=$highSingleCoreMin, " +
            "highMultiCoreMin=$highMultiCoreMin)"
}

/**
 * Configuration for classification.
 *
 * @property overrides forces a tier for a device model (`"SM-A155F"`, `"iPhone12,1"`) or, with the
 *   prefix `soc:`, for a chip as [DeviceSignals.socModel] spells it (`"soc:MT6789"`).
 * @property asyncTimeout how long `profile()` waits for the media performance class source.
 */
public class TierConfig(
    public val android: TierThresholds = TierThresholds(),
    public val ios: TierThresholds = TierThresholds(lowMaxRamGb = 3, highMinRamGb = 6),
    public val overrides: Map<String, DeviceTier> = emptyMap(),
    public val asyncTimeout: Duration = 2.seconds,
    public val policy: TierPolicy = DefaultTierPolicy,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TierConfig) return false
        return android == other.android &&
            ios == other.ios &&
            overrides == other.overrides &&
            asyncTimeout == other.asyncTimeout &&
            policy == other.policy
    }

    override fun hashCode(): Int {
        var result = android.hashCode()
        result = 31 * result + ios.hashCode()
        result = 31 * result + overrides.hashCode()
        result = 31 * result + asyncTimeout.hashCode()
        result = 31 * result + policy.hashCode()
        return result
    }

    override fun toString(): String =
        "TierConfig(android=$android, ios=$ios, overrides=$overrides, " +
            "asyncTimeout=$asyncTimeout, policy=$policy)"
}
