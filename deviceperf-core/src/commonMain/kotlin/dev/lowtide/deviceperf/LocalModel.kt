package dev.lowtide.deviceperf

import kotlin.math.min
import kotlin.math.pow

/**
 * A language model an app wants to run on the device.
 *
 * Not for image, sound or embedding models: the default [peakMemoryBytes] adds 0.4 GB for a language
 * model's working memory, far more than a small image model needs, and a speed in tokens per second
 * means nothing for them. For those, gate on RAM with [FeatureRequirements] and choose the hardware
 * with [backendsFor].
 *
 * Only the file size is needed; the other two default to what an ordinary model of that size needs
 * and should be set when they are known.
 *
 * ```
 * val gemma1b = LocalModel(fileBytes = 584_417_280)
 * val gemma4E2b = LocalModel(
 *     fileBytes = 2_588_147_712,
 *     peakMemoryBytes = 1_733_000_000,   // measured by its publisher
 *     bytesReadPerToken = 840_000_000,   // most of the file is a lookup table
 * )
 * ```
 *
 * @property fileBytes the size of the (quantized) model file.
 * @property peakMemoryBytes the most memory the app uses while the model runs. The default,
 *   `1.3 × file + 0.4 GB`, fits published measurements of ordinary models with a short context; a
 *   long context needs more.
 * @property bytesReadPerToken the weights read for each generated token, which decides the speed.
 *   This is the whole file for ordinary models, and less for mixture-of-experts models and those
 *   with per-layer embeddings (Gemma 3n and 4 E-models).
 */
public class LocalModel(
    public val fileBytes: Long,
    public val peakMemoryBytes: Long = (fileBytes * 1.3 + 400_000_000.0).toLong(),
    public val bytesReadPerToken: Long = fileBytes,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LocalModel) return false
        return fileBytes == other.fileBytes &&
            peakMemoryBytes == other.peakMemoryBytes &&
            bytesReadPerToken == other.bytesReadPerToken
    }

    override fun hashCode(): Int {
        var result = fileBytes.hashCode()
        result = 31 * result + peakMemoryBytes.hashCode()
        result = 31 * result + bytesReadPerToken.hashCode()
        return result
    }

    override fun toString(): String =
        "LocalModel(fileBytes=$fileBytes, peakMemoryBytes=$peakMemoryBytes, " +
            "bytesReadPerToken=$bytesReadPerToken)"
}

/** Whether a [LocalModel] fits in the memory an app can use on this device. */
public enum class ModelMemoryFit {
    /** Fits with room for the rest of the app. */
    Comfortable,

    /** Fits, but little is left: other apps get closed, and the system may close this one. */
    Tight,

    /** Does not fit: loading it would get the app killed. */
    TooLarge,

    /** Not a device for local language models: a low-RAM one, or a 32-bit process. */
    Unsupported,

    /** The device did not say how much RAM it has, or the model's size is not a real one. */
    Unknown,
}

/**
 * How well a [LocalModel] would run: the answer of [DeviceProfile.fit].
 *
 * @property memory whether the model fits in memory.
 * @property tokensPerSecond the estimated speed of generating text on the device's best backend,
 *   usually the GPU; `null` when the CPU is unknown. It comes from a formula, not a measurement:
 *   good for telling fast from slow. Most of the published figures it was checked against are
 *   within 30%, but nearly all are from upper-range phones. Never above 60. A hot device is slower,
 *   by 40% or more after minutes of use.
 */
public class ModelFit(
    public val memory: ModelMemoryFit,
    public val tokensPerSecond: Double?,
) {
    /**
     * True when the model fits comfortably and writes at least as fast as people read (about 8
     * tokens per second). An unknown speed is not recommended.
     */
    public val isRecommended: Boolean
        get() = memory == ModelMemoryFit.Comfortable &&
            tokensPerSecond != null && tokensPerSecond >= READING_SPEED

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ModelFit) return false
        return memory == other.memory && tokensPerSecond == other.tokensPerSecond
    }

    override fun hashCode(): Int = 31 * memory.hashCode() + (tokensPerSecond?.hashCode() ?: 0)

    override fun toString(): String =
        "ModelFit(memory=$memory, tokensPerSecond=$tokensPerSecond, isRecommended=$isRecommended)"
}

