package dev.lowtide.deviceperf

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * `Build.SOC_MODEL` values of clearly weak chips, compared case-insensitively. An entry also
 * matches the same name with a variant suffix (`MT6765V/CB` for `MT6765`), but not with more
 * digits (`MT67650`).
 *
 * These are the low-end MediaTek and Qualcomm SoCs the library ships as a starting point; they are
 * only reported on API 31+, so on older devices the check simply never matches. The list is not
 * exhaustive and is not verified against every OEM build — apps that know their own fleet can (and
 * should, where it matters) replace it via `AndroidThresholds(lowSocModels = ...)`.
 */
public val DefaultLowSocModels: Set<String> = setOf(
    "MT6761", // MT6761 Helio A22
    "MT6762", // MT6762 Helio P22
    "MT6765", // MT6765 Helio P35/G35
    "SDM439", // SDM439 Snapdragon 439
    "SDM450", // SDM450 Snapdragon 450
    "MSM8917", // MSM8917 Snapdragon 425
    "MSM8937", // MSM8937 Snapdragon 430
    "MSM8953", // MSM8953 Snapdragon 625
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
