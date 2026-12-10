package dev.lowtide.deviceperf.sample.android

import android.app.Application
import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DevicePerformance
import dev.lowtide.deviceperf.create
import dev.lowtide.deviceperf.playservices.PlayServicesMpcSource

/**
 * Holds the one classifier the app shares.
 *
 * Creating it is cheap and does no I/O: the signals are read on the first `profileNow()` or
 * `profile()` call. The `lazy` only makes sure a process has one instance, not two memories of the
 * same device.
 */
class SampleApplication : Application() {
    val classifier: DeviceClassifier by lazy {
        DevicePerformance.create(this, mpcSource = PlayServicesMpcSource(this))
    }
}
