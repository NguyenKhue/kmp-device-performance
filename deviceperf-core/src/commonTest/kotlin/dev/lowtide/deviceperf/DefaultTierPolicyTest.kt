package dev.lowtide.deviceperf

import kotlin.test.Test
import kotlin.test.assertEquals

class DefaultTierPolicyTest {
    private fun android(
        ram: Double? = 8.0,
        cores: Int? = 8,
        freq: Long? = 3_000_000,
        lowRam: Boolean = false,
        mpc: Int = 0,
        soc: String? = null,
        model: String = "X",
    ) = DeviceSignals(
        platform = Platform.Android,
        totalRamBytes = ram?.let { gib(it) },
        cpuCores = cores,
        maxCpuFreqKhz = freq,
        isLowRamDevice = lowRam,
        mediaPerformanceClass = mpc,
        socModel = soc,
        deviceModel = model,
        manufacturer = "M",
        osVersion = "14",
    )

    private fun ios(ram: Double?) = DeviceSignals(
        platform = Platform.Ios,
        totalRamBytes = ram?.let { gib(it) },
        cpuCores = null,
        maxCpuFreqKhz = null,
        isLowRamDevice = null,
        mediaPerformanceClass = null,
        socModel = null,
        deviceModel = "iPhone15,2",
        manufacturer = "Apple",
        osVersion = "17",
    )

    private fun decide(s: DeviceSignals, config: TierConfig = TierConfig()) =
        DefaultTierPolicy.decide(s, config)

    private fun assertDecision(tier: DeviceTier, reason: TierReason, d: TierDecision) {
        assertEquals(tier, d.tier)
        assertEquals(reason, d.reason)
    }

    @Test
    fun override_byModel_wins() {
        val config = TierConfig(overrides = mapOf("X" to DeviceTier.High))
        assertDecision(DeviceTier.High, TierReason.Override("X"), decide(android(ram = 2.0), config))
    }

    @Test
    fun override_bySoc() {
        val config = TierConfig(overrides = mapOf("soc:MT6765" to DeviceTier.Mid))
        val d = decide(android(ram = 2.0, soc = "MT6765"), config)
        assertDecision(DeviceTier.Mid, TierReason.Override("soc:MT6765"), d)
    }

    @Test
    fun lowRamFlag_isLow() =
        assertDecision(DeviceTier.Low, TierReason.LowRamFlag, decide(android(ram = 8.0, lowRam = true)))

    @Test
    fun mpcPositive_isHigh() = assertDecision(
        DeviceTier.High,
        TierReason.MediaPerformanceClass(34),
        decide(android(ram = 5.5, mpc = 34)),
    )

    @Test
    fun android_4gb_isLow() = assertDecision(
        DeviceTier.Low,
        TierReason.Heuristic(4, "ram"),
        decide(android(ram = 3.6, freq = 2_200_000)),
    )

    @Test
    fun android_4cores_isLow() = assertDecision(
        DeviceTier.Low,
        TierReason.Heuristic(8, "cores"),
        decide(android(ram = 7.4, cores = 4, freq = 3_000_000)),
    )

    @Test
    fun android_slowCpu_isLow() = assertDecision(
        DeviceTier.Low,
        TierReason.Heuristic(8, "cpu-freq"),
        decide(android(ram = 7.4, freq = 1_800_000)),
    )

    @Test
    fun android_lowSoc_isLow() = assertDecision(
        DeviceTier.Low,
        TierReason.Heuristic(8, "soc"),
        decide(android(ram = 7.4, freq = 2_400_000, soc = "mt6765")),
    )

    @Test
    fun android_lowSocWithVariantSuffix_isLow() = assertDecision(
        DeviceTier.Low,
        TierReason.Heuristic(8, "soc"),
        decide(android(ram = 7.4, freq = 2_400_000, soc = "MT6765V/CB")),
    )

    @Test
    fun android_socWithMoreDigits_isNotTheListedChip() = assertDecision(
        DeviceTier.Mid,
        TierReason.Heuristic(8, "cpu-freq"),
        decide(android(ram = 7.4, freq = 2_400_000, soc = "MT67650")),
    )

    @Test
    fun android_8gb_fast_isHigh() = assertDecision(
        DeviceTier.High,
        TierReason.Heuristic(8, null),
        decide(android(ram = 7.4, freq = 2_841_600)),
    )

    @Test
    fun android_8gb_sd685_isMid() = assertDecision(
        DeviceTier.Mid,
        TierReason.Heuristic(8, "cpu-freq"),
        decide(android(ram = 7.4, freq = 2_803_200)),
    )

    @Test
    fun android_6gb_fast_isMid() = assertDecision(
        DeviceTier.Mid,
        TierReason.Heuristic(6, "ram"),
        decide(android(ram = 5.5, freq = 3_000_000)),
    )

    @Test
    fun unknownFreq_capsAtMid() = assertDecision(
        DeviceTier.Mid,
        TierReason.Heuristic(12, "cpu-freq-unknown"),
        decide(android(ram = 11.0, freq = null)),
    )

    @Test
    fun noSignals_isMid() = assertDecision(
        DeviceTier.Mid,
        TierReason.Heuristic(null, "no-signals"),
        decide(android(ram = null, cores = null, freq = null)),
    )

    @Test
    fun unknownRam_withOtherSignals_isMid() = assertDecision(
        DeviceTier.Mid,
        TierReason.Heuristic(null, "ram-unknown"),
        decide(android(ram = null, cores = 8, freq = 3_000_000)),
    )

    @Test
    fun unknownRam_withSlowCpu_isStillLow() = assertDecision(
        DeviceTier.Low,
        TierReason.Heuristic(null, "cpu-freq"),
        decide(android(ram = null, freq = 1_500_000)),
    )

    @Test
    fun zeroRam_isTreatedLikeUnknownRam() {
        val zero = decide(android(ram = 0.0, cores = 8, freq = 3_000_000))
        val unknown = decide(android(ram = null, cores = 8, freq = 3_000_000))
        assertEquals(unknown.tier, zero.tier)
        assertEquals(unknown.reason, zero.reason)
        assertDecision(DeviceTier.Mid, TierReason.Heuristic(null, "ram-unknown"), zero)
    }

    @Test
    fun ios_3gb_isLow() =
        assertDecision(DeviceTier.Low, TierReason.Heuristic(3, "ram"), decide(ios(2.9)))

    @Test
    fun ios_4gb_isMid() =
        assertDecision(DeviceTier.Mid, TierReason.Heuristic(4, "ram"), decide(ios(3.7)))

    @Test
    fun ios_6gb_isHigh() =
        assertDecision(DeviceTier.High, TierReason.Heuristic(6, null), decide(ios(5.6)))

    @Test
    fun ios_unknownRam_isMid() =
        assertDecision(DeviceTier.Mid, TierReason.Heuristic(null, "no-signals"), decide(ios(null)))

    @Test
    fun customThresholds_areHonoured() {
        val config = TierConfig(android = AndroidThresholds(lowMaxRamGb = 3))
        val d = decide(android(ram = 3.6, freq = 2_200_000), config)
        assertEquals(DeviceTier.Mid, d.tier)
    }
}
