package dev.lowtide.deviceperf

/**
 * Entry point for creating a [DeviceClassifier].
 *
 * This object is deliberately empty: everything platform-specific lives in extension functions
 * declared by each platform source set, so common code can call `DevicePerformance.create(...)`
 * with the arguments that platform needs (a `Context` on Android, nothing on iOS).
 */
public object DevicePerformance
