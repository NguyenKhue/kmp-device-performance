package dev.lowtide.deviceperf

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * `Build.SOC_MODEL` values of clearly weak chips (uppercase). Compared case-insensitively.
 */
public val DefaultLowSocModels: Set<String> = setOf(
    "MT6761",
    "MT6762",
    "MT6765",
    "SDM439",
    "SDM450",
    "MSM8917",
    "MSM8937",
    "MSM8953",
)

/** Thresholds for Android. RAM is in the rounded "class" GB (see the heuristic). */
public class AndroidThresholds(
    public val lowMaxRamGb: Int = 4,
    public val highMinRamGb: Int = 8,
    public val lowMaxCores: Int = 4,
    public val lowCpuFreqBelowKhz: Long = 2_000_000,
    public val highCpuFreqMinKhz: Long = 2_840_000,
    public val lowSocModels: Set<String> = DefaultLowSocModels,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AndroidThresholds) return false
        return lowMaxRamGb == other.lowMaxRamGb &&
            highMinRamGb == other.highMinRamGb &&
            lowMaxCores == other.lowMaxCores &&
            lowCpuFreqBelowKhz == other.lowCpuFreqBelowKhz &&
            highCpuFreqMinKhz == other.highCpuFreqMinKhz &&
            lowSocModels == other.lowSocModels
    }

    override fun hashCode(): Int {
        var result = lowMaxRamGb
        result = 31 * result + highMinRamGb
        result = 31 * result + lowMaxCores
        result = 31 * result + lowCpuFreqBelowKhz.hashCode()
        result = 31 * result + highCpuFreqMinKhz.hashCode()
        result = 31 * result + lowSocModels.hashCode()
        return result
    }

    override fun toString(): String =
        "AndroidThresholds(lowMaxRamGb=$lowMaxRamGb, highMinRamGb=$highMinRamGb, " +
            "lowMaxCores=$lowMaxCores, lowCpuFreqBelowKhz=$lowCpuFreqBelowKhz, " +
            "highCpuFreqMinKhz=$highCpuFreqMinKhz, lowSocModels=$lowSocModels)"
}

/** Thresholds for iOS. */
public class IosThresholds(
    public val lowMaxRamGb: Int = 3,
    public val highMinRamGb: Int = 6,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IosThresholds) return false
        return lowMaxRamGb == other.lowMaxRamGb && highMinRamGb == other.highMinRamGb
    }

    override fun hashCode(): Int = 31 * lowMaxRamGb + highMinRamGb

    override fun toString(): String =
        "IosThresholds(lowMaxRamGb=$lowMaxRamGb, highMinRamGb=$highMinRamGb)"
}

/** Configuration for classification. */
public class TierConfig(
    public val android: AndroidThresholds = AndroidThresholds(),
    public val ios: IosThresholds = IosThresholds(),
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
