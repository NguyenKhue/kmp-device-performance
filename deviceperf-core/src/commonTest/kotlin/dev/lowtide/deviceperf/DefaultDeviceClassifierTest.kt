package dev.lowtide.deviceperf

import dev.lowtide.deviceperf.internal.ConditionsReader
import dev.lowtide.deviceperf.internal.DefaultDeviceClassifier
import dev.lowtide.deviceperf.internal.MpcStore
import dev.lowtide.deviceperf.internal.SignalReader
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

private const val BUILD_KEY = "build-42"

/**
 * A mid-range device: 6 GB of reported RAM (class 6), 8 cores, 2.8 GHz — below both High
 * thresholds (8 GB, 2.84 GHz), so its own signals rate it Mid and any High in a test comes from
 * the media performance class. `gib` is the shared test helper from RamClassTest.
 */
private fun androidSignals(
    totalRamBytes: Long? = gib(5.5),
    cpuCores: Int? = 8,
    maxCpuFreqKhz: Long? = 2_800_000,
    isLowRamDevice: Boolean? = false,
    mediaPerformanceClass: Int? = 0,
    socModel: String? = null,
    deviceModel: String = "Test Device",
): DeviceSignals = DeviceSignals(
    platform = Platform.Android,
    totalRamBytes = totalRamBytes,
    cpuCores = cpuCores,
    maxCpuFreqKhz = maxCpuFreqKhz,
    isLowRamDevice = isLowRamDevice,
    mediaPerformanceClass = mediaPerformanceClass,
    socModel = socModel,
    deviceModel = deviceModel,
    manufacturer = "Test",
    osVersion = "16",
)

/** A Snapdragon 8 Gen 3 phone: awake, and with its six big cores offline. */
private val AWAKE = androidDevice("1xX4@3.3+5xA720@3.15+2xA520@2.27", ramGiB = 11.1)
private val PARKED = androidDevice("2xA520@2.27", ramGiB = 11.1, parked = 6)

private class FakeSignalReader(private val signals: () -> DeviceSignals) : SignalReader {
    var calls: Int = 0
        private set

    override fun read(): DeviceSignals {
        calls++
        return signals()
    }
}

private class FakeMpcStore(initial: Map<String, Int> = emptyMap()) : MpcStore {
    private val values: MutableMap<String, Int> = initial.toMutableMap()

    override fun get(buildKey: String): Int? = values[buildKey]

    override fun put(buildKey: String, mpc: Int) {
        values[buildKey] = mpc
    }
}

private class CountingMpcStore(initial: Map<String, Int> = emptyMap()) : MpcStore {
    private val values: MutableMap<String, Int> = initial.toMutableMap()
    var puts: Int = 0
        private set

    override fun get(buildKey: String): Int? = values[buildKey]

    override fun put(buildKey: String, mpc: Int) {
        puts++
        values[buildKey] = mpc
    }
}

private class ThrowingMpcStore : MpcStore {
    override fun get(buildKey: String): Int? = throw IllegalStateException("store unavailable")

    override fun put(buildKey: String, mpc: Int): Unit = throw IllegalStateException("unavailable")
}

private class FakeMpcSource(
    private val answer: Int?,
    private val delayMillis: Long = 0,
    private val failure: Throwable? = null,
) : MediaPerformanceClassSource {
    var calls: Int = 0
        private set

    override suspend fun mediaPerformanceClass(): Int? {
        calls++
        if (delayMillis > 0) delay(delayMillis)
        failure?.let { throw it }
        return answer
    }
}

/** A source whose answer only exists once the test completes it; counts how often it is asked. */
private class AwaitingMpcSource(private val answer: CompletableDeferred<Int?>) :
    MediaPerformanceClassSource {
    var calls: Int = 0
        private set

    override suspend fun mediaPerformanceClass(): Int? {
        calls++
        return answer.await()
    }
}

/**
 * Counts how often the classifier hands work to the read dispatcher, so a test can prove that
 * `profile()` really read off the calling context. Everything is delegated, so the test scheduler
 * still owns the work and virtual time keeps working.
 */
