package dev.lowtide.deviceperf

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * One real device, its signals as the platform would report them, and the tier a person would
 * honestly give it.
 *
 * @param ramGiB reported (not nominal) RAM; the table uses ~92% of the marketed size.
 */
private class Case(
    val name: String,
    val platform: Platform,
    val ramGiB: Double,
    val cores: Int?,
    val maxFreqKhz: Long?,
    val soc: String?,
    val lowRam: Boolean,
    val mpc: Int,
    val expected: DeviceTier,
) {
    fun signals(): DeviceSignals = DeviceSignals(
        platform = platform,
        totalRamBytes = gib(ramGiB),
        cpuCores = cores,
        maxCpuFreqKhz = maxFreqKhz,
        isLowRamDevice = lowRam,
        mediaPerformanceClass = mpc,
        socModel = soc,
        deviceModel = name,
        manufacturer = "",
        osVersion = "",
    )
}

private fun ios(name: String, ramGiB: Double, expected: DeviceTier) = Case(
    name = name,
    platform = Platform.Ios,
    ramGiB = ramGiB,
    cores = null,
    maxFreqKhz = null,
    soc = null,
    lowRam = false,
    mpc = 0,
    expected = expected,
)

private fun android(
    name: String,
    ramGiB: Double,
    cores: Int,
    maxFreqKhz: Long,
    expected: DeviceTier,
    lowRam: Boolean = false,
    mpc: Int = 0,
    soc: String? = null,
) = Case(
    name = name,
    platform = Platform.Android,
    ramGiB = ramGiB,
    cores = cores,
    maxFreqKhz = maxFreqKhz,
    soc = soc,
    lowRam = lowRam,
    mpc = mpc,
    expected = expected,
)

/**
 * Devices from 2018 to 2026, one row per device. RAM is the *reported* figure, about 92% of the
 * marketed size (8 GB -> 7.4, 6 GB -> 5.5, 4 GB -> 3.7, 3 GB -> 2.8, 2 GB -> 1.85, 1 GB -> 0.9
 * GiB), because that is what `ActivityManager.MemoryInfo`/`sysctl` hand back. Frequencies are the
 * fastest core's `cpuinfo_max_freq` in kHz, and `socModel` is left null (the RAM/CPU rules already
 * decide every row) with `mpc = 0` everywhere.
 *
 * Spec sources are linked per row. GSMArena and vendor spec pages block non-browser clients, so
 * the linked Wikipedia device infoboxes are used; they quote GSMArena and the vendor sheets.
 */
