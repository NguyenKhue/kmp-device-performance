package dev.lowtide.deviceperf

/**
 * Measures the device and places it in a [DeviceTier].
 *
 * The classification is done once: the first call reads the platform signals, decides, and keeps
 * the result, so later calls are cheap and always answer the same profile.
 *
 * Some signals (on Android the media performance class) are only available from a slow source.
 * [profile] waits for them, bounded by [TierConfig.asyncTimeout]; [profileNow] uses whatever is
 * already at hand and fetches the slow signals in the background for the next launch.
 */
public interface DeviceClassifier {
    /** The device's tier: `profile().tier`, reusing a profile [profileNow] already computed. */
    public suspend fun classify(): DeviceTier

    /**
     * The full [DeviceProfile]. If one was already computed (for example by [profileNow]), that
     * same instance is returned at once, without waiting for the slow signals; otherwise this
     * waits for them as long as [TierConfig.asyncTimeout] allows.
     */
    public suspend fun profile(): DeviceProfile

    /**
     * The [DeviceProfile] from the signals available right now: never suspends, never waits for
     * the slow signals, and returns the same instance on every call.
     */
    public fun profileNow(): DeviceProfile

    /**
     * How hot, power-limited and short of memory the device is right now. Read fresh on every call
     * and never cached; cheap enough to call before heavy work, but not on every frame.
     */
    public fun conditions(): DeviceConditions
}
