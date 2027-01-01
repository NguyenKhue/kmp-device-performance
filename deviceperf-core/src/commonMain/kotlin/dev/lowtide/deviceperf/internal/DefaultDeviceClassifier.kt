package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.DefaultTierPolicy
import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DeviceConditions
import dev.lowtide.deviceperf.DeviceProfile
import dev.lowtide.deviceperf.DeviceSignals
import dev.lowtide.deviceperf.DeviceTier
import dev.lowtide.deviceperf.MediaPerformanceClassSource
import dev.lowtide.deviceperf.Platform
import dev.lowtide.deviceperf.TierConfig
import dev.lowtide.deviceperf.TierDecision
import dev.lowtide.deviceperf.TierReason
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Reads one snapshot of the device's signals. */
internal fun interface SignalReader {
    fun read(): DeviceSignals
}

/** Reads what the device can do right now. */
internal fun interface ConditionsReader {
    fun read(): DeviceConditions

    /**
     * Emits when heat or power saving may have changed, and once as soon as it is listening, so
     * that no change falls between the first [read] and the listening.
     */
    fun changes(): Flow<Unit> = flow {
        emit(Unit)
        awaitCancellation()
    }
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

/** How soon a profile read while some cores were offline may be read again, and the longest wait. */
private val FIRST_REREAD = 1.seconds
private val LONGEST_REREAD = 1.minutes

/** The profile a classifier keeps; [reread] is set while it lacks the cores that were offline. */
private class Kept(val profile: DeviceProfile, val reread: Reread?)

/** When to read the device again. Reading costs milliseconds, perhaps on the main thread. */
private class Reread(val after: Duration, private val since: TimeMark) {
    val isDue: Boolean get() = since.elapsedNow() >= after
}

/**
 * The classifier both platform factories hand out.
 *
 * One profile is kept: the first caller to finish reading the signals and deciding stores the
 * result with a compare-and-set, and every later caller gets that same instance back. Callers that
 * race before it is stored may each read the signals, but all of them return the winner's profile.
 * When the media performance class is not in the signals yet, it is merged in from the store or
 * from the one shared fetch of [mpcSource].
 *
 * That fetch runs at most once per classifier, in [scope]: [profileNow] may start it and never
 * waits for it, [profile] starts or joins it and waits for its answer at most [TierConfig.asyncTimeout].
 * Waiting never cancels the fetch, so a late answer is stored for the next launch and never changes
 * the memo of this one. When the static signals already decide the tier with a reason the class
 * cannot change (an override, the low-RAM flag, or the class the build itself reports), [profile]
 * does not wait at all: it memoizes that profile and lets the fetch fill the store for the next
 * launch.
 *
 * A stored positive class is final for its OS build. A stored `0` ("no class") is used at once;
 * [profile] also asks again in the background, because the source's answer can change without an
 * OS update (a Play services update): the next launch then sees the new answer. [profileNow] does
 * not re-ask it: it runs on the caller's thread, often the main thread at startup, where starting
 * the fetch's coroutine machinery costs milliseconds. It leaves the re-ask to the first later
 * [profile] call instead, which starts it even though it answers from the memo. [profileNow] still
 * starts the fetch when nothing is stored yet, since otherwise no launch would ever fill the store.
 *
 * A profile read while a whole cluster of cores was offline is kept too, but not for good. Once
 * [FIRST_REREAD] has passed, the next call of either kind reads the signals again, and replaces the
 * profile only if more cores answered. Otherwise the same instance stays and the wait doubles, up to
 * [LONGEST_REREAD]: cores may stay offline for as long as the app runs, and its calls may come from
 * the main thread. Such a reading uses the performance class the first one had, and waits for nothing.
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
    /** Built on first use, so creating a classifier does not start the coroutine machinery. */
    private val scope: Lazy<CoroutineScope>,
    private val platform: Platform,
    private val readDispatcher: CoroutineDispatcher,
    private val conditionsReader: ConditionsReader = ConditionsReader { DeviceConditions() },
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : DeviceClassifier {

    private val memo = AtomicReference<Kept?>(null)

    /** The one slow-MPC fetch of this classifier, started by whichever caller needs it first. */
    private val sharedFetch = AtomicReference<Deferred<Int?>?>(null)

    /** Set when [profileNow] skipped re-asking a stored "no class", for [profile] to do it. */
    private val reaskPending = AtomicBoolean(false)

    override fun conditions(): DeviceConditions =
        try {
            conditionsReader.read()
        } catch (t: Throwable) {
            DeviceConditions()
        }

    override fun conditionsFlow(): Flow<DeviceConditions> =
        conditionsReader.changes()
            .conflate()
            .map {
                val now = conditions()
                DeviceConditions(thermal = now.thermal, isPowerSaveMode = now.isPowerSaveMode)
            }
            .distinctUntilChanged()

    override suspend fun classify(): DeviceTier = profile().tier

    override fun profileNow(): DeviceProfile {
        memo.load()?.let { kept -> return if (kept.reread?.isDue == true) readAgain(kept) else kept.profile }
        val stored = storedMpc()
        // Only a missing answer is fetched here; a stored "no class" is left to profile(). The flag
        // is set before the memo, so a profile() that sees this memo also sees the flag.
        if (isNoClass(stored) && mpcSource != null) reaskPending.store(true)
        val profile = storeIfAbsent(compute(staticSignals(), stored))
        if (stored == null) startFetch()
        return profile
    }

    override suspend fun profile(): DeviceProfile {
        memo.load()?.let { kept ->
            // The caller is already in a coroutine, so starting the fetch here is cheap; a
            // fetch that is already running is only joined, never started twice.
            if (reaskPending.load() && reaskPending.compareAndSet(true, false)) startFetch()
            if (kept.reread?.isDue != true) return kept.profile
            return withContext(readDispatcher) { readAgain(kept) }
        }
        return withContext(readDispatcher) {
            val stored = storedMpc()
            val signals = staticSignals()
            if (stored != null) {
                // A stored "no class" is still re-asked, in the background: see the class doc.
                if (isNoClass(stored)) startFetch()
                return@withContext storeIfAbsent(compute(signals, stored))
            }
            // Nothing slow can be added, so there is nothing to wait for.
            if (mpcSource == null) return@withContext storeIfAbsent(compute(signals, null))
            // Started before the timeout, not inside it: a zero timeout never runs its block, and
            // the fetch must still run so its answer is cached for the next launch.
            val fetch = startFetch()
            // Only the built-in rules are known to settle some reasons without the class; a custom
            // policy may read the class behind any reason, so it always gets to wait (and is not
            // asked twice).
            if (config.policy === DefaultTierPolicy) {
                val staticProfile = compute(signals, null)
                if (decidedWithoutClass(staticProfile.reason)) {
                    return@withContext storeIfAbsent(staticProfile)
                }
            }
            val fetched = withTimeoutOrNull(config.asyncTimeout) { awaitFetch(fetch) }
            storeIfAbsent(compute(signals, fetched))
        }
    }

    /** A stored "no class": used at once, but a later source answer may change it. */
    private fun isNoClass(stored: Int?): Boolean = stored != null && stored <= 0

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
        val candidate = scope.value.async(start = CoroutineStart.LAZY) {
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

    /** Waits for [fetch], treating a failed or abandoned fetch as "unknown". */
    private suspend fun awaitFetch(fetch: Deferred<Int?>?): Int? =
        try {
            fetch?.await()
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
        replace(null, kept(profile, FIRST_REREAD))

    /** Reads the device once more after [old], which lacks the cores that were offline. */
    private fun readAgain(old: Kept): DeviceProfile {
        val signals = staticSignals()
        val isBetter = readCores(signals.cpuClusters) > readCores(old.profile.signals.cpuClusters)
        val wait = ((old.reread?.after ?: FIRST_REREAD) * 2).coerceAtMost(LONGEST_REREAD)
        // The policy, perhaps the app's own, is asked only when there is something new to decide.
        val new = if (isBetter) {
            kept(compute(signals, old.profile.signals.mediaPerformanceClass), FIRST_REREAD)
        } else {
            kept(old.profile, wait)
        }
        return replace(old, new)
    }

    private fun kept(profile: DeviceProfile, wait: Duration): Kept {
        val isPartial = isPartlyRead(profile.signals.cpuClusters)
        return Kept(profile, if (isPartial) Reread(wait, timeSource.markNow()) else null)
    }

    private fun replace(old: Kept?, new: Kept): DeviceProfile =
        if (memo.compareAndSet(old, new)) new.profile else (memo.load() ?: new).profile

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

    /** Without a source nothing is ever stored, so the disk is left alone. */
    private fun storedMpc(): Int? =
        if (mpcSource == null) null else try {
            store.get(buildKey)
        } catch (t: Throwable) {
            null
        }

    /**
     * Caches the answer, so the next launch does not wait for the source again. A non-positive
     * answer means "this device has no class" and is stored as `0`. An answer equal to the stored
     * one is not written again, so re-asking a device with no class costs no disk write.
     */
    private fun storeMpc(mpc: Int) {
        val value = mpc.coerceAtLeast(0)
        if (storedMpc() == value) return
        try {
            store.put(buildKey, value)
        } catch (t: Throwable) {
            // Losing the cache only costs a second read on the next launch.
        }
    }
}
