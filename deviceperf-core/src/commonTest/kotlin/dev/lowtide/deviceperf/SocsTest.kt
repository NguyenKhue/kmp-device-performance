package dev.lowtide.deviceperf

import dev.lowtide.deviceperf.internal.socCode
import dev.lowtide.deviceperf.internal.socFromHardware
import dev.lowtide.deviceperf.internal.socGpu
import dev.lowtide.deviceperf.internal.socNpu
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SocsTest {
    @Test
    fun socCode_ignoresHowTheVendorSpellsIt() {
        val codes = mapOf(
            "SM8650-AB" to "SM8650",
            "QTI SM8550" to "SM8550",
            "MSM8998" to "MSM8998",
            "QCM6490" to "QCM6490",
            "MT6878V/ZA" to "MT6878",
            "Tensor" to "TENSOR",
            "Tensor G5" to "TENSORG5",
            "Tensor_G5" to "TENSORG5",
            "Exynos 9611" to "EXYNOS9611",
            "s5e9965" to "S5E9965",
            "Kirin 9000S" to "KIRIN9000S",
            "Unisoc T606" to "T606",
        )
        for ((name, code) in codes) assertEquals(code, socCode(name), name)
        for (name in listOf(null, "", "unknown", "ranchu", "A18 Pro")) assertNull(socCode(name), name)
    }

    @Test
    fun gpu_byChip() {
        val gpus = mapOf(
            "SM8750" to GpuInfo("Adreno 830", GpuFamily.Adreno),
            "Exynos 9611" to GpuInfo("Mali-G72", GpuFamily.Mali),
            "MT6985" to GpuInfo("Immortalis-G715", GpuFamily.Mali),
            "MT6765" to GpuInfo("PowerVR GE8320", GpuFamily.PowerVr),
            "Tensor" to GpuInfo("Mali-G78", GpuFamily.Mali),
            "Tensor G5" to GpuInfo("PowerVR DXT-48-1536", GpuFamily.PowerVr),
            "s5e9945" to GpuInfo("Xclipse 940", GpuFamily.Xclipse),
            "s5e9975" to GpuInfo("Xclipse 970", GpuFamily.Xclipse),
            "QCM6490" to GpuInfo("Adreno 643", GpuFamily.Adreno),
            // One letter apart, and different GPUs.
            "Kirin 9000" to GpuInfo("Mali-G78", GpuFamily.Mali),
            "Kirin 9000S" to GpuInfo("Maleoon 910", GpuFamily.Maleoon),
        )
        for ((soc, gpu) in gpus) assertEquals(gpu, socGpu(soc), soc)
    }

    @Test
    fun npu_listsOnlyTheEnginesThatNameTheChip() {
        assertEquals(
            NpuInfo("Hexagon", setOf(AiEngine.LiteRt, AiEngine.ExecuTorch, AiEngine.LlamaCpp), true),
            socNpu("SM8750"),
        )
        assertEquals(NpuInfo("Hexagon", setOf(AiEngine.ExecuTorch), false), socNpu("SM7675"))
        assertEquals(NpuInfo("MediaTek NPU", setOf(AiEngine.LiteRt), true), socNpu("MT6993"))
        assertEquals(NpuInfo("Google TPU", setOf(AiEngine.LiteRt), true), socNpu("Tensor G5"))
        assertEquals(NpuInfo("Exynos NPU", setOf(AiEngine.ExecuTorch), true), socNpu("s5e9955"))
        // These have an NPU too, but no engine for apps lists it.
        for (soc in listOf("SM6375", "MT6789", "Exynos 9611", "Tensor")) assertNull(socNpu(soc), soc)
    }

    @Test
    fun hardware_namesTheChip_exceptOnQualcomm() {
        assertEquals("MT6785", socFromHardware("mt6785"))
        assertEquals("Exynos 9810", socFromHardware("samsungexynos9810"))
        assertEquals("s5e9925", socFromHardware("s5e9925"))
        assertEquals("Kirin 980", socFromHardware("kirin980"))
        for (hardware in listOf("qcom", "ranchu", "shiba", "", "unknown")) {
            assertNull(socFromHardware(hardware), hardware)
        }
    }
}
