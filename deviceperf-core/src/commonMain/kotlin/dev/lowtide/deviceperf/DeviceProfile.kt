package dev.lowtide.deviceperf

/** Why a device landed in its tier. */
public sealed interface TierReason {
    /** A [TierConfig.overrides] entry matched; [key] is the matching key. */
    public data class Override(val key: String) : TierReason

    /** The platform reported a low-RAM device. */
    public data object LowRamFlag : TierReason

    /** The platform reported a media performance class above zero. */
    public data class MediaPerformanceClass(val level: Int) : TierReason

    /**
     * The tier came from the threshold rules. [limitedBy] names the first signal that kept the
     * device from a higher tier (`"ram"`, `"cores"`, `"cpu-freq"`, `"soc"`, `"cpu-freq-unknown"`,
     * `"ram-unknown"`, `"no-signals"`), or is `null` when nothing limited it.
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

/** The classified device: its [tier], the [signals] it was based on and the [reason]. */
public class DeviceProfile(
    public val tier: DeviceTier,
    public val signals: DeviceSignals,
    public val reason: TierReason,
) {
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

    override fun toString(): String = "DeviceProfile(tier=$tier, signals=$signals, reason=$reason)"
}
