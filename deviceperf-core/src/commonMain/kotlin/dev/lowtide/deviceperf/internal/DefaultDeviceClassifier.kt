package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DeviceProfile
import dev.lowtide.deviceperf.DeviceSignals
import dev.lowtide.deviceperf.DeviceTier
import dev.lowtide.deviceperf.MediaPerformanceClassSource
import dev.lowtide.deviceperf.Platform
import dev.lowtide.deviceperf.TierConfig
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Reads one snapshot of the device's signals. */
internal fun interface SignalReader {
    fun read(): DeviceSignals
}

/**
 * Remembers the media performance class the platform reported, so an app that only ever gets a
 * late answer does not have to ask again on the next launch.
 *
 * [buildKey] identifies the app build the value was read on: a class cached by an older build may
 * belong to a device that has been upgraded since, so implementations should key on it and forget
 * anything stored under a different key.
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
 * the store or from [mpcSource], whichever is higher. A class already in the store is used without
 * asking the source again, so per build the slow source is asked at most once.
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

    /** Guards the one background fetch: a second [profileNow] must not start another. */
    private val backgroundFetchStarted = AtomicBoolean(false)

    override suspend fun classify(): DeviceTier = profile().tier

    override fun profileNow(): DeviceProfile {
        memo.load()?.let { return it }
        val stored = storedMpc()
        val profile = storeIfAbsent(compute(staticSignals(), stored))
        fetchMpcInBackground(stored)
        return profile
    }

    override suspend fun profile(): DeviceProfile {
        memo.load()?.let { return it }
        // The slow source is asked once per build: a cached class decides on its own.
        val stored = storedMpc()
        if (stored != null) return storeIfAbsent(compute(staticSignals(), stored))
        val fetched = awaitedMpc()
        if (fetched != null) storeMpc(fetched)
        return storeIfAbsent(compute(staticSignals(), fetched))
    }

    /**
     * The first writer wins, so concurrent callers all end up with the one profile; whoever loses
     * the compare-and-set returns what the winner stored.
     */
    private fun storeIfAbsent(profile: DeviceProfile): DeviceProfile =
        if (memo.compareAndSet(null, profile)) profile else memo.load() ?: profile

    /** Merge the class into the signals, then decide. A zero or missing class changes nothing. */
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
     * Waits for the class, at most [TierConfig.asyncTimeout]; a slow or broken source answers null.
     */
    private suspend fun awaitedMpc(): Int? {
        val source = mpcSource ?: return null
        return withTimeoutOrNull(config.asyncTimeout) {
            try {
                source.mediaPerformanceClass()
            } catch (e: CancellationException) {
                // The caller was cancelled: that has to reach them. Our own timeout is turned
                // into null by withTimeoutOrNull itself.
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    /**
     * Fills the store for the next call once: no source, an already cached class, or a fetch that
     * was started before all stop it. Whatever the source answers only lands in the store — the
     * memo is already decided and must not change.
     */
    private fun fetchMpcInBackground(stored: Int?) {
        val source = mpcSource ?: return
        if (stored != null) return
        if (!backgroundFetchStarted.compareAndSet(false, true)) return
        scope.launch {
            val fetched = try {
                source.mediaPerformanceClass()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (fetched != null) storeMpc(fetched)
        }
    }

    private fun staticSignals(): DeviceSignals =
        try {
            reader.read()
        } catch (e: Exception) {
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

    /** Caches a real answer, including a `0` ("this device has no class"); ignores negatives. */
    private fun storeMpc(mpc: Int) {
        if (mpc < 0) return
        try {
            store.put(buildKey, mpc)
        } catch (e: Exception) {
            // Losing the cache only costs a second read on the next launch.
        }
    }
}
