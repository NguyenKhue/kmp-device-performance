package dev.lowtide.deviceperf

/** The platform a [DeviceSignals] snapshot was read on. */
public enum class Platform {
    Android,
    Ios,
}

/**
 * Raw facts read from the device. Any signal the platform could not provide is `null`.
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
            osVersion == other.osVersion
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
        return result
    }

    override fun toString(): String =
        "DeviceSignals(platform=$platform, totalRamBytes=$totalRamBytes, cpuCores=$cpuCores, " +
            "maxCpuFreqKhz=$maxCpuFreqKhz, isLowRamDevice=$isLowRamDevice, " +
            "mediaPerformanceClass=$mediaPerformanceClass, socModel=$socModel, " +
            "deviceModel=$deviceModel, manufacturer=$manufacturer, osVersion=$osVersion)"
}
