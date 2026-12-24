package dev.lowtide.deviceperf

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val EXYNOS_9611 = "4xA73@2.314+4xA53@1.742"
private const val TENSOR_G3 = "1xX3@2.91+4xA715@2.37+4xA510@1.7"
private const val SD_8_GEN_3 = "1xX4@3.4+3xA720@3.15+2xA720@2.96+2xA520@2.27"
private const val SD_8_ELITE = "2xOryonG2-L@4.47+6xOryonG2-M@3.53"
private const val SD_8_ELITE_GEN_5 = "2xOryonG3-L@4.74+6xOryonG3-M@3.63"

private val GEMMA_3_1B = LocalModel(fileBytes = 584_417_280)
private val GEMMA_4_E2B = LocalModel(2_588_147_712, 1_733_000_000, 840_000_000)
private val GEMMA_4_E4B = LocalModel(3_659_530_240, 3_283_000_000, 2_200_000_000)

/** A published text-generation speed: gigabytes read per token and tokens per second. */
private class Published(val what: String, val device: DeviceSignals, val gb: Double, val speed: Double)

/**
 * The fastest backend's figure for each pair. Android: the litert-community and google model cards
 * on huggingface.co. iOS: https://github.com/ggml-org/llama.cpp/discussions/4508.
 */
private val PUBLISHED: List<Published> = listOf(
    Published("Gemma 4 E2B, S26 Ultra", androidDevice(SD_8_ELITE_GEN_5), 0.84, 52.1),
    Published("Gemma 4 E4B, S26 Ultra", androidDevice(SD_8_ELITE_GEN_5), 2.2, 22.1),
    Published("Qwen3 4B, S25", androidDevice(SD_8_ELITE), 2.27, 19.1),
    Published("Qwen2.5 1.5B, S25 Ultra", androidDevice(SD_8_ELITE), 1.598, 27.3),
    Published("Gemma 3 1B int8, S24 Ultra", androidDevice(SD_8_GEN_3), 1.005, 29.0),
    Published("Phi-4-mini, S24 Ultra", androidDevice(SD_8_GEN_3), 3.906, 10.4),
    Published("Qwen3 1.7B int4, Pixel 8a", androidDevice(TENSOR_G3), 0.932, 19.5),
    Published("Qwen3 1.7B int8, Pixel 8a", androidDevice(TENSOR_G3), 1.755, 14.8),
    Published("TinyLlama 1.1B, A14", appleDevice("iPhone13,2", 3.7), 0.64, 39.0),
    Published("TinyLlama 1.1B, A15", appleDevice("iPhone14,5", 3.7), 0.64, 39.0),
    Published("TinyLlama 1.1B, A16", appleDevice("iPhone15,2", 5.6), 0.64, 54.0),
    Published("TinyLlama 1.1B, A17 Pro", appleDevice("iPhone16,1", 7.5), 0.64, 57.0),
    // Runs at the memory limit of a 4 GB phone, so slower than the chip's bandwidth allows.
    Published("Phi-2, A14", appleDevice("iPhone13,2", 3.7), 1.6, 8.5),
    Published("Phi-2, A15", appleDevice("iPhone14,5", 3.7), 1.6, 16.7),
    Published("Phi-2, A16", appleDevice("iPhone15,2", 5.6), 1.6, 23.3),
    Published("Mistral 7B, A17 Pro", appleDevice("iPhone16,1", 7.5), 4.1, 9.0),
    Published("Mistral 7B, A18 Pro", appleDevice("iPhone17,1", 7.5), 4.1, 11.6),
    Published("Mistral 7B, A19 Pro", appleDevice("iPhone18,1", 11.4), 4.1, 12.7),
)

class LocalModelTest {

    @Test
    fun speed_matchesPublishedMeasurements() {
        val ratios = PUBLISHED.associate { row ->
            val model = LocalModel(fileBytes = (row.gb * 1e9).toLong())
            row.what to assertNotNull(row.device.profile().fit(model).tokensPerSecond) / row.speed
        }
        assertEquals(emptyMap(), ratios.filterValues { it !in 0.5..2.0 })
        val far = ratios.filterValues { it !in 0.7..1.35 }
        assertTrue(far.size <= 1, "more than one estimate is far off: $far")
    }

