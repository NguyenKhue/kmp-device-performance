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
import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DevicePerformance
import dev.lowtide.deviceperf.create
import dev.lowtide.deviceperf.playservices.PlayServicesMpcSource

// In an Application (or wherever the app keeps its singletons):
val classifier: DeviceClassifier = DevicePerformance.create(
    context = this,
    mpcSource = PlayServicesMpcSource(this), // omit if the app does not ship Play services
)
```

`profile()` (suspend) is the recommended first call: it waits up to `TierConfig.asyncTimeout` for
the slow signals, so the media performance class from Play services is already part of the profile
it returns.

```kotlin
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

// Any coroutine works; lifecycleScope just ties this one to the screen's lifetime.
lifecycleScope.launch {
    val profile = classifier.profile() // at most TierConfig.asyncTimeout, 2 s by default
}
```

`profileNow()` is the synchronous alternative: it never waits and answers from the signals
available right now, so no coroutine is needed. But it must not be called first when the slow class
matters. A classifier remembers the profile it computed, so calling `profileNow()` first makes that
profile the process's answer: the slow class is not part of it and is only used from the next launch
(the fetch runs in the background and its answer is cached), and a later `profile()` on the same
classifier returns the same instance at once.

The cached class belongs to the OS build. A cached positive class is final until the next OS
update; a cached `0` ("no class") is used at once, and `profile()` also asks again in the background
on each launch, because a Play services update can change that answer without an OS update.
`profileNow()` does not re-ask a cached `0` itself, since starting the background fetch costs a few
milliseconds on the caller's thread in a fresh process: the first `profile()` call after it does, even
though that call answers with the profile `profileNow()` already returned.

```kotlin
val profile = classifier.profileNow() // immediate; slow signals reach the next launch
```

### iOS

```kotlin
import dev.lowtide.deviceperf.DevicePerformance
import dev.lowtide.deviceperf.create
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// iosMain: one classifier for the process, created on first use.
private val classifier by lazy { DevicePerformance.create() }

// The recommended first call: profile() reads the device on Dispatchers.Default, so it is safe
// from the main thread. There is nothing slow to wait for on iOS, so it answers at once.
fun startTuning(scope: CoroutineScope) {
    scope.launch {
        val profile = classifier.profile()
        // scale images, preloads and cache budgets from profile.tier
    }
}

// Synchronous alternative: reads on the caller's thread and never waits.
fun tuneNow() {
    val profile = classifier.profileNow()
}
```

iOS has no media performance class and nothing slow to fetch, so `profile()` answers as soon as
the static signals are read.

In the iOS Simulator `NSProcessInfo.physicalMemory` reports the host Mac's RAM, so the simulator
usually rates `High` whatever device it emulates. To exercise the other tiers, force one in the
config: `TierConfig(overrides = mapOf("iPhone15,2" to DeviceTier.Mid))` — the key is the model the
device (or simulator) reports, `hw.machine` in the signals table below.

### Common code

`classify()` is `suspend` (like `profile()`), so call it from a suspend function or a coroutine:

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

### Optional: Play services

Android only — the artifact has no iOS target, so declare it in `androidMain`:

```kotlin
// build.gradle.kts
androidMain.dependencies {
    implementation("dev.lowtide.deviceperf:deviceperf-play-services:0.1.0")
}
```

```kotlin
import android.content.Context
import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DevicePerformance
import dev.lowtide.deviceperf.create
import dev.lowtide.deviceperf.playservices.PlayServicesMpcSource

val classifier: DeviceClassifier = DevicePerformance.create(
    context = context,
    mpcSource = PlayServicesMpcSource(context),
)
```

The module adds value next to the platform's own `Build.VERSION.MEDIA_PERFORMANCE_CLASS`: it can
answer on devices whose build does not report the class. It answers `null` when Play services is
missing, too old or failing — that is not an error, the library then classifies with the remaining
signals. The fetched class is cached in `SharedPreferences` under the OS build, so later launches
do not ask again until the OS changes; a cached "no class" is the exception, see the cache rule above. The library keeps the higher of the build's own class and the fetched one.

## Signals

Any signal the platform cannot provide is `null`, and the classifier still answers a tier.

| Signal | Android | iOS |
|---|---|---|
| Total RAM | `ActivityManager.MemoryInfo.totalMem` | `NSProcessInfo.physicalMemory` |
| CPU cores | the larger of `Runtime.availableProcessors()` and the cores in `/sys/devices/system/cpu/present`, so cores that are offline at the moment still count | `NSProcessInfo.activeProcessorCount` |
| Max CPU frequency | highest `cpuinfo_max_freq` of the cpufreq clusters (`cpufreq/policy*`), or of every present core on kernels without them; a reading below 300 MHz counts as unreadable (the Android emulator reports 2 kHz), so the frequency is then `null`. A cluster whose cores are all offline cannot be read | not exposed, always `null` |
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
import dev.lowtide.deviceperf.AndroidThresholds
import dev.lowtide.deviceperf.DeviceTier
import dev.lowtide.deviceperf.IosThresholds
import dev.lowtide.deviceperf.TierConfig
import kotlin.time.Duration.Companion.seconds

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

## Threading

`profile()` is main-safe: it reads `SharedPreferences` and sysfs on a background dispatcher
(`Dispatchers.IO` on Android, `Dispatchers.Default` on iOS), decides there, and only then returns
to the caller. So the recommended first call can be made straight from a coroutine that runs on the
main thread — `lifecycleScope`, `LaunchedEffect`, a ViewModel's `viewModelScope`: the first read
still happens off that thread. Waiters on the slow Play services fetch never block a thread
either: it runs once on `Dispatchers.IO` in the library's own scope.

`profileNow()` is synchronous by design and cannot dispatch, so it reads on the caller's thread —
a one-time cost of a few milliseconds. Apps that care about their startup budget can wrap it in
`withContext(Dispatchers.Default) { classifier.profileNow() }`.

## Build

```bash
./gradlew build
```

Android host tests only: `./gradlew testAndroidHostTest`. iOS: `./gradlew iosSimulatorArm64Test`.

Sample app: `./gradlew :sample:androidApp:installDebug` on Android; on iOS open
`sample/iosApp/iosApp.xcodeproj` in Xcode and run (its build phase calls Gradle for the
`SampleShared` framework).
