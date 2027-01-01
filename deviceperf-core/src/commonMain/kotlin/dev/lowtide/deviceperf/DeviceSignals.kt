package dev.lowtide.deviceperf

import dev.lowtide.deviceperf.internal.appleChip
import dev.lowtide.deviceperf.internal.estimateCpu
import dev.lowtide.deviceperf.internal.socGpu
import dev.lowtide.deviceperf.internal.socNpu

/** The platform a [DeviceSignals] snapshot was read on. */
public enum class Platform {
    Android,
    Ios,
}

/**
 * Raw facts read from the device. Any signal the platform could not provide is `null` (or empty).
 *
 * @property totalRamBytes the RAM the OS sees, somewhat less than the marketed size.
 * @property maxCpuFreqKhz the fastest core's maximum clock; `null` on iOS, which does not say.
 * @property mediaPerformanceClass Android's yearly performance level; `0` means the device declares
 *   none, which says nothing about its speed: some flagships declare none.
 * @property socModel the chip: `Build.SOC_MODEL` on Android 12+, the chip's name (`A18 Pro`) on iOS.
 *   Older Android versions name it only on MediaTek, Exynos and Kirin phones.
 * @property cpuClusters the CPU's core groups; empty on iOS, where the chip is known instead. A group
 *   without a clock was offline when it was read.
 * @property cpuFeatures the AI-relevant instructions the CPU reports, or `null` when unreadable.
 * @property is64BitProcess whether this process is 64-bit; a 32-bit one cannot hold a large model.
 */
public class DeviceSignals(
    public val platform: Platform,
    public val totalRamBytes: Long?,
    public val cpuCores: Int?,
    public val maxCpuFreqKhz: Long?,
    public val isLowRamDevice: Boolean?,
    public val mediaPerformanceClass: Int?,
    public val socModel: String?,
    public val deviceModel: String,
    public val manufacturer: String,
    public val osVersion: String,
    public val cpuClusters: List<CpuCluster> = emptyList(),
    public val cpuFeatures: Set<CpuFeature>? = null,
    public val is64BitProcess: Boolean? = null,
) {
    internal fun withMediaPerformanceClass(mpc: Int?): DeviceSignals = DeviceSignals(
        platform = platform,
        totalRamBytes = totalRamBytes,
        cpuCores = cpuCores,
        maxCpuFreqKhz = maxCpuFreqKhz,
        isLowRamDevice = isLowRamDevice,
        mediaPerformanceClass = mpc,
        socModel = socModel,
        deviceModel = deviceModel,
        manufacturer = manufacturer,
        osVersion = osVersion,
        cpuClusters = cpuClusters,
        cpuFeatures = cpuFeatures,
        is64BitProcess = is64BitProcess,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DeviceSignals) return false
        return platform == other.platform &&
            totalRamBytes == other.totalRamBytes &&
            cpuCores == other.cpuCores &&
            maxCpuFreqKhz == other.maxCpuFreqKhz &&
            isLowRamDevice == other.isLowRamDevice &&
            mediaPerformanceClass == other.mediaPerformanceClass &&
            socModel == other.socModel &&
            deviceModel == other.deviceModel &&
            manufacturer == other.manufacturer &&
            osVersion == other.osVersion &&
            cpuClusters == other.cpuClusters &&
            cpuFeatures == other.cpuFeatures &&
            is64BitProcess == other.is64BitProcess
    }

    override fun hashCode(): Int {
        var result = platform.hashCode()
        result = 31 * result + (totalRamBytes?.hashCode() ?: 0)
        result = 31 * result + (cpuCores ?: 0)
        result = 31 * result + (maxCpuFreqKhz?.hashCode() ?: 0)
        result = 31 * result + (isLowRamDevice?.hashCode() ?: 0)
        result = 31 * result + (mediaPerformanceClass ?: 0)
        result = 31 * result + (socModel?.hashCode() ?: 0)
        result = 31 * result + deviceModel.hashCode()
        result = 31 * result + manufacturer.hashCode()
        result = 31 * result + osVersion.hashCode()
        result = 31 * result + cpuClusters.hashCode()
        result = 31 * result + (cpuFeatures?.hashCode() ?: 0)
        result = 31 * result + (is64BitProcess?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "DeviceSignals(platform=$platform, totalRamBytes=$totalRamBytes, cpuCores=$cpuCores, " +
            "maxCpuFreqKhz=$maxCpuFreqKhz, isLowRamDevice=$isLowRamDevice, " +
            "mediaPerformanceClass=$mediaPerformanceClass, socModel=$socModel, " +
            "deviceModel=$deviceModel, manufacturer=$manufacturer, osVersion=$osVersion, " +
            "cpuClusters=$cpuClusters, cpuFeatures=$cpuFeatures, is64BitProcess=$is64BitProcess)"
}

/**
 * How fast this device's CPU is, or `null` when the signals do not say. A custom [TierPolicy] can
 * call it; for the classified device it is already in [DeviceProfile.cpu].
 */
public fun DeviceSignals.estimateCpu(): CpuEstimate? = when (platform) {
    Platform.Ios -> appleChip(deviceModel)?.estimate
    Platform.Android -> estimateCpu(
        cpuClusters.ifEmpty { listOf(CpuCluster(cores = cpuCores ?: 1, maxFreqKhz = maxCpuFreqKhz)) },
    )
}

internal fun DeviceSignals.identifyGpu(): GpuInfo? = when (platform) {
    Platform.Ios -> appleChip(deviceModel)?.gpu
    Platform.Android -> socGpu(socModel)
}

internal fun DeviceSignals.identifyNpu(): NpuInfo? = when (platform) {
    Platform.Ios -> appleChip(deviceModel)?.npu
    Platform.Android -> socNpu(socModel)
}
