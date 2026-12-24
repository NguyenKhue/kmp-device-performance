package dev.lowtide.deviceperf

import dev.lowtide.deviceperf.AiBackend.Cpu
import dev.lowtide.deviceperf.AiBackend.Gpu
import dev.lowtide.deviceperf.AiBackend.Npu
import dev.lowtide.deviceperf.AiTask.PromptProcessing
import dev.lowtide.deviceperf.AiTask.TextGeneration
import dev.lowtide.deviceperf.AiTask.Vision
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val FLAGSHIP_CPU = "2xOryonG2-L@4.32+6xOryonG2-M@3.53"
private const val TENSOR_CPU = "1xX3@2.91+4xA715@2.37+4xA510@1.7"
private const val MID_CPU = "2xA78@2.2+6xA55@1.8"
private const val BUDGET_CPU = "4xA73@2.3+4xA53@1.7"

class AiBackendsTest {
    private val snapdragon8Elite = androidDevice(FLAGSHIP_CPU, soc = "SM8750").profile()
    private val iPhone17Pro = appleDevice("iPhone18,1", 11.2).profile()

    @Test
    fun liteRt_onAFlagshipItLists_triesTheNpuThenTheGpu() {
        for (task in AiTask.entries) {
            assertEquals(listOf(Npu, Gpu, Cpu), snapdragon8Elite.backendsFor(AiEngine.LiteRt, task), "$task")
        }
    }

    @Test
    fun npuWithoutAKnownLanguageModel_isOnlyForVision() {
        // The compiler targets Dimensity 7300, but no language model was seen running on its NPU.
        val profile = androidDevice("4xA78@2.5+4xA55@2.0", soc = "MT6878").profile()
        assertEquals(listOf(Npu, Gpu, Cpu), profile.backendsFor(AiEngine.LiteRt, Vision))
        assertEquals(listOf(Gpu, Cpu), profile.backendsFor(AiEngine.LiteRt, PromptProcessing))
        assertEquals(listOf(Cpu, Gpu), profile.backendsFor(AiEngine.LiteRt, TextGeneration))
    }

    @Test
    fun llamaCpp_neverPutsItsNpuFirst_andWritesTextOnTheCpu() {
        assertEquals(listOf(Gpu, Cpu, Npu), snapdragon8Elite.backendsFor(AiEngine.LlamaCpp, PromptProcessing))
        assertEquals(listOf(Cpu, Gpu, Npu), snapdragon8Elite.backendsFor(AiEngine.LlamaCpp, TextGeneration))
    }

    @Test
    fun gpusAnEngineDropsOrBarelySupports_areNotOffered() {
        fun on(soc: String, engine: AiEngine) =
            androidDevice(FLAGSHIP_CPU, soc = soc).profile().backendsFor(engine, PromptProcessing)
        // llama.cpp's OpenCL takes no phone GPU but Adreno, and of those only the 730 and later.
        assertEquals(listOf(Cpu), on("MT6991", AiEngine.LlamaCpp))
        assertEquals(listOf(Cpu), on("SM8350", AiEngine.LlamaCpp))
        assertEquals(listOf(Gpu, Cpu), on("SM8450", AiEngine.LlamaCpp))
        // ExecuTorch's Vulkan is tuned for Adreno and Mali; the Exynos has its own NPU backend.
        assertEquals(listOf(Npu, Cpu), on("s5e9965", AiEngine.ExecuTorch))
        assertEquals(listOf(Npu, Gpu, Cpu), on("MT6991", AiEngine.ExecuTorch))
    }

    @Test
    fun weakDevices_startWithTheCpu() {
        val budget = androidDevice(BUDGET_CPU, soc = "Exynos 9611").profile()
        for (task in AiTask.entries) {
            assertEquals(listOf(Cpu, Gpu), budget.backendsFor(AiEngine.LiteRt, task), "$task")
        }
        // Snapdragon 695: its GPU reads prompts faster than the CPU but writes slower.
        val mid = androidDevice(MID_CPU, soc = "SM6375").profile()
        assertEquals(listOf(Gpu, Cpu), mid.backendsFor(AiEngine.LiteRt, PromptProcessing))
        assertEquals(listOf(Cpu, Gpu), mid.backendsFor(AiEngine.LiteRt, TextGeneration))
    }

