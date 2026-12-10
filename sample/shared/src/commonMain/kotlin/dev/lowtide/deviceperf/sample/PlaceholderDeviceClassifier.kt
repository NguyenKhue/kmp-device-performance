package dev.lowtide.deviceperf.sample

import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DeviceTier
import kotlinx.coroutines.delay

/**
 * Stand-in until deviceperf-core ships a real classifier: always answers [DeviceTier.Mid],
 * after a short pause so the screen's "measuring" state is visible.
 */
internal class PlaceholderDeviceClassifier : DeviceClassifier {
    override suspend fun classify(): DeviceTier {
        delay(400)
        return DeviceTier.Mid
    }
}
