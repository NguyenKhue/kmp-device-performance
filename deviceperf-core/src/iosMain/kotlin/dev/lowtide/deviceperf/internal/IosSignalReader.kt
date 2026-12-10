package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.DeviceSignals
import dev.lowtide.deviceperf.Platform
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.useContents
import kotlinx.cinterop.value
import platform.Foundation.NSProcessInfo
import platform.darwin.sysctlbyname
import platform.posix.size_tVar

/** What a text signal is called when the platform could not supply it. */
private const val UNKNOWN = "unknown"

/** Every device this reader can run on is Apple hardware, simulators included. */
private const val MANUFACTURER = "Apple"

/** The sysctl key holding the hardware identifier, for example `iPhone14,2`. */
private const val HW_MACHINE = "hw.machine"

/** The variable a simulator sets to the model it emulates. */
private const val SIMULATOR_MODEL_IDENTIFIER = "SIMULATOR_MODEL_IDENTIFIER"

/**
 * Reads one snapshot of [DeviceSignals] from iOS.
 *
 * Every signal is read on its own: one that cannot be read becomes `null`, or [UNKNOWN] for the
 * text fields, so a missing value costs only that value and the rest of the snapshot still
 * reaches the policy. Nothing here suspends or waits.
 *
 * The model needs care, because a simulator does not run on the hardware it reports: its host's
 * `hw.machine` is the Mac's architecture (`arm64`), while the environment names the model the
 * simulator pretends to be.
 */
internal class IosSignalReader : SignalReader {

    override fun read(): DeviceSignals = DeviceSignals(
        platform = Platform.Ios,
        totalRamBytes = physicalMemory(),
        cpuCores = cpuCores(),
        // Not signals on this platform: iOS exposes no maximum clock to apps, and both
        // "low RAM device" and the media performance class are Android-only notions.
        maxCpuFreqKhz = null,
        isLowRamDevice = null,
        mediaPerformanceClass = null,
        socModel = null,
        deviceModel = resolveModel(hwMachine = hwMachine(), simulatorModel = simulatorModel()),
        manufacturer = text { MANUFACTURER },
        osVersion = text { osVersion() },
    )

    /**
     * The physical RAM the OS sees.
     *
     * A device that reports 0 bytes is treated as unknown, because the policy would otherwise
     * round it into the smallest class and call the device Low. The value is unsigned, so one
     * that does not fit a signed [Long] is rejected instead of turning negative, which would
     * read as "tiny" for the same reason.
     */
    private fun physicalMemory(): Long? =
        try {
            val bytes = NSProcessInfo.processInfo.physicalMemory
            when {
                bytes == 0uL -> null
                bytes > Long.MAX_VALUE.toULong() -> null
                else -> bytes.toLong()
            }
        } catch (t: Throwable) {
            null
        }

    /** The usable core count; a value of 0 would be nonsense, so it counts as unknown. */
    private fun cpuCores(): Int? =
        try {
            val count = NSProcessInfo.processInfo.activeProcessorCount
            if (count == 0uL) null else count.toInt()
        } catch (t: Throwable) {
            null
        }

    /**
     * The OS version as UIDevice's `systemVersion` spells it ("17.2", "17.2.1"), but read from
     * NSProcessInfo: UIDevice is a main-thread UIKit API, and the reader may run on any thread.
     */
    @OptIn(ExperimentalForeignApi::class)
    private fun osVersion(): String =
        NSProcessInfo.processInfo.operatingSystemVersion.useContents {
            if (patchVersion == 0L) "$majorVersion.$minorVersion"
            else "$majorVersion.$minorVersion.$patchVersion"
        }

    /** The model the simulator emulates; a real device sets nothing, so this is then `null`. */
    private fun simulatorModel(): String? =
        try {
            NSProcessInfo.processInfo.environment[SIMULATOR_MODEL_IDENTIFIER] as? String
        } catch (t: Throwable) {
            null
        }

    /**
     * The hardware identifier, read through sysctl.
     *
     * `sysctlbyname` cannot be asked how big its answer will be, so the first call passes a null
     * buffer and only the length variable, which the kernel fills in; the second call passes a
     * buffer of that size. Both calls go through the same [size_tVar] because the kernel rewrites
     * the length on the second call too.
     */
    @OptIn(ExperimentalForeignApi::class)
    private fun hwMachine(): String? = memScoped {
        val size = alloc<size_tVar>()
        if (sysctlbyname(HW_MACHINE, null, size.ptr, null, 0uL) != 0) return@memScoped null
        if (size.value == 0uL) return@memScoped null
        val buffer = allocArray<ByteVar>(size.value.toInt())
        if (sysctlbyname(HW_MACHINE, buffer, size.ptr, null, 0uL) != 0) return@memScoped null
        // The answer is a NUL-terminated C string, which is what toKString expects.
        buffer.toKString()
    }

    /**
     * A string the platform types as non-null but can still leave blank, plus the one constant
     * the platform does not supply at all. The profile needs something to show, so anything
     * unreadable becomes [UNKNOWN].
     */
    private fun text(readValue: () -> String): String =
        try {
            readValue().trim().ifEmpty { UNKNOWN }
        } catch (t: Throwable) {
            UNKNOWN
        }
}

/**
 * The model to report.
 *
 * The simulator's answer wins because it names the device being emulated, while `hw.machine` is
 * the fallback for a real device. A blank string is no answer on either side, so it falls through
 * rather than producing an empty model.
 */
internal fun resolveModel(hwMachine: String?, simulatorModel: String?): String {
    val simulated = simulatorModel?.trim()
    if (!simulated.isNullOrEmpty()) return simulated
    val hardware = hwMachine?.trim()
    if (!hardware.isNullOrEmpty()) return hardware
    return UNKNOWN
}
