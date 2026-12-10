package dev.lowtide.deviceperf.sample

import androidx.compose.ui.window.ComposeUIViewController
import dev.lowtide.deviceperf.DevicePerformance
import dev.lowtide.deviceperf.create
import platform.UIKit.UIViewController

/**
 * Created on first use and kept for the life of the process: the classifier remembers its
 * profile, so creating two would read the device twice.
 */
private val classifier by lazy { DevicePerformance.create() }

/** Called from Swift as `MainViewControllerKt.MainViewController()`. */
public fun MainViewController(): UIViewController =
    ComposeUIViewController { SampleApp(classifier) }
