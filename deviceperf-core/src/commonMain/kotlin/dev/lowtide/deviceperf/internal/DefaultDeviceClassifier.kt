package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.DefaultTierPolicy
import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DeviceProfile
import dev.lowtide.deviceperf.DeviceSignals
import dev.lowtide.deviceperf.DeviceTier
import dev.lowtide.deviceperf.MediaPerformanceClassSource
import dev.lowtide.deviceperf.Platform
import dev.lowtide.deviceperf.TierConfig
import dev.lowtide.deviceperf.TierDecision
import dev.lowtide.deviceperf.TierReason
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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
 * memo of this one. When the static signals already decide the tier with a reason the class cannot
 * change (an override, the low-RAM flag, or the class the build itself reports), [profile] does not
 * wait at all: it memoizes that profile and lets the fetch fill the store for the next launch.
 *
 * Reading the device is I/O, so [profile] reads the store and the signals, and decides, inside
 * [readDispatcher]: calling it from the main thread is safe. [profileNow] cannot dispatch — it is
 * synchronous — so it reads on the caller's thread.
 *
 * Nothing a platform or an app supplies may escape: a throwing reader is treated as "no signals",
 * a throwing store as "nothing stored", and a throwing policy as a reason to fall back to the
 * built-in rules. [platform] is only used for the no-signals fallback.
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
    private val readDispatcher: CoroutineDispatcher,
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
        return withContext(readDispatcher) {
            val stored = storedMpc()
            val signals = staticSignals()
            if (stored != null) return@withContext storeIfAbsent(compute(signals, stored))
            // Decide from the static signals first: for some reasons the source cannot change
            // the answer, and then waiting for it would only cost the caller time.
            val staticProfile = compute(signals, null)
            // Nothing slow can be added, so there is nothing to wait for.
            if (mpcSource == null) return@withContext storeIfAbsent(staticProfile)
            // Only the built-in rules are known to settle these reasons without the class; a
            // custom policy may read the class behind any reason, so it always gets to wait.
            if (config.policy === DefaultTierPolicy && decidedWithoutClass(staticProfile.reason)) {
                // The source cannot change this answer either; start it anyway, so its answer is
                // cached for the next launch.
                startFetch()
                return@withContext storeIfAbsent(staticProfile)
            }
            val fetched = withTimeoutOrNull(config.asyncTimeout) { awaitFetch() }
            storeIfAbsent(compute(signals, fetched))
        }
    }

    /**
     * True when the static signals already decided the tier with a reason the media performance
     * class cannot change: an override, the low-RAM flag, or the class the build itself reports.
     * Waiting for the source would then only cost the caller time.
     */
    private fun decidedWithoutClass(reason: TierReason): Boolean = when (reason) {
        is TierReason.Override -> true
        TierReason.LowRamFlag -> true
        is TierReason.MediaPerformanceClass -> true
        is TierReason.Heuristic -> false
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
        } catch (t: Throwable) {
            // Throwable, not Exception: a source that fails with an Error must not escape either.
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
        } catch (t: Throwable) {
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
        val decision = decide(merged)
        return DeviceProfile(decision.tier, merged, decision.reason)
    }

    /**
     * Runs the configured policy. A custom policy is app code and may throw, so a failure falls
     * back to the built-in rules, and a failure there to [DeviceTier.Mid] with no signals.
     */
    private fun decide(signals: DeviceSignals): TierDecision =
        try {
            config.policy.decide(signals, config)
        } catch (t: Throwable) {
            try {
                DefaultTierPolicy.decide(signals, config)
            } catch (t2: Throwable) {
                TierDecision(
                    tier = DeviceTier.Mid,
                    reason = TierReason.Heuristic(ramClassGb = null, limitedBy = "no-signals"),
                )
            }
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
        } catch (t: Throwable) {
            null
        }

    /**
     * Caches the answer, so the next launch does not wait for the source again. A non-positive
     * answer means "this device has no class" and is stored as `0`.
     */
    private fun storeMpc(mpc: Int) {
        try {
            store.put(buildKey, mpc.coerceAtLeast(0))
        } catch (t: Throwable) {
            // Losing the cache only costs a second read on the next launch.
        }
    }
}
