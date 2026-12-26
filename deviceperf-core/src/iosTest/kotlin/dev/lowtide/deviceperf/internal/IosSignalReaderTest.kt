package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.CpuFeature
import dev.lowtide.deviceperf.Platform
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSProcessInfoPowerStateDidChangeNotification
import platform.Foundation.NSProcessInfoThermalStateDidChangeNotification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class IosSignalReaderTest {

    @Test
    fun changes_tellsAtOnce_andWhenIosAnnouncesOne() = runTest(UnconfinedTestDispatcher()) {
        var told = 0
        val collecting = launch { IosConditionsReader().changes().collect { told++ } }
        assertEquals(1, told)
        for (name in listOf(
            NSProcessInfoThermalStateDidChangeNotification,
            NSProcessInfoPowerStateDidChangeNotification,
        )) {
            val before = told
            NSNotificationCenter.defaultCenter.postNotificationName(name, `object` = null)
            assertEquals(before + 1, told, name)
        }
        collecting.cancelAndJoin()
    }

    @Test
    fun simulator_readsModelFromEnvironment() {
        // A simulator's hw.machine is the Mac's architecture, so it must not win.
        assertEquals(
            expected = "iPhone15,2",
            actual = resolveModel(hwMachine = "arm64", simulatorModel = "iPhone15,2"),
        )
    }

    @Test
    fun device_usesHwMachine() {
        // A real device sets no SIMULATOR_MODEL_IDENTIFIER, so the hardware id is the answer.
        assertEquals(
            expected = "iPhone14,2",
            actual = resolveModel(hwMachine = "iPhone14,2", simulatorModel = null),
        )
    }

    @Test
    fun nothing_isUnknown() {
        // A blank environment value is no answer either: the model must never be blank.
        assertEquals(
            expected = "unknown",
            actual = resolveModel(hwMachine = null, simulatorModel = ""),
        )
    }

    @Test
    fun reader_readsRealValues() {
        val signals = IosSignalReader().read()

        assertEquals(Platform.Ios, signals.platform)

        val ram = assertNotNull(signals.totalRamBytes, "RAM must be readable on iOS")
        assertTrue(ram > 0L, "reported RAM was $ram")

        val cores = assertNotNull(signals.cpuCores, "the core count must be readable on iOS")
        assertTrue(cores > 0, "reported core count was $cores")

        assertTrue(signals.deviceModel.isNotBlank(), "model was '${signals.deviceModel}'")
    }

    @Test
    fun reader_knowsTheChipOfTheEmulatedDevice() {
        val signals = IosSignalReader().read()

        assertNotNull(signals.socModel, "no chip for ${signals.deviceModel}")
        // Every Mac that runs this simulator has these, so a wrong sysctl key would show here.
        assertTrue(CpuFeature.DotProd in signals.cpuFeatures.orEmpty(), "${signals.cpuFeatures}")
    }

    @Test
    fun conditions_readRealValues() {
        val conditions = IosConditionsReader().read()

        assertNotNull(conditions.thermal)
        assertNotNull(conditions.isPowerSaveMode)
        // The simulator sets no memory limit, which must read as unknown and not as "none left".
        assertEquals(null, conditions.appMemoryRemainingBytes)
    }
}
