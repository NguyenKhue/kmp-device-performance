package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DeviceProfile
import dev.lowtide.deviceperf.DeviceSignals
import dev.lowtide.deviceperf.DeviceTier
import dev.lowtide.deviceperf.MediaPerformanceClassSource
import dev.lowtide.deviceperf.Platform
import dev.lowtide.deviceperf.TierConfig
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** Reads one snapshot of the device's signals. */
internal fun interface SignalReader {
    fun read(): DeviceSignals
}

/**
 * Remembers the media performance class the platform reported, so an app that only ever gets a
 * late answer does not have to ask again on the next launch.
 *
 * [buildKey] identifies the OS build the value was read on (Android `Build.FINGERPRINT`), not the
 * app build: the class can change when the OS is upgraded, but not when the app is updated.
 */
internal interface MpcStore {
    fun get(buildKey: String): Int?

    fun put(buildKey: String, mpc: Int)
}

/** An [MpcStore] that remembers nothing, for platforms where nothing is persisted. */
internal object NoMpcStore : MpcStore {
    override fun get(buildKey: String): Int? = null

    override fun put(buildKey: String, mpc: Int): Unit = Unit
}

/**
 * The classifier both platform factories hand out.
 *
 * The profile is computed at most once: the first caller reads the signals, decides and stores the
 * result with a compare-and-set; later callers — including concurrent ones — get that same
 * instance back. When the media performance class is not in the signals yet, it is merged in from
 * the store or from the one shared fetch of [mpcSource].
 *
 * That fetch runs at most once per classifier, in [scope]: [profileNow] starts it and never waits
 * for it, [profile] joins it and waits for its answer at most [TierConfig.asyncTimeout]. Waiting
 * never cancels the fetch, so a late answer is stored for the next launch and never changes the
 * memo of this one.
 *
 * `reader.read()` and [store] may throw; the engine treats that as "no signals" and still answers
 * [DeviceTier.Mid]. [platform] is only used for that fallback, when nothing could be read.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class DefaultDeviceClassifier(
    private val reader: SignalReader,
    private val config: TierConfig,
    private val mpcSource: MediaPerformanceClassSource?,
    private val store: MpcStore,
    private val buildKey: String,
    private val scope: CoroutineScope,
    private val platform: Platform,
) : DeviceClassifier {

    private val memo = AtomicReference<DeviceProfile?>(null)

    /** The one slow-MPC fetch of this classifier, started by whichever caller needs it first. */
    private val sharedFetch = AtomicReference<Deferred<Int?>?>(null)

    override suspend fun classify(): DeviceTier = profile().tier

    override fun profileNow(): DeviceProfile {
        memo.load()?.let { return it }
        val stored = storedMpc()
        val profile = storeIfAbsent(compute(staticSignals(), stored))
        if (stored == null) startFetch()
        return profile
    }

    override suspend fun profile(): DeviceProfile {
        memo.load()?.let { return it }
        val stored = storedMpc()
        if (stored != null) return storeIfAbsent(compute(staticSignals(), stored))
        val fetched = if (mpcSource == null) {
            null
        } else {
            withTimeoutOrNull(config.asyncTimeout) { awaitFetch() }
        }
        return storeIfAbsent(compute(staticSignals(), fetched))
    }

    /**
     * Starts the shared fetch, or joins the one already running. The fetch lives in [scope], not
     * in the caller's coroutine: a caller that stops waiting leaves it running, and it is asked at
     * most once because only the winner of the compare-and-set starts its coroutine.
     */
    private fun startFetch(): Deferred<Int?>? {
        val source = mpcSource ?: return null
        sharedFetch.load()?.let { return it }
        val candidate = scope.async(start = CoroutineStart.LAZY) {
            val answer = callSource(source)
            if (answer != null) storeMpc(answer)
            answer
        }
        if (sharedFetch.compareAndSet(null, candidate)) {
            candidate.start()
            return candidate
        }
        // Another caller won: this one never called the source, so dropping it is free.
        candidate.cancel()
        return sharedFetch.load()
    }

    /** Waits for the shared fetch, treating a failed or abandoned fetch as "unknown". */
    private suspend fun awaitFetch(): Int? =
        try {
            startFetch()?.await()
        } catch (e: CancellationException) {
            // Only a cancellation of *this* coroutine (a timeout, a dead caller) is rethrown;
            // a fetch that was cancelled for its own reasons just answers "unknown".
            currentCoroutineContext().ensureActive()
            null
        } catch (e: Exception) {
            null
        }

    /**
     * The source's answer, or null when it failed or was cancelled on its own (Play services
     * cancels its tasks, and that must not reach the caller).
     */
    private suspend fun callSource(source: MediaPerformanceClassSource): Int? =
        try {
            source.mediaPerformanceClass()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (e: Exception) {
            null
        }

    /**
     * The first writer wins, so concurrent callers all end up with the one profile; whoever loses
     * the compare-and-set returns what the winner stored.
     */
    private fun storeIfAbsent(profile: DeviceProfile): DeviceProfile =
        if (memo.compareAndSet(null, profile)) profile else memo.load() ?: profile

    /** Merge the class into the signals, then decide. A non-positive class changes nothing. */
    private fun compute(signals: DeviceSignals, extraMpc: Int?): DeviceProfile {
        val merged = mergeMpc(signals, extraMpc)
        val decision = config.policy.decide(merged, config)
        return DeviceProfile(decision.tier, merged, decision.reason)
    }

    /**
     * `max` of what the signals already carry and what was cached or fetched. The reader's own
     * value is kept as-is when neither side has a positive class: on iOS the field is `null` to
     * mean "the platform has no such thing", and that must not turn into a `0`.
     */
    private fun mergeMpc(signals: DeviceSignals, extraMpc: Int?): DeviceSignals {
        val own = signals.mediaPerformanceClass
        val merged = maxOf(own ?: 0, extraMpc ?: 0)
        if (merged <= 0 || merged == own) return signals
        return signals.withMediaPerformanceClass(merged)
    }

    /**
     * Nothing public may throw: an old platform can be missing the very field a reader reads, so
     * even an [Error] from `read()` falls back to the no-signals profile.
     */
    private fun staticSignals(): DeviceSignals =
        try {
            reader.read()
        } catch (t: Throwable) {
            fallbackSignals()
        }

    /** All-null signals give [DeviceTier.Mid] with `"no-signals"`. */
    private fun fallbackSignals(): DeviceSignals = DeviceSignals(
        platform = platform,
        totalRamBytes = null,
        cpuCores = null,
        maxCpuFreqKhz = null,
        isLowRamDevice = null,
        mediaPerformanceClass = null,
        socModel = null,
        deviceModel = "unknown",
        manufacturer = "unknown",
        osVersion = "unknown",
    )

    private fun storedMpc(): Int? =
        try {
            store.get(buildKey)
        } catch (e: Exception) {
            null
        }

    /**
     * Caches the answer, so the next launch does not wait for the source again. A non-positive
     * answer means "this device has no class" and is stored as `0`.
     */
    private fun storeMpc(mpc: Int) {
        try {
            store.put(buildKey, mpc.coerceAtLeast(0))
        } catch (e: Exception) {
            // Losing the cache only costs a second read on the next launch.
        }
    }
}
