package dev.lowtide.deviceperf

/** The library that runs the model. What hardware it can use differs more than the hardware does. */
public enum class AiEngine {
    /** Google's LiteRT (TensorFlow Lite) and LiteRT-LM. */
    LiteRt,

    /** PyTorch's ExecuTorch. */
    ExecuTorch,

    /** llama.cpp and the libraries built on it. */
    LlamaCpp,

    /** Apple's Core ML; iOS only. */
    CoreMl,
}

/** What the model spends its time on. The best hardware for one is not the best for another. */
public enum class AiTask {
    /** Reading the input of a language model: decides the wait before the first word. */
    PromptProcessing,

    /** Writing the answer of a language model: decides the words per second. */
    TextGeneration,

    /**
     * Image, sound and embedding models. On Android there are too few published figures for a rule
     * of their own, so when the GPU comes before the CPU is decided as for [PromptProcessing].
     */
    Vision,
}

/** The hardware a model can run on. */
public enum class AiBackend {
    Cpu,
    Gpu,
    Npu,
}

/**
 * The slowest CPU, on the [CpuEstimate.multiCore] scale, whose phone has a GPU that was measured to
 * beat it at reading a prompt (Snapdragon 480 and 695). [AiTask.Vision] borrows it. A slower phone's
 * GPU can win there too when the model runs alone (Exynos 9611: 469 against 874 ms per image for a
 * large model, about 95 against 125 for a small one). Beside a camera preview it did not: the large
 * model made the preview stutter and the small one became slower than on the CPU. So the CPU stays
 * first below this.
 */
private const val MIN_CPU_FOR_GPU = 1800

/** The same for writing text: Tensor G3 and Dimensity 8300 score 4 200–4 700; less has no figures. */
private const val MIN_CPU_FOR_GPU_TEXT = 3800

/** The oldest Adreno generation llama.cpp's OpenCL backend is expected to work on. */
private const val MIN_ADRENO_LLAMA_CPP = 730

/** The first Android version LiteRT can use an NPU on. */
private const val MIN_ANDROID_LITERT_NPU = 12

/**
 * Where to run a model with [engine], the most promising hardware first.
 *
 * ```
 * for (backend in profile.backendsFor(AiEngine.LiteRt, AiTask.TextGeneration)) {
 *     val engine = tryCreateEngine(backend) ?: continue
 *     if (engine.answersCorrectly()) return engine
 * }
 * ```
 *
 * It is an order to try things in, from published measurements, not a promise:
 * - An NPU is listed when the engine lists the chip. The model must also be compiled for it: see
 *   [NpuInfo].
 * - A GPU can run a model fast and return wrong text without an error; every GPU family has known
 *   cases. Check a known answer once per device, engine version and model.
 * - The CPU works wherever the model fits, so it is always listed. What comes after it is expected
 *   to be slower, or has no measurements that say otherwise.
 * - It does not know how the app uses the model. A model that runs rarely, or next to a camera, video
 *   or game, is often better off on the CPU even when the GPU is listed first: a GPU takes longer
 *   to load a model, and shares its time with what is on screen.
 *
 * It does not know the model file either. Drop what the file cannot run on:
 * `backendsFor(engine, task).filter { it in supported }`.
 *
 * Empty when the engine does not exist on this platform (Core ML on Android). Whether the model
 * fits in memory is a separate question: see [fit].
 */
public fun DeviceProfile.backendsFor(engine: AiEngine, task: AiTask): List<AiBackend> {
    val isApple = signals.platform == Platform.Ios
    if (engine == AiEngine.CoreMl && !isApple) return emptyList()

    val hasNpu = canUseNpu(engine, task)
    val hasGpu = canUseGpu(engine)
    // Snapdragon phones read prompts 3 to 4 times slower on llama.cpp's NPU than on the CPU.
    val npuFirst = hasNpu && engine != AiEngine.LlamaCpp
    val gpuFirst = hasGpu && gpuBeatsCpu(engine, task)
    // On iPhones the GPU writes text faster than the Neural Engine, which wins at images.
    val gpuBeforeNpu = isApple && task != AiTask.Vision

    return buildList {
        if (gpuFirst && gpuBeforeNpu) add(AiBackend.Gpu)
        if (npuFirst) add(AiBackend.Npu)
        if (gpuFirst && !gpuBeforeNpu) add(AiBackend.Gpu)
        add(AiBackend.Cpu)
        if (hasGpu && !gpuFirst) add(AiBackend.Gpu)
        if (hasNpu && !npuFirst) add(AiBackend.Npu)
    }
}

private fun DeviceProfile.canUseNpu(engine: AiEngine, task: AiTask): Boolean {
    val npu = npu ?: return false
    if (engine !in npu.engines) return false
    if (task != AiTask.Vision && !npu.runsLanguageModels) return false
    if (engine == AiEngine.LiteRt && signals.platform == Platform.Android) {
        val android = signals.osVersion.substringBefore('.').toIntOrNull()
        if (android != null && android < MIN_ANDROID_LITERT_NPU) return false
    }
    return true
}

private fun DeviceProfile.canUseGpu(engine: AiEngine): Boolean {
    val gpu = gpu ?: return false
    return when (engine) {
        AiEngine.LiteRt, AiEngine.CoreMl -> true
        // Its Vulkan backend is tuned for these two; its Core ML backend covers Apple.
        AiEngine.ExecuTorch -> gpu.family in setOf(GpuFamily.Apple, GpuFamily.Adreno, GpuFamily.Mali)
        AiEngine.LlamaCpp -> gpu.family == GpuFamily.Apple ||
            gpu.family == GpuFamily.Adreno && adrenoModel(gpu.name) >= MIN_ADRENO_LLAMA_CPP
    }
}

private fun adrenoModel(name: String): Int =
    name.removePrefix("Adreno ").takeWhile { it.isDigit() }.toIntOrNull() ?: 0

private fun DeviceProfile.gpuBeatsCpu(engine: AiEngine, task: AiTask): Boolean {
    if (gpu?.family == GpuFamily.Apple) return true
    val multiCore = cpu?.multiCore ?: return false
    return when (task) {
        AiTask.PromptProcessing, AiTask.Vision -> multiCore >= MIN_CPU_FOR_GPU
        AiTask.TextGeneration ->
            multiCore >= MIN_CPU_FOR_GPU_TEXT &&
                // Measured slower than the CPU on Snapdragon flagships and on a Tensor G6.
                engine != AiEngine.LlamaCpp &&
                gpu?.family != GpuFamily.PowerVr
    }
}
