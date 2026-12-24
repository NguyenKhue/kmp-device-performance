package dev.lowtide.deviceperf

/** What a [CpuEstimate] was worked out from, most trustworthy first. */
public enum class EstimateBasis {
    /** The exact chip is known (Apple devices); the scores are the chip's measured averages. */
    Chip,

    /** The CPU's core designs and clocks are known; typically within 5–10% of a real benchmark. */
    CoreDesign,

    /** Only the clock is known (a core this version has no data for); can be off by half. */
    Frequency,
}

/**
 * How fast the CPU is, on the Geekbench 6 scale, estimated without running a benchmark.
 *
 * The scale is the same on Android and iOS, so the two can be compared. For orientation:
 *
 * | Device class | [singleCore] | [multiCore] |
 * |---|---|---|
 * | Budget (Helio G85) | ~420 | ~1 300 |
 * | Mid-range (Snapdragon 778G) | ~1 000 | ~2 900 |
 * | Flagship (Snapdragon 8 Gen 3, A17 Pro) | ~2 200–2 900 | ~7 000 |
 *
 * It says how fast the hardware is, not how it feels right now: see [DeviceConditions] for that.
 * [multiCore] also ranks phone GPUs well, so it doubles as a coarse GPU signal, with exceptions:
 * a few chips pair their CPU with a much weaker GPU (Unisoc T6xx, about half of what the score
 * suggests) or a much stronger one (Dimensity 9200 and 8350, about 1.7 times).
 */
public class CpuEstimate(
    public val singleCore: Int,
    public val multiCore: Int,
    public val basis: EstimateBasis,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CpuEstimate) return false
        return singleCore == other.singleCore && multiCore == other.multiCore && basis == other.basis
    }

    override fun hashCode(): Int = 31 * (31 * singleCore + multiCore) + basis.hashCode()

    override fun toString(): String =
        "CpuEstimate(singleCore=$singleCore, multiCore=$multiCore, basis=$basis)"
}

/**
 * A group of identical cores that share a clock.
 *
 * [implementer] and [part] are the numbers the CPU identifies itself with (`0x41` and `0xd41` for
 * an Arm Cortex-A78); both are `null` when the system does not say.
 */
public class CpuCluster(
    public val cores: Int,
    public val maxFreqKhz: Long?,
    public val implementer: Int? = null,
    public val part: Int? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CpuCluster) return false
        return cores == other.cores &&
            maxFreqKhz == other.maxFreqKhz &&
            implementer == other.implementer &&
            part == other.part
    }

    override fun hashCode(): Int {
        var result = cores
        result = 31 * result + (maxFreqKhz?.hashCode() ?: 0)
        result = 31 * result + (implementer ?: 0)
        result = 31 * result + (part ?: 0)
        return result
    }

    override fun toString(): String =
        "CpuCluster(cores=$cores, maxFreqKhz=$maxFreqKhz, " +
            "implementer=${implementer?.toString(16)}, part=${part?.toString(16)})"
}

/** CPU instructions that decide how fast on-device AI runs on the CPU. */
public enum class CpuFeature {
    /** 8-bit dot product: speeds up quantized models. Without it they still run, only slower. */
    DotProd,

    /** 8-bit matrix multiply: several times faster prompt processing. */
    I8mm,

    /** 16-bit brain floats. */
    Bf16,

    /** Scalable vectors, version 2. */
    Sve2,

    /** Scalable matrices, version 2: the CPU's own matrix unit. */
    Sme2,
}