private class CountingDispatcher(
    private val delegate: CoroutineDispatcher,
) : CoroutineDispatcher() {
    var dispatches: Int = 0
        private set

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        dispatches++
        delegate.dispatch(context, block)
    }

    override fun isDispatchNeeded(context: CoroutineContext): Boolean =
        delegate.isDispatchNeeded(context)
}

/**
 * The dispatcher the classifier reads on. The test's own dispatcher keeps `withContext` inside
 * `profile()` on the test scheduler, so virtual time (and the fetch timeout) still works.
 */
private fun readDispatcherOf(scope: CoroutineScope): CoroutineDispatcher =
    scope.coroutineContext[ContinuationInterceptor] as? CoroutineDispatcher ?: Dispatchers.Default

private fun newClassifier(
    scope: CoroutineScope,
    reader: SignalReader = FakeSignalReader { androidSignals() },
    mpcSource: MediaPerformanceClassSource? = null,
    store: MpcStore = FakeMpcStore(),
    config: TierConfig = TierConfig(),
    readDispatcher: CoroutineDispatcher = readDispatcherOf(scope),
    timeSource: TimeSource = TimeSource.Monotonic,
): DefaultDeviceClassifier = DefaultDeviceClassifier(
    reader = reader,
    config = config,
    mpcSource = mpcSource,
    store = store,
    buildKey = BUILD_KEY,
    scope = lazyOf(scope),
    platform = Platform.Android,
    readDispatcher = readDispatcher,
    timeSource = timeSource,
)

@OptIn(ExperimentalCoroutinesApi::class) // advanceUntilIdle, runCurrent
class DefaultDeviceClassifierTest {
    @Test
    fun profileNow_isMemoized() = runTest(StandardTestDispatcher()) {
        val reader = FakeSignalReader { androidSignals() }
        val classifier = newClassifier(scope = this, reader = reader)

        val first = classifier.profileNow()
        val second = classifier.profileNow()

        assertSame(first, second)
        assertEquals(1, reader.calls)
    }

    @Test
    fun concurrentFirstCalls_returnSameProfile() = runTest(StandardTestDispatcher()) {
        val reader = FakeSignalReader { androidSignals() }
        val classifier = newClassifier(scope = this, reader = reader)

        val profiles = withContext(Dispatchers.Default) {
            List(50) { async { classifier.profileNow() } }.awaitAll()
        }

        val first = profiles.first()
        assertEquals(50, profiles.size)
        assertTrue(profiles.all { it === first }, "every concurrent caller must share one profile")
    }

    @Test
    fun storedMpc_isUsed() = runTest(StandardTestDispatcher()) {
        val store = FakeMpcStore(mapOf(BUILD_KEY to 34))
        val reader = FakeSignalReader { androidSignals(mediaPerformanceClass = 0) }
        val classifier = newClassifier(scope = this, reader = reader, mpcSource = FakeMpcSource(null), store = store)

        val profile = classifier.profileNow()

        assertEquals(DeviceTier.High, profile.tier)
        assertEquals(TierReason.MediaPerformanceClass(34), profile.reason)
    }

    @Test
    fun profile_withStoredMpc_doesNotCallSource() = runTest(StandardTestDispatcher()) {
        val store = FakeMpcStore(mapOf(BUILD_KEY to 34))
        val source = FakeMpcSource(answer = 33)
        val classifier = newClassifier(scope = this, mpcSource = source, store = store)

        val profile = classifier.profile()

        assertEquals(DeviceTier.High, profile.tier)
        assertEquals(TierReason.MediaPerformanceClass(34), profile.reason)
        assertEquals(0, source.calls)
    }

    @Test
    fun profileNow_withStoredMpc_doesNotCallSource() = runTest(StandardTestDispatcher()) {
        val store = FakeMpcStore(mapOf(BUILD_KEY to 34))
        val source = FakeMpcSource(answer = 33)
        val classifier = newClassifier(scope = this, mpcSource = source, store = store)

        val profile = classifier.profileNow()
        advanceUntilIdle()

        assertEquals(DeviceTier.High, profile.tier)
        assertEquals(TierReason.MediaPerformanceClass(34), profile.reason)
        assertEquals(0, source.calls)
    }