    @Test
    fun memory_matchesWhatThePhonesCanHold() {
        fun fitOn(ramGiB: Double, model: LocalModel) =
            androidDevice(SD_8_GEN_3, ramGiB).profile().fit(model).memory

        assertEquals(ModelMemoryFit.Comfortable, fitOn(5.5, GEMMA_3_1B))
        assertEquals(ModelMemoryFit.TooLarge, fitOn(3.5, GEMMA_4_E4B))
        assertEquals(ModelMemoryFit.Comfortable, fitOn(7.4, GEMMA_4_E2B))
        // Google AI Edge Gallery asks 12 GB of RAM for this one.
        assertEquals(ModelMemoryFit.Tight, fitOn(7.4, GEMMA_4_E4B))
        assertEquals(ModelMemoryFit.Comfortable, fitOn(11.1, GEMMA_4_E4B))
    }

    @Test
    fun recommended_needsBothMemoryAndSpeed() {
        val sevenB = LocalModel(fileBytes = 4_100_000_000)
        assertTrue(androidDevice(SD_8_ELITE, 10.85).profile().fit(GEMMA_4_E4B).isRecommended)
        assertFalse(androidDevice(SD_8_ELITE, 7.4).profile().fit(sevenB).isRecommended)
        // Plenty of memory, but a budget CPU writes a 7B model at about 2 tokens per second.
        val slow = androidDevice(EXYNOS_9611, 22.0).profile().fit(sevenB)
        assertEquals(ModelMemoryFit.Comfortable, slow.memory)
        assertFalse(slow.isRecommended)
    }

    @Test
    fun unsupportedDevices_areRefusedWhateverTheModel() {
        val tiny = LocalModel(fileBytes = 1_000_000)
        assertEquals(
            ModelMemoryFit.Unsupported,
            androidDevice(SD_8_GEN_3, is64Bit = false).profile().fit(tiny).memory,
        )
        assertEquals(
            ModelMemoryFit.Unsupported,
            androidDevice(EXYNOS_9611, lowRam = true).profile().fit(tiny).memory,
        )
    }

    @Test
    fun ios_usesTheRealLimitWhenConditionsHaveIt() {
        val profile = appleDevice("iPhone17,1", 7.5).profile()
        // An 8 GB iPhone gives an ordinary app about 3.3 GiB, and 6 GiB with the entitlement.
        assertEquals(ModelMemoryFit.Tight, profile.fit(GEMMA_4_E4B).memory)
        val entitled = DeviceConditions(appMemoryRemainingBytes = gib(5.9))
        assertEquals(ModelMemoryFit.Comfortable, profile.fit(GEMMA_4_E4B, entitled).memory)
        val nearlyFull = DeviceConditions(appMemoryRemainingBytes = gib(1.0))
        assertEquals(ModelMemoryFit.TooLarge, profile.fit(GEMMA_4_E4B, nearlyFull).memory)
    }

    @Test
    fun lowMemoryNow_isNeverComfortable() {
        val profile = androidDevice(SD_8_GEN_3, 11.1).profile()
        val short = DeviceConditions(isLowMemory = true)
        assertEquals(ModelMemoryFit.Tight, profile.fit(GEMMA_3_1B, short).memory)
    }

    @Test
    fun impossibleSizes_areNeverRecommended() {
        val profile = androidDevice(SD_8_ELITE, 11.1).profile()
        // A file that was never downloaded has a length of 0.
        assertEquals(ModelFit(ModelMemoryFit.Unknown, null), profile.fit(LocalModel(fileBytes = 0)))
        assertEquals(ModelMemoryFit.TooLarge, profile.fit(LocalModel(Long.MAX_VALUE)).memory)
    }

    @Test
    fun missingSignals_areNotRecommended() {
        val noCpu = androidDevice("", 11.1).profile().fit(GEMMA_3_1B)
        assertNull(noCpu.tokensPerSecond)
        assertFalse(noCpu.isRecommended)
        assertEquals(
            ModelMemoryFit.Unknown,
            androidDevice(SD_8_GEN_3, ramGiB = null).profile().fit(GEMMA_3_1B).memory,
        )
    }
}
