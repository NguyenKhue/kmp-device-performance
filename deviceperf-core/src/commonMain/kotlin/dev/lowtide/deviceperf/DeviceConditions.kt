package dev.lowtide.deviceperf

/** How hot the device is, in the four steps both platforms can tell apart. */
public enum class ThermalLevel {
    /** No heat problem. */
    Nominal,

    /** Warm; the system may start saving. A good moment to drop work nobody would miss. */
    Fair,

    /** Hot: the system is slowing the CPU and GPU down. */
    Serious,

    /** Too hot: stop everything heavy. */
    Critical,
}

/**
 * What the device can do *right now*, as opposed to [DeviceProfile], which never changes.
 *
 * Read it with [DeviceClassifier.conditions] just before starting heavy work, and follow it with
 * [DeviceClassifier.conditionsFlow] during long work. A value the platform could not provide is `null`.
 *
 * @property thermal how hot the device is (Android 10+, iOS).
 * @property isPowerSaveMode the user turned on Battery Saver (Android) or Low Power Mode (iOS).
 * @property isLowMemory the system is short of memory and is closing apps (Android only).
 * @property appMemoryRemainingBytes how much more memory this app may use before the system kills
 *   it. iOS only (13+, on a real device): Android publishes no such number to every version.
 */
public class DeviceConditions(
    public val thermal: ThermalLevel? = null,
    public val isPowerSaveMode: Boolean? = null,
    public val isLowMemory: Boolean? = null,
    public val appMemoryRemainingBytes: Long? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DeviceConditions) return false
        return thermal == other.thermal &&
            isPowerSaveMode == other.isPowerSaveMode &&
            isLowMemory == other.isLowMemory &&
            appMemoryRemainingBytes == other.appMemoryRemainingBytes
    }

    override fun hashCode(): Int {
        var result = thermal?.hashCode() ?: 0
        result = 31 * result + (isPowerSaveMode?.hashCode() ?: 0)
        result = 31 * result + (isLowMemory?.hashCode() ?: 0)
        result = 31 * result + (appMemoryRemainingBytes?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "DeviceConditions(thermal=$thermal, isPowerSaveMode=$isPowerSaveMode, " +
            "isLowMemory=$isLowMemory, appMemoryRemainingBytes=$appMemoryRemainingBytes)"
}

/**
 * The tier to act on under [conditions]: one step below [DeviceProfile.tier] while the device is
 * hot, saving power or short of memory, and [DeviceTier.Low] while it is too hot. The profile's own
 * tier does not change, so this goes back up as soon as the conditions do.
 */
public fun DeviceProfile.tierUnder(conditions: DeviceConditions): DeviceTier =
    tierUnder(conditions, countPowerSaving = true)

/**
 * The same, and with [countPowerSaving] `false` a device that is only saving power keeps its tier.
 * For work that costs little beside what the app does anyway, such as an effect over a camera
 * picture: many people leave power saving on all day.
 */
public fun DeviceProfile.tierUnder(conditions: DeviceConditions, countPowerSaving: Boolean): DeviceTier {
    if (conditions.thermal == ThermalLevel.Critical) return DeviceTier.Low
    val constrained = conditions.thermal == ThermalLevel.Serious ||
        countPowerSaving && conditions.isPowerSaveMode == true ||
        conditions.isLowMemory == true
    if (!constrained) return tier
    return if (tier == DeviceTier.High) DeviceTier.Mid else DeviceTier.Low
}
