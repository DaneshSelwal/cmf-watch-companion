package io.github.daneshselwal.cmfcompanion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun WatchTab(
    vm: WatchViewModel,
    onConnect: () -> Unit,
    onSync: () -> Unit,
    onCheck: () -> Unit,
    onShareSummary: () -> Unit,
    onPickKeyFile: () -> Unit,
) {
    val log by vm.log.collectAsState()
    val history by remember { vm.dao.syncHistory() }.collectAsState(initial = emptyList())
    var advanced by remember { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var confirmForget by remember { mutableStateOf(false) }

    ScreenColumn {
        Header("Watch", vm.info.name ?: "Not connected", vm, onSync)
        if (!vm.paired) {
            ConnectCard(vm, onConnect)
        } else {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val b = vm.info.battery
                    Ring((b ?: 0) / 100f, if ((b ?: 100) <= 20) Palette.Heart else Palette.Steps, 84.dp, 9.dp) {
                        Text(b?.let { "$it%" } ?: "—", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    }
                    Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(vm.info.name ?: "CMF watch", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text(if (vm.info.charging) "Charging" else "Battery", color = Palette.Dim, fontSize = 13.sp)
                        Text("Firmware ${vm.info.firmware ?: "—"}", color = Palette.Dim, fontSize = 13.sp)
                        vm.info.seenAt?.let { Text("Last seen ${vm.day(it)} ${vm.time(it)}", color = Palette.Dim, fontSize = 13.sp) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !vm.busy, onClick = onSync) { Text("Sync now") }
                    OutlinedButton(enabled = !vm.busy, onClick = onCheck) { Text("Check watch") }
                }
            }

            Panel {
                SectionTitle("All-day monitoring on the watch")
                Toggle("Heart rate", "Continuous heart rate through the day", vm.monitorHr) { vm.setMonitoring(hr = it) }
                Toggle("Blood oxygen (SpO₂)", "Periodic SpO₂, mostly while still / asleep", vm.monitorSpo2) { vm.setMonitoring(spo2 = it) }
                Toggle("Stress", "Stress estimate from heart-rate variability", vm.monitorStress) { vm.setMonitoring(stress = it) }
                Text("Applied on the next sync. More monitoring uses more watch battery.", color = Palette.Dim, fontSize = 11.sp)
            }

            Panel {
                SectionTitle("App")
                Toggle("Auto-sync every hour", "Keeps data flowing even when the app is closed", vm.autoSync) { vm.updateAutoSync(it) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Daily step goal")
                        Text("${vm.stepGoal} steps", color = Palette.Dim, fontSize = 12.sp)
                    }
                    TextButton(onClick = { vm.updateStepGoal(vm.stepGoal - 1000) }) { Text("−") }
                    TextButton(onClick = { vm.updateStepGoal(vm.stepGoal + 1000) }) { Text("+") }
                }
            }
        }

        Panel {
            SectionTitle("Claude")
            Text("Send a 7-day summary (steps, heart rate, sleep, SpO₂, stress) to the Claude app, or save it to Drive.", color = Palette.Dim, fontSize = 13.sp)
            OutlinedButton(onClick = onShareSummary) { Text("Send 7-day summary to Claude") }
        }

        if (history.isNotEmpty()) {
            Panel {
                SectionTitle("Recent syncs")
                history.take(6).forEach { h -> KeyValue("${vm.day(h.finishedAt)} ${vm.time(h.finishedAt)}", "${h.records} records") }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide advanced" else "Advanced") }
            if (advanced) {
                TextButton(onClick = { pasting = !pasting }) { Text(if (pasting) "Cancel" else "Paste key") }
                TextButton(onClick = onPickKeyFile) { Text("Key file") }
                if (vm.paired) TextButton(enabled = !vm.busy, onClick = { confirmForget = true }) { Text("Forget watch") }
            }
        }
        if (advanced) {
            vm.keyFingerprint?.let { Text("Key fingerprint $it (the key itself never leaves this phone)", color = Palette.Dim, fontSize = 12.sp) }
            if (pasting) {
                OutlinedTextField(pasted, { pasted = it }, label = { Text("32 hex characters") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(onClick = { vm.importKey(pasted); pasted = ""; pasting = false }) { Text("Save key") }
            }
            Panel {
                SectionTitle("Log")
                log.take(80).forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Palette.Dim) }
            }
        }
        if (confirmForget) {
            AlertDialog(
                onDismissRequest = { confirmForget = false },
                title = { Text("Forget this watch?") },
                text = { Text("Removes the key from this phone. Your synced data stays. To use the watch again, reset or unbind it and tap Connect watch.") },
                confirmButton = { TextButton(onClick = { vm.forgetWatch(); confirmForget = false }) { Text("Forget") } },
                dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("Cancel") } },
            )
        }
        Disclaimer()
    }
}

@Composable
private fun Toggle(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(sub, color = Palette.Dim, fontSize = 12.sp)
        }
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = Palette.Accent))
    }
}
