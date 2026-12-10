package dev.lowtide.deviceperf.sample

import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DeviceProfile
import dev.lowtide.deviceperf.DeviceSignals
import dev.lowtide.deviceperf.DeviceTier
import dev.lowtide.deviceperf.Platform
import dev.lowtide.deviceperf.TierReason
import kotlinx.coroutines.delay

/**
 * Stand-in until deviceperf-core ships a real classifier: always answers [DeviceTier.Mid],
 * after a short pause so the screen's "measuring" state is visible.
 */
internal class PlaceholderDeviceClassifier : DeviceClassifier {
    private val profile = DeviceProfile(
        tier = DeviceTier.Mid,
        signals = DeviceSignals(
            platform = Platform.Android,
            totalRamBytes = null,
            cpuCores = null,
            maxCpuFreqKhz = null,
            isLowRamDevice = null,
            mediaPerformanceClass = null,
            socModel = null,
            deviceModel = "placeholder",
            manufacturer = "placeholder",
            osVersion = "unknown",
        ),
        reason = TierReason.Heuristic(ramClassGb = null, limitedBy = "no-signals"),
    )

    override suspend fun profile(): DeviceProfile {
        delay(400)
        return profile
    }

    override fun profileNow(): DeviceProfile = profile

    override suspend fun classify(): DeviceTier = profile().tier
}