    @Test
    fun profile_waitsForSource() = runTest(StandardTestDispatcher()) {
        val store = FakeMpcStore()
        val source = FakeMpcSource(answer = 33)
        val classifier = newClassifier(scope = this, mpcSource = source, store = store)

        val profile = classifier.profile()

        assertEquals(DeviceTier.High, profile.tier)
        assertEquals(TierReason.MediaPerformanceClass(33), profile.reason)
        assertEquals(33, store.get(BUILD_KEY))
        assertEquals(1, source.calls)
    }

    @Test
    fun profile_sourceTimesOut_usesStaticSignals() = runTest(StandardTestDispatcher()) {
        val store = FakeMpcStore()
        val source = FakeMpcSource(answer = 33, delayMillis = 10_000)
        val classifier = newClassifier(
            scope = this,
            mpcSource = source,
            store = store,
            config = TierConfig(asyncTimeout = 100.milliseconds),
        )

        val profile = classifier.profile()

        assertEquals(DeviceTier.Mid, profile.tier)
        assertEquals(TierReason.Heuristic(ramClassGb = 6, limitedBy = "ram"), profile.reason)
        assertEquals(1, source.calls)
        // The wait stopped, the fetch did not: nothing is stored yet, the answer is still coming.
        assertNull(store.get(BUILD_KEY))
        advanceUntilIdle()
    }

    @Test
    fun profile_timeout_lateAnswerIsStillStored() = runTest(StandardTestDispatcher()) {
        val store = FakeMpcStore()
        val source = FakeMpcSource(answer = 34, delayMillis = 10_000)
        val classifier = newClassifier(
            scope = this,
            mpcSource = source,
            store = store,
            config = TierConfig(asyncTimeout = 100.milliseconds),
        )

        val profile = classifier.profile()
        assertEquals(DeviceTier.Mid, profile.tier)

        advanceUntilIdle()

        assertEquals(34, store.get(BUILD_KEY))
        assertEquals(1, source.calls)
    }

    @Test
    fun profile_sourceThrows_isIgnored() = runTest(StandardTestDispatcher()) {
        val store = FakeMpcStore()
        val source = FakeMpcSource(answer = 33, failure = IllegalStateException("no class"))
        val classifier = newClassifier(scope = this, mpcSource = source, store = store)

        val profile = classifier.profile()

        assertEquals(DeviceTier.Mid, profile.tier)
        assertEquals(TierReason.Heuristic(ramClassGb = 6, limitedBy = "ram"), profile.reason)
        assertNull(store.get(BUILD_KEY))
    }

    @Test
    fun profile_sourceThrowsCancellation_isIgnored() = runTest(StandardTestDispatcher()) {
        val store = FakeMpcStore()
        val source = FakeMpcSource(
            answer = 34,
            failure = CancellationException("task cancelled"),
        )
        val classifier = newClassifier(scope = this, mpcSource = source, store = store)

        val profile = classifier.profile()

        assertEquals(DeviceTier.Mid, profile.tier)
        assertEquals(TierReason.Heuristic(ramClassGb = 6, limitedBy = "ram"), profile.reason)
        assertNull(store.get(BUILD_KEY))
    }

    @Test
    fun profileWaitingOnSource_andProfileNow_returnSameProfile() =
        runTest(StandardTestDispatcher()) {
            val store = FakeMpcStore()
            val lateAnswer = CompletableDeferred<Int?>()
            val source = AwaitingMpcSource(lateAnswer)
            val classifier = newClassifier(scope = this, mpcSource = source, store = store)

            val waiting = async { classifier.profile() }
            runCurrent()
            val now = classifier.profileNow()
            lateAnswer.complete(34)
            val joined = waiting.await()
            advanceUntilIdle()

            assertSame(now, joined)
            assertEquals(34, store.get(BUILD_KEY))
            assertEquals(1, source.calls)
        }

    @Test
    fun lateSourceResult_doesNotChangeCurrentProfile_butIsStored() = runTest(
        StandardTestDispatcher(),
    ) {
        val store = FakeMpcStore()
        val lateAnswer = CompletableDeferred<Int?>()
        val source = AwaitingMpcSource(lateAnswer)
        val classifier = newClassifier(scope = this, mpcSource = source, store = store)

        val first = classifier.profileNow()
        assertEquals(DeviceTier.Mid, first.tier)
        assertNull(store.get(BUILD_KEY))

        lateAnswer.complete(34)
        advanceUntilIdle()
        assertEquals(34, store.get(BUILD_KEY))

        val again = classifier.profileNow()
        assertSame(first, again)
        assertEquals(DeviceTier.Mid, again.tier)
    }

