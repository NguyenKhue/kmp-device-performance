package dev.lowtide.deviceperf

import dev.lowtide.deviceperf.internal.DefaultDeviceClassifier
import dev.lowtide.deviceperf.internal.MpcStore
import dev.lowtide.deviceperf.internal.SignalReader
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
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
import kotlin.time.Duration.Companion.milliseconds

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

private fun newClassifier(
    scope: CoroutineScope,
    reader: SignalReader = FakeSignalReader { androidSignals() },
    mpcSource: MediaPerformanceClassSource? = null,
    store: MpcStore = FakeMpcStore(),
    config: TierConfig = TierConfig(),
): DefaultDeviceClassifier = DefaultDeviceClassifier(
    reader = reader,
    config = config,
    mpcSource = mpcSource,
    store = store,
    buildKey = BUILD_KEY,
    scope = scope,
    platform = Platform.Android,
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
        val classifier = newClassifier(scope = this, reader = reader, store = store)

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
}
