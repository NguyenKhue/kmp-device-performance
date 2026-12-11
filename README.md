# kmp-device-performance

[![CI](https://github.com/NguyenKhue/kmp-device-performance/actions/workflows/ci.yml/badge.svg)](https://github.com/NguyenKhue/kmp-device-performance/actions/workflows/ci.yml)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF?logo=kotlin&logoColor=white)
![Platforms](https://img.shields.io/badge/platforms-Android%20%7C%20iOS-lightgrey)
![minSdk](https://img.shields.io/badge/minSdk-24-3DDC84?logo=android&logoColor=white)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)

**Device tiering for Kotlin Multiplatform.** It classifies the phone your app runs on as `Low`,
`Mid` or `High` from the hardware it reports: RAM, CPU, SoC and the Android media performance
class. Use the tier to scale image sizes, animations, preloading and cache budgets to the
device. Every result comes with the raw signals and the reason it was decided, ready to log.

```kotlin
val profile = classifier.profile()
profile.tier     // Low
profile.reason   // Heuristic(ramClassGb=4, limitedBy=ram)
profile.signals  // RAM, CPU cores and frequency, SoC, media performance class, model, OS
```

## Contents

- [Features](#features)
- [Modules](#modules)
- [Installation](#installation)
- [Quick start](#quick-start)
- [`profile()` or `profileNow()`](#profile-or-profilenow)
- [How a tier is decided](#how-a-tier-is-decided)
- [Signals](#signals)
- [Tuning the rules](#tuning-the-rules)
- [Threading and performance](#threading-and-performance)
- [Known limits](#known-limits)
- [Sample app](#sample-app)
- [Building from source](#building-from-source)
- [Releasing](#releasing)
- [License](#license)

## Features

- **One API on Android and iOS**: `DeviceClassifier` returns a `DeviceTier`, or a
  `DeviceProfile` that also carries the signals and the `TierReason` behind the tier.
- **Explainable**: the reason says whether an override, the low-RAM flag, the media performance
  class or a threshold decided, and which signal held the device back (`ram`, `cpu-freq`, …).
- **Never throws, never hangs**: a signal the platform cannot provide is `null`, and the classifier
  still answers. The only slow signal, Play services, is waited for at most a configurable timeout.
- **Main-safe**: `profile()` reads the device on a background dispatcher.
- **Cheap**: the device is read once per classifier; later calls return the remembered profile in
  nanoseconds.
- **Tunable without a release**: thresholds, a low-end SoC list and per-model or per-SoC
  overrides live in `TierConfig`, and a custom `TierPolicy` can replace the rules entirely.
- **Small**: `deviceperf-core` depends only on `kotlinx-coroutines-core`, with no Compose and no
  Play services. The Play services source is a separate, optional, Android-only artifact.

## Modules

| Artifact | Platforms | What it is |
|---|---|---|
| `dev.lowtide.deviceperf:deviceperf-core` | Android, iOS | The classifier, the default rules and the platform signal readers. |
| `dev.lowtide.deviceperf:deviceperf-play-services` | Android | Optional: reads the media performance class from Google Play services, for devices whose build does not report it. |
| `sample/` (not published) | Android, iOS | A Compose Multiplatform app that shows the real tier, the reason and every signal. |

Requirements: Android minSdk 24; iOS targets `iosArm64` and `iosSimulatorArm64`. The library is
built with Kotlin 2.5.0 and kotlinx-coroutines 1.11.0.

## Installation

The artifacts are published to GitHub Packages. GitHub Packages asks for credentials even to read
a public package, so the build needs a GitHub token with the `read:packages` scope.

**1. Add the repository** in `settings.gradle.kts`, next to your existing repositories:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://maven.pkg.github.com/NguyenKhue/kmp-device-performance") {
            credentials {
                username = providers.gradleProperty("gpr.user").orNull
                password = providers.gradleProperty("gpr.key").orNull
            }
            content { includeGroup("dev.lowtide.deviceperf") }
        }
    }
}
```

**2. Put the credentials in `~/.gradle/gradle.properties`**, never in the repository:

```properties
gpr.user=<your GitHub login>
gpr.key=<classic personal access token with read:packages>
```

GitHub Packages' Maven registry accepts classic tokens only.

**3. Add the dependencies** in your KMP module:

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("dev.lowtide.deviceperf:deviceperf-core:0.1.0")
        }
        // Optional, Android only: the artifact has no iOS target.
        androidMain.dependencies {
            implementation("dev.lowtide.deviceperf:deviceperf-play-services:0.1.0")
        }
    }
}
```

## Quick start

Create **one** classifier per process and share it. It remembers the profile it computed, so a
second instance would read the device a second time. Creating one is cheap and does no I/O; the
device is read on the first `profile()` or `profileNow()` call.

### Android

```kotlin
import android.app.Application
import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DevicePerformance
import dev.lowtide.deviceperf.create
import dev.lowtide.deviceperf.playservices.PlayServicesMpcSource

class App : Application() {
    val classifier: DeviceClassifier by lazy {
        DevicePerformance.create(
            context = this,
            mpcSource = PlayServicesMpcSource(this), // omit if the app does not ship Play services
        )
    }
}
```

```kotlin
import androidx.lifecycle.lifecycleScope
import dev.lowtide.deviceperf.DeviceTier
import kotlinx.coroutines.launch

lifecycleScope.launch {
    // Waits for Play services at most TierConfig.asyncTimeout (2 s by default).
    val profile = classifier.profile()
    val maxImageSize = if (profile.tier == DeviceTier.Low) 720 else 1440
    Log.i("Perf", "tier=${profile.tier} reason=${profile.reason}")
}
```

### iOS

```kotlin
import dev.lowtide.deviceperf.DevicePerformance
import dev.lowtide.deviceperf.create
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// iosMain: one classifier for the process, created on first use.
private val classifier by lazy { DevicePerformance.create() }

fun startTuning(scope: CoroutineScope) {
    scope.launch {
        val profile = classifier.profile() // reads on Dispatchers.Default; nothing slow to wait for
        // scale images, preloads and cache budgets from profile.tier
    }
}
```

### Common code

```kotlin
import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DeviceTier

suspend fun tune(classifier: DeviceClassifier) {
    val tier: DeviceTier = classifier.classify()
    if (tier <= DeviceTier.Mid) {
        // downscale images, fewer preloads, smaller cache
    }
}
```

`DeviceTier` is ordered `Low < Mid < High`, so comparisons such as `tier <= DeviceTier.Mid` work.

## `profile()` or `profileNow()`

| | `profile()` / `classify()` | `profileNow()` |
|---|---|---|
| Kind | `suspend` | synchronous |
| Reads the device on | a background dispatcher | the caller's thread |
| Waits for Play services | up to `TierConfig.asyncTimeout` | never |
| Use it | as the first call, from any coroutine | when there is no coroutine, or the answer is needed this instant |

Every call on a classifier returns the **same** profile: whichever call runs first decides it. So if
`profileNow()` runs first, the Play services answer is not part of this launch's profile. The fetch
still runs in the background, and its answer is cached for the next launch.

**Cache rule.** The class Play services reports is cached in `SharedPreferences` under the OS build
(`Build.FINGERPRINT`):

- A positive class is final until the next OS update and is not asked for again.
- A cached `0` ("this device has no class") is used at once, and `profile()` asks again in the
  background, because a Play services update can change that answer without an OS update.
  `profileNow()` leaves that re-ask to the next `profile()` call, so it does not start the
  coroutine machinery on the caller's thread.

## How a tier is decided

Overrides come first, then the platform's own verdicts, then thresholds:

1. **Overrides**: `TierConfig.overrides[deviceModel]`, then `overrides["soc:<SoC model>"]`. An
   app-supplied exact match wins, reported as `TierReason.Override`.
2. **Android verdicts**: the low-RAM flag gives `Low`; a media performance class above zero gives
   `High`.
3. **Android thresholds** (defaults):
   - `Low` if the RAM class is ≤ 4 GB, there are ≤ 4 CPU cores, the max CPU frequency is below
     2.0 GHz, or the SoC is on the low-end list.
   - `High` if the RAM class is ≥ 8 GB **and** the max CPU frequency is ≥ 2.84 GHz.
   - Otherwise `Mid`. An unreadable RAM size or CPU frequency never produces `High`: the device
     lands in `Mid` unless another signal already made it `Low`.
4. **iOS thresholds** (defaults): `Low` if the RAM class is ≤ 3 GB, `High` if it is ≥ 6 GB,
   otherwise `Mid`.

**RAM class.** A phone reports less RAM than it is sold with (an 8 GB phone reports about 7.4 GiB),
so the reported size is rounded **up** to the nearest marketed size: 1, 2, 3, 4, 6, 8, 10, 12, 16 or
24 GB (3.54 → 4, 6.98 → 8, 13 → 16). That number is `ramClassGb` in the reason.

**Low-end SoCs.** The default list is `MT6761`, `MT6762`, `MT6765`, `SDM439`, `SDM450`, `MSM8917`,
`MSM8937` and `MSM8953`. Matching ignores case and accepts a variant suffix (`MT6765V/CB` matches
`MT6765`), but not more digits (`MT67650` does not). `Build.SOC_MODEL` exists only on API 31+, so
on older devices this check never matches. The list is a starting point, not an exhaustive one.

## Signals

Any signal the platform cannot provide is `null`.

| Signal | Android | iOS |
|---|---|---|
| Total RAM | `ActivityManager.MemoryInfo.totalMem` | `NSProcessInfo.physicalMemory` |
| CPU cores | the larger of `Runtime.availableProcessors()` and the cores listed in `/sys/devices/system/cpu/present`, so cores that are offline at the moment still count | `NSProcessInfo.activeProcessorCount` |
| Max CPU frequency | the highest `cpuinfo_max_freq` of the cpufreq clusters (`cpufreq/policy*`), or of every present core on kernels without them. A reading below 300 MHz counts as unreadable (the Android emulator reports 2 kHz) | `null` (not exposed) |
| Low-RAM device | `ActivityManager.isLowRamDevice` | `null` |
| Media performance class | `Build.VERSION.MEDIA_PERFORMANCE_CLASS` (API 31+, else `0`), or Play services, whichever is higher | `null` |
| SoC model | `Build.SOC_MODEL` (API 31+) | `null` |
| Device model | `Build.MODEL` | `hw.machine`, e.g. `iPhone14,2` |
| Manufacturer | `Build.MANUFACTURER` | `Apple` |
| OS version | `Build.VERSION.RELEASE` | `NSProcessInfo.operatingSystemVersion` |

## Tuning the rules

Thresholds, the SoC list, overrides and the Play services timeout are all part of `TierConfig`, so
a correction for your own fleet does not need a new library release:

```kotlin
import dev.lowtide.deviceperf.AndroidThresholds
import dev.lowtide.deviceperf.DeviceTier
import dev.lowtide.deviceperf.IosThresholds
import dev.lowtide.deviceperf.TierConfig
import kotlin.time.Duration.Companion.seconds

val config = TierConfig(
    android = AndroidThresholds(lowMaxRamGb = 4, highMinRamGb = 8, lowMaxCores = 4),
    ios = IosThresholds(lowMaxRamGb = 3, highMinRamGb = 6),
    overrides = mapOf(
        "Pixel 6" to DeviceTier.High,     // by Build.MODEL / hw.machine
        "soc:MT6765" to DeviceTier.Low,   // by Build.SOC_MODEL
    ),
    asyncTimeout = 2.seconds,
)
val classifier = DevicePerformance.create(context, config, PlayServicesMpcSource(context))
```

A custom `TierPolicy` replaces the rules entirely. It must not throw: a policy that throws is
replaced by `DefaultTierPolicy` for that decision.

```kotlin
import dev.lowtide.deviceperf.DeviceTier
import dev.lowtide.deviceperf.TierDecision
import dev.lowtide.deviceperf.TierPolicy
import dev.lowtide.deviceperf.TierReason

val policy = TierPolicy { signals, _ ->
    val cores = signals.cpuCores ?: 0
    TierDecision(
        tier = if (cores >= 6) DeviceTier.High else DeviceTier.Mid,
        reason = TierReason.Heuristic(ramClassGb = null, limitedBy = null),
    )
}
val config = TierConfig(policy = policy)
```

## Threading and performance

`profile()` reads `SharedPreferences` and sysfs on `Dispatchers.IO` on Android and on
`Dispatchers.Default` on iOS, decides there, and then returns to the caller. It can be called
straight from `lifecycleScope`, `viewModelScope` or a `LaunchedEffect`. The Play services fetch runs
once per classifier, in the library's own scope, and never blocks a thread.

`profileNow()` cannot dispatch, so it reads on the caller's thread. Apps that watch their startup
budget can call it as `withContext(Dispatchers.Default) { classifier.profileNow() }`.

Measured on a Samsung Galaxy M21 (Exynos 9611, 4 GB, Android 12), with a minified release build:

| Call | Time |
|---|---|
| `create()` + `profileNow()`, first call in a fresh process (main thread) | ~9 ms, mostly class loading |
| `create()` + `profileNow()`, warm | ~1.4 ms |
| `profile()`, fresh process, class already cached (background) | ~11 ms |
| `profile()`, fresh process, first Play services call (background) | ~65 ms |
| Any later call on the same classifier | ~13 ns (`profileNow()`), ~45 ns (`profile()`) |

## Known limits

- **iOS Simulator** reports the host Mac's RAM, so it usually rates `High` whatever device it
  emulates. To try the other tiers, force one:
  `TierConfig(overrides = mapOf("iPhone15,2" to DeviceTier.Mid))`.
- **iOS** has no media performance class, SoC model, CPU frequency or low-RAM flag, so iOS tiers
  come from RAM (and overrides) alone.
- **A CPU cluster whose cores are all offline** cannot be read: the kernel refuses to report its
  frequency. If the big cores are parked when the app starts, the max frequency may be the little
  cores' frequency.
- **Play services** answers `null` when it is missing, too old or failing. That is not an error:
  the device is classified from the other signals.

## Sample app

`sample/` shows the tier, the reason and every signal on a real device.

- Android: `./gradlew :sample:androidApp:installDebug`
- iOS: open `sample/iosApp/iosApp.xcodeproj` in Xcode, set your team in
  `sample/iosApp/Configuration/Config.xcconfig`, and run. A build phase builds the `SampleShared`
  framework with Gradle.

## Building from source

```bash
./gradlew build                                 # everything, with the tests of both platforms
./gradlew :deviceperf-core:testAndroidHostTest  # Android host tests
./gradlew iosSimulatorArm64Test                 # iOS simulator tests (macOS only)
```

## Releasing

1. Bump `version` in the root `build.gradle.kts`.
2. Push a tag `v<version>`. The `Publish` workflow checks that the tag matches the version, runs
   the tests, and publishes both artifacts to this repository's GitHub Packages.

## License

```
Copyright 2026 Nguyễn Khuê

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```