    @Test
    fun throwingStore_stillReturnsProfiles() = runTest(StandardTestDispatcher()) {
        val store = ThrowingMpcStore()
        val nowClassifier = newClassifier(
            scope = this,
            mpcSource = FakeMpcSource(34),
            store = store,
        )
        val profileClassifier = newClassifier(
            scope = this,
            mpcSource = FakeMpcSource(34),
            store = store,
        )

        val now = nowClassifier.profileNow()
        val full = profileClassifier.profile()
        advanceUntilIdle()

        assertEquals(DeviceTier.Mid, now.tier)
        assertEquals(DeviceTier.High, full.tier)
    }

    @Test
    fun readerThrows_givesMidNoSignals() = runTest(StandardTestDispatcher()) {
        val reader = FakeSignalReader { throw IllegalStateException("no access") }
        val classifier = newClassifier(scope = this, reader = reader)

        val profile = classifier.profileNow()

        assertEquals(DeviceTier.Mid, profile.tier)
        assertEquals(
            TierReason.Heuristic(ramClassGb = null, limitedBy = "no-signals"),
            profile.reason,
        )
    }

    @Test
    fun profile_readsSignalsOnReadDispatcher() = runTest(StandardTestDispatcher()) {
        val readDispatcher = CountingDispatcher(StandardTestDispatcher(testScheduler, "read"))
        var dispatchesAtRead = 0
        val reader = FakeSignalReader {
            dispatchesAtRead = readDispatcher.dispatches
            androidSignals()
        }
        val classifier = newClassifier(
            scope = this,
            reader = reader,
            readDispatcher = readDispatcher,
        )

        val profile = classifier.profile()

        assertTrue(readDispatcher.dispatches > 0, "profile() must dispatch its read")
        assertTrue(dispatchesAtRead > 0, "the reader must run on the read dispatcher")
        assertEquals(1, reader.calls)
        assertEquals(DeviceTier.Mid, profile.tier)
        assertEquals(TierReason.Heuristic(ramClassGb = 6, limitedBy = "ram"), profile.reason)
    }

    @Test
    fun throwingPolicy_fallsBackToDefaultRules() = runTest(StandardTestDispatcher()) {
        val failingPolicy = TierPolicy { _, _ -> throw IllegalStateException("bad policy") }
        val classifier = newClassifier(
            scope = this,
            config = TierConfig(policy = failingPolicy),
        )

        val profile = classifier.profileNow()

        assertEquals(DeviceTier.Mid, profile.tier)
        assertEquals(TierReason.Heuristic(ramClassGb = 6, limitedBy = "ram"), profile.reason)
    }

    @Test
    fun profile_buildMpcPositive_doesNotWaitForSource() = runTest(StandardTestDispatcher()) {
        val store = FakeMpcStore()
        val neverAnswered = CompletableDeferred<Int?>()
        val source = AwaitingMpcSource(neverAnswered)
        val reader = FakeSignalReader { androidSignals(mediaPerformanceClass = 33) }
        // A scope of its own, so a fetch that never answers does not keep the test scope alive.
        val fetchScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val classifier = newClassifier(
            scope = fetchScope,
            reader = reader,
            mpcSource = source,
            store = store,
            readDispatcher = StandardTestDispatcher(testScheduler),
        )

        val profile = classifier.profile()

        // The build's own class already decides the tier, so nobody waits for the source: no
        // virtual time has passed, and the source has not been given the chance to answer.
        assertEquals(DeviceTier.High, profile.tier)
        assertEquals(TierReason.MediaPerformanceClass(33), profile.reason)
        assertEquals(0L, testScheduler.currentTime)

        // The fetch still started all the same, so its answer is cached for the next launch.
        neverAnswered.complete(33)
        advanceUntilIdle()
        assertEquals(33, store.get(BUILD_KEY))
        assertEquals(1, source.calls)
    }

