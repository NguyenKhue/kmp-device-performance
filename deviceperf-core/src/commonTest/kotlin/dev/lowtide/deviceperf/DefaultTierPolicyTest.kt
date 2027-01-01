package dev.lowtide.deviceperf

import kotlin.test.Test
import kotlin.test.assertEquals

private const val BUDGET = "2xA75@2.0+6xA55@1.8" // Helio G85
private const val MID_RANGE = "4xA78@2.4+4xA55@1.8" // Snapdragon 778G
private const val FLAGSHIP = "1xX4@3.3+5xA720@3.15+2xA520@2.27" // Snapdragon 8 Gen 3

class DefaultTierPolicyTest {
    private fun assertDecision(
        tier: DeviceTier,
        reason: TierReason,
        signals: DeviceSignals,
        config: TierConfig = TierConfig(),
    ) = assertEquals(TierDecision(tier, reason), DefaultTierPolicy.decide(signals, config))

    @Test
    fun override_byModel_wins() = assertDecision(
        DeviceTier.High,
        TierReason.Override("X"),
        androidDevice(BUDGET, ramGiB = 1.8, lowRam = true),
        TierConfig(overrides = mapOf("X" to DeviceTier.High)),
    )

    @Test
    fun override_bySoc() = assertDecision(
        DeviceTier.Mid,
        TierReason.Override("soc:MT6765"),
        androidDevice(BUDGET, soc = "MT6765"),
        TierConfig(overrides = mapOf("soc:MT6765" to DeviceTier.Mid)),
    )

    @Test
    fun lowRamFlag_isLow() =
        assertDecision(DeviceTier.Low, TierReason.LowRamFlag, androidDevice(FLAGSHIP, lowRam = true))

    @Test
    fun highPerformanceClass_isHigh_evenWhenTheScoresSayMid() = assertDecision(
        DeviceTier.High,
        TierReason.MediaPerformanceClass(31),
        androidDevice(MID_RANGE, mpc = 31),
    )

    @Test
    fun lowPerformanceClass_doesNotMakeADeviceHigh() {
        // Android 17 added 1, 10 and 20 for modest devices; 30 exists on chips like the Helio G96.
        for (mpc in listOf(1, 10, 20, 30)) {
            assertDecision(
                DeviceTier.Low,
                TierReason.Heuristic(8, "cpu"),
                androidDevice(BUDGET, mpc = mpc),
            )
        }
    }

    @Test
    fun android_ramAndCpu_bothDecide() {
        assertDecision(DeviceTier.Low, TierReason.Heuristic(4, "ram"), androidDevice(FLAGSHIP, 3.6))
        assertDecision(DeviceTier.Low, TierReason.Heuristic(8, "cpu"), androidDevice(BUDGET, 7.4))
        assertDecision(DeviceTier.Mid, TierReason.Heuristic(6, "ram"), androidDevice(FLAGSHIP, 5.5))
        assertDecision(DeviceTier.Mid, TierReason.Heuristic(8, "cpu"), androidDevice(MID_RANGE, 7.4))
        assertDecision(DeviceTier.High, TierReason.Heuristic(8, null), androidDevice(FLAGSHIP, 7.4))
    }

    @Test
    fun missingSignals_neverReachHigh_andNeverForceLow() {
        assertDecision(DeviceTier.Mid, TierReason.Heuristic(12, "cpu-unknown"), androidDevice("", 11.0))
        assertDecision(DeviceTier.Mid, TierReason.Heuristic(null, "ram-unknown"), androidDevice(FLAGSHIP, null))
        assertDecision(DeviceTier.Mid, TierReason.Heuristic(null, "no-signals"), androidDevice("", null))
        // A reading of 0 bytes is unknown RAM, not a tiny device.
        assertDecision(DeviceTier.Mid, TierReason.Heuristic(null, "ram-unknown"), androidDevice(FLAGSHIP, 0.0))
        // What is known still counts.
        assertDecision(DeviceTier.Low, TierReason.Heuristic(null, "cpu"), androidDevice(BUDGET, null))
    }

    @Test
    fun ios_ramAndChip_bothDecide() {
        assertDecision(DeviceTier.Low, TierReason.Heuristic(3, "ram"), appleDevice("iPhone11,8", 2.8))
        assertDecision(DeviceTier.Mid, TierReason.Heuristic(4, "ram"), appleDevice("iPhone14,5", 3.7))
        assertDecision(DeviceTier.High, TierReason.Heuristic(6, null), appleDevice("iPhone14,7", 5.6))
        assertDecision(DeviceTier.Mid, TierReason.Heuristic(6, "cpu-unknown"), appleDevice("unknown", 5.6))
    }

    @Test
    fun customThresholds_areHonoured() {
        val lenient = TierConfig(
            android = TierThresholds(highMinRamGb = 6, highSingleCoreMin = 900, highMultiCoreMin = 2500),
        )
        assertDecision(DeviceTier.High, TierReason.Heuristic(6, null), androidDevice(MID_RANGE, 5.5), lenient)
    }

    @Test
    fun parkedCores_neverForceLow() {
        val unread = TierReason.Heuristic(12, "cpu-unknown")
        // Exynos 1580 with its four big cores offline, then only the fastest one.
        assertDecision(DeviceTier.Mid, unread, androidDevice("4xA520@1.95", 11.1, parked = 4))
        assertDecision(DeviceTier.Mid, unread, androidDevice("3xA720@2.6+4xA520@1.95", 11.1, parked = 1))
        // Snapdragon 8 Gen 3 with its six big cores offline.
        assertDecision(DeviceTier.Mid, unread, androidDevice("2xA520@2.27", 11.1, parked = 6))
        // RAM still counts.
        assertDecision(
            DeviceTier.Low,
            TierReason.Heuristic(4, "ram"),
            androidDevice("4xA520@1.95", 3.7, parked = 4),
        )
    }

    @Test
    fun parkedCores_doNotHoldBackWhatTheOthersProve() {
        val fast = TierReason.Heuristic(12, null)
        // Snapdragon 8 Gen 3 and Galaxy S25 Ultra, each without its fastest cluster.
        assertDecision(DeviceTier.High, fast, androidDevice("5xA720@3.15+2xA520@2.27", 11.1, parked = 1))
        assertDecision(DeviceTier.High, fast, androidDevice("6xOryonG2-M@3.53", 11.1, parked = 2))
    }
}
