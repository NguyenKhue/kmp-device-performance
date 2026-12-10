package dev.lowtide.deviceperf.sample

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.lowtide.deviceperf.DeviceClassifier
import dev.lowtide.deviceperf.DeviceTier

/** The whole sample UI: runs [classifier] and shows the [DeviceTier] it returns. */
@Composable
public fun SampleApp(classifier: DeviceClassifier = PlaceholderDeviceClassifier()) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = colors) {
        TierScreen(classifier)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TierScreen(classifier: DeviceClassifier) {
    var run by remember { mutableIntStateOf(0) }
    var tier by remember { mutableStateOf<DeviceTier?>(null) }
    LaunchedEffect(classifier, run) {
        tier = null
        tier = classifier.classify()
    }

    Scaffold(topBar = { TopAppBar(title = { Text("deviceperf sample") }) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Device tier", style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = tier?.name ?: "Measuring…",
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "From ${classifier::class.simpleName}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeviceTier.entries.forEach { entry ->
                    Text(
                        text = if (entry == tier) "[${entry.name}]" else entry.name,
                        fontWeight = if (entry == tier) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
            Button(onClick = { run++ }, enabled = tier != null) {
                Text("Classify again")
            }
        }
    }
}