    @Test
    fun profile_zeroTimeout_stillFetchesAndStoresForNextLaunch() = runTest(StandardTestDispatcher()) {
        val store = FakeMpcStore()
        val source = FakeMpcSource(answer = 33)
        val classifier = newClassifier(
            scope = this,
            mpcSource = source,
            store = store,
            config = TierConfig(asyncTimeout = Duration.ZERO),
        )

        val profile = classifier.profile()
        advanceUntilIdle()

        // Nobody waited, so this launch decides without the class...
        assertEquals(TierReason.Heuristic(ramClassGb = 6, limitedBy = "ram"), profile.reason)
        // ...but the fetch still ran, so the next launch has it.
        assertEquals(1, source.calls)
        assertEquals(33, store.get(BUILD_KEY))
    }

    @Test
    fun profile_storedNoClass_answersAtOnce_andAsksAgainInBackground() =
        runTest(StandardTestDispatcher()) {
            val store = FakeMpcStore(mapOf(BUILD_KEY to 0))
            val answer = CompletableDeferred<Int?>()
            val source = AwaitingMpcSource(answer)
            val fetchScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val classifier = newClassifier(
                scope = fetchScope,
                mpcSource = source,
                store = store,
                readDispatcher = StandardTestDispatcher(testScheduler),
            )

            val profile = classifier.profile()

            // The stored "no class" answers this launch without waiting...
            assertEquals(TierReason.Heuristic(ramClassGb = 6, limitedBy = "ram"), profile.reason)
            assertEquals(0L, testScheduler.currentTime)

            // ...and a class the source has gained since (a Play services update) reaches the
            // store for the next launch.
            answer.complete(31)
            advanceUntilIdle()
            assertEquals(1, source.calls)
            assertEquals(31, store.get(BUILD_KEY))
        }

    @Test
    fun profileNow_storedNoClass_doesNotAskAgain() = runTest(StandardTestDispatcher()) {
        val store = FakeMpcStore(mapOf(BUILD_KEY to 0))
        val source = FakeMpcSource(answer = 31)
        // The scope is never built: profileNow() must not start the coroutine machinery for a
        // stored "no class" (it is often called on the main thread at startup).
        val classifier = DefaultDeviceClassifier(
            reader = FakeSignalReader { androidSignals() },
            config = TierConfig(),
            mpcSource = source,
            store = store,
            buildKey = BUILD_KEY,
            scope = lazy { error("profileNow() built the fetch scope") },
            platform = Platform.Android,
            readDispatcher = StandardTestDispatcher(testScheduler),
        )

        val profile = classifier.profileNow()
        advanceUntilIdle()

        assertEquals(TierReason.Heuristic(ramClassGb = 6, limitedBy = "ram"), profile.reason)
        assertEquals(0, source.calls)
        assertEquals(0, store.get(BUILD_KEY))
    }

    @Test
    fun profileNow_storedNoClass_laterProfileAsksAgainOnce() = runTest(StandardTestDispatcher()) {
        val store = FakeMpcStore(mapOf(BUILD_KEY to 0))
        val source = FakeMpcSource(answer = 31)
        var scopeBuilt = false
        val classifier = DefaultDeviceClassifier(
            reader = FakeSignalReader { androidSignals() },
            config = TierConfig(),
            mpcSource = source,
            store = store,
            buildKey = BUILD_KEY,
            scope = lazy { scopeBuilt = true; this },
            platform = Platform.Android,
            readDispatcher = StandardTestDispatcher(testScheduler),
        )

        val now = classifier.profileNow()
        advanceUntilIdle()
        assertTrue(!scopeBuilt, "profileNow() must leave the re-ask to profile()")

        val later = classifier.profile()
        classifier.profile()
        advanceUntilIdle()

        // Same memo for this launch, but the re-ask ran once and reached the store.
        assertSame(now, later)
        assertEquals(1, source.calls)
        assertEquals(31, store.get(BUILD_KEY))
    }

    @Test
    fun sameAnswerAsStored_isNotWrittenAgain() = runTest(StandardTestDispatcher()) {
        val store = CountingMpcStore(mapOf(BUILD_KEY to 0))
        val source = FakeMpcSource(answer = 0)
        val classifier = newClassifier(scope = this, mpcSource = source, store = store)

        classifier.profile()
        advanceUntilIdle()

        assertEquals(1, source.calls)
        assertEquals(0, store.puts)
    }

