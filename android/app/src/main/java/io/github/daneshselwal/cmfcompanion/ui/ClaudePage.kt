package io.github.daneshselwal.cmfcompanion.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.daneshselwal.cmfcompanion.ai.ClaudeLink
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
fun ClaudePage(vm: WatchViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    @Suppress("UNUSED_VARIABLE") val v = ClaudeLink.version // recompose on changes
    val linked = ClaudeLink.isLinked(ctx)
    var busy by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel {
            SectionTitle("CLAUDE CONNECTOR")
            Text(
                "Claude reads your watch data through your own private connector. You sign in with Google, " +
                    "and only your account gets in. The app uploads daily totals, hourly averages and sleep after each sync. " +
                    "It never uploads raw samples or GPS.",
                color = Palette.Dim, fontSize = 13.sp,
            )
            if (linked) {
                KeyValue("Status", "Linked", Palette.Accent)
                KeyValue("Server", ClaudeLink.server(ctx).removePrefix("https://"))
                val last = ClaudeLink.lastUpload(ctx)
                KeyValue("Last upload", if (last == 0L) "never" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(last * 1000)))
                ClaudeLink.lastResult(ctx).takeIf { it.isNotEmpty() }?.let { Text(it, color = Palette.Dim, fontSize = 12.sp) }
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            val r = ClaudeLink.upload(ctx, vm.dao)
                            busy = false
                            Toast.makeText(ctx, r.fold({ it }, { "Upload failed: ${it.message}" }), Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Accent, contentColor = Palette.OnAccent),
                ) { Text(if (busy) "Uploading…" else "Upload now") }
            }
        }

        if (linked) {
            Panel {
                SectionTitle("ADD IT IN CLAUDE")
                Text("1. On claude.ai, open Settings → Connectors → Add custom connector.", fontSize = 13.sp)
                Text("2. Name it \"CMF Watch\" and paste this URL:", fontSize = 13.sp)
                Text(ClaudeLink.mcpUrl(ctx), fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                OutlinedButton(onClick = { copy(ctx, ClaudeLink.mcpUrl(ctx)) }) { Text("Copy connector URL") }
                Text("3. Press Connect and sign in with the same Google account. Then ask Claude things like \"How did I sleep this week?\"", fontSize = 13.sp)
                Text("The connector also works in the Claude mobile app once it's added on claude.ai.", color = Palette.Dim, fontSize = 12.sp)
            }
            Panel {
                TextButton(onClick = { ClaudeLink.unlink(ctx) }) { Text("Unlink this phone", color = Palette.Accent) }
                Text("Unlinking stops uploads. Data already on your connector stays there.", color = Palette.Dim, fontSize = 12.sp)
            }
        } else {
            LinkPanel(ctx)
        }
    }
}

@Composable
private fun LinkPanel(ctx: Context) {
    var server by remember { mutableStateOf(ClaudeLink.server(ctx)) }
    var token by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    Panel {
        SectionTitle("LINK THIS PHONE")
        Text("1. Enter your connector's address. See connector/README.md to set one up.", fontSize = 13.sp)
        OutlinedTextField(
            value = server, onValueChange = { server = it }, singleLine = true,
            label = { Text("Connector address") },
            placeholder = { Text("cmf-claude-connector.you.workers.dev") },
            modifier = Modifier.fillMaxWidth(),
        )
        Text("2. Sign in with Google. The page sends you back here when it's done.", fontSize = 13.sp)
        Button(
            onClick = {
                val s = ClaudeLink.saveServer(ctx, server)
                if (s == null) Toast.makeText(ctx, "Enter an https address", Toast.LENGTH_SHORT).show()
                else ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$s/link")))
            },
            colors = ButtonDefaults.buttonColors(containerColor = Palette.Accent, contentColor = Palette.OnAccent),
        ) { Text("Sign in with Google") }
        TextButton(onClick = { manual = !manual }) { Text(if (manual) "Hide" else "Paste a token instead") }
        if (manual) {
            OutlinedTextField(
                value = token, onValueChange = { token = it }, singleLine = true,
                label = { Text("Token (cmf_…)") }, modifier = Modifier.fillMaxWidth(),
            )
            Row {
                OutlinedButton(onClick = {
                    val ok = ClaudeLink.save(ctx, server, token)
                    Toast.makeText(ctx, if (ok) "Linked" else "Check the address and token", Toast.LENGTH_SHORT).show()
                }) { Text("Save") }
            }
        }
    }
}

private fun copy(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Connector URL", text))
    Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
}
