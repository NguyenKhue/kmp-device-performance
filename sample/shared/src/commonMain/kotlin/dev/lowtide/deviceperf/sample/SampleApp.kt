package dev.lowtide.deviceperf.sample

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DeviceProfile
import dev.lowtide.deviceperf.DeviceTier
import dev.lowtide.deviceperf.Platform
import dev.lowtide.deviceperf.TierReason
import kotlin.math.abs
import kotlin.math.roundToLong

/** What a value is called when the library could not read it. */
private const val UNKNOWN = "unknown"

private const val BYTES_PER_GIB = 1024.0 * 1024.0 * 1024.0
private const val KHZ_PER_GHZ = 1_000_000.0

/**
 * The whole sample UI: shows [classifier]'s tier, why it chose it, and every signal behind it.
 *
 * The classifier is created by the host app (an `Application` on Android, a top-level `lazy` on
 * iOS), so it survives a recomposition and can be shared with the rest of the app.
 */
@Composable
public fun SampleApp(classifier: DeviceClassifier) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = colors) {
        TierScreen(classifier)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TierScreen(classifier: DeviceClassifier) {
    // profile() waits for the slow signals — on Android the Play services media performance
    // class — up to TierConfig.asyncTimeout, so the module's value shows in this very profile.
    // Calling profileNow() first would memoize a profile without that class, and this call would
    // only return that same instance. The read happens in a LaunchedEffect, so the screen shows a
    // short "Measuring…" line instead of blocking composition.
    var profile by remember(classifier) { mutableStateOf<DeviceProfile?>(null) }
    LaunchedEffect(classifier) {
        profile = classifier.profile()
    }

    Scaffold(topBar = { TopAppBar(title = { Text("deviceperf sample") }) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val measured = profile
            if (measured == null) {
                Text("Measuring…", style = MaterialTheme.typography.bodyMedium)
            } else {
                TierCard(measured)
                SignalsCard(measured)
            }
        }
    }
}

@Composable
private fun TierCard(profile: DeviceProfile) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Device tier", style = MaterialTheme.typography.labelLarge)
            Text(
                text = profile.tier.name,
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = when (profile.tier) {
                    DeviceTier.Low -> MaterialTheme.colorScheme.error
                    DeviceTier.Mid -> MaterialTheme.colorScheme.tertiary
                    DeviceTier.High -> MaterialTheme.colorScheme.primary
                },
            )
            Text(
                text = "Why: ${reasonText(profile.reason, profile.tier)}",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun SignalsCard(profile: DeviceProfile) {
    val signals = profile.signals
    // The RAM class is not a DeviceSignals field: the policy derives it, and only the heuristic
    // reason carries it. An override, the low-RAM flag or a media performance class decide
    // without one, so there is nothing to show then.
    val ramClassGb = (profile.reason as? TierReason.Heuristic)?.ramClassGb

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Signals", style = MaterialTheme.typography.labelLarge)
            SignalRow("Platform", platformText(signals.platform))
            SignalRow(
                label = "Total RAM",
                value = signals.totalRamBytes
                    ?.let { "${format2(it / BYTES_PER_GIB)} GiB" }
                    ?: UNKNOWN,
            )
            if (ramClassGb != null) {
                SignalRow("RAM class", "$ramClassGb GB")
            }
            SignalRow("CPU cores", signals.cpuCores?.toString() ?: UNKNOWN)
            SignalRow(
                label = "Max CPU frequency",
                value = signals.maxCpuFreqKhz
                    ?.let { "${format2(it / KHZ_PER_GHZ)} GHz" }
                    ?: UNKNOWN,
            )
            SignalRow("Low-RAM device", yesNo(signals.isLowRamDevice))
            SignalRow(
                label = "Media performance class",
                value = signals.mediaPerformanceClass?.toString() ?: UNKNOWN,
            )
            SignalRow("SoC model", signals.socModel ?: UNKNOWN)
            SignalRow("Device model", signals.deviceModel)
            SignalRow("Manufacturer", signals.manufacturer)
            SignalRow("OS version", signals.osVersion)
        }
    }
}

@Composable
private fun SignalRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun platformText(platform: Platform): String = when (platform) {
    Platform.Android -> "Android"
    Platform.Ios -> "iOS"
}

private fun yesNo(value: Boolean?): String = when (value) {
    true -> "yes"
    false -> "no"
    null -> UNKNOWN
}

/** The reason in plain words, so the screen does not show the policy's keys as-is. */
private fun reasonText(reason: TierReason, tier: DeviceTier): String = when (reason) {
    is TierReason.Override -> "an override for \"${reason.key}\""
    TierReason.LowRamFlag -> "the platform reports this as a low-RAM device"
    is TierReason.MediaPerformanceClass ->
        "the platform reports media performance class ${reason.level}"
    is TierReason.Heuristic -> heuristicText(reason, tier)
}

private fun heuristicText(reason: TierReason.Heuristic, tier: DeviceTier): String {
    val limitedBy = reason.limitedBy ?: return "every signal meets the high-end thresholds"
    return when (limitedBy) {
        "ram" -> if (tier == DeviceTier.Low) {
            "RAM is at or below the low-end threshold"
        } else {
            "RAM is below the high-end threshold"
        }
        "cores" -> "too few CPU cores for a higher tier"
        "cpu-freq" -> if (tier == DeviceTier.Low) {
            "the CPU is slower than the low-end threshold"
        } else {
            "the CPU is slower than the high-end threshold"
        }
        "soc" -> "the SoC is on the known low-end list"
        "cpu-freq-unknown" -> "the CPU frequency could not be read"
        "ram-unknown" -> "the RAM size could not be read"
        "no-signals" -> "no signals could be read"
        // A key added to the library later; showing it is still better than showing nothing.
        else -> "limited by $limitedBy"
    }
}

/** Formats [value] with two decimals; common code has no `String.format`. */
private fun format2(value: Double): String {
    // The integer division below truncates toward zero, so a negative value would print a wrong
    // fraction ("0.-50" for -0.5): format the magnitude and re-attach the sign instead.
    val negative = value < 0.0
    val hundredths = (abs(value) * 100.0).roundToLong()
    val whole = hundredths / 100
    val fraction = (hundredths % 100).toInt()
    val padded = if (fraction < 10) "0$fraction" else "$fraction"
    return if (negative) "-$whole.$padded" else "$whole.$padded"
}