    @Test
    fun customPolicy_isAskedOncePerProfile() = runTest(StandardTestDispatcher()) {
        var decisions = 0
        val countingPolicy = TierPolicy { signals, config ->
            decisions++
            DefaultTierPolicy.decide(signals, config)
        }
        val classifier = newClassifier(
            scope = this,
            mpcSource = FakeMpcSource(answer = 33),
            config = TierConfig(policy = countingPolicy),
        )

        val profile = classifier.profile()

        assertEquals(TierReason.MediaPerformanceClass(33), profile.reason)
        assertEquals(1, decisions)
    }

    @Test
    fun withoutASource_theStoreIsNeverOpened() = runTest(StandardTestDispatcher()) {
        var opened = 0
        val classifier = DefaultDeviceClassifier(
            reader = FakeSignalReader { androidSignals() },
            config = TierConfig(),
            mpcSource = null,
            store = object : MpcStore {
                override fun get(buildKey: String): Int? = null.also { opened++ }
                override fun put(buildKey: String, mpc: Int) {
                    opened++
                }
            },
            buildKey = BUILD_KEY,
            scope = lazyOf(this),
            platform = Platform.Android,
            readDispatcher = StandardTestDispatcher(testScheduler),
        )
        classifier.profileNow()
        classifier.profile()
        assertEquals(0, opened)
    }

    @Test
    fun conditionsFlow_tellsNowAndEveryChange_withoutMemory() = runTest(StandardTestDispatcher()) {
        val changes = MutableSharedFlow<Unit>(replay = 1).apply { tryEmit(Unit) }
        var now = DeviceConditions(ThermalLevel.Nominal, isPowerSaveMode = false, isLowMemory = true)
        val reader = object : ConditionsReader {
            override fun read(): DeviceConditions = now
            override fun changes(): Flow<Unit> = changes
        }
        val classifier = DefaultDeviceClassifier(
            reader = FakeSignalReader { androidSignals() },
            config = TierConfig(),
            mpcSource = null,
            store = FakeMpcStore(),
            buildKey = BUILD_KEY,
            scope = lazyOf(this),
            platform = Platform.Android,
            readDispatcher = StandardTestDispatcher(testScheduler),
            conditionsReader = reader,
        )
        val seen = mutableListOf<DeviceConditions>()
        val collecting = launch { classifier.conditionsFlow().collect { seen += it } }
        suspend fun becomes(next: DeviceConditions) {
            now = next
            changes.emit(Unit)
            runCurrent()
        }
        runCurrent()
        becomes(DeviceConditions(ThermalLevel.Serious, isPowerSaveMode = false, appMemoryRemainingBytes = 5))
        // Only memory differs: nothing this flow tells.
        becomes(DeviceConditions(ThermalLevel.Serious, isPowerSaveMode = false, appMemoryRemainingBytes = 4))
        becomes(DeviceConditions(ThermalLevel.Serious, isPowerSaveMode = true))
        assertEquals(
            listOf(
                DeviceConditions(ThermalLevel.Nominal, isPowerSaveMode = false),
                DeviceConditions(ThermalLevel.Serious, isPowerSaveMode = false),
                DeviceConditions(ThermalLevel.Serious, isPowerSaveMode = true),
            ),
            seen,
        )
        collecting.cancelAndJoin()
        assertEquals(0, changes.subscriptionCount.value)
    }

    @Test
    fun conditions_readerThrows_areUnknown_andAreNeverCached() = runTest(StandardTestDispatcher()) {
        var reads = 0
        val classifier = DefaultDeviceClassifier(
            reader = FakeSignalReader { androidSignals() },
            config = TierConfig(),
            mpcSource = null,
            store = FakeMpcStore(),
            buildKey = BUILD_KEY,
            scope = lazyOf(this),
            platform = Platform.Android,
            readDispatcher = readDispatcherOf(this),
            conditionsReader = {
                if (reads++ == 0) throw Error("no such method") else DeviceConditions(ThermalLevel.Serious)
            },
        )

        assertEquals(DeviceConditions(), classifier.conditions())
        assertEquals(DeviceConditions(ThermalLevel.Serious), classifier.conditions())
    }

