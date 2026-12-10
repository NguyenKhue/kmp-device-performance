package dev.lowtide.deviceperf.sample

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

/** Called from Swift as `MainViewControllerKt.MainViewController()`. */
public fun MainViewController(): UIViewController = ComposeUIViewController { SampleApp() }
