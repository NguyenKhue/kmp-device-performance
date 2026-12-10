# CLAUDE.md

kmp-device-performance: a Kotlin Multiplatform library (Android + iOS) that
analyses the device and classifies it as a low-, mid- or high-end device
(`DeviceTier`). Currently a skeleton: API shapes only, no platform code.

## Commands

```bash
./gradlew build                                   # everything, both platforms' tests
./gradlew :deviceperf-core:testAndroidHostTest    # Android host
./gradlew iosSimulatorArm64Test                   # iOS side
./gradlew :sample:androidApp:assembleDebug        # sample app (Android)
```

## Rules

- `explicitApi()` is on: everything public is a published API decision.
- `deviceperf-core` stays Compose-free. Compose and its catalog entries exist only for
  `sample/` (`:sample:shared`, `:sample:androidApp`, Xcode `sample/iosApp`), which is never published.
- Versions follow kmp-app-template's catalog (Kotlin, AGP, compileSdk) so a
  consumer compiles everything against one SDK.
- Bump `version` in the root `build.gradle.kts`, then tag `v<version>` to publish.
