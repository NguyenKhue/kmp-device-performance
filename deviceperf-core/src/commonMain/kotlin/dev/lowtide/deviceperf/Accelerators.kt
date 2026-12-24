package dev.lowtide.deviceperf

/** Who designed the GPU. It decides which AI engines can use it, more than its speed does. */
public enum class GpuFamily {
    /** Apple's own. */
    Apple,

    /** Qualcomm, in Snapdragon chips. */
    Adreno,

    /** Arm, Immortalis included: MediaTek, Unisoc, older Exynos, Kirin and Tensor chips. */
    Mali,

    /** Imagination: Tensor G5 and later, older MediaTek chips. */
    PowerVr,

    /** Samsung with AMD technology, in Exynos chips since the 2200. */
    Xclipse,

    /** Huawei, in Kirin chips since the 9000S. */
    Maleoon,
}

/**
 * The GPU, known from the chip.
 *
 * It carries no speed: no freely usable benchmark covers phones, and rating GPUs by their
 * theoretical throughput ranks them worse than [CpuEstimate.multiCore] does. Use that score to gate
 * graphics work.
 *
 * @property name the design, without the number of cores: `Adreno 750`, `Mali-G615`.
 * @property hasNeuralAccelerators whether each GPU core has a matrix unit for AI (Apple A19, M5 and
 *   later), which makes processing a prompt several times faster. `false` on Android.
 */
public class GpuInfo(
    public val name: String,
    public val family: GpuFamily,
    public val hasNeuralAccelerators: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GpuInfo) return false
        return name == other.name &&
            family == other.family &&
            hasNeuralAccelerators == other.hasNeuralAccelerators
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + family.hashCode()
        result = 31 * result + hasNeuralAccelerators.hashCode()
        return result
    }

    override fun toString(): String =
        "GpuInfo(name=$name, family=$family, hasNeuralAccelerators=$hasNeuralAccelerators)"
}

/**
 * The NPU: the part of the chip made for neural networks.
 *
 * This says which engines list the chip, not that a given model will run. For that the model must
 * also be compiled for this very chip, and the engine may need a newer OS or extra vendor
 * libraries. Neither Android nor iOS can answer it in advance: create the engine, and be ready for
 * it to fail.
 *
 * @property name what the vendor calls it, such as `Hexagon`.
 * @property engines the engines whose current release lists this chip.
 * @property runsLanguageModels whether a language model is known to have run on it. When `false`
 *   it may still be good at images and sound.
 */
public class NpuInfo(
    public val name: String,
    public val engines: Set<AiEngine>,
    public val runsLanguageModels: Boolean,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NpuInfo) return false
        return name == other.name &&
            engines == other.engines &&
            runsLanguageModels == other.runsLanguageModels
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + engines.hashCode()
        result = 31 * result + runsLanguageModels.hashCode()
        return result
    }

    override fun toString(): String =
        "NpuInfo(name=$name, engines=$engines, runsLanguageModels=$runsLanguageModels)"
}
