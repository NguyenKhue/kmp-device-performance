# CLAUDE.md

kmp-device-performance: a Kotlin Multiplatform library (Android + iOS) that reads the
device's signals (RAM, CPU, SoC, media performance class) and classifies it as `Low`,
`Mid` or `High` (`DeviceTier`), with the signals and the `TierReason` it decided from.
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

- `explicitApi()` is on: everything public is a published API decision.
- `deviceperf-core` stays Compose-free. Compose and its catalog entries exist only for
  `sample/` (`:sample:shared`, `:sample:androidApp`, Xcode `sample/iosApp`), which is never published.
- Versions follow kmp-app-template's catalog (Kotlin, AGP, compileSdk) so a
  consumer compiles everything against one SDK.
- Bump `version` in the root `build.gradle.kts`, then tag `v<version>` to publish.
