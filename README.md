# kmp-device-performance

[![CI](https://github.com/NguyenKhue/kmp-device-performance/actions/workflows/ci.yml/badge.svg)](https://github.com/NguyenKhue/kmp-device-performance/actions/workflows/ci.yml)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF?logo=kotlin&logoColor=white)
![Platforms](https://img.shields.io/badge/platforms-Android%20%7C%20iOS-lightgrey)
![minSdk](https://img.shields.io/badge/minSdk-24-3DDC84?logo=android&logoColor=white)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)

**Know what the phone can do, on Android and iOS.** It estimates how fast the device is without
running a benchmark, places it in `Low`, `Mid` or `High`, and answers the questions an app really
has: can it run this local language model, can it afford this feature, and should it slow down right now?

```kotlin
val profile = classifier.profile()

profile.tier                                    // High
profile.cpu                                     // singleCore=3136, multiCore=10034 (Geekbench 6 scale)
profile.fit(LocalModel(fileBytes = 584_417_280))            // Comfortable, ~60 tokens/s, recommended
profile.backendsFor(AiEngine.LiteRt, AiTask.TextGeneration) // [Npu, Gpu, Cpu]
profile.check(FeatureRequirements(minRamGb = 8)).isMet      // true
profile.tierUnder(classifier.conditions())      // Mid while the phone is hot or saving power
```

## Contents

- [Features](#features)
- [Modules](#modules)
- [Installation](#installation)
- [Quick start](#quick-start)
- [`profile()` or `profileNow()`](#profile-or-profilenow)
- [Can it run local AI?](#can-it-run-local-ai)
- [CPU, GPU or NPU?](#cpu-gpu-or-npu)
- [Gating a feature](#gating-a-feature)
- [Adapting while the app runs](#adapting-while-the-app-runs)
- [How accurate is it?](#how-accurate-is-it)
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

- **A speed estimate, not a guess from the clock**: the CPU is recognized by its core designs
  (Android) or chip (iOS) and scored on the Geekbench 6 scale, comparable across both platforms.
- **Local AI**: whether a language model fits in memory, and roughly how fast it writes.
- **Where to run it**: the order to try CPU, GPU and NPU in, per AI engine and per task.
- **Feature gates**: declare what a feature needs in one place; the answer names what is missing.
- **Live conditions**: heat, power saving, low memory, and (iOS) the memory the app has left, read once
  or followed as a `Flow`.
- **Explainable**: every profile carries its raw signals and the reason for its tier, ready to log.
- **Never throws, never hangs**: a signal the platform cannot provide is `null`, and the classifier
  still answers. The only slow signal, Play services, is waited for at most a configurable timeout.
- **Main-safe**: `profile()` reads the device on a background dispatcher.
- **Cheap**: the device is read once per classifier; later calls return the remembered profile in
  nanoseconds.
- **Tunable without a release**: thresholds and per-model or per-SoC overrides live in `TierConfig`, and a custom `TierPolicy` can replace the rules entirely.
- **Small**: `deviceperf-core` depends only on `kotlinx-coroutines-core`, with no Compose and no
  Play services. The Play services source is a separate, optional, Android-only artifact.

## Modules

| Artifact | Platforms | What it is |
|---|---|---|
| `dev.lowtide.deviceperf:deviceperf-core` | Android, iOS | The classifier, the default rules and the platform signal readers. |
| `dev.lowtide.deviceperf:deviceperf-play-services` | Android | Optional: reads the media performance class from Google Play services, for devices whose build does not report it. |
| `sample/` (not published) | Android, iOS | A Compose Multiplatform app that shows everything the library knows about the device. |

Requirements: Android minSdk 24; iOS targets `iosArm64` and `iosSimulatorArm64`. The library is
built with Kotlin 2.5.0 and kotlinx-coroutines 1.11.0.

## Installation

This is an alpha: the API may still change between versions.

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
            implementation("dev.lowtide.deviceperf:deviceperf-core:0.1.0-alpha05")
        }
        // Optional, Android only: the artifact has no iOS target.
        androidMain.dependencies {
            implementation("dev.lowtide.deviceperf:deviceperf-play-services:0.1.0-alpha05")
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

Every call on a classifier returns the **same** profile (the one exception is
[cores that are offline](#known-limits)): whichever call runs first decides it. So if
`profileNow()` runs first, the Play services answer is not part of this launch's profile. The fetch
still runs in the background, and its answer is cached for the next launch.

**Cache rule.** The class Play services reports is cached in `SharedPreferences` under the OS build
(`Build.FINGERPRINT`):

- A positive class is final until the next OS update and is not asked for again.
- A cached `0` ("this device has no class") is used at once, and `profile()` asks again in the
  background, because a Play services update can change that answer without an OS update.
  `profileNow()` leaves that re-ask to the next `profile()` call, so it does not start the
  coroutine machinery on the caller's thread.

## Can it run local AI?

```kotlin
val model = LocalModel(fileBytes = 2_588_147_712)
val fit = profile.fit(model, classifier.conditions())

when {
    fit.isRecommended -> offerOnDeviceModel()
    fit.memory == ModelMemoryFit.Tight -> offerItWithAWarning()
    else -> useTheServer()
}
```

`fit` is for **language models**. For an image, sound or embedding model its default memory figure is far
too high and `tokensPerSecond` means nothing: [gate on RAM](#gating-a-feature) instead, and use
[`backendsFor`](#cpu-gpu-or-npu) with `AiTask.Vision`.

It answers two things:

- **Does it fit in memory?** `Comfortable`, `Tight`, `TooLarge`, or `Unsupported` for low-RAM devices
  and 32-bit processes. An app is assumed to get half of the device's RAM (on iOS at most
  3.3 GiB, what an 8 GB iPhone allows without the increased-memory-limit entitlement; larger devices may
  allow more). Pass `conditions()`
  right before loading: on iOS it carries the app's real limit, which then replaces the estimate.
- **How fast does it write?** `tokensPerSecond`, estimated from the memory bandwidth. Read it as fast,
  usable or slow rather than as a promise.

`isRecommended` means it fits comfortably and writes at least 8 tokens per second, about reading
speed. Only the file size is required; a model's page often gives better numbers, and models with
per-layer embeddings need them, because they read only a part of the file for each token:

```kotlin
val gemma4E2b = LocalModel(
    fileBytes = 2_588_147_712,
    peakMemoryBytes = 1_733_000_000,
    bytesReadPerToken = 840_000_000,
)
```

What the default rules say (12 GB Galaxy S25 Ultra and 4 GB Galaxy M21, read from the sample app):

| Model | S25 Ultra | M21 |
|---|---|---|
| Gemma 3 1B (0.6 GB) | recommended, ~60 tokens/s | recommended, ~14 tokens/s |
| Gemma 4 E2B | recommended, ~54 | tight, ~10 |
| Gemma 4 E4B | recommended, ~21 | too large |
| A 7B model, 4-bit (4.1 GB) | tight, ~11 | too large |

For the **system's own** model, ask the system and not this library: ML Kit's `checkStatus()` for
Gemini Nano, `SystemLanguageModel.default.availability` for Apple's. Free storage for the download is
not checked either.

## CPU, GPU or NPU?

The same model can run on different hardware, and the best choice depends on the engine and on what
the model is doing. `backendsFor` gives the order to try:

```kotlin
val order = profile.backendsFor(AiEngine.LiteRt, AiTask.TextGeneration)

for (backend in order) {
    val engine = tryCreateEngine(backend) ?: continue   // your code; an NPU often refuses a model
    if (engine.answersCorrectly()) return engine        // a GPU can be fast and wrong
}
```

| | LiteRT, reading the prompt | LiteRT, writing text | llama.cpp, writing text |
|---|---|---|---|
| Galaxy S25 Ultra (Snapdragon 8 Elite) | NPU, GPU, CPU | NPU, GPU, CPU | CPU, GPU, NPU |
| Snapdragon 695 | GPU, CPU | CPU, GPU | CPU |
| Galaxy M21 (Exynos 9611) | CPU, GPU | CPU, GPU | CPU |
| iPhone 17 Pro | GPU, CPU | GPU, CPU | GPU, CPU |

Take it as an order to try, not a promise:

- **An NPU needs its own model file.** `profile.npu.engines` says which engines list the chip. The model
  must also be compiled for that chip, and no Android or iOS API can say in advance whether it will run.
- **A GPU can return a wrong answer without an error.** Cases are known on every GPU family. Check a known
  answer once per device, engine version and model. If it is wrong, try full precision before giving up:
  on a Galaxy M21 and an S25 Ultra an image model failed that check at LiteRT's default 16-bit precision
  and passed with `GpuOptions(precision = FP32)`.
- **The CPU always works** if the model fits in memory. Entries after it are expected to be slower, or
  have no measurements that say otherwise.
- **`Vision` on Android has no rule of its own yet.** When the GPU comes before the CPU is borrowed from
  prompt reading.

`profile.gpu` names the GPU and its family, and `profile.npu` the NPU; both are `null` when the chip is not
in the table. The order comes from published measurements, nearly all from upper-range phones. For
budget phones there are almost none, so there the CPU comes first.

### When the first entry is not the best one

`backendsFor` knows the device, not how your app uses the model. Three things can change the choice:

- **Which hardware the model file runs on.** Many int8 files are refused by the GPU, and an NPU needs its
  own. Drop the rest: `order.filter { it in setOf(AiBackend.Cpu) }`.
- **How often it runs.** A GPU takes longer to load a model, so divide the extra loading time by the time
  saved per run. In one case, a small image model on a Galaxy S25 Ultra, the GPU saved about 24 ms per
  run and took 1.6 s longer to load: it pays off after about 65 runs. At one run every 30 seconds that
  is over half an hour, so the CPU was the better choice.
- **What else needs the GPU.** Camera, video, maps and games do, and that can turn the result around.
  Measure inside the app, with the camera or video on. On a Galaxy M21:

  | Image model | Alone: CPU / GPU | Beside the camera |
  |---|---|---|
  | Small (11 MB int8 / 27 MB fp32) | 113–133 / 86–107 ms | 136–218 / 221–248 ms; preview stays near 30 fps; the GPU loads in 6 s instead of 0.6 |
  | Large (101 MB int8 / 185 MB fp16) | 874 / 469 ms | on the GPU the preview drops from about 30 to 18 fps |

To save memory, release the model when the app leaves the screen (on Android,
`onTrimMemory(TRIM_MEMORY_UI_HIDDEN)`) and load it again when it is needed.

## Gating a feature

```kotlin
val liveVideoEffects = FeatureRequirements(minRamGb = 6, minMultiCore = 2800)

val check = profile.check(liveVideoEffects)
if (check.isMet) showEffects() else log("effects off: missing=${check.missing} unknown=${check.unknown}")
```

RAM is the marketed size, so `minRamGb = 8` accepts an 8 GB phone that reports 7.4 GiB. Scores are on
the Geekbench 6 scale, so any chip's published score tells you where to draw the line:

| | Single core | Multi core |
|---|---|---|
| Helio G85, a budget phone | ~420 | ~1 300 |
| Snapdragon 778G | ~1 000 | ~2 900 |
| Google Tensor G3 | ~1 700 | ~4 300 |
| Snapdragon 8 Gen 3 | ~2 200 | ~6 900 |
| A18 Pro | ~3 300 | ~8 100 |

The multi-core score also stands in for the GPU, because vendors pair fast CPUs with fast GPUs. It is
typically within about 20%, but some chips are far off: the GPU of the Unisoc T606 to T616 is about half as
fast as the score suggests, that of the Dimensity 9200 and 8350 about 1.7 times as fast. For graphics
that must hold a frame rate, measure frames too.

**`High` is a wide tier for graphics.** It says the CPU and RAM are good, and GPUs differ more than CPUs
do. In GFXBench's Aztec Ruins (High Tier, offscreen), the GPU of a Galaxy S25 Ultra's chip draws about 100
frames per second, and two others that are `High` with 8 GB of RAM draw
[about 24 (Exynos 1580)](https://www.notebookcheck.net/Samsung-Xclipse-540-Benchmarks-and-Specs.1006191.0.html) and
[about 35 (Snapdragon 7 Gen 4)](https://www.notebookcheck.net/Qualcomm-Adreno-722-Benchmarks-and-Specs.1091462.0.html).
So for a heavy effect, such as blur over a camera picture, ask for more than the tier: add a `minMultiCore`
you have checked on a real phone. The Exynos 1580 is estimated at about 3 900, the S25 Ultra at about 10 000.

These can be required too:

- `minTier` and `cpuFeatures` (dot product, I8MM, SME2, …).
- `allowLowRamDevice = false` refuses phones their maker declared low-RAM. `minRamGb` alone does not: some
  have 3 GB. iPhones always pass.
- `requires64Bit = true` for native code or models that need a 64-bit process.

Do not switch AI on and off by `minTier` alone. The tier describes the whole device, and a small model can
run well on a `Low` one: the Galaxy M21 is `Low` and still runs an 11 MB image model beside its camera.

## Adapting while the app runs

The profile never changes, but the phone gets hot, saves power and runs out of memory:

```kotlin
val conditions = classifier.conditions()       // read fresh on every call
when (profile.tierUnder(conditions)) {         // the tier to act on now
    DeviceTier.High -> render(fps = 120, effects = true)
    DeviceTier.Mid -> render(fps = 60, effects = true)
    DeviceTier.Low -> render(fps = 30, effects = false)
}
```

`tierUnder` drops one step while the device is hot, saving power or short of memory, and to `Low`
when it is too hot. Read the conditions right before heavy work.

Many people leave power saving on all day. For work that costs little beside what the app does anyway,
`profile.tierUnder(conditions, countPowerSaving = false)` counts only heat and memory.

During long work, such as a camera or a video, follow them instead of asking again and again:

```kotlin
val isHot: StateFlow<Boolean> = classifier.conditionsFlow()
    .map { now -> now.thermal?.let { it >= ThermalLevel.Serious } == true }
    .stateIn(scope, SharingStarted.Eagerly, false)
```

`conditionsFlow()` tells the heat and power saving now and every change after that, from shared code on
both platforms. The memory values are always `null` in it, because no platform announces them: call
`conditions()` right before loading something large.

## How accurate is it?

Checked against published Geekbench 6 scores of 157 Android chips, each one left out of the fit while
it was being estimated:

| Estimating the single-core score | Average error | Clearly different chips ranked the wrong way round |
|---|---|---|
| From the maximum clock, as tiering code often does | 27% | 8.7% |
| This library | 4.7% | 0.25% |

"Clearly different" means scores more than 25% apart. Two benchmark sites disagree with each other by about 6%, so there is little left to gain. The
multi-core estimate is off by 8% on average. The speed estimate for AI was compared with 18 published
measurements: 17 are within 25%, one is 1.8 times too high (a 4 GB iPhone at its memory limit). Those
phones are all upper-range; expect less precision on budget ones.

A core this version does not know is rated by its clock alone, with a typical error of 25%;
`profile.cpu.basis` tells you when that happened. An iPhone newer than the library is rated like the
newest one it knows. The data, the fit and what was left out on purpose are in
[docs/design/2026-12-24-v2-capability.md](docs/design/2026-12-24-v2-capability.md) (Vietnamese).

**Source of the reference scores.** The estimates are calibrated against published Geekbench 6 results.
The library contains no Geekbench code and runs no benchmark. Geekbench is a trademark of Primate
Labs Inc.; this project is not affiliated with or endorsed by them.

## How a tier is decided

1. **Overrides**: `TierConfig.overrides[deviceModel]`, then `overrides["soc:<SoC model>"]`.
2. **Low-RAM flag** (Android): `Low`.
3. **Media performance class 31 or higher** (Android): `High`. Lower classes decide nothing: Android 17
   added 1, 10 and 20 for modest devices, and 30 is found on slow chips too. Nor does `0`: a Galaxy
   S25 Ultra reports it.
4. **RAM and CPU thresholds** (defaults):

| | Android | iOS |
|---|---|---|
| `Low` if | RAM ≤ 4 GB **or** single core < 550 | RAM ≤ 3 GB **or** single core < 550 |
| `High` if | RAM ≥ 8 GB, single core ≥ 1300 **and** multi core ≥ 3200 | RAM ≥ 6 GB and the same CPU scores |
| `Mid` | otherwise | otherwise |

An unreadable RAM size or CPU never produces `High`, and never `Low` by itself. A CPU that is only partly
read, because some cores are offline, never produces `Low` either; it can still produce `High` if the
other cores are fast enough alone.

**RAM class.** A phone reports less RAM than it is sold with, so the reported size is rounded **up** to
the nearest marketed size: 1, 2, 3, 4, 6, 8, 10, 12, 16, 18 or 24 GB (3.54 → 4, 6.98 → 8, 13 → 16). That
is `profile.ramClassGb`.

## Signals

Any signal the platform cannot provide is `null`.

| Signal | Android | iOS |
|---|---|---|
| Total RAM | `ActivityManager.MemoryInfo.totalMem` | `NSProcessInfo.physicalMemory` |
| CPU cores | the larger of `Runtime.availableProcessors()` and the cores listed in `/sys/devices/system/cpu/present`, so cores that are offline at the moment still count | `NSProcessInfo.activeProcessorCount` |
| CPU clusters | core designs from `/proc/cpuinfo`, grouping and maximum clocks from `cpufreq/policy*`, or per core on kernels without them. A clock below 300 MHz counts as unreadable (the Android emulator reports 2 kHz) | empty: the chip is known instead |
| Max CPU frequency | the fastest cluster's | `null` (not exposed) |
| CPU instructions | `Features` in `/proc/cpuinfo` | `hw.optional.arm.FEAT_*` |
| 64-bit process | `Process.is64Bit()` | always `true` |
| Low-RAM device | `ActivityManager.isLowRamDevice` | `null` |
| Media performance class | `Build.VERSION.MEDIA_PERFORMANCE_CLASS` (API 31+, else `0`), or Play services, whichever is higher | `null` |
| SoC model | `Build.SOC_MODEL` (API 31+), else `Build.HARDWARE` where it names the chip (not on Qualcomm) | the chip's name, from the device model (`A18 Pro`) |
| Device model | `Build.MODEL` | `hw.machine`, e.g. `iPhone14,2`; `Mac` for an iOS app on a Mac |
| Manufacturer | `Build.MANUFACTURER` | `Apple` |
| OS version | `Build.VERSION.RELEASE` | `NSProcessInfo.operatingSystemVersion` |

And from `conditions()`:

| Condition | Android | iOS |
|---|---|---|
| Thermal | `PowerManager.currentThermalStatus` (API 29+) | `NSProcessInfo.thermalState` |
| Power saving | `PowerManager.isPowerSaveMode` | `isLowPowerModeEnabled` |
| Short of memory | `MemoryInfo.lowMemory` | `null` |
| App memory remaining | `null` | what `os_proc_available_memory()` reports |

## Tuning the rules

Thresholds, overrides and the Play services timeout are all part of `TierConfig`, so
a correction for your own fleet does not need a new library release:

```kotlin
import dev.lowtide.deviceperf.DeviceTier
import dev.lowtide.deviceperf.TierConfig
import dev.lowtide.deviceperf.TierThresholds
import kotlin.time.Duration.Companion.seconds

val config = TierConfig(
    android = TierThresholds(highMinRamGb = 6, highSingleCoreMin = 1000, highMultiCoreMin = 2800),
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
import dev.lowtide.deviceperf.estimateCpu

val policy = TierPolicy { signals, _ ->
    val speed = signals.estimateCpu()?.multiCore ?: 0
    TierDecision(
        tier = if (speed >= 5000) DeviceTier.High else DeviceTier.Mid,
        reason = TierReason.Heuristic(ramClassGb = null, limitedBy = null),
    )
}
val config = TierConfig(policy = policy)
```

## Threading and performance

`profile()` reads sysfs, and `SharedPreferences` when there is a Play services source, on `Dispatchers.IO` on Android and on
`Dispatchers.Default` on iOS, decides there, and then returns to the caller. It can be called
straight from `lifecycleScope`, `viewModelScope` or a `LaunchedEffect`. The Play services fetch runs
once per classifier, in the library's own scope, and never blocks a thread.

`profileNow()` cannot dispatch, so it reads on the caller's thread. Apps that watch their startup
budget can call it as `withContext(Dispatchers.Default) { classifier.profileNow() }`. Without a Play
services source it touches no disk, so StrictMode has nothing to report.

Measured on a Samsung Galaxy M21 (Exynos 9611, 4 GB, Android 12), with a minified release build:

| Call | Time |
|---|---|
| `create()` + `profileNow()`, first call in a fresh process (main thread) | ~13 ms, mostly class loading |
| `create()` + `profileNow()`, warm | ~2.7 ms |
| Any later call on the same classifier, once every core has answered | ~13 ns (`profileNow()`), ~45 ns (`profile()`) |

A Galaxy S25 Ultra takes ~2.5 ms for the first call and ~0.5 ms warm. `profile()` does the same work in
the background, plus the wait for Play services the first time.

## Known limits

- **iOS Simulator** reports the host Mac's RAM, so it usually rates `High` whatever device it
  emulates. To try the other tiers, force one:
  `TierConfig(overrides = mapOf("iPhone15,2" to DeviceTier.Mid))`.
- **iOS devices are recognized by model**, so an unknown model string has no CPU score and lands in
  `Mid`.
- **A CPU cluster whose cores are all offline** cannot be rated: `/proc/cpuinfo` leaves its cores out, so
  their design is unknown, and newer kernels (6.1 on) refuse to report its frequency as well. Until it
  answers, the CPU alone never makes the device `Low`. Where the other cores are not fast enough for
  `High` the device is `Mid`, with `cpu-unknown` as the reason unless its RAM already limits it; `check`
  lists a score they do not reach as `unknown`, and `profile.cpu`, `fit` and `backendsFor` count only the
  cores that answered. Later calls read the device again by themselves: after 1 second, then 2, 4, and so
  on, at most once a minute. When `profileNow()` does so, it costs its caller about as much as a warm
  first call (the table above).
- **Play services** answers `null` when it is missing, too old or failing. That is not an error:
  the device is classified from the other signals.

## Sample app

`sample/` shows the tier, the live conditions, which AI models and features the device can run, and
every signal behind that.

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