    @Test
    fun tensorG3_isTheSlowestPhoneMeasuredToWriteFasterOnItsGpu() {
        // Without its (community-built) NPU models: the GPU order is what this pins down.
        val order = androidDevice(TENSOR_CPU, soc = "Tensor G3").profile()
            .backendsFor(AiEngine.LiteRt, TextGeneration)
        assertTrue(order.indexOf(Gpu) < order.indexOf(Cpu), "$order")
    }

    @Test
    fun powerVr_writesTextSlowerThanTheCpu() {
        val pixel11 = androidDevice(FLAGSHIP_CPU, soc = "Tensor G6").profile()
        assertEquals(listOf(Npu, Cpu, Gpu), pixel11.backendsFor(AiEngine.LiteRt, TextGeneration))
        assertEquals(listOf(Npu, Gpu, Cpu), pixel11.backendsFor(AiEngine.LiteRt, PromptProcessing))
    }

    @Test
    fun iPhone_usesTheGpuForText_andTheNeuralEngineForImages() {
        assertEquals(listOf(Gpu, Npu, Cpu), iPhone17Pro.backendsFor(AiEngine.CoreMl, TextGeneration))
        assertEquals(listOf(Npu, Gpu, Cpu), iPhone17Pro.backendsFor(AiEngine.CoreMl, Vision))
        // Only Core ML reaches the Neural Engine.
        assertEquals(listOf(Gpu, Cpu), iPhone17Pro.backendsFor(AiEngine.LlamaCpp, Vision))
        assertEquals(listOf(Gpu, Cpu), iPhone17Pro.backendsFor(AiEngine.LiteRt, TextGeneration))
    }

    @Test
    fun coreMl_doesNotExistOnAndroid() {
        assertEquals(emptyList(), snapdragon8Elite.backendsFor(AiEngine.CoreMl, Vision))
    }

    @Test
    fun unknownChip_hasOnlyTheCpu() {
        for (soc in listOf(null, "SM9999", "ranchu")) {
            val profile = androidDevice(FLAGSHIP_CPU, soc = soc).profile()
            assertNull(profile.gpu)
            assertNull(profile.npu)
            assertEquals(listOf(Cpu), profile.backendsFor(AiEngine.LiteRt, PromptProcessing))
        }
    }

    @Test
    fun liteRtNpu_needsAndroid12() {
        fun vision(osVersion: String) = DeviceProfile(
            DeviceTier.High,
            androidDevice(FLAGSHIP_CPU, soc = "MT6893", osVersion = osVersion),
            TierReason.LowRamFlag,
        ).backendsFor(AiEngine.LiteRt, Vision)
        assertEquals(listOf(Gpu, Cpu), vision("11"))
        assertEquals(listOf(Npu, Gpu, Cpu), vision("12"))
        assertEquals(listOf(Npu, Gpu, Cpu), vision("unknown"))
    }

    @Test
    fun appleChips_knowTheirGpuAndNeuralEngine() {
        fun profile(model: String) = appleDevice(model, 7.5).profile()
        assertNull(profile("iPhone10,1").npu) // A11: its Neural Engine is closed to apps
        assertEquals(false, assertNotNull(profile("iPhone12,1").npu).runsLanguageModels)
        assertEquals(true, assertNotNull(profile("iPhone13,2").npu).runsLanguageModels)
        assertEquals(GpuInfo("A18 Pro GPU", GpuFamily.Apple), profile("iPhone17,1").gpu)
        for (model in listOf("iPhone18,3", "iPhone18,4", "iPad17,1", "iPhone19,2", "iPhone25,1")) {
            assertEquals(true, assertNotNull(profile(model).gpu).hasNeuralAccelerators, model)
        }
        for (model in listOf("iPad16,3", "Mac")) {
            assertEquals(false, assertNotNull(profile(model).gpu).hasNeuralAccelerators, model)
        }
    }
}
