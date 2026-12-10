package dev.lowtide.deviceperf

/**
 * Entry point for creating a [DeviceClassifier].
 *
 * This object is deliberately empty: there is no `expect` declaration, so each platform source
 * set declares its own `create` extension — one taking the app's `Context` on Android, one taking
 * only [TierConfig] on iOS. Platform code calls the one it needs; the extension is not visible by
 * default, so the call site imports `dev.lowtide.deviceperf.create` (Kotlin resolves the overload
 * from the platform source set the caller is compiled in).
 *
 * Common code does not create classifiers: it receives a [DeviceClassifier] from the platform
 * layer (constructed once, at the app's composition root) and calls [DeviceClassifier.profile],
 * [DeviceClassifier.profileNow] or [DeviceClassifier.classify] on it.
 */
public object DevicePerformance
