package io.github.daneshselwal.cmfcompanion

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.daneshselwal.cmfcompanion.ai.SummaryBuilder
import io.github.daneshselwal.cmfcompanion.ui.WatchViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val ctx = LocalContext.current
            val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize()) { WatchScreen() }
            }
        }
    }
}

private val BLE_PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
private fun hhmm(ts: Long) = SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(ts * 1000))

@Composable
fun WatchScreen(vm: WatchViewModel = viewModel()) {
    val ctx = LocalContext.current
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.all { it }) pendingAction?.invoke()
        pendingAction = null
    }
    fun withPermissions(action: () -> Unit) {
        val missing = BLE_PERMISSIONS.any { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }
        if (missing) {
            pendingAction = action
            permissionLauncher.launch(BLE_PERMISSIONS)
        } else action()
    }
    val pickKeyFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            if (text != null) vm.importKey(text.take(200))
        }
    }
    val scope = rememberCoroutineScope()
    fun shareSummary() = scope.launch {
        val text = SummaryBuilder(vm.dao).build(7)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Health summary (CMF watch)")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        ctx.startActivity(Intent.createChooser(send, "Send summary to Claude, Drive…"))
    }
    var pasting by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }

    val today by vm.today.collectAsState(initial = null)
    val hr by vm.hrToday.collectAsState(initial = null)
    val sleep by vm.lastSleep.collectAsState(initial = null)
    val resting by vm.restingHr.collectAsState(initial = null)
    val lastSync by vm.lastSync.collectAsState(initial = null)

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("CMF Companion", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Wellness tool, not a medical device. This app replaces Nothing X for your watch: don't bind the watch to Nothing X again, or it will reset and drop this app.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Today", style = MaterialTheme.typography.titleMedium)
                InfoRow("Steps", today?.steps?.toString() ?: "—")
                InfoRow("Calories", today?.calories?.toString() ?: "—")
                InfoRow(
                    "Heart rate",
                    hr?.takeIf { it.samples > 0 }?.let { "${it.minBpm}–${it.maxBpm} bpm, avg ${it.avgBpm?.toInt()}" } ?: "—",
                )
                InfoRow("Resting HR", resting?.let { "${it.bpm} bpm (${hhmm(it.ts)})" } ?: "—")
                InfoRow("Last sleep", sleep?.let { "${hhmm(it.start)} → ${hhmm(it.wakeup)}" } ?: "—")
                InfoRow("Last sync", lastSync?.let { "${hhmm(it.finishedAt)}, ${it.records} records" } ?: "never")
            }
        }

        if (!vm.paired) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Connect your watch", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "1. Phone Settings → Bluetooth: if \"CMF Watch Pro 2\" is listed, tap it and Forget.\n" +
                            "2. The watch must be unbound (it shows the QR code screen after a reset).\n" +
                            "3. Keep the watch next to the phone, screen on, and tap Connect watch. Confirm on the watch if it asks.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !vm.busy, onClick = { withPermissions(vm::pairNewWatch) }) { Text("Connect watch") }
                        if (vm.busy) CircularProgressIndicator(Modifier.padding(4.dp))
                    }
                }
            }
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    InfoRow("Watch", vm.watchName ?: "—")
                    InfoRow("Battery", vm.battery?.let { "$it%" + if (vm.charging) " (charging)" else "" } ?: "—")
                    InfoRow("Firmware", vm.firmware ?: "—")
                    InfoRow("Key", vm.keyFingerprint?.let { "saved ($it)" } ?: "—")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !vm.busy, onClick = { withPermissions(vm::sync) }) { Text("Sync now") }
                OutlinedButton(enabled = !vm.busy, onClick = { withPermissions(vm::connectAndRead) }) { Text("Check watch") }
                if (vm.busy) CircularProgressIndicator(Modifier.padding(4.dp))
            }
            OutlinedButton(enabled = !vm.busy, onClick = { shareSummary() }) { Text("Send 7-day summary to Claude") }
        }
        Text(vm.status, style = MaterialTheme.typography.bodyMedium)

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide advanced" else "Advanced") }
            if (advanced) {
                TextButton(onClick = { pasting = !pasting }) { Text(if (pasting) "Cancel" else "Paste key") }
                TextButton(onClick = { pickKeyFile.launch(arrayOf("*/*")) }) { Text("Key file") }
                if (vm.paired) TextButton(enabled = !vm.busy, onClick = { confirmForget = true }) { Text("Forget watch") }
            }
        }
        if (advanced && pasting) {
            OutlinedTextField(
                value = pasted,
                onValueChange = { pasted = it },
                label = { Text("32 hex characters") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { vm.importKey(pasted); pasted = ""; pasting = false }) { Text("Save key") }
        }
        if (confirmForget) {
            AlertDialog(
                onDismissRequest = { confirmForget = false },
                title = { Text("Forget this watch?") },
                text = { Text("Removes the key from this phone. Your synced data stays. To use the watch again you must reset or unbind it and tap Connect watch.") },
                confirmButton = { TextButton(onClick = { vm.forgetWatch(); confirmForget = false }) { Text("Forget") } },
                dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("Cancel") } },
            )
        }

        Text("Log", style = MaterialTheme.typography.titleSmall)
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(vm.logLines) { line ->
                Text(line, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value)
    }
}
