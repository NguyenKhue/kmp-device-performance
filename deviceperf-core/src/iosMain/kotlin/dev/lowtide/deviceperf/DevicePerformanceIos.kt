package dev.lowtide.deviceperf

import dev.lowtide.deviceperf.internal.DefaultDeviceClassifier
import dev.lowtide.deviceperf.internal.IosConditionsReader
import dev.lowtide.deviceperf.internal.IosSignalReader
import dev.lowtide.deviceperf.internal.NoMpcStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Creates a [DeviceClassifier] that classifies this iOS device.
 *
 * Each call returns a new classifier with its own memo, so a caller that needs the profile in
 * several places should create one and share it: two calls read the signals twice.
 *
 * Creating it is cheap and does no I/O. The signals are read on the first `profileNow()` or
 * `profile()` call: `profile()` reads them on [Dispatchers.Default], so it is safe to call from the
 * main thread, while `profileNow()` reads them on the caller's thread. iOS has no media performance
 * class and no place to cache one, so this classifier never fetches anything in the background:
 * [DeviceClassifier.profile] answers as soon as the static signals are read.
 *
 * Nothing thrown by the platform escapes: a signal that cannot be read is simply `null`, and the
 * classifier still answers a tier.
 *
 * @param config the thresholds, overrides and policy to decide with.
 */
public fun DevicePerformance.create(config: TierConfig = TierConfig()): DeviceClassifier =
    DefaultDeviceClassifier(
        reader = IosSignalReader(),
        config = config,
        // iOS exposes no media performance class, so there is nothing slow to fetch.
        mpcSource = null,
        // There is no class to cache, so the store remembers nothing, and the key that would
        // identify the OS build has nothing to identify.
        store = NoMpcStore,
        buildKey = "",
        // The engine only uses the scope for the slow fetch, which this platform never has, so
        // this lazy scope is never built.
        scope = lazy { CoroutineScope(SupervisorJob() + Dispatchers.Default) },
        platform = Platform.Ios,
        // Reading `NSProcessInfo` and the sysctl values is not free, so `profile()` does it off
        // the caller's thread.
        readDispatcher = Dispatchers.Default,
        conditionsReader = IosConditionsReader(),
    )
