# kmp-device-performance — device tiering for Kotlin Multiplatform (Android + iOS)

Classifies a device as `Low`, `Mid` or `High` from the hardware signals it reports (RAM, CPU,
SoC, media performance class), so an app can scale image sizes, animations, preloading and cache
budgets to the device it runs on. The result comes with the raw signals and the reason behind it,
for logging and debugging.

| Module | What it is |
|---|---|
| `dev.lowtide.deviceperf:deviceperf-core` | `DeviceClassifier` → `DeviceTier` (`Low` / `Mid` / `High`), plus the signals and reason it decided from. No Compose, no Play services. |
| `dev.lowtide.deviceperf:deviceperf-play-services` | Android-only, optional: reads the media performance class from Google Play services. |
| `sample/` (not published) | Compose Multiplatform example app: `sample/shared` (screen), `sample/androidApp`, `sample/iosApp` (Xcode). Shows the real tier, the reason and every signal. |

Published to GitHub Packages (`lowtide-club/kmp-device-performance`) by pushing a
tag `v<version>` matching `version` in `build.gradle.kts`.

## Usage

Create one classifier and share it: it remembers the profile it computed, so a second instance
would read the device twice. Creating it is cheap and does no I/O; the read happens on the first
`profileNow()` or `profile()` call.

```kotlin
implementation("dev.lowtide.deviceperf:deviceperf-core:0.1.0")
```

### Android

```kotlin
// In an Application (or wherever the app keeps its singletons):
val classifier: DeviceClassifier = DevicePerformance.create(
    context = this,
    mpcSource = PlayServicesMpcSource(this), // omit if the app does not ship Play services
)

val profile = classifier.profileNow() // immediate: signals available right now
```

`profileNow()` never suspends. `profile()` is `suspend`: it waits for the slow media performance
class, at most `TierConfig.asyncTimeout` (2 s by default), and returns the same instance when
`profileNow()` already computed one.

### iOS

```kotlin
// iosMain
private val classifier by lazy { DevicePerformance.create() }

fun MainViewController(): UIViewController =
    ComposeUIViewController { SampleApp(classifier) }
```

iOS has no media performance class and nothing slow to fetch, so `profile()` answers as soon as
the static signals are read.

### Common code

```kotlin
val tier: DeviceTier = classifier.classify()
if (tier <= DeviceTier.Mid) {
    // downscale images, fewer preloads, smaller cache
}
```

### Optional: Play services

```kotlin
implementation("dev.lowtide.deviceperf:deviceperf-play-services:0.1.0")

val classifier = DevicePerformance.create(context, mpcSource = PlayServicesMpcSource(context))
```

The module adds value next to the platform's own `Build.VERSION.MEDIA_PERFORMANCE_CLASS`: it can
answer on devices whose build does not report the class. It answers `null` when Play services is
missing, too old or failing — that is not an error, the library then classifies with the remaining
signals. The fetched class is cached in `SharedPreferences` under the OS build, so later launches
do not ask again. The library keeps the higher of the build's own class and the fetched one.

## Signals

Any signal the platform cannot provide is `null`, and the classifier still answers a tier.

| Signal | Android | iOS |
|---|---|---|
| Total RAM | `ActivityManager.MemoryInfo.totalMem` | `NSProcessInfo.physicalMemory` |
| CPU cores | `Runtime.availableProcessors()` | `NSProcessInfo.activeProcessorCount` |
| Max CPU frequency | fastest core's `cpuinfo_max_freq` in sysfs | not exposed, always `null` |
| Low-RAM device | `ActivityManager.isLowRamDevice` | always `null` |
| Media performance class | `Build.VERSION.MEDIA_PERFORMANCE_CLASS` (API 31+, else `0`), or Play services | always `null` |
| SoC model | `Build.SOC_MODEL` (API 31+) | always `null` |
| Device model | `Build.MODEL` | `hw.machine`, e.g. `iPhone14,2` (a simulator reports the model it emulates) |
| Manufacturer | `Build.MANUFACTURER` | `Apple` |
| OS version | `Build.VERSION.RELEASE` | `NSProcessInfo.operatingSystemVersion` |

The reported RAM is lower than the marketed size (an 8 GB phone reports about 7.4 GiB), so the
policy rounds it **up** to the nearest marketed class: 1, 2, 3, 4, 6, 8, 10, 12, 16 or 24 GB
(3.54 → 4, 6.98 → 8, 13 → 16). That value is the *RAM class* in the reason.

## How it decides

Every device gets a tier: overrides first, then the platform's own verdicts, then thresholds.

1. `TierConfig.overrides[deviceModel]`, then `overrides["soc:<SoC model>"]` — an app-supplied
   exact match wins and is reported as `TierReason.Override`.
2. **Android only:** the low-RAM flag → `Low`; a media performance class above zero → `High`.
3. **Android thresholds** (defaults):
   - `Low` if RAM class ≤ 4 GB, or ≤ 4 CPU cores, or max CPU frequency < 2.0 GHz, or the SoC is on
     the known low-end list.
   - `High` if RAM class ≥ 8 GB **and** max CPU frequency ≥ 2.84 GHz.
   - Otherwise `Mid`. An unreadable CPU frequency or RAM size never produces `High`; the device
     lands in `Mid` unless another signal already made it `Low`.
4. **iOS thresholds** (defaults): `Low` if RAM class ≤ 3 GB, `High` if ≥ 6 GB, otherwise `Mid`.

The low-end SoC list currently holds `MT6761`, `MT6762`, `MT6765`, `SDM439`, `SDM450`, `MSM8917`,
`MSM8937` and `MSM8953` (matched case-insensitively; only reported on API 31+). It is a starting
point, not an exhaustive list.

The tier is decided once per classifier: later calls, including `classify()` and `profile()`,
return the same profile.

## Tuning

The thresholds, the low-end SoC list and per-model/per-SoC overrides are all part of
`TierConfig`, so a fleet-specific correction does not need a new library release:

```kotlin
val config = TierConfig(
    android = AndroidThresholds(lowMaxRamGb = 4, highMinRamGb = 8, lowMaxCores = 4),
    ios = IosThresholds(lowMaxRamGb = 3, highMinRamGb = 6),
    overrides = mapOf(
        "Pixel 6" to DeviceTier.High,
        "soc:MT6765" to DeviceTier.Low,
    ),
    asyncTimeout = 2.seconds,
)
```

A custom `TierPolicy` replaces the rules entirely:

```kotlin
val policy = TierPolicy { signals, _ ->
    val cores = signals.cpuCores ?: 0
    TierDecision(
        tier = if (cores >= 6) DeviceTier.High else DeviceTier.Mid,
        reason = TierReason.Heuristic(ramClassGb = null, limitedBy = null),
    )
}
val config = TierConfig(policy = policy)
```

## Threading

The first `profileNow()` (or `profile()`) reads sysfs and `SharedPreferences` on the calling
thread — a one-time cost of a few milliseconds. Apps that care about their startup budget can call
it off the main thread, for example `withContext(Dispatchers.Default) { classifier.profileNow() }`
or `classifier.profile()` from a coroutine. Waiters on the slow Play services fetch never block a
thread: it runs once on `Dispatchers.IO` in the library's own scope.

## Build

```bash
./gradlew build
```

Android host tests only: `./gradlew testAndroidHostTest`. iOS: `./gradlew iosSimulatorArm64Test`.

Sample app: `./gradlew :sample:androidApp:installDebug` on Android; on iOS open
`sample/iosApp/iosApp.xcodeproj` in Xcode and run (its build phase calls Gradle for the
`SampleShared` framework).
