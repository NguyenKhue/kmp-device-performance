package dev.lowtide.deviceperf

import android.content.Context
import android.os.Build
import dev.lowtide.deviceperf.internal.AndroidConditionsReader
import dev.lowtide.deviceperf.internal.AndroidSignalReader
import dev.lowtide.deviceperf.internal.DefaultDeviceClassifier
import dev.lowtide.deviceperf.internal.SharedPrefsMpcStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Creates a [DeviceClassifier] that classifies this Android device.
 *
 * Each call returns a new classifier with its own memo, so a caller that needs the profile in
 * several places should create one and share it: two calls read the signals twice.
 *
 * Creating it is cheap and does no I/O. The signals are read on the first `profileNow()` or
 * `profile()` call: `profile()` reads them on [Dispatchers.IO], so it is safe to call from the
 * main thread, while `profileNow()` reads them on the caller's thread. When [mpcSource] is given,
 * the slow media performance class is fetched at most once per classifier, on [Dispatchers.IO], in
 * a scope with its own [SupervisorJob] — a failed fetch answers "unknown" and cannot cancel anything
 * else. The answer is cached in this app's `SharedPreferences` under the current OS build: a class
 * is not asked for again until the OS changes, while a cached "no class" (`0`) is asked again in the
 * background by `profile()`, because a Play services update can change it.
 *
 * Nothing thrown by the platform escapes: a signal that cannot be read is simply `null`, and the
 * classifier still answers a tier.
 *
 * @param context any context of the app; only its application context is kept.
 * @param config the thresholds, overrides and policy to decide with.
 * @param mpcSource where the media performance class can be obtained from; `null` means the
 *   signals the build already reports are all there is.
 */
public fun DevicePerformance.create(
    context: Context,
    config: TierConfig = TierConfig(),
    mpcSource: MediaPerformanceClassSource? = null,
): DeviceClassifier {
    // The classifier outlives the call, so it must not hold the caller's Activity: the app
    // context is the one that lives as long as the process.
    val appContext = context.applicationContext ?: context
    return DefaultDeviceClassifier(
        reader = AndroidSignalReader(appContext),
        config = config,
        mpcSource = mpcSource,
        store = SharedPrefsMpcStore(appContext),
        // The class belongs to the OS build, not the app build: an app update keeps the cached
        // value, an OS upgrade reads it again.
        buildKey = Build.FINGERPRINT,
        // SupervisorJob, so one failed fetch only fails that fetch, not the whole scope. Lazy, so
        // a classifier that never fetches never starts the coroutine machinery for it.
        scope = lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) },
        platform = Platform.Android,
        // sysfs and SharedPreferences are I/O: `profile()` must not do them on the main thread.
        readDispatcher = Dispatchers.IO,
        conditionsReader = AndroidConditionsReader(appContext),
    )
}