private const val READING_SPEED = 8.0

/** Below this size other costs dominate, so the bandwidth formula would promise too much. */
private const val MAX_TOKENS_PER_SECOND = 60.0

/** The share of RAM one app can count on; stays below Android 17's own per-app limits. */
private const val APP_SHARE_OF_RAM = 0.5

/**
 * What an 8 GB iPhone allows an app without the increased-memory-limit entitlement. Devices with
 * more RAM may allow more, but no figure is published; the live limit in [DeviceConditions] tells.
 */
private const val IOS_DEFAULT_LIMIT_BYTES = 3_300L * 1024 * 1024

/** The part of the budget a model may take and still leave room for the rest of the app. */
private const val COMFORTABLE_SHARE = 0.7

/**
 * Whether this device can run [model], and how fast.
 *
 * Without [conditions] the memory budget is estimated from the device's RAM. Pass fresh
 * [DeviceConditions] just before loading the model: on iOS they carry the app's real memory limit,
 * which the budget then uses instead (an app with the increased-memory-limit entitlement gets
 * credit for it), and while the device is short of memory nothing is better than
 * [ModelMemoryFit.Tight].
 *
 * This is about language models the app ships or downloads itself; for other kinds see [LocalModel]. For the system's own model ask the
 * system: ML Kit's `checkStatus()` for Gemini Nano, `SystemLanguageModel.availability` on iOS.
 */
public fun DeviceProfile.fit(model: LocalModel, conditions: DeviceConditions? = null): ModelFit =
    if (model.fileBytes <= 0L) {
        // The size of a file that is not there reads as 0, and must not look like a tiny model.
        ModelFit(ModelMemoryFit.Unknown, tokensPerSecond = null)
    } else {
        ModelFit(memoryFit(model, conditions), cpu?.let { tokensPerSecond(it, model) })
    }

private fun DeviceProfile.memoryFit(
    model: LocalModel,
    conditions: DeviceConditions?,
): ModelMemoryFit {
    if (signals.isLowRamDevice == true || signals.is64BitProcess == false) {
        return ModelMemoryFit.Unsupported
    }
    val budget = conditions?.appMemoryRemainingBytes ?: staticBudget() ?: return ModelMemoryFit.Unknown
    return when {
        model.peakMemoryBytes > budget -> ModelMemoryFit.TooLarge
        conditions?.isLowMemory == true -> ModelMemoryFit.Tight
        model.peakMemoryBytes > budget * COMFORTABLE_SHARE -> ModelMemoryFit.Tight
        else -> ModelMemoryFit.Comfortable
    }
}

private fun DeviceProfile.staticBudget(): Long? {
    val ram = signals.totalRamBytes?.takeIf { it > 0L } ?: return null
    val share = (ram * APP_SHARE_OF_RAM).toLong()
    return if (signals.platform == Platform.Ios) min(share, IOS_DEFAULT_LIMIT_BYTES) else share
}

/**
 * Generating a token reads the model's weights once, so memory bandwidth decides the speed. No
 * system reports bandwidth, but it follows the multi-core score; the constant matches the
 * bandwidth implied by published token rates on both platforms.
 */
private fun tokensPerSecond(cpu: CpuEstimate, model: LocalModel): Double {
    val bytesPerSecond = 0.019e9 * cpu.multiCore.toDouble().pow(0.845)
    return min(bytesPerSecond / model.bytesReadPerToken.coerceAtLeast(1L), MAX_TOKENS_PER_SECOND)
}
