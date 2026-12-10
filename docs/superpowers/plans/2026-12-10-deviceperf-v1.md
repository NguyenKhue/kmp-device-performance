# deviceperf v1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the skeleton with a working Android + iOS device-tier classifier: platform signal readers, a pure tiering policy with configurable thresholds and overrides, a memoizing engine, and an optional Play-services MPC source.

**Architecture:** `deviceperf-core` (KMP) reads static signals per platform into `DeviceSignals`. It runs them through `DefaultTierPolicy`, a pure function in commonMain, and memoizes the first `DeviceProfile` per process. `deviceperf-play-services` (Android-only) plugs in a `MediaPerformanceClassSource` backed by `play-services-deviceperformance`. The engine persists that source's result per `Build.FINGERPRINT` so it applies from the next launch.

**Tech Stack:** Kotlin 2.5.0 Multiplatform, AGP 9.5.3 (`com.android.kotlin.multiplatform.library`), kotlinx-coroutines 1.11.0, `com.google.android.gms:play-services-deviceperformance:16.1.0`, `kotlinx-coroutines-play-services`.

**Spec:** [docs/design/2026-12-10-architecture.md](../../design/2026-12-10-architecture.md) (Vietnamese). Research: [docs/research/device-tiering.md](../../research/device-tiering.md).

## Global Constraints

- `explicitApi()` stays on; every public symbol is deliberate. Everything not listed in an Interfaces block as public is `internal`.
- `deviceperf-core` has no Compose, no GMS, no DataStore, and no network I/O. Its only dependency stays `kotlinx-coroutines-core`.
- minSdk 24; targets `android`, `iosArm64`, `iosSimulatorArm64`. Versions come from `gradle/libs.versions.toml` (aligned with kmp-app-template).
- Public model classes (`DeviceSignals`, `DeviceProfile`, `TierConfig`, `AndroidThresholds`, `IosThresholds`, `TierDecision`) are **plain classes** with hand-written `equals`/`hashCode`/`toString`, not `data class`, so adding a field later does not break binary compatibility. `TierReason` subtypes may be data classes/objects.
- Nothing public throws. A signal that cannot be read is `null`.
- The first `DeviceProfile` a classifier instance returns is the one it returns for the rest of the process.
- Default thresholds, verbatim from the spec:
  - Android: Low if `ramClassGb ≤ 4`, or `cpuCores ≤ 4`, or fastest core `< 2_000_000` kHz, or `socModel` is in the low-SoC set. High if `ramClassGb ≥ 8` **and** fastest core `≥ 2_840_000` kHz. Otherwise Mid. Unknown CPU frequency means RAM only, capped at Mid.
  - iOS: Low if `ramClassGb ≤ 3`; Mid if `4–5`; High if `≥ 6`.
  - RAM classes (GiB): `[1, 2, 3, 4, 6, 8, 10, 12, 16, 24]`. Round **up** to the smallest class ≥ the reported GiB; above 24 use `ceil`.
  - `asyncTimeout` default `2.seconds`.
- Override keys: `deviceModel` exactly as read (Android `Build.MODEL`, iOS `hw.machine` such as `iPhone14,2`), then `"soc:" + socModel`.
- Repo rules for workers: code edits only, no gradle/xcodebuild runs by delegated workers. The main session runs one build + test pass per task. Commit locally, never push.

## Review Focus

1. **`cpuinfo_max_freq` unreadable** (SELinux on some OEMs, or not every core exposes it). Expect a tier from RAM alone, never above Mid, and no exception. Tested in Task 1 (`unknownFreq_capsAtMid`) and Task 4 (`maxFreq_ignoresUnreadableCores`).
2. **No Google Play services, or the GMS call hangs or throws.** Expect `profile()` to return within `asyncTimeout` using the build-reported MPC. Tested in Task 3 (`profile_sourceTimesOut_usesStaticSignals`, `profile_sourceThrows_isIgnored`).
3. **Several threads ask for the tier at the same moment on first launch.** Expect every caller to get the identical profile. Tested in Task 3 (`concurrentFirstCalls_returnSameProfile`).
4. **iOS Simulator**: `hw.machine` is `arm64`/`x86_64`, not a model id. Expect `deviceModel` from env `SIMULATOR_MODEL_IDENTIFIER` when present. Tested in Task 5 (`simulator_readsModelFromEnvironment`).
5. **A late GMS answer differs from the static answer.** Expect the running process to keep its first tier and the new MPC to be stored for the next launch. Tested in Task 3 (`lateSourceResult_doesNotChangeCurrentProfile_butIsStored`).

