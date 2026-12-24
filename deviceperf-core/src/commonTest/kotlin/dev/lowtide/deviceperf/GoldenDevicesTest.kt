package dev.lowtide.deviceperf

import kotlin.test.Test
import kotlin.test.assertTrue

/** One real device as the platform reports it, and the tier a person would honestly give it. */
private class Case(val name: String, val signals: DeviceSignals, val expected: DeviceTier)

/** [cpu] is the chip's cores and clocks, in the form [clusters] reads. */
private fun android(
    name: String,
    ramGiB: Double,
    cpu: String,
    expected: DeviceTier,
    lowRam: Boolean = false,
) = Case(name, androidDevice(cpu, ramGiB, lowRam), expected)

private fun ios(name: String, ramGiB: Double, model: String, expected: DeviceTier) =
    Case(name, appleDevice(model, ramGiB), expected)

/**
 * Devices from 2017 to 2026, one row per device. RAM is the *reported* figure, about 92% of the
 * marketed size (8 GB -> 7.4, 6 GB -> 5.5, 4 GB -> 3.7), because that is what the platforms hand
 * back. No row has a media performance class, so the RAM and CPU rules decide every one.
 *
 * Spec sources are linked per row. GSMArena and vendor spec pages block non-browser clients, so
 * the linked Wikipedia device infoboxes are used; they quote GSMArena and the vendor sheets.
 */
