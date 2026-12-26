package dev.lowtide.deviceperf.internal

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.StrictMode
import dev.lowtide.deviceperf.CpuCluster
import dev.lowtide.deviceperf.DeviceSignals
import dev.lowtide.deviceperf.Platform

/** What a build field is called when the build could not supply it. */
private const val UNKNOWN = "unknown"

/**
 * Reads one snapshot of [DeviceSignals] from the Android framework.
 *
 * Every signal is read in its own `try`/`catch`: a field an OEM build does not implement, or a
 * service that is missing on this kind of device, costs only that signal, and the rest of the
 * snapshot still reaches the policy. Nothing here suspends or waits — the slow media performance
 * class comes from the engine's `MediaPerformanceClassSource`, not from this reader.
 *
 * [context] is expected to be an application context: the reader lives as long as its classifier.
 */
internal class AndroidSignalReader(private val context: Context) : SignalReader {

    /**
     * StrictMode reports every opened file as a disk read, but `/sys` and `/proc` are the kernel's
     * memory: `profileNow()` on the main thread would raise false alarms in the app.
     */
    override fun read(): DeviceSignals {
        val policy = StrictMode.allowThreadDiskReads()
        return try {
            readSignals()
        } finally {
            StrictMode.setThreadPolicy(policy)
        }
    }

    private fun readSignals(): DeviceSignals {
        val activityManager = activityManager()
        val present = presentCpus()
        val cores = cpuCores(present)
        val cpuInfo = cpuInfo()
        val clusters = clusters(present, cores, cpuInfo)
        return DeviceSignals(
            platform = Platform.Android,
            totalRamBytes = totalRamBytes(activityManager),
            cpuCores = cores,
            maxCpuFreqKhz = clusters.mapNotNull { it.maxFreqKhz }.maxOrNull(),
            isLowRamDevice = isLowRamDevice(activityManager),
            mediaPerformanceClass = mediaPerformanceClass(),
            socModel = socModel(),
            deviceModel = text { Build.MODEL },
            manufacturer = text { Build.MANUFACTURER },
            osVersion = text { Build.VERSION.RELEASE },
            cpuClusters = clusters,
            cpuFeatures = cpuInfo?.features,
            is64BitProcess = is64BitProcess(),
        )
    }

    private fun activityManager(): ActivityManager? =
        try {
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        } catch (e: Throwable) {
            null
        }

    /**
     * The physical RAM the OS sees. A device that reports 0 bytes is treated as unknown, because
     * the policy would otherwise round it into the smallest class and call the device Low.
     */
    private fun totalRamBytes(activityManager: ActivityManager?): Long? {
        if (activityManager == null) return null
        return try {
            val info = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(info)
            info.totalMem.takeIf { it > 0L }
        } catch (e: Throwable) {
            null
        }
    }

    private fun isLowRamDevice(activityManager: ActivityManager?): Boolean? {
        if (activityManager == null) return null
        return try {
            activityManager.isLowRamDevice
        } catch (e: Throwable) {
            null
        }
    }

    /** The cores the kernel lists as present, online or not; `null` when it cannot be read. */
    private fun presentCpus(): List<Int>? =
        try {
            readSysFile(PRESENT_CPUS_PATH)?.let(::parseCpuList)
        } catch (e: Throwable) {
            null
        }

    /** See [coreCount]: the runtime's count can miss offline cores, the present list does not. */
    private fun cpuCores(present: List<Int>?): Int? {
        val runtime = try {
            Runtime.getRuntime().availableProcessors()
        } catch (e: Throwable) {
            0
        }
        return coreCount(runtime, present)
    }

    private fun cpuInfo(): CpuInfo? =
        try {
            readSysFile(CPU_INFO_PATH)?.let(::parseCpuInfo)
        } catch (e: Throwable) {
            null
        }

    /** Asks every present core (or, failing that list, the first [cores] ones) and each cluster. */
    private fun clusters(present: List<Int>?, cores: Int?, info: CpuInfo?): List<CpuCluster> =
        try {
            cpuClusters(listCpufreqPolicies(), coresToAsk(present, cores), info, ::readSysFile)
        } catch (e: Throwable) {
            emptyList()
        }

    private fun is64BitProcess(): Boolean? =
        try {
            Process.is64Bit()
        } catch (e: Throwable) {
            null
        }

    /**
     * `MEDIA_PERFORMANCE_CLASS` was added in API 31. Below that the field does not exist, and
     * touching it would fail with `NoSuchFieldError` at the access, so old devices report 0,
     * which the policy reads as "this device has no class".
     */
    private fun mediaPerformanceClass(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return 0
        return try {
            Build.VERSION.MEDIA_PERFORMANCE_CLASS
        } catch (e: Throwable) {
            0
        }
    }

    /**
     * `SOC_MODEL` is API 31+ too, and OEMs fill it inconsistently: a blank value or the literal
     * `"unknown"` carries no more information than a missing one. All three cases are left to
     * `HARDWARE`, which names the chip on some brands.
     */
    private fun socModel(): String? =
        try {
            val named = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) normalizeSoc(Build.SOC_MODEL) else null
            named ?: socFromHardware(Build.HARDWARE)
        } catch (e: Throwable) {
            null
        }

    private fun normalizeSoc(model: String): String? {
        val trimmed = model.trim()
        return trimmed.takeIf { it.isNotEmpty() && !it.equals(UNKNOWN, ignoreCase = true) }
    }

    /**
     * A build field that is typed as a non-null String. It is always set on a real device, but an
     * OEM build can leave one blank, and the profile needs something to show, so anything
     * unreadable becomes [UNKNOWN].
     */
    private fun text(readValue: () -> String): String =
        try {
            readValue().trim().ifEmpty { UNKNOWN }
        } catch (e: Throwable) {
            UNKNOWN
        }
}