---

### Task 1: Public model + `DefaultTierPolicy`

**Files:**
- Create: `deviceperf-core/src/commonMain/kotlin/dev/lowtide/deviceperf/DeviceSignals.kt` (`Platform`, `DeviceSignals`)
- Create: `deviceperf-core/src/commonMain/kotlin/dev/lowtide/deviceperf/DeviceProfile.kt` (`DeviceProfile`, `TierReason`, `TierDecision`)
- Create: `deviceperf-core/src/commonMain/kotlin/dev/lowtide/deviceperf/TierConfig.kt` (`TierConfig`, `AndroidThresholds`, `IosThresholds`, `DefaultLowSocModels`)
- Create: `deviceperf-core/src/commonMain/kotlin/dev/lowtide/deviceperf/TierPolicy.kt` (`TierPolicy`, `DefaultTierPolicy`, internal `ramClassGb`)
- Test: `deviceperf-core/src/commonTest/kotlin/dev/lowtide/deviceperf/DefaultTierPolicyTest.kt`, `RamClassTest.kt`

**Interfaces:**
- Produces (public):
  - `enum class Platform { Android, Ios }`
  - `class DeviceSignals(platform: Platform, totalRamBytes: Long?, cpuCores: Int?, maxCpuFreqKhz: Long?, isLowRamDevice: Boolean?, mediaPerformanceClass: Int?, socModel: String?, deviceModel: String, manufacturer: String, osVersion: String)`, all `val`. Also `internal fun withMediaPerformanceClass(mpc: Int?): DeviceSignals`.
  - `sealed interface TierReason { data class Override(val key: String); data object LowRamFlag; data class MediaPerformanceClass(val level: Int); data class Heuristic(val ramClassGb: Int?, val limitedBy: String?) }`. `limitedBy` values: `"ram"`, `"cores"`, `"cpu-freq"`, `"soc"`, `"cpu-freq-unknown"`, `"no-signals"`, or `null` when the tier came from the High/Mid rule with nothing limiting it.
  - `class TierDecision(val tier: DeviceTier, val reason: TierReason)`
  - `class DeviceProfile(val tier: DeviceTier, val signals: DeviceSignals, val reason: TierReason)`
  - `class AndroidThresholds(lowMaxRamGb: Int = 4, highMinRamGb: Int = 8, lowMaxCores: Int = 4, lowCpuFreqBelowKhz: Long = 2_000_000, highCpuFreqMinKhz: Long = 2_840_000, lowSocModels: Set<String> = DefaultLowSocModels)`
  - `class IosThresholds(lowMaxRamGb: Int = 3, highMinRamGb: Int = 6)`
  - `class TierConfig(android: AndroidThresholds = AndroidThresholds(), ios: IosThresholds = IosThresholds(), overrides: Map<String, DeviceTier> = emptyMap(), asyncTimeout: Duration = 2.seconds, policy: TierPolicy = DefaultTierPolicy)`
  - `fun interface TierPolicy { fun decide(signals: DeviceSignals, config: TierConfig): TierDecision }`
  - `object DefaultTierPolicy : TierPolicy`
  - `val DefaultLowSocModels: Set<String>`: start with SoC model strings the implementer can verify as real `Build.SOC_MODEL` values for clearly weak chips (candidates: `MT6761`, `MT6762`, `MT6765`, `SDM439`, `SDM450`, `MSM8917`, `MSM8937`, `MSM8953`). Compare case-insensitively. Leave out any you cannot verify.
- Produces (internal): `fun ramClassGb(totalRamBytes: Long): Int`

- [ ] **Step 1: Write the failing tests**

