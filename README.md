# kmp-device-performance — device tiering for Kotlin Multiplatform (Android + iOS)

> **Skeleton.** The module layout, build, CI and publishing are in place; the
> measurement and classification are not written yet.

| Module | What it is |
|---|---|
| `dev.lowtide.deviceperf:deviceperf-core` | `DeviceClassifier` → `DeviceTier` (`Low` / `Mid` / `High`). No Compose. |
| `sample/` (not published) | Compose Multiplatform example app: `sample/shared` (screen), `sample/androidApp`, `sample/iosApp` (Xcode). Shows the tier from a placeholder classifier until the real one exists. |

Published to GitHub Packages (`lowtide-club/kmp-device-performance`) by pushing a
tag `v<version>` matching `version` in `build.gradle.kts`.

## Build

```bash
./gradlew build
```

Android host tests only: `./gradlew testAndroidHostTest`. iOS: `./gradlew iosSimulatorArm64Test`.

Sample app: `./gradlew :sample:androidApp:installDebug` on Android; on iOS open
`sample/iosApp/iosApp.xcodeproj` in Xcode and run (its build phase calls Gradle for the
`SampleShared` framework).
