package dev.lowtide.deviceperf

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CapabilityTest {
    private val high = androidDevice(
        "1xX4@3.3+5xA720@3.15+2xA520@2.27",
        ramGiB = 7.4,
        features = setOf(CpuFeature.DotProd, CpuFeature.I8mm),
    ).profile()

    @Test
    fun check_namesEveryMissingRequirement() {
        val check = high.check(
            FeatureRequirements(
                minTier = DeviceTier.High,
                minRamGb = 12,
                minSingleCore = 2000,
                minMultiCore = 20_000,
                cpuFeatures = setOf(CpuFeature.I8mm, CpuFeature.Sme2),
            ),
        )
        assertEquals(setOf(Requirement.Ram, Requirement.MultiCore, Requirement.CpuFeatures), check.missing)
        assertEquals(emptySet(), check.unknown)
        assertFalse(check.isMet)
    }

    @Test
    fun check_comparesRamAsMarketed() {
        // An 8 GB phone reports 7.4 GiB and still is an 8 GB phone.
        assertTrue(high.check(FeatureRequirements(minRamGb = 8)).isMet)
    }

    @Test
    fun check_unknownSignals_areReportedApart_andOnlyWhenAskedFor() {
        val blind = androidDevice("", ramGiB = null).profile()
        val check = blind.check(
            FeatureRequirements(minRamGb = 1, minSingleCore = 1, cpuFeatures = setOf(CpuFeature.DotProd)),
        )
        assertEquals(emptySet(), check.missing)
        assertEquals(
            setOf(Requirement.Ram, Requirement.SingleCore, Requirement.CpuFeatures),
            check.unknown,
        )
        assertFalse(check.isMet)
        assertTrue(blind.check(FeatureRequirements()).isMet)
    }

    @Test
    fun check_lowRamDevice_isRefusedOnlyWhenAsked() {
        // A 3 GB phone its maker declared low-RAM: the RAM size alone lets it through.
        val declared = androidDevice("8xA53@2.0", ramGiB = 2.7, lowRam = true).profile()
        assertTrue(declared.check(FeatureRequirements(minRamGb = 3)).isMet)
        val strict = FeatureRequirements(minRamGb = 3, allowLowRamDevice = false)
        assertEquals(RequirementCheck(setOf(Requirement.NotLowRam), emptySet()), declared.check(strict))
        assertTrue(androidDevice("8xA53@2.0", ramGiB = 2.7).profile().check(strict).isMet)
    }

    @Test
    fun check_lowRamUnread_isUnknownOnAndroid_andMetOnIos() {
        val strict = FeatureRequirements(allowLowRamDevice = false)
        val unread = androidDevice("8xA53@2.0", lowRam = null).profile()
        assertEquals(RequirementCheck(emptySet(), setOf(Requirement.NotLowRam)), unread.check(strict))
        // iOS has no such flag, so its null must not fail every iPhone.
        assertTrue(appleDevice("iPhone17,1", 7.5).profile().check(strict).isMet)
    }

    @Test
    fun check_requires64Bit() {
        val strict = FeatureRequirements(requires64Bit = true)
        fun device(is64Bit: Boolean?) = androidDevice("8xA53@2.0", is64Bit = is64Bit).profile()
        assertTrue(device(true).check(strict).isMet)
        assertEquals(setOf(Requirement.Process64Bit), device(false).check(strict).missing)
        assertEquals(setOf(Requirement.Process64Bit), device(null).check(strict).unknown)
        assertTrue(device(false).check(FeatureRequirements()).isMet)
    }

    @Test
    fun tierUnder_dropsWhileConstrained_andLeavesTheProfileAlone() {
        val constraints = listOf(
            DeviceConditions(thermal = ThermalLevel.Serious),
            DeviceConditions(isPowerSaveMode = true),
            DeviceConditions(isLowMemory = true),
            // Two reasons at once are still one step.
            DeviceConditions(ThermalLevel.Serious, isPowerSaveMode = true, isLowMemory = true),
        )
        for (c in constraints) assertEquals(DeviceTier.Mid, high.tierUnder(c), "$c")
        assertEquals(DeviceTier.Low, high.tierUnder(DeviceConditions(ThermalLevel.Critical)))
        assertEquals(DeviceTier.High, high.tierUnder(DeviceConditions(ThermalLevel.Fair, isPowerSaveMode = false)))
        assertEquals(DeviceTier.High, high.tierUnder(DeviceConditions()))
        assertEquals(DeviceTier.High, high.tier)
    }

    @Test
    fun tierUnder_midAndLow_becomeLow() {
        val saving = DeviceConditions(isPowerSaveMode = true)
        assertEquals(DeviceTier.Low, androidDevice("4xA78@2.4+4xA55@1.8").profile().tierUnder(saving))
        assertEquals(DeviceTier.Low, androidDevice("8xA53@2.0").profile().tierUnder(saving))
    }

    @Test
    fun check_scoresOfAPartlyReadCpu_areUnknownUnlessTheyAlreadyReachTheNeed() {
        // Snapdragon 8 Gen 3 with its six big cores offline.
        val parked = androidDevice("2xA520@2.27", ramGiB = 11.1, parked = 6).profile()
        assertEquals(
            RequirementCheck(emptySet(), setOf(Requirement.SingleCore, Requirement.MultiCore)),
            parked.check(FeatureRequirements(minSingleCore = 1300, minMultiCore = 6000)),
        )
        assertTrue(parked.check(FeatureRequirements(minSingleCore = 300)).isMet)
    }

    @Test
    fun tierUnder_canLeavePowerSavingOut_andNothingElse() {
        fun under(conditions: DeviceConditions) = high.tierUnder(conditions, countPowerSaving = false)
        assertEquals(DeviceTier.High, under(DeviceConditions(ThermalLevel.Nominal, isPowerSaveMode = true)))
        assertEquals(DeviceTier.Mid, under(DeviceConditions(ThermalLevel.Serious, isPowerSaveMode = true)))
        assertEquals(DeviceTier.Mid, under(DeviceConditions(isPowerSaveMode = true, isLowMemory = true)))
        assertEquals(DeviceTier.Low, under(DeviceConditions(ThermalLevel.Critical, isPowerSaveMode = true)))
        val saving = DeviceConditions(isPowerSaveMode = true)
        assertEquals(high.tierUnder(saving), high.tierUnder(saving, countPowerSaving = true))
    }
}