`RamClassTest` (GiB = 1024³): `ramClassGb(3.54 GiB) == 4`, `ramClassGb(6.98 GiB) == 8`, `ramClassGb(5.5 GiB) == 6`, `ramClassGb(4.0 GiB exactly) == 4`, `ramClassGb(0.9 GiB) == 1`, `ramClassGb(30 GiB) == 30`.

`DefaultTierPolicyTest`: build signals with a helper `android(ram = …GiB, cores = 8, freq = …, lowRam = false, mpc = 0, soc = null, model = "X")` and `ios(ram = …)`. Assert tier and reason:
- `override_byModel_wins`: overrides `{"X" → High}` on a 2 GiB device gives `High`, `Override("X")`.
- `override_bySoc`: `{"soc:MT6765" → Mid}` gives `Mid`, `Override("soc:MT6765")`.
- `lowRamFlag_isLow`: `lowRam = true`, 8 GiB, 3 GHz gives `Low`, `LowRamFlag`.
- `mpcPositive_isHigh`: `mpc = 34`, 5.5 GiB gives `High`, `MediaPerformanceClass(34)`.
- `android_4gb_isLow` (3.6 GiB, 2.2 GHz) gives `Low`, `limitedBy = "ram"`.
- `android_4cores_isLow` (8 GiB, cores 4, 3 GHz) gives `Low`, `"cores"`.
- `android_slowCpu_isLow` (8 GiB, 1_800_000) gives `Low`, `"cpu-freq"`.
- `android_lowSoc_isLow` (8 GiB, 2.4 GHz, soc `mt6765`) gives `Low`, `"soc"`.
- `android_8gb_fast_isHigh` (7.4 GiB, 2_841_600) gives `High`, `limitedBy = null`.
- `android_8gb_sd685_isMid` (7.4 GiB, 2_803_200) gives `Mid`, `"cpu-freq"`.
- `android_6gb_fast_isMid` (5.5 GiB, 3_000_000) gives `Mid`, `"ram"`.
- `unknownFreq_capsAtMid` (11 GiB, freq null) gives `Mid`, `"cpu-freq-unknown"`.
- `noSignals_isMid` (ram null, cores null, freq null) gives `Mid`, `"no-signals"`.
- `ios_3gb_isLow`, `ios_4gb_isMid` (3.7 GiB), `ios_6gb_isHigh` (5.6 GiB), each `Heuristic` with `limitedBy` `"ram"`, `"ram"`, `null`.
- `customThresholds_areHonoured`: `AndroidThresholds(lowMaxRamGb = 3)` with 3.6 GiB at 2.2 GHz gives `Mid`.

- [ ] **Step 2: Run, expect compile failure**

Run: `./gradlew :deviceperf-core:testAndroidHostTest`
Expected: FAIL (unresolved `DefaultTierPolicy`, `ramClassGb`, …)

- [ ] **Step 3: Implement the model classes and `DefaultTierPolicy.decide`**

Rule order exactly as spec §6: overrides, then low-RAM flag, then MPC > 0, then heuristic. In the Android heuristic, check the Low conditions in the order ram, cores, cpu-freq, soc, so `limitedBy` names the first one hit. Plain classes get `equals`/`hashCode`/`toString` over all fields.

- [ ] **Step 4: Run tests**

Run: `./gradlew :deviceperf-core:testAndroidHostTest :deviceperf-core:iosSimulatorArm64Test`
Expected: PASS

- [ ] **Step 5: Commit**: `git commit -m "Add the tiering model and the default rule-based policy"`

---

### Task 2: Golden device table

**Files:**
- Test: `deviceperf-core/src/commonTest/kotlin/dev/lowtide/deviceperf/GoldenDevicesTest.kt`

**Interfaces:**
- Consumes: `DefaultTierPolicy`, `TierConfig()`, `DeviceSignals` (Task 1).

- [ ] **Step 1: Write the table and the test**

One `private class Case(name, platform, ramGiB: Double, cores: Int?, maxFreqKhz: Long?, soc: String?, lowRam: Boolean, mpc: Int, expected: DeviceTier)` per row. Above each row, put a one-line comment naming the public spec source (GSMArena page, vendor spec sheet, or the Qualcomm/MediaTek product page for the frequency). Use **reported** RAM, so a nominal 8 GB phone is about 7.3–7.5 GiB. Use the fastest core's max frequency in kHz. Use `mpc = 0` unless the device is known to declare one.