    @Test
    fun parkedCores_areReadAgain_untilTheyAnswer() = runTest(StandardTestDispatcher()) {
        var device = PARKED
        val time = TestTimeSource()
        val reader = FakeSignalReader { device }
        val classifier = newClassifier(scope = this, reader = reader, timeSource = time)
        assertEquals(DeviceTier.Mid, classifier.profileNow().tier)

        device = AWAKE
        time += 1.seconds
        val whole = classifier.profileNow()
        assertEquals(DeviceTier.High, whole.tier)

        // Complete now, so it is kept for good.
        device = PARKED
        time += 60.minutes
        assertSame(whole, classifier.profileNow())
        assertSame(whole, classifier.profile())
        assertEquals(2, reader.calls)
    }

    @Test
    fun coresParkedForLong_areReadRarely_andGiveTheSameProfile() = runTest(StandardTestDispatcher()) {
        val time = TestTimeSource()
        val reader = FakeSignalReader { PARKED }
        val classifier = newClassifier(scope = this, reader = reader, timeSource = time)
        val first = classifier.profileNow()

        // A page that opens ten times within the first second reads nothing more.
        repeat(10) { assertSame(first, classifier.profileNow()) }
        assertEquals(1, reader.calls)

        // Called every second for ten minutes: after 1, 2, 4, 8, 16 and 32 seconds, then once a minute.
        repeat(600) {
            time += 1.seconds
            assertSame(first, classifier.profileNow())
        }
        assertEquals(1 + 6 + 8, reader.calls)
    }

    @Test
    fun parkedCores_profileReadsAgainOnTheReadDispatcher() = runTest(StandardTestDispatcher()) {
        var device = PARKED
        val time = TestTimeSource()
        val dispatcher = CountingDispatcher(readDispatcherOf(this))
        val classifier = newClassifier(
            scope = this,
            reader = FakeSignalReader { device },
            readDispatcher = dispatcher,
            timeSource = time,
        )
        classifier.profileNow()
        assertEquals(0, dispatcher.dispatches)

        device = AWAKE
        time += 1.seconds
        assertEquals(DeviceTier.High, classifier.profile().tier)
        assertEquals(1, dispatcher.dispatches)
    }

    @Test
    fun parkedCores_aReadingOfFewerCores_replacesNothing() = runTest(StandardTestDispatcher()) {
        // Only the fastest core is offline at first, then all the big ones.
        var device = androidDevice("5xA720@3.15+2xA520@2.27", ramGiB = 11.1, parked = 1)
        val time = TestTimeSource()
        val classifier = newClassifier(scope = this, reader = FakeSignalReader { device }, timeSource = time)
        val first = classifier.profileNow()
        assertEquals(DeviceTier.High, first.tier)

        device = PARKED
        time += 1.seconds
        assertSame(first, classifier.profileNow())
    }

    @Test
    fun parkedCores_readAgain_keepThePerformanceClass() = runTest(StandardTestDispatcher()) {
        var device = PARKED
        val time = TestTimeSource()
        val source = FakeMpcSource(answer = 34)
        val classifier = newClassifier(
            scope = this,
            reader = FakeSignalReader { device },
            mpcSource = source,
            timeSource = time,
        )
        assertEquals(TierReason.MediaPerformanceClass(34), classifier.profile().reason)

        device = AWAKE
        time += 1.seconds
        val whole = classifier.profile()
        assertEquals(TierReason.MediaPerformanceClass(34), whole.reason)
        assertEquals(AWAKE.cpuClusters, whole.signals.cpuClusters)
        assertEquals(1, source.calls)
    }

    @Test
    fun parkedCores_askTheAppsPolicyAgain_onlyOnceMoreOfThemAnswer() = runTest(StandardTestDispatcher()) {
        var device = PARKED
        var decisions = 0
        val time = TestTimeSource()
        val policy = TierPolicy { signals, config ->
            decisions++
            DefaultTierPolicy.decide(signals, config)
        }
        val classifier = newClassifier(
            scope = this,
            reader = FakeSignalReader { device },
            config = TierConfig(policy = policy),
            timeSource = time,
        )
        classifier.profileNow()
        time += 1.seconds
        classifier.profileNow()
        assertEquals(1, decisions)

        device = AWAKE
        time += 2.seconds
        assertEquals(DeviceTier.High, classifier.profileNow().tier)
        assertEquals(2, decisions)
    }
}