private val goldenDevices: List<Case> = listOf(
    // ---- Low ----
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A05 (Helio G85, 2x2.0 GHz A75, 4 GB)
    android("Samsung Galaxy A05 4 GB", 3.7, "2xA75@2.0+6xA55@1.8", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Redmi_A3 (Helio G36, 4x2.2 GHz A53, 3 GB)
    android("Xiaomi Redmi A3 3 GB", 2.8, "4xA53@2.2+4xA53@1.6", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A15 (Helio G99, 2x2.2 GHz A76, 4 GB)
    android("Samsung Galaxy A15 4 GB", 3.7, "2xA76@2.2+6xA55@2.0", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Oppo_A18 (Helio G85, 2x2.0 GHz A75, 4 GB)
    android("Oppo A18 4 GB", 3.7, "2xA75@2.0+6xA55@1.8", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A10 (Exynos 7884, 2x1.6 GHz A73, 2 GB)
    android("Samsung Galaxy A10 2 GB", 1.85, "2xA73@1.6+6xA53@1.35", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Nokia_1.3 (1 GB, Android Go); clock from Qualcomm 215,
    // https://en.wikipedia.org/wiki/List_of_Qualcomm_Snapdragon_systems_on_chips (4x1.3 GHz A53)
    android("Nokia 1.3 1 GB (Android Go)", 0.9, "4xA53@1.3", DeviceTier.Low, lowRam = true),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_Tab_A9 (Helio G99, 2x2.2 GHz A76, 4 GB)
    android("Samsung Galaxy Tab A9 4 GB", 3.7, "2xA76@2.2+6xA55@2.0", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/IPhone_8 (2 GB)
    ios("Apple iPhone 8 2 GB", 1.85, "iPhone10,1", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/IPhone_X (3 GB)
    ios("Apple iPhone X 3 GB", 2.8, "iPhone10,3", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/IPhone_XR (3 GB)
    ios("Apple iPhone XR 3 GB", 2.8, "iPhone11,8", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/IPad_(9th_generation) (3 GB)
    ios("Apple iPad 9th gen 3 GB", 2.8, "iPad12,1", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A06 (Helio G85, 2x2.0 GHz A75, 4 GB)
    android("Samsung Galaxy A06 4 GB", 3.7, "2xA75@2.0+6xA55@1.8", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A13 (Exynos 850, 4x2.0 GHz A55, 4 GB)
    android("Samsung Galaxy A13 4 GB", 3.7, "8xA55@2.0", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Redmi_9A (Helio G25, 4x2.0 GHz A53, 2 GB)
    android("Xiaomi Redmi 9A 2 GB", 1.85, "4xA53@2.0+4xA53@1.5", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Realme_8 (Helio G95, 2x2.05 GHz A76, 4 GB)
    android("Realme 8 4 GB", 3.7, "2xA76@2.05+6xA55@2.0", DeviceTier.Low),

    // ---- Mid ----
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A15 (Helio G99, 2x2.2 GHz A76, 8 GB)
    android("Samsung Galaxy A15 8 GB", 7.4, "2xA76@2.2+6xA55@2.0", DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/Redmi_Note_13 (Snapdragon 685, 4x2.8 GHz A73, 8 GB;
    // plenty of RAM, but the CPU scores 476/1582 in Geekbench 6: a budget phone)
    android("Xiaomi Redmi Note 13 4G 8 GB", 7.4, "4xA73@2.8+4xA53@1.9", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A35_5G (Exynos 1380, 4x2.4 GHz A78, 8 GB)
    android("Samsung Galaxy A35 5G 8 GB", 7.4, "4xA78@2.4+4xA55@2.0", DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A55_5G (Exynos 1480, 4x2.75 GHz A78, 8 GB)
    android("Samsung Galaxy A55 5G 8 GB", 7.4, "4xA78@2.75+4xA55@2.0", DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/Pixel_6a (Google Tensor, 2x2.8 GHz X1, 6 GB)
    android("Google Pixel 6a 6 GB", 5.5, "2xX1@2.8+2xA76@2.25+4xA55@1.8", DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/IPhone_XS (4 GB)
    ios("Apple iPhone XS 4 GB", 3.7, "iPhone11,2", DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/IPhone_11 (4 GB)
    ios("Apple iPhone 11 4 GB", 3.7, "iPhone12,1", DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/IPhone_SE_(3rd_generation) (4 GB)
    ios("Apple iPhone SE 3rd gen 4 GB", 3.7, "iPhone14,6", DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/IPhone_13 (4 GB)
    ios("Apple iPhone 13 4 GB", 3.7, "iPhone14,5", DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/Redmi_Note_12 (Snapdragon 685, 4x2.8 GHz A73, 6 GB)
    android("Xiaomi Redmi Note 12 4G 6 GB", 5.5, "4xA73@2.8+4xA53@1.9", DeviceTier.Low),
    // source: https://en.wikipedia.org/wiki/Pixel_4a (Snapdragon 730, 2x2.2 GHz Kryo 470, 6 GB)
    android("Google Pixel 4a 6 GB", 5.5, "2xA76@2.2+6xA55@1.8", DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A52 (A52s 5G: Snapdragon 778G, 4x2.4 GHz, 6 GB)
    android("Samsung Galaxy A52s 5G 6 GB", 5.5, "4xA78@2.4+4xA55@1.8", DeviceTier.Mid),
    // source: https://en.wikipedia.org/wiki/IPhone_12 (4 GB)
    ios("Apple iPhone 12 4 GB", 3.7, "iPhone13,2", DeviceTier.Mid),

    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_S20 (Snapdragon 865, 1x2.84 GHz A77, 8 GB)
    android("Samsung Galaxy S20 8 GB", 7.4, "1xA77@2.84+3xA77@2.42+4xA55@1.8", DeviceTier.Mid),

    // ---- High ----
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_A56_5G (Exynos 1580, 1x2.9 GHz A720, 8 GB):
    // Geekbench 6 puts it level with the Pixel 7
    android("Samsung Galaxy A56 5G 8 GB", 7.4, "1xA720@2.9+3xA720@2.6+4xA520@1.95", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Pixel_7 and https://en.wikipedia.org/wiki/Google_Tensor
    // (Tensor G2, 2x2.85 GHz X1, 8 GB)
    android("Google Pixel 7 8 GB", 7.4, "2xX1@2.85+2xA78@2.35+4xA55@1.8", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Pixel_8a and https://en.wikipedia.org/wiki/Google_Tensor
    // (Tensor G3, 1x2.91 GHz X3, 8 GB)
    android("Google Pixel 8a 8 GB", 7.4, "1xX3@2.91+4xA715@2.37+4xA510@1.7", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Redmi_K70 (K70E / POCO X6 Pro: Dimensity 8300, 1x3.35 GHz A715, 8 GB)
    android("Xiaomi POCO X6 Pro 8 GB", 7.4, "1xA715@3.35+3xA715@3.2+4xA510@2.2", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_S21 (Exynos 2100, 1x2.9 GHz X1, 8 GB)
    android("Samsung Galaxy S21 8 GB", 7.4, "1xX1@2.91+3xA78@2.81+4xA55@2.2", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_S24 (Exynos 2400 1x3.2 GHz X4 / SD 8 Gen 3 1x3.3 GHz, 8 GB)
    android("Samsung Galaxy S24 8 GB", 7.4, "1xX4@3.2+2xA720@2.9+3xA720@2.6+4xA520@1.95", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Pixel_9 and https://en.wikipedia.org/wiki/Google_Tensor
    // (Tensor G4, 1x3.1 GHz X4, 12 GB)
    android("Google Pixel 9 12 GB", 11.1, "1xX4@3.1+3xA720@2.6+4xA520@1.92", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/IPhone_13_Pro (6 GB)
    ios("Apple iPhone 13 Pro 6 GB", 5.5, "iPhone14,2", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/IPhone_14 (6 GB)
    ios("Apple iPhone 14 6 GB", 5.5, "iPhone14,7", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/IPhone_15_Pro (8 GB)
    ios("Apple iPhone 15 Pro 8 GB", 7.4, "iPhone16,1", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/IPhone_16 (8 GB)
    ios("Apple iPhone 16 8 GB", 7.4, "iPhone17,3", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Redmi_Note_12 (Note 12 Turbo / POCO F5: SD 7+ Gen 2, 1x2.91 GHz X2, 8 GB)
    android("Xiaomi POCO F5 8 GB", 7.4, "1xX2@2.91+3xA710@2.49+4xA510@1.8", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_S23 (SD 8 Gen 2 for Galaxy, 1x3.36 GHz X3, 8 GB)
    android("Samsung Galaxy S23 8 GB", 7.4, "1xX3@3.36+2xA715@2.8+2xA710@2.8+3xA510@2.0", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Vivo_X100 (Dimensity 9300, 1x3.25 GHz X4, 12 GB)
    android("Vivo X100 12 GB", 11.1, "1xX4@3.25+3xX4@2.85+4xA720@2.0", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/IPhone_15 (6 GB)
    ios("Apple iPhone 15 6 GB", 5.5, "iPhone15,4", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Samsung_Galaxy_S25 (Snapdragon 8 Elite for Galaxy, 2x4.47 GHz Oryon, 12 GB)
    android("Samsung Galaxy S25 12 GB", 11.1, "2xOryonG2-L@4.47+6xOryonG2-M@3.53", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/Pixel_10 (Tensor G5, 1x3.78 GHz X4, 12 GB)
    android("Google Pixel 10 12 GB", 11.1, "1xX4@3.78+5xA725@3.05+2xA520@2.25", DeviceTier.High),
    // source: https://en.wikipedia.org/wiki/IPhone_17 (8 GB)
    ios("Apple iPhone 17 8 GB", 7.4, "iPhone18,3", DeviceTier.High),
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
            val actual = DefaultTierPolicy.decide(case.signals, config).tier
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