The test asserts that every row's `DefaultTierPolicy.decide(...).tier == expected`, and on failure reports all mismatching rows, not just the first.

Required rows with expected tiers (fill in specs from sources). Add more until the table has **at least 40 rows**, covering Samsung, Xiaomi/Redmi/Poco, Oppo, Vivo, Realme, Pixel and iPhone, from 2018 to 2026:
- Low: Galaxy A05 4 GB (Helio G85); Redmi A3 3 GB; Galaxy A15 4 GB (Helio G99); Oppo A18 4 GB; Galaxy A10 2 GB; an Android Go device 1 GB with `lowRam = true`; Galaxy Tab A9 4 GB; iPhone 8 (2 GB); iPhone X (3 GB); iPhone XR (3 GB); iPad 9th gen (3 GB).
- Mid: Galaxy A15 8 GB (G99, 2.2 GHz); Redmi Note 13 4G 8 GB (Snapdragon 685); Galaxy A35 8 GB (Exynos 1380); Galaxy A55 8 GB (Exynos 1480, 2.75 GHz); Pixel 6a 6 GB; iPhone XS (4 GB); iPhone 11 (4 GB); iPhone SE 3rd gen (4 GB); iPhone 13 (4 GB).
- High: Pixel 7 8 GB (Tensor G2); Pixel 8a 8 GB (Tensor G3); Poco X6 Pro 8 GB (Dimensity 8300); Galaxy S21 8 GB (Exynos 2100); Galaxy S24 8 GB; Pixel 9 12 GB; iPhone 13 Pro (6 GB); iPhone 14 (6 GB); iPhone 15 Pro (8 GB); iPhone 16 (8 GB).

If a sourced row disagrees with its expected tier under the default thresholds, **do not change thresholds or the expected tier**. Leave the row failing and report it, because changing thresholds is a decision for the user.

- [ ] **Step 2: Run**

Run: `./gradlew :deviceperf-core:testAndroidHostTest`
Expected: PASS, or a list of disagreeing rows to bring back to the user.

- [ ] **Step 3: Commit**: `git commit -m "Pin tiering to a table of real devices"`

---

### Task 3: Classifier engine (memoization, async MPC, persistence)

**Files:**
- Modify: `deviceperf-core/src/commonMain/kotlin/dev/lowtide/deviceperf/DeviceClassifier.kt`
- Create: `deviceperf-core/src/commonMain/kotlin/dev/lowtide/deviceperf/MediaPerformanceClassSource.kt`
- Create: `deviceperf-core/src/commonMain/kotlin/dev/lowtide/deviceperf/DevicePerformance.kt` (empty `public object DevicePerformance`; platform factories are extensions on it)
- Create: `deviceperf-core/src/commonMain/kotlin/dev/lowtide/deviceperf/internal/DefaultDeviceClassifier.kt` (`SignalReader`, `MpcStore`, `DefaultDeviceClassifier`)
- Modify: `sample/shared/src/commonMain/kotlin/dev/lowtide/deviceperf/sample/PlaceholderDeviceClassifier.kt` (implement the new members with a fixed fake profile so the build stays green; Task 7 deletes it)
- Test: `deviceperf-core/src/commonTest/kotlin/dev/lowtide/deviceperf/DefaultDeviceClassifierTest.kt`

**Interfaces:**
- Consumes: Task 1 types.
- Produces (public):
  - `interface DeviceClassifier { suspend fun classify(): DeviceTier; suspend fun profile(): DeviceProfile; fun profileNow(): DeviceProfile }`
  - `fun interface MediaPerformanceClassSource { suspend fun mediaPerformanceClass(): Int? }`
  - `object DevicePerformance`