private val goldenDevices: List<Case> = listOf(
    // ---- Low ----
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A05 (Helio G85, 2x2.0 GHz A75, 4 GB)
    android("Samsung Galaxy A05 4 GB", 3.7, cores = 8, maxFreqKhz = 2_000_000, expected = DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Redmi_A3 (Helio G36, 4x2.2 GHz A53, 3 GB)
    android("Xiaomi Redmi A3 3 GB", 2.8, cores = 8, maxFreqKhz = 2_200_000, expected = DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A15 (Helio G99, 2x2.2 GHz A76, 4 GB)
    android("Samsung Galaxy A15 4 GB", 3.7, cores = 8, maxFreqKhz = 2_200_000, expected = DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Oppo_A18 (Helio G85, 2x2.0 GHz A75, 4 GB)
    android("Oppo A18 4 GB", 3.7, cores = 8, maxFreqKhz = 2_000_000, expected = DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A10 (Exynos 7884, 2x1.6 GHz A73, 2 GB)
    android("Samsung Galaxy A10 2 GB", 1.85, cores = 8, maxFreqKhz = 1_600_000, expected = DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Nokia_1.3 (1 GB, Android Go); clock from Qualcomm 215,
    // https://en.wikipedia.org/wiki/List_of_Qualcomm_Snapdragon_systems_on_chips (4x1.3 GHz A53)
    android(
        "Nokia 1.3 1 GB (Android Go)", 0.9, cores = 4, maxFreqKhz = 1_300_000,
        expected = DeviceTier.Low, lowRam = true,
    ),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_Tab_A9 (Helio G99, 2x2.2 GHz A76, 4 GB)
    android("Samsung Galaxy Tab A9 4 GB", 3.7, cores = 8, maxFreqKhz = 2_200_000, expected = DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/IPhone_8 (2 GB)
    ios("Apple iPhone 8 2 GB", 1.85, DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/IPhone_X (3 GB)
    ios("Apple iPhone X 3 GB", 2.8, DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/IPhone_XR (3 GB)
    ios("Apple iPhone XR 3 GB", 2.8, DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/IPad_(9th_generation) (3 GB)
    ios("Apple iPad 9th gen 3 GB", 2.8, DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A06 (Helio G85, 2x2.0 GHz A75, 4 GB)
    android("Samsung Galaxy A06 4 GB", 3.7, cores = 8, maxFreqKhz = 2_000_000, expected = DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A13 (Exynos 850, 4x2.0 GHz A55, 4 GB)
    android("Samsung Galaxy A13 4 GB", 3.7, cores = 8, maxFreqKhz = 2_000_000, expected = DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Redmi_9A (Helio G25, 4x2.0 GHz A53, 2 GB)
    android("Xiaomi Redmi 9A 2 GB", 1.85, cores = 8, maxFreqKhz = 2_000_000, expected = DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Realme_8 (Helio G95, 2x2.05 GHz A76, 4 GB)
    android("Realme 8 4 GB", 3.7, cores = 8, maxFreqKhz = 2_050_000, expected = DeviceTier.Low),

    // ---- Mid ----
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A15 (Helio G99, 2x2.2 GHz A76, 8 GB)
    android("Samsung Galaxy A15 8 GB", 7.4, cores = 8, maxFreqKhz = 2_200_000, expected = DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/Redmi_Note_13 (Snapdragon 685, 4x2.8 GHz A73, 8 GB);
    // 2.8 GHz reported by Linux as 2_803_200 kHz (Qualcomm SD685 PLL)
    android("Xiaomi Redmi Note 13 4G 8 GB", 7.4, cores = 8, maxFreqKhz = 2_803_200, expected = DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A35_5G (Exynos 1380, 4x2.4 GHz A78, 8 GB)
    android("Samsung Galaxy A35 5G 8 GB", 7.4, cores = 8, maxFreqKhz = 2_400_000, expected = DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A55_5G (Exynos 1480, 4x2.75 GHz A78, 8 GB)
    android("Samsung Galaxy A55 5G 8 GB", 7.4, cores = 8, maxFreqKhz = 2_750_000, expected = DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/Pixel_6a (Google Tensor, 2x2.8 GHz X1, 6 GB)
    android("Google Pixel 6a 6 GB", 5.5, cores = 8, maxFreqKhz = 2_800_000, expected = DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/IPhone_XS (4 GB)
    ios("Apple iPhone XS 4 GB", 3.7, DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/IPhone_11 (4 GB)
    ios("Apple iPhone 11 4 GB", 3.7, DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/IPhone_SE_(3rd_generation) (4 GB)
    ios("Apple iPhone SE 3rd gen 4 GB", 3.7, DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/IPhone_13 (4 GB)
    ios("Apple iPhone 13 4 GB", 3.7, DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/Redmi_Note_12 (Snapdragon 685, 4x2.8 GHz A73, 6 GB)
    android("Xiaomi Redmi Note 12 4G 6 GB", 5.5, cores = 8, maxFreqKhz = 2_803_200, expected = DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/Pixel_4a (Snapdragon 730, 2x2.2 GHz Kryo 470, 6 GB)
    android("Google Pixel 4a 6 GB", 5.5, cores = 8, maxFreqKhz = 2_200_000, expected = DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A52 (A52s 5G: Snapdragon 778G, 4x2.4 GHz, 6 GB)
    android("Samsung Galaxy A52s 5G 6 GB", 5.5, cores = 8, maxFreqKhz = 2_400_000, expected = DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/IPhone_12 (4 GB)
    ios("Apple iPhone 12 4 GB", 3.7, DeviceTier.Mid),

    // ---- High ----
    // Upper-midrange by price, but Exynos 1580 (1x2.9 GHz A720) benchmarks at or above the
    // Snapdragon 865/888 flagships rated High here, so the default rules rate it High (ruled 2026-12-10).
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A56_5G (Exynos 1580, 1x2.9 GHz A720, 8 GB)
    android("Samsung Galaxy A56 5G 8 GB", 7.4, cores = 8, maxFreqKhz = 2_900_000, expected = DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Pixel_7 and https://en.wikipedia.org/wiki/Google_Tensor
    // (Tensor G2, 2x2.85 GHz X1, 8 GB)
    android("Google Pixel 7 8 GB", 7.4, cores = 8, maxFreqKhz = 2_850_000, expected = DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Pixel_8a and https://en.wikipedia.org/wiki/Google_Tensor
    // (Tensor G3, 1x2.91 GHz X3, 8 GB)
    android("Google Pixel 8a 8 GB", 7.4, cores = 8, maxFreqKhz = 2_910_000, expected = DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Redmi_K70 (K70E / POCO X6 Pro: Dimensity 8300, 1x3.35 GHz A715, 8 GB)
    android("Xiaomi POCO X6 Pro 8 GB", 7.4, cores = 8, maxFreqKhz = 3_350_000, expected = DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_S21 (Exynos 2100, 1x2.9 GHz X1, 8 GB)
    android("Samsung Galaxy S21 8 GB", 7.4, cores = 8, maxFreqKhz = 2_900_000, expected = DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_S24 (Exynos 2400 1x3.2 GHz X4 / SD 8 Gen 3 1x3.3 GHz, 8 GB)
    android("Samsung Galaxy S24 8 GB", 7.4, cores = 8, maxFreqKhz = 3_200_000, expected = DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Pixel_9 and https://en.wikipedia.org/wiki/Google_Tensor
    // (Tensor G4, 1x3.1 GHz X4, 12 GB)
    android("Google Pixel 9 12 GB", 11.1, cores = 8, maxFreqKhz = 3_100_000, expected = DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/IPhone_13_Pro (6 GB)
    ios("Apple iPhone 13 Pro 6 GB", 5.5, DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/IPhone_14 (6 GB)
    ios("Apple iPhone 14 6 GB", 5.5, DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/IPhone_15_Pro (8 GB)
    ios("Apple iPhone 15 Pro 8 GB", 7.4, DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/IPhone_16 (8 GB)
    ios("Apple iPhone 16 8 GB", 7.4, DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Redmi_Note_12 (Note 12 Turbo / POCO F5: SD 7+ Gen 2, 1x2.91 GHz X2, 8 GB)
    android("Xiaomi POCO F5 8 GB", 7.4, cores = 8, maxFreqKhz = 2_910_000, expected = DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_S23 (SD 8 Gen 2 for Galaxy, 1x3.36 GHz X3, 8 GB)
    android("Samsung Galaxy S23 8 GB", 7.4, cores = 8, maxFreqKhz = 3_360_000, expected = DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Vivo_X100 (Dimensity 9300, 1x3.25 GHz X4, 12 GB)
    android("Vivo X100 12 GB", 11.1, cores = 8, maxFreqKhz = 3_250_000, expected = DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/IPhone_15 (6 GB)
    ios("Apple iPhone 15 6 GB", 5.5, DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_S25 (Snapdragon 8 Elite for Galaxy, 2x4.47 GHz Oryon, 12 GB)
    android("Samsung Galaxy S25 12 GB", 11.1, cores = 8, maxFreqKhz = 4_470_000, expected = DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Pixel_10 (Tensor G5, 1x3.78 GHz X4, 12 GB)
    android("Google Pixel 10 12 GB", 11.1, cores = 8, maxFreqKhz = 3_780_000, expected = DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/IPhone_17 (8 GB)
    ios("Apple iPhone 17 8 GB", 7.4, DeviceTier.High),
)

class GoldenDevicesTest {
    @Test
    fun tableCoversAtLeastFortyDevices() {
        assertTrue(
            goldenDevices.size >= 40,
            "the golden table needs at least 40 devices, has ${goldenDevices.size}",
        )
    }

    @Test
    fun everyGoldenDeviceMatchesItsExpectedTier() {
        val config = TierConfig()
        val mismatches = goldenDevices.mapNotNull { case ->
            val actual = DefaultTierPolicy.decide(case.signals(), config).tier
            if (actual == case.expected) {
                null
            } else {
                "${case.name}: expected ${case.expected}, got $actual"
            }
        }
        assertTrue(
            mismatches.isEmpty(),
            "${mismatches.size} of ${goldenDevices.size} golden devices disagree with the policy:\n" +
                mismatches.joinToString("\n"),
        )
    }
}
