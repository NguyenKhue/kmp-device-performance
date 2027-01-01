package dev.lowtide.deviceperf

import kotlinx.coroutines.flow.Flow

/**
 * Measures the device and places it in a [DeviceTier].
 *
 * The classification is done once: the first call reads the platform signals, decides, and keeps
 * the result, so later calls are cheap and always answer the same profile.
 *
 * One case is not settled at once: on Android the kernel does not tell what a group of cores is while
 * all of them are offline. Such a profile never calls the CPU slow, and later calls read the device
 * again until every core has answered: first after a second, then after twice as long each time, at
 * most once a minute.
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
     * the slow signals, and returns the same instance on every call (but see the class about cores
     * that are offline).
     */
    public fun profileNow(): DeviceProfile

    /**
     * How hot, power-limited and short of memory the device is right now. Read fresh on every call
     * and never cached; cheap enough to call before heavy work, but not on every frame.
     */
    public fun conditions(): DeviceConditions

    /**
     * The heat and power saving the platform announces: what they are now, then every change. For
     * work that goes on for long, such as a camera or a video.
     *
     * The two memory values are always `null` here, because no platform announces them and an old
     * one would mislead: ask [conditions] right before loading something large. Android before 10
     * reports no heat.
     *
     * ```
     * classifier.conditionsFlow()
     *     .map { profile.tierUnder(it) }
     *     .distinctUntilChanged()
     *     .collect { tier -> camera.useTier(tier) }
     * ```
     *
     * Each collector listens for itself and stops when it is cancelled; share it with `stateIn`
     * where several need it. It never throws and never ends.
     */
    public fun conditionsFlow(): Flow<DeviceConditions>
}