- Produces (internal):
  - `fun interface SignalReader { fun read(): DeviceSignals }`
  - `interface MpcStore { fun get(buildKey: String): Int?; fun put(buildKey: String, mpc: Int) }`, plus `object NoMpcStore : MpcStore`
  - `class DefaultDeviceClassifier(reader: SignalReader, config: TierConfig, mpcSource: MediaPerformanceClassSource?, store: MpcStore, buildKey: String, scope: CoroutineScope) : DeviceClassifier`

Behaviour (spec §7):
- `profileNow()`: return the memo if set. Otherwise read signals and merge MPC as `max(signals.mediaPerformanceClass ?: 0, store.get(buildKey) ?: 0)`. Decide with `config.policy`, then CAS the memo so the first writer wins, and return the memo. If `mpcSource != null` and `store.get(buildKey) == null`, launch once in `scope` to fetch it and `store.put` a non-null result.
- `profile()`: return the memo if set. Otherwise fetch `withTimeoutOrNull(config.asyncTimeout) { runCatching { mpcSource?.mediaPerformanceClass() }.getOrNull() }`, store a non-null result, then compute as in `profileNow()` with that MPC merged in. CAS, return the memo.
- `classify() = profile().tier`.
- The memo uses `kotlin.concurrent.atomics.AtomicReference` (`@OptIn(ExperimentalAtomicApi::class)`, internal only).
- Catch exceptions from `reader.read()` and the store, and fall back to a minimal `DeviceSignals` (all nulls, `deviceModel = "unknown"`), which gives `Mid` / `"no-signals"`.

- [ ] **Step 1: Write failing tests** (fakes for reader, store, source; `runTest` with a `TestScope`)
  - `profileNow_isMemoized`: two calls return the same instance, and the reader is called once.
  - `concurrentFirstCalls_returnSameProfile`: 50 coroutines on `Dispatchers.Default` calling `profileNow()` all get the identical instance.
  - `storedMpc_isUsed`: store has 34 for the key, reader says 0 MPC with 5.5 GiB, so `High` with reason `MediaPerformanceClass(34)`.
  - `profile_waitsForSource`: source returns 33, so `High` and the store now holds 33.
  - `profile_sourceTimesOut_usesStaticSignals`: source `delay(10.seconds)`, `asyncTimeout = 100.milliseconds`, result from static signals (virtual time).
  - `profile_sourceThrows_isIgnored`: source throws, result from static signals, nothing stored.
  - `lateSourceResult_doesNotChangeCurrentProfile_butIsStored`: `profileNow()` returns `Mid`, the source later returns 34, `profileNow()` still returns the same `Mid` instance, and the store holds 34.
  - `readerThrows_givesMidNoSignals`.
- [ ] **Step 2: Run, expect failure**: `./gradlew :deviceperf-core:testAndroidHostTest`
- [ ] **Step 3: Implement** as specified above, and update `PlaceholderDeviceClassifier`.
- [ ] **Step 4: Run**: `./gradlew :deviceperf-core:testAndroidHostTest :deviceperf-core:iosSimulatorArm64Test :sample:shared:compileKotlinIosSimulatorArm64`. Expected: PASS.
- [ ] **Step 5: Commit**: `git commit -m "Add the memoizing classifier engine with an async MPC source"`

---

### Task 4: Android signal reader + factory

**Files:**
- Create: `deviceperf-core/src/androidMain/kotlin/dev/lowtide/deviceperf/internal/AndroidSignalReader.kt`
- Create: `deviceperf-core/src/androidMain/kotlin/dev/lowtide/deviceperf/internal/CpuFreq.kt` (pure parsing, host-testable)
- Create: `deviceperf-core/src/androidMain/kotlin/dev/lowtide/deviceperf/internal/SharedPrefsMpcStore.kt`
- Create: `deviceperf-core/src/androidMain/kotlin/dev/lowtide/deviceperf/DevicePerformanceAndroid.kt`
- Delete: `deviceperf-core/src/androidMain/kotlin/dev/lowtide/deviceperf/.gitkeep`
- Test: `deviceperf-core/src/androidHostTest/kotlin/dev/lowtide/deviceperf/internal/CpuFreqTest.kt`

