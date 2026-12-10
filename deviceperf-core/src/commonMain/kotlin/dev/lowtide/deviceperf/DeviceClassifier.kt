package dev.lowtide.deviceperf

/**
 * Measures the device and places it in a [DeviceTier].
 *
 * Skeleton: no implementation yet. The signals (RAM, CPU cores and frequency,
 * Android's media performance class / low-RAM flag, iOS hardware model,
 * a short benchmark) and the thresholds between tiers are still to be decided.
 */
public interface DeviceClassifier {
    public suspend fun classify(): DeviceTier
}
