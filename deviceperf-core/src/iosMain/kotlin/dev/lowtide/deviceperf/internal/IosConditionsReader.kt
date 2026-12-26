package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.DeviceConditions
import dev.lowtide.deviceperf.ThermalLevel
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSProcessInfoPowerStateDidChangeNotification
import platform.Foundation.NSProcessInfoThermalState
import platform.Foundation.NSProcessInfoThermalStateDidChangeNotification
import platform.Foundation.isLowPowerModeEnabled
import platform.Foundation.thermalState
import platform.darwin.KERN_SUCCESS
import platform.darwin.TASK_VM_INFO
import platform.darwin.integer_tVar
import platform.darwin.mach_msg_type_number_tVar
import platform.darwin.mach_task_self_
import platform.darwin.task_info
import platform.darwin.task_vm_info_data_t

/** Reads [DeviceConditions] from iOS; each value on its own, so one failure costs one value. */
internal class IosConditionsReader : ConditionsReader {

    override fun read(): DeviceConditions = DeviceConditions(
        thermal = orNull { thermalLevel(NSProcessInfo.processInfo.thermalState) },
        isPowerSaveMode = orNull { NSProcessInfo.processInfo.isLowPowerModeEnabled() },
        appMemoryRemainingBytes = orNull { memoryRemaining() },
    )

    override fun changes(): Flow<Unit> = callbackFlow {
        // iOS only announces a value that was read before.
        read()
        val center = NSNotificationCenter.defaultCenter
        val observers = listOf(
            NSProcessInfoThermalStateDidChangeNotification,
            NSProcessInfoPowerStateDidChangeNotification,
        ).map { name -> center.addObserverForName(name, `object` = null, queue = null) { trySend(Unit) } }
        trySend(Unit)
        awaitClose { observers.forEach(center::removeObserver) }
    }

    // Each target sees every case, but the code shared by the iOS targets cannot and needs the else.
    @Suppress("REDUNDANT_ELSE_IN_WHEN")
    private fun thermalLevel(state: NSProcessInfoThermalState): ThermalLevel? = when (state) {
        NSProcessInfoThermalState.NSProcessInfoThermalStateNominal -> ThermalLevel.Nominal
        NSProcessInfoThermalState.NSProcessInfoThermalStateFair -> ThermalLevel.Fair
        NSProcessInfoThermalState.NSProcessInfoThermalStateSerious -> ThermalLevel.Serious
        NSProcessInfoThermalState.NSProcessInfoThermalStateCritical -> ThermalLevel.Critical
        else -> null
    }

    /**
     * What `os_proc_available_memory()` returns, read from the call it is built on, because
     * Kotlin/Native has no binding for the function itself. It is 0 where no limit applies (the
     * simulator), which means "unknown", not "none left".
     */
    @OptIn(ExperimentalForeignApi::class)
    private fun memoryRemaining(): Long? = memScoped {
        val info = alloc<task_vm_info_data_t>()
        val count = alloc<mach_msg_type_number_tVar>()
        count.value = (sizeOf<task_vm_info_data_t>() / sizeOf<integer_tVar>()).toUInt()
        val result = task_info(
            mach_task_self_,
            TASK_VM_INFO.toUInt(),
            info.ptr.reinterpret(),
            count.ptr,
        )
        if (result != KERN_SUCCESS) return@memScoped null
        info.limit_bytes_remaining.toLong().takeIf { it > 0L }
    }

    private inline fun <T> orNull(read: () -> T?): T? =
        try {
            read()
        } catch (t: Throwable) {
            null
        }
}