**Interfaces:**
- Consumes: `SignalReader`, `MpcStore`, `DefaultDeviceClassifier`, `DevicePerformance`, `TierConfig`, `MediaPerformanceClassSource` (Tasks 1, 3).
- Produces (public): `fun DevicePerformance.create(context: Context, config: TierConfig = TierConfig(), mpcSource: MediaPerformanceClassSource? = null): DeviceClassifier`
- Produces (internal): `fun maxCpuFreqKhz(cpuCount: Int, readFile: (String) -> String?): Long?`, which reads `/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq` for `i in 0 until cpuCount` and returns the max of the parseable values, or `null` if none parse.

Signal sources: `ActivityManager.MemoryInfo.totalMem`; `ActivityManager.isLowRamDevice`; `Runtime.availableProcessors()`; `Build.VERSION.MEDIA_PERFORMANCE_CLASS` on API 31+ (else 0); `Build.SOC_MODEL` on API 31+ (else null; treat `"unknown"` as null); `Build.MODEL`; `Build.MANUFACTURER`; `Build.VERSION.RELEASE`. Build key is `Build.FINGERPRINT`. The store is `SharedPreferences` named `dev.lowtide.deviceperf`, using key `mpc:<fingerprint>`, keeping only the current fingerprint's entry. Use `context.applicationContext`. The scope is `CoroutineScope(SupervisorJob() + Dispatchers.IO)`.

- [ ] **Step 1: Failing tests** in `CpuFreqTest`:
  - `maxFreq_takesFastestCore`: files `["1800000", "1800000", "2841600", "2400000"]` give `2841600`.
  - `maxFreq_ignoresUnreadableCores`: `[null, "2000000", "garbage", null]` give `2000000`.
  - `maxFreq_allUnreadable_isNull`.
  - `maxFreq_trimsWhitespace`: `"2803200\n"` gives `2803200`.
- [ ] **Step 2: Run, expect failure**: `./gradlew :deviceperf-core:testAndroidHostTest`
- [ ] **Step 3: Implement** the reader, store, and factory.
- [ ] **Step 4: Run**: `./gradlew :deviceperf-core:testAndroidHostTest`. Expected: PASS.
- [ ] **Step 5: Commit**: `git commit -m "Read Android device signals"`

---

### Task 5: iOS signal reader + factory

**Files:**
- Create: `deviceperf-core/src/iosMain/kotlin/dev/lowtide/deviceperf/internal/IosSignalReader.kt`
- Create: `deviceperf-core/src/iosMain/kotlin/dev/lowtide/deviceperf/DevicePerformanceIos.kt`
- Delete: `deviceperf-core/src/iosMain/kotlin/dev/lowtide/deviceperf/.gitkeep`
- Test: `deviceperf-core/src/iosTest/kotlin/dev/lowtide/deviceperf/internal/IosSignalReaderTest.kt`

**Interfaces:**
- Consumes: `SignalReader`, `NoMpcStore`, `DefaultDeviceClassifier`, `DevicePerformance`, `TierConfig` (Tasks 1, 3).
- Produces (public): `fun DevicePerformance.create(config: TierConfig = TierConfig()): DeviceClassifier`, with no MPC source, `NoMpcStore`, and build key `""`.
- Produces (internal): `fun resolveModel(hwMachine: String?, simulatorModel: String?): String`, which returns `simulatorModel` when it is non-blank, else `hwMachine`, else `"unknown"`.

Signal sources: `NSProcessInfo.processInfo.physicalMemory`, `activeProcessorCount`, `sysctlbyname("hw.machine")` via `platform.posix` (cinterop `memScoped`), `environment["SIMULATOR_MODEL_IDENTIFIER"]`, `UIDevice.currentDevice.systemVersion`. Manufacturer is `"Apple"`. `maxCpuFreqKhz`, `isLowRamDevice`, `mediaPerformanceClass` and `socModel` are `null`.

- [ ] **Step 1: Failing tests**:
  - `simulator_readsModelFromEnvironment`: `resolveModel("arm64", "iPhone15,2") == "iPhone15,2"`.
  - `device_usesHwMachine`: `resolveModel("iPhone14,2", null) == "iPhone14,2"`.
  - `nothing_isUnknown`: `resolveModel(null, "") == "unknown"`.
  - `reader_readsRealValues`: `IosSignalReader().read()` has `totalRamBytes > 0`, `cpuCores > 0`, a non-blank `deviceModel`, and `platform == Ios`.
