package dev.lowtide.deviceperf.internal

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import dev.lowtide.deviceperf.DeviceConditions
import dev.lowtide.deviceperf.ThermalLevel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Reads [DeviceConditions] from the Android framework. Each value is read on its own, so a service
 * a device lacks costs only that value.
 */
internal class AndroidConditionsReader(private val context: Context) : ConditionsReader {

    override fun read(): DeviceConditions {
        val power = powerManager()
        return DeviceConditions(
            thermal = orNull {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) null
                else power?.currentThermalStatus?.let(::thermalLevel)
            },
            isPowerSaveMode = orNull { power?.isPowerSaveMode },
            isLowMemory = orNull { isLowMemory() },
        )
    }

    override fun changes(): Flow<Unit> = callbackFlow {
        val power = powerManager()
        val heat = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) null
        else PowerManager.OnThermalStatusChangedListener { trySend(Unit) }
        val saving = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(Unit)
            }
        }
        // Without an executor of our own: Robolectric, which apps test with, knows only this overload.
        if (heat != null) orNull { power?.addThermalStatusListener(heat) }
        orNull {
            context.registerReceiver(saving, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        }
        trySend(Unit)
        awaitClose {
            if (heat != null) orNull { power?.removeThermalStatusListener(heat) }
            orNull { context.unregisterReceiver(saving) }
        }
    }

    private fun powerManager(): PowerManager? =
        orNull { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }

    private fun isLowMemory(): Boolean? {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return null
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.lowMemory
    }

    private inline fun <T> orNull(read: () -> T?): T? =
        try {
            read()
        } catch (e: Throwable) {
            null
        }
}

/**
 * Android's seven `THERMAL_STATUS_*` steps as [ThermalLevel]. Android says "severe" is where the
 * user is largely affected, which is where work has to shrink; from "critical" on the platform has
 * done everything it can.
 */
internal fun thermalLevel(status: Int): ThermalLevel? = when {
    status < PowerManager.THERMAL_STATUS_NONE -> null
    status == PowerManager.THERMAL_STATUS_NONE -> ThermalLevel.Nominal
    status <= PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.Fair
    status == PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.Serious
    else -> ThermalLevel.Critical
}
