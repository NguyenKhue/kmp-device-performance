# CLAUDE.md

kmp-device-performance: a Kotlin Multiplatform library (Android + iOS) that reads the
device's signals (RAM, CPU core designs, SoC, media performance class), estimates its CPU
speed on the Geekbench 6 scale, and classifies it as `Low`, `Mid` or `High` (`DeviceTier`)
with the `TierReason`. It also names the GPU and NPU and orders them for AI (`backendsFor`),
and answers whether a local AI model fits (`fit`), whether a feature's requirements are met (`check`) and what the device can do right now (`conditions`).
`deviceperf-core` holds the rules; `deviceperf-play-services` optionally reads the media
performance class from Play services; `sample/` shows the real profile.

## Commands

```bash
./gradlew build                                   # everything, both platforms' tests
./gradlew :deviceperf-core:testAndroidHostTest    # Android host
./gradlew iosSimulatorArm64Test                   # iOS side
./gradlew :sample:androidApp:assembleDebug        # sample app (Android)
./gradlew :sample:androidApp:installDebug         # ... onto a running device/emulator
```

## Rules

- New chip or core: add it to `CpuModel.kt` (`CORE_SPEEDS`) or `AppleChips.kt`, and its measured
  scores to `BenchmarkAccuracyTest`. Why the numbers are what they are: `docs/design/2026-12-24-v2-capability.md`.
- Its GPU goes in `Socs.kt` (`GPU_CHIPS`), and its NPU there only once an engine's source lists the chip.
  Never add 3DMark (UL) scores to the repository: UL's license reserves them.
- `explicitApi()` is on: everything public is a published API decision.
- `deviceperf-core` stays Compose-free. Compose and its catalog entries exist only for
  `sample/` (`:sample:shared`, `:sample:androidApp`, Xcode `sample/iosApp`), which is never published.
- Versions follow kmp-app-template's catalog (Kotlin, AGP, compileSdk) so a
  consumer compiles everything against one SDK.
- Bump `version` in the root `build.gradle.kts`, then tag `v<version>` to publish.