- [ ] **Step 2: Run, expect failure**: `./gradlew :deviceperf-core:iosSimulatorArm64Test`
- [ ] **Step 3: Implement**.
- [ ] **Step 4: Run**: `./gradlew :deviceperf-core:iosSimulatorArm64Test`. Expected: PASS.
- [ ] **Step 5: Commit**: `git commit -m "Read iOS device signals"`

---

### Task 6: `deviceperf-play-services` module

**Files:**
- Create: `deviceperf-play-services/build.gradle.kts` (KMP + `androidMultiplatformLibrary`, **android target only**, `explicitApi()`, `maven-publish`, namespace `dev.lowtide.deviceperf.playservices`)
- Create: `deviceperf-play-services/src/androidMain/kotlin/dev/lowtide/deviceperf/playservices/PlayServicesMpcSource.kt`
- Modify: `settings.gradle.kts` (add `include(":deviceperf-play-services")` after `:deviceperf-core`)
- Modify: `gradle/libs.versions.toml` (add `playServicesDevicePerformance = "16.1.0"`, library `play-services-deviceperformance`, library `kotlinx-coroutines-play-services` on the `coroutines` version)
- Modify: `.github/workflows/publish.yml` (add `:deviceperf-play-services:publishAllPublicationsToGitHubPackagesRepository` to the publish command)

**Interfaces:**
- Consumes: `MediaPerformanceClassSource` (Task 3).
- Produces (public): `class PlayServicesMpcSource(context: Context) : MediaPerformanceClassSource`. It calls `com.google.android.gms.deviceperformance.DevicePerformance.getClient(context.applicationContext).mediaPerformanceClass().await()`, which needs an import alias because the core has its own `DevicePerformance`. It returns `null` on any exception.

- [ ] **Step 1: Implement** the module (no unit test: the class is a thin GMS call; Task 7 exercises it in the sample).
- [ ] **Step 2: Run**: `./gradlew :deviceperf-play-services:assemble :deviceperf-play-services:publishToMavenLocal`. Expected: BUILD SUCCESSFUL, artifact `dev.lowtide.deviceperf:deviceperf-play-services:0.1.0`.
- [ ] **Step 3: Commit**: `git commit -m "Add the optional Play services MPC source"`

---

### Task 7: Sample uses the real classifier; docs

**Files:**
- Delete: `sample/shared/src/commonMain/kotlin/dev/lowtide/deviceperf/sample/PlaceholderDeviceClassifier.kt`
- Modify: `sample/shared/src/commonMain/kotlin/dev/lowtide/deviceperf/sample/SampleApp.kt`: `SampleApp(classifier: DeviceClassifier)` with no default. Show tier, `reason`, and every `DeviceSignals` field (RAM as GiB with 2 decimals and the RAM class).
- Modify: `sample/shared/src/iosMain/.../MainViewController.kt`: `SampleApp(DevicePerformance.create())` held in a top-level `lazy`.
- Modify: `sample/androidApp/build.gradle.kts`: add `implementation(project(":deviceperf-play-services"))`.
- Modify: `sample/androidApp/.../MainActivity.kt`, or add an `Application`: create the classifier once with `mpcSource = PlayServicesMpcSource(this)`.
- Modify: `README.md`, `CLAUDE.md`: drop "skeleton"; add a usage snippet for Android, iOS and the optional play-services module, plus a note that the thresholds and overrides are tunable.

- [ ] **Step 1: Implement**.
- [ ] **Step 2: Run the full gate once**: `./gradlew build` and `xcodebuild -project sample/iosApp/iosApp.xcodeproj -scheme iosApp -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build`. Expected: BUILD SUCCESSFUL / BUILD SUCCEEDED.
- [ ] **Step 3: On-device check (this task only, now that real logic exists)**: install on `emulator-5554` only. The screen should show RAM, cores, CPU frequency and a tier consistent with them.
- [ ] **Step 4: Commit**: `git commit -m "Sample shows the real tier and its signals; document usage"`
