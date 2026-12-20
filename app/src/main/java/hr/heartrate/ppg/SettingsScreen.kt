package hr.heartrate.ppg

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: AppSettings, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Postavke") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Natrag")
                    }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Trajanje standardnog mjerenja
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Trajanje mjerenja", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f))
                    Text("${settings.durationS} s", style = MaterialTheme.typography.titleMedium)
                }
                Slider(
                    value = settings.durationS.toFloat(),
                    onValueChange = { settings.updateDuration(it.roundToInt()) },
                    valueRange = AppSettings.MIN_DURATION_S.toFloat()..AppSettings.MAX_DURATION_S.toFloat(),
                    steps = AppSettings.MAX_DURATION_S - AppSettings.MIN_DURATION_S - 1,
                )
                Text(
                    "Koliko dugo traje mjerenje s konačnim rezultatom (računa se od trenutka " +
                        "kad je signal stabilan). Dulje mjerenje daje stabilniji rezultat.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider()

            SwitchRow(
                title = "Prikaži graf signala",
                subtitle = "Filtrirani PPG signal s označenim otkucajima ispod rezultata.",
                checked = settings.showGraph,
                onChange = settings::updateShowGraph,
            )
            HorizontalDivider()

            TextButton(onClick = settings::resetToDefaults) { Text("Vrati zadane postavke") }
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
