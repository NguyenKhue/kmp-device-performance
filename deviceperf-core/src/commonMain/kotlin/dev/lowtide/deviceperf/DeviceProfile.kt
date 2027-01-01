package dev.lowtide.deviceperf

/** Why a device landed in its tier. */
public sealed interface TierReason {
    /** A [TierConfig.overrides] entry matched; [key] is the matching key. */
    public data class Override(val key: String) : TierReason

    /** The platform reported a low-RAM device. */
    public data object LowRamFlag : TierReason

    /** The platform reported a media performance class that only fast devices get (31 or higher). */
    public data class MediaPerformanceClass(val level: Int) : TierReason

    /**
     * The tier came from the RAM and CPU thresholds. [limitedBy] names the first signal that kept
     * the device from a higher tier (`"ram"`, `"cpu"`, `"ram-unknown"`, `"cpu-unknown"`,
     * `"no-signals"`), or is `null` when nothing limited it. `"cpu-unknown"` is also the answer
     * while some cores are offline and the others alone do not reach a higher tier.
     */
    public data class Heuristic(val ramClassGb: Int?, val limitedBy: String?) : TierReason
}

/** A tier with the reason it was chosen. */
public class TierDecision(
    public val tier: DeviceTier,
    public val reason: TierReason,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TierDecision) return false
        return tier == other.tier && reason == other.reason
    }

    override fun hashCode(): Int = 31 * tier.hashCode() + reason.hashCode()

    override fun toString(): String = "TierDecision(tier=$tier, reason=$reason)"
}

/**
 * The classified device: its [tier], the [signals] it was based on and the [reason].
 *
 * The tier is the coarse answer. For a specific decision ask the profile directly: [fit] says
 * whether it can run a local AI model, [backendsFor] on which hardware, [check] whether it meets a
 * feature's requirements, and [tierUnder] what tier to act on while the device is hot or saving
 * power.
 */
public class DeviceProfile(
    public val tier: DeviceTier,
    public val signals: DeviceSignals,
    public val reason: TierReason,
) {
    /**
     * How fast the CPU is, or `null` when the signals do not say. While some of its cores are offline
     * (a cluster in [DeviceSignals.cpuClusters] without a clock) it counts only the others.
     */
    public val cpu: CpuEstimate? = signals.estimateCpu()

    /** The GPU's design, or `null` when the chip is not known. */
    public val gpu: GpuInfo? by lazy(LazyThreadSafetyMode.PUBLICATION) { signals.identifyGpu() }

    /**
     * The NPU, or `null` when there is none, or none that an engine this version knows of can use.
     * To choose where to run a model use [backendsFor].
     */
    public val npu: NpuInfo? by lazy(LazyThreadSafetyMode.PUBLICATION) { signals.identifyNpu() }

    /** RAM rounded up to the size the device is sold with, in GB; `null` when unknown. */
    public val ramClassGb: Int? = ramClassOrNull(signals.totalRamBytes)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DeviceProfile) return false
        return tier == other.tier && signals == other.signals && reason == other.reason
    }

    override fun hashCode(): Int {
        var result = tier.hashCode()
        result = 31 * result + signals.hashCode()
        result = 31 * result + reason.hashCode()
        return result
    }

    override fun toString(): String =
        "DeviceProfile(tier=$tier, cpu=$cpu, gpu=$gpu, npu=$npu, ramClassGb=$ramClassGb, " +
            "reason=$reason, signals=$signals)"
}
