package dev.lowtide.deviceperf

import dev.lowtide.deviceperf.internal.isPartlyRead

/**
 * What a feature needs from the device. Every requirement left at its default is not checked.
 *
 * ```
 * val liveBackgroundBlur = FeatureRequirements(minRamGb = 6, minMultiCore = 2500)
 * if (profile.check(liveBackgroundBlur).isMet) showBlurToggle()
 * ```
 *
 * @property minTier the lowest tier that may use the feature.
 * @property minRamGb RAM as marketed, compared with [DeviceProfile.ramClassGb].
 * @property minSingleCore on the [CpuEstimate] scale: for work one thread does (UI, parsing).
 * @property minMultiCore on the same scale: for parallel work, and a coarse stand-in for the GPU.
 * @property cpuFeatures instructions the feature's native code cannot do without.
 * @property allowLowRamDevice `false` refuses devices their maker declared low-RAM (Android Go),
 *   which [minRamGb] does not: some have 3 GB. iOS has no such devices, so there it is always met.
 * @property requires64Bit the feature needs a 64-bit process: native code built only for 64-bit,
 *   or more memory than a 32-bit process can address.
 */
public class FeatureRequirements(
    public val minTier: DeviceTier = DeviceTier.Low,
    public val minRamGb: Int = 0,
    public val minSingleCore: Int = 0,
    public val minMultiCore: Int = 0,
    public val cpuFeatures: Set<CpuFeature> = emptySet(),
    public val allowLowRamDevice: Boolean = true,
    public val requires64Bit: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FeatureRequirements) return false
        return minTier == other.minTier &&
            minRamGb == other.minRamGb &&
            minSingleCore == other.minSingleCore &&
            minMultiCore == other.minMultiCore &&
            cpuFeatures == other.cpuFeatures &&
            allowLowRamDevice == other.allowLowRamDevice &&
            requires64Bit == other.requires64Bit
    }

    override fun hashCode(): Int {
        var result = minTier.hashCode()
        result = 31 * result + minRamGb
        result = 31 * result + minSingleCore
        result = 31 * result + minMultiCore
        result = 31 * result + cpuFeatures.hashCode()
        result = 31 * result + allowLowRamDevice.hashCode()
        result = 31 * result + requires64Bit.hashCode()
        return result
    }

    override fun toString(): String =
        "FeatureRequirements(minTier=$minTier, minRamGb=$minRamGb, minSingleCore=$minSingleCore, " +
            "minMultiCore=$minMultiCore, cpuFeatures=$cpuFeatures, " +
            "allowLowRamDevice=$allowLowRamDevice, requires64Bit=$requires64Bit)"
}

/** The parts of a [FeatureRequirements], for naming the ones a device does not meet. */
public enum class Requirement {
    Tier,
    Ram,
    SingleCore,
    MultiCore,
    CpuFeatures,

    /** [FeatureRequirements.allowLowRamDevice] is `false`. */
    NotLowRam,

    /** [FeatureRequirements.requires64Bit]. */
    Process64Bit,
}

/**
 * The answer of [DeviceProfile.check].
 *
 * @property missing the requirements the device does not meet.
 * @property unknown the requirements that could not be checked because the device did not provide
 *   the signal, and the CPU scores it does not reach while some of its cores are offline. They count
 *   as not met; an app that would rather allow the feature then can look at [missing] alone.
 */
public class RequirementCheck(
    public val missing: Set<Requirement>,
    public val unknown: Set<Requirement>,
) {
    /** True when every requirement was checked and met. */
    public val isMet: Boolean get() = missing.isEmpty() && unknown.isEmpty()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RequirementCheck) return false
        return missing == other.missing && unknown == other.unknown
    }

    override fun hashCode(): Int = 31 * missing.hashCode() + unknown.hashCode()

    override fun toString(): String =
        "RequirementCheck(isMet=$isMet, missing=$missing, unknown=$unknown)"
}

/** Whether this device meets [requirements], and which ones it does not. */
public fun DeviceProfile.check(requirements: FeatureRequirements): RequirementCheck {
    val missing = mutableSetOf<Requirement>()
    val unknown = mutableSetOf<Requirement>()

    fun atLeast(requirement: Requirement, needed: Int, actual: Int?, isPartlyRead: Boolean = false) {
        if (needed <= 0 || actual != null && actual >= needed) return
        if (actual == null || isPartlyRead) unknown += requirement else missing += requirement
    }

    fun holds(requirement: Requirement, actual: Boolean?) {
        if (actual == null) unknown += requirement else if (!actual) missing += requirement
    }

    if (tier < requirements.minTier) missing += Requirement.Tier
    atLeast(Requirement.Ram, requirements.minRamGb, ramClassGb)
    val isCpuPartlyRead = isPartlyRead(signals.cpuClusters)
    atLeast(Requirement.SingleCore, requirements.minSingleCore, cpu?.singleCore, isCpuPartlyRead)
    atLeast(Requirement.MultiCore, requirements.minMultiCore, cpu?.multiCore, isCpuPartlyRead)
    if (requirements.cpuFeatures.isNotEmpty()) {
        val actual = signals.cpuFeatures
        if (actual == null) {
            unknown += Requirement.CpuFeatures
        } else if (!actual.containsAll(requirements.cpuFeatures)) {
            missing += Requirement.CpuFeatures
        }
    }
    if (!requirements.allowLowRamDevice && signals.platform == Platform.Android) {
        holds(Requirement.NotLowRam, signals.isLowRamDevice?.not())
    }
    if (requirements.requires64Bit) holds(Requirement.Process64Bit, signals.is64BitProcess)
    return RequirementCheck(missing, unknown)
}
