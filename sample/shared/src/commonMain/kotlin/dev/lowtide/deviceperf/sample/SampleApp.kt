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
import dev.lowtide.deviceperf.AiEngine
import dev.lowtide.deviceperf.AiTask
import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DeviceConditions
import dev.lowtide.deviceperf.DeviceProfile
import dev.lowtide.deviceperf.DeviceTier
import dev.lowtide.deviceperf.FeatureRequirements
import dev.lowtide.deviceperf.LocalModel
import dev.lowtide.deviceperf.Platform
import dev.lowtide.deviceperf.TierReason
import dev.lowtide.deviceperf.backendsFor
import dev.lowtide.deviceperf.check
import dev.lowtide.deviceperf.fit
import dev.lowtide.deviceperf.tierUnder
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

/** What a value is called when the library could not read it. */
private const val UNKNOWN = "unknown"

private const val BYTES_PER_GIB = 1024.0 * 1024.0 * 1024.0
private const val KHZ_PER_GHZ = 1_000_000.0

/**
 * The whole sample UI: shows [classifier]'s tier and why it chose it, what the device can do right now,
 * which AI models and features it can run, and every signal behind that.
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
    // The conditions change while the app runs, so unlike the profile they are read again and again.
    var conditions by remember(classifier) { mutableStateOf<DeviceConditions?>(null) }
    LaunchedEffect(classifier) {
        profile = classifier.profile()
        while (true) {
            conditions = classifier.conditions()
            delay(5.seconds)
        }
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
                conditions?.let { now ->
                    NowCard(measured, now)
                    ModelsCard(measured, now)
                }
                BackendsCard(measured)
                FeaturesCard(measured)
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
    InfoCard("Signals") {
        SignalRow("Platform", platformText(signals.platform))
        SignalRow(
            label = "Total RAM",
            value = signals.totalRamBytes
                ?.let { "${format2(it / BYTES_PER_GIB)} GiB" }
                ?: UNKNOWN,
        )
        SignalRow("RAM class", profile.ramClassGb?.let { "$it GB" } ?: UNKNOWN)
        SignalRow("CPU single / multi core", profile.cpu?.let { "${it.singleCore} / ${it.multiCore}" } ?: UNKNOWN)
        SignalRow("CPU estimate from", profile.cpu?.basis?.name ?: UNKNOWN)
        SignalRow("GPU", profile.gpu?.name ?: UNKNOWN)
        SignalRow(
            label = "NPU",
            value = profile.npu?.let { "${it.name} (${it.engines.joinToString()})" } ?: "none an AI engine lists",
        )
        SignalRow("CPU AI instructions", signals.cpuFeatures?.joinToString()?.ifEmpty { "none" } ?: UNKNOWN)
        SignalRow("64-bit process", yesNo(signals.is64BitProcess))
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
    is TierReason.Heuristic -> when (reason.limitedBy) {
        null -> "nothing limits this device"
        "ram" -> "its ${reason.ramClassGb ?: "?"} GB of RAM keep it in $tier"
        "cpu" -> "its CPU speed keeps it in $tier"
        "ram-unknown" -> "its RAM could not be read"
        "cpu-unknown" -> "its CPU could not be recognized, or not all of it read"
        "no-signals" -> "nothing could be read"
        // A custom policy can name its own limits.
        else -> "limited by ${reason.limitedBy}"
    }
}

/** The models the sample asks about; sizes and memory are their publishers' figures. */
private val MODELS: List<Pair<String, LocalModel>> = listOf(
    "Gemma 3 1B" to LocalModel(fileBytes = 584_417_280),
    "Gemma 4 E2B" to LocalModel(2_588_147_712, 1_733_000_000, 840_000_000),
    "Gemma 4 E4B" to LocalModel(3_659_530_240, 3_283_000_000, 2_200_000_000),
    "7B, 4-bit" to LocalModel(fileBytes = 4_100_000_000),
)

/** Example requirements an app might keep next to its features. */
private val FEATURES: List<Pair<String, FeatureRequirements>> = listOf(
    "Blur and shader effects" to FeatureRequirements(minRamGb = 6, minMultiCore = 1800),
    "Live video effects" to FeatureRequirements(minRamGb = 6, minMultiCore = 2800),
    "4K export" to FeatureRequirements(minRamGb = 8, minMultiCore = 3200),
)

@Composable
private fun NowCard(profile: DeviceProfile, conditions: DeviceConditions) {
    InfoCard("Right now") {
        SignalRow("Tier to act on", profile.tierUnder(conditions).name)
        SignalRow("Thermal", conditions.thermal?.name ?: UNKNOWN)
        SignalRow("Power saving", yesNo(conditions.isPowerSaveMode))
        SignalRow("Short of memory", yesNo(conditions.isLowMemory))
        SignalRow(
            label = "App memory left",
            value = conditions.appMemoryRemainingBytes
                ?.let { "${format2(it / BYTES_PER_GIB)} GiB" }
                ?: UNKNOWN,
        )
    }
}

@Composable
private fun ModelsCard(profile: DeviceProfile, conditions: DeviceConditions) {
    InfoCard("Local AI models") {
        for ((name, model) in MODELS) {
            val fit = profile.fit(model, conditions)
            val speed = fit.tokensPerSecond?.let { ", ~${it.roundToLong()} tokens/s" }.orEmpty()
            val verdict = if (fit.isRecommended) "Recommended" else "Not recommended"
            SignalRow(name, "$verdict\n${fit.memory}$speed")
        }
    }
}

@Composable
private fun BackendsCard(profile: DeviceProfile) {
    InfoCard("Where to run AI, in the order to try") {
        for (engine in AiEngine.entries) {
            for (task in AiTask.entries) {
                val order = profile.backendsFor(engine, task)
                if (order.isNotEmpty()) SignalRow("$engine, $task", order.joinToString())
            }
        }
    }
}

@Composable
private fun FeaturesCard(profile: DeviceProfile) {
    InfoCard("Feature checks (examples)") {
        for ((name, requirements) in FEATURES) {
            val check = profile.check(requirements)
            SignalRow(name, if (check.isMet) "On" else "Off: ${(check.missing + check.unknown).joinToString()}")
        }
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            content()
        }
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
