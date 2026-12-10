package dev.lowtide.deviceperf

/**
 * How capable this device is, coarsely: what an app scales its work to
 * (image sizes, animation, preloading, cache budgets).
 *
 * Declared lowest first, so `tier >= DeviceTier.Mid` reads as "at least mid".
 */
public enum class DeviceTier {
    Low,
    Mid,
    High,
}
