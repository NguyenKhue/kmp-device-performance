package dev.lowtide.deviceperf

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A chip, its cores, and the median Geekbench 6 scores of real devices that use it. */
private class Chip(val name: String, val spec: String, val single: Int, val multi: Int) {
    val estimate: CpuEstimate = checkNotNull(androidDevice(spec).estimateCpu())
}

/**
 * Every Android chip with at least three tested devices in Notebookcheck's Geekbench 6 lists
 * (https://www.notebookcheck.net/Geekbench-6-6.697526.0.html, read 2026-12-24); cores and clocks are
 * the published specifications.
 */
private val CHIPS: List<Chip> = listOf(
    Chip("Snapdragon 680", "4xA73@2.4+4xA53@1.9", 415, 1420),
    Chip("Snapdragon 695", "2xA78@2.2+6xA55@1.8", 906, 2064),
    Chip("Snapdragon 6 Gen 1", "4xA78@2.2+4xA55@1.8", 942, 2774),
    Chip("Snapdragon 6 Gen 3", "4xA78@2.4+4xA55@1.8", 1014, 2949),
    Chip("Snapdragon 6 Gen 4", "1xA720@2.3+3xA720@2.2+4xA520@1.8", 1110, 3124),
    Chip("Snapdragon 6s Gen 4", "4xA78@2.4+4xA55@1.8", 1012, 2898),
    Chip("Snapdragon 7 Gen 1", "1xA710@2.4+3xA710@2.36+4xA510@1.8", 1058, 2956),
    Chip("Snapdragon 7s Gen 2", "4xA78@2.4+4xA55@1.95", 1000, 2817),
    Chip("Snapdragon 7 Gen 3", "1xA715@2.63+3xA715@2.4+4xA510@1.8", 1152, 3186),
    Chip("Snapdragon 7+ Gen 3", "1xX4@2.8+4xA720@2.6+3xA520@1.9", 1869, 5067),
    Chip("Snapdragon 7s Gen 3", "1xA720@2.5+3xA720@2.4+4xA520@1.8", 1171, 3309),
    Chip("Snapdragon 7 Gen 4", "1xA720@2.8+4xA720@2.4+3xA520@1.84", 1318, 4036),
    Chip("Snapdragon 7s Gen 4", "1xA720@2.7+3xA720@2.4+4xA520@1.8", 1241, 3262),
    Chip("Snapdragon 8+ Gen 1", "1xX2@3.2+3xA710@2.75+4xA510@2.0", 1741, 4584),
    Chip("Snapdragon 8 Gen 2", "1xX3@3.19+2xA715@2.8+2xA710@2.8+3xA510@2.0", 2005, 5203),
    Chip("Snapdragon 8 Gen 2 for Galaxy", "1xX3@3.36+2xA715@2.8+2xA710@2.8+3xA510@2.0", 2060, 5444),
    Chip("Snapdragon 8 Gen 3", "1xX4@3.3+3xA720@3.15+2xA720@2.96+2xA520@2.27", 2199, 6749),
    Chip("Snapdragon 8 Gen 3 for Galaxy", "1xX4@3.4+3xA720@3.15+2xA720@2.96+2xA520@2.27", 2239, 6894),
    Chip("Snapdragon 8s Gen 3", "1xX4@3.0+4xA720@2.8+3xA520@2.0", 1930, 4879),
    Chip("Snapdragon 8 Elite", "2xOryonG2-L@4.32+6xOryonG2-M@3.53", 3078, 9273),
    Chip("Snapdragon 8 Elite for Galaxy", "2xOryonG2-L@4.47+6xOryonG2-M@3.53", 3105, 9941),
    Chip("Snapdragon 8s Gen 4", "1xX4@3.21+3xA720@3.0+2xA720@2.8+2xA720@2.02", 2132, 6812),
    Chip("Snapdragon 8 Elite Gen 5", "2xOryonG3-L@4.61+6xOryonG3-M@3.63", 3630, 10948),
    Chip("Snapdragon 8 Elite Gen 5 for Galaxy", "2xOryonG3-L@4.74+6xOryonG3-M@3.63", 3687, 11298),
    Chip("Snapdragon 8 Gen 5", "2xOryonG3-L@3.8+6xOryonG3-M@3.32", 2886, 9550),
    Chip("Snapdragon 8 Elite Extreme Gen 6", "2xOryonG4-L@5.01+3xOryonG4-M@4.03+3xOryonG4-M@3.74", 3998, 11409),
    Chip("Helio G81", "2xA75@2.0+6xA55@1.7", 399, 1359),
    Chip("Helio G85", "2xA75@2.0+6xA55@1.8", 408, 1428),
    Chip("Helio G88", "2xA75@2.0+6xA55@1.8", 435, 1262),
    Chip("Helio G99", "2xA76@2.2+6xA55@2.0", 730, 1982),
    Chip("Helio G100", "2xA76@2.2+6xA55@2.0", 706, 1832),
    Chip("Dimensity 6100+", "2xA76@2.2+6xA55@2.0", 692, 1866),
    Chip("Dimensity 6300", "2xA76@2.4+6xA55@2.0", 783, 1938),
    Chip("Dimensity 6400", "2xA76@2.5+6xA55@2.0", 800, 2024),
    Chip("Dimensity 7025", "2xA78@2.5+6xA55@2.0", 980, 2300),
    Chip("Dimensity 7050", "2xA78@2.6+6xA55@2.0", 958, 2422),
    Chip("Dimensity 7300", "4xA78@2.5+4xA55@2.0", 1030, 2972),
    Chip("Dimensity 7400X", "4xA78@2.6+4xA55@2.0", 1087, 3081),
    Chip("Dimensity 8350", "1xA715@3.35+3xA715@3.2+4xA510@2.2", 1337, 4201),
    Chip("Dimensity 8500", "1xA725@3.4+3xA725@3.2+4xA725@2.2", 1702, 6606),
    Chip("Dimensity 9000", "1xX2@3.05+3xA710@2.85+4xA510@1.8", 1608, 4482),
    Chip("Dimensity 9300+", "1xX4@3.4+3xX4@2.85+4xA720@2.0", 2190, 7146),
    Chip("Dimensity 9400", "1xX925@3.62+3xX4@3.3+4xA720@2.4", 2597, 8109),
    Chip("Dimensity 9400+", "1xX925@3.73+3xX4@3.3+4xA720@2.4", 2652, 8040),
    Chip("Dimensity 9500s", "1xX925@3.73+3xX4@3.3+4xA720@2.4", 2673, 8101),
    Chip("Dimensity 9500", "1xC1-Ultra@4.21+3xC1-Premium@3.5+4xC1-Pro@2.7", 3397, 10187),
    Chip("Exynos 1280", "2xA78@2.4+6xA55@2.0", 966, 2061),
    Chip("Exynos 1380", "4xA78@2.4+4xA55@2.0", 1014, 2882),
    Chip("Exynos 1580", "1xA720@2.9+3xA720@2.6+4xA520@1.95", 1368, 3921),
    Chip("Exynos 2400", "1xX4@3.2+2xA720@2.9+3xA720@2.6+4xA520@1.95", 2066, 6534),
    Chip("Exynos 2500", "1xX925@3.3+2xA725@2.74+5xA725@2.36+2xA520@1.8", 2364, 8063),
    Chip("Exynos 2600", "1xC1-Ultra@3.8+3xC1-Pro@3.25+6xC1-Pro@2.75", 3076, 10487),
    Chip("Tensor G2", "2xX1@2.85+2xA78@2.35+4xA55@1.8", 1450, 3600),
    Chip("Tensor G3", "1xX3@2.91+4xA715@2.37+4xA510@1.7", 1676, 4316),
    Chip("Tensor G4", "1xX4@3.1+3xA720@2.6+4xA520@1.92", 1874, 4518),
    Chip("Tensor G5", "1xX4@3.78+5xA725@3.05+2xA520@2.25", 2308, 6108),
    Chip("Tensor G6", "1xC1-Ultra@4.11+4xC1-Pro@3.38+2xC1-Pro@2.65", 2704, 7256),
    Chip("Kirin 9020", "1xTaishan-d05@2.5+3xTaishan-d46@2.15+4xTaishan-d23@1.6", 1285, 4505),
    Chip("Tiger T606", "2xA75@1.6+6xA55@1.6", 377, 1369),
    Chip("Tiger T616", "2xA75@2.0+6xA55@1.8", 439, 1548),
    Chip("XRING O1", "2xX925@3.9+4xA725@3.4+2xA725@1.9+2xA520@1.8", 2718, 9097),
    Chip("XRING O3", "2xC1-Ultra@4.35+4xC1-Premium@3.6+4xC1-Pro@3.2", 3400, 12637),
)

private fun errors(actual: (Chip) -> Int, estimated: (Chip) -> Int): List<Pair<Double, String>> =
    CHIPS.map { chip ->
        val error = abs(estimated(chip).toDouble() / actual(chip) - 1)
        error to "${chip.name}: measured ${actual(chip)}, estimated ${estimated(chip)}"
    }.sortedBy { it.first }

/** Holds the CPU estimate to measured benchmark scores, so a table edit cannot quietly break it. */
class BenchmarkAccuracyTest {

    private fun assertAccurate(errors: List<Pair<Double, String>>, median: Double, worst: Double) {
        val middle = errors[errors.size / 2].first
        assertTrue(middle <= median, "median error is $middle, more than $median")
        val (error, chip) = errors.last()
        assertTrue(error <= worst, "$chip is off by $error, more than $worst")
    }

    @Test
    fun singleCore_matchesMeasuredScores() =
        assertAccurate(errors(Chip::single) { it.estimate.singleCore }, median = 0.04, worst = 0.20)

    @Test
    fun multiCore_matchesMeasuredScores() =
        assertAccurate(errors(Chip::multi) { it.estimate.multiCore }, median = 0.08, worst = 0.25)

    @Test
    fun tier_isTheOneTheMeasuredScoresGive() {
        // Chips whose measured score sits within a few percent of a threshold may land on either
        // side; any other disagreement is a wrong tier.
        val t = TierConfig().android
        val wrong = CHIPS.filter { chip ->
            val measured = when {
                chip.single < t.lowSingleCoreBelow -> DeviceTier.Low
                chip.single < t.highSingleCoreMin || chip.multi < t.highMultiCoreMin -> DeviceTier.Mid
                else -> DeviceTier.High
            }
            androidDevice(chip.spec, ramGiB = 11.1).profile().tier != measured
        }
        assertEquals(emptyList(), wrong.map { "${it.name} ${it.single}/${it.multi} ${it.estimate}" })
    }
}
