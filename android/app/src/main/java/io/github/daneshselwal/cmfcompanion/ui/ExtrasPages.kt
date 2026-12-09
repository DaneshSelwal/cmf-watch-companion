package io.github.daneshselwal.cmfcompanion.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.daneshselwal.cmfcompanion.protocol.Extras
import io.github.daneshselwal.cmfcompanion.sync.ExtrasSync
import io.github.daneshselwal.cmfcompanion.sync.WatchSettings
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** "Read from the watch" line shown at the top of every read-first page; reads on open when stale. */
@Composable
internal fun ReadBar(vm: WatchViewModel) {
    val s by vm.extras.collectAsState()
    val connected by vm.connected.collectAsState()
    LaunchedEffect(connected) { vm.readExtrasIfStale() }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Palette.CardHi).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (connected) Palette.Steps else Palette.Dim))
        Spacer(Modifier.width(8.dp))
        val ago = if (s.readAt == 0L) "Not read from the watch yet" else "Read from the watch ${agoText(s.readAt)}"
        Text(ago, color = Palette.Dim, fontSize = 12.sp, modifier = Modifier.weight(1f))
        TextButton(enabled = !vm.busy, onClick = { vm.readExtras() }) { Text(if (vm.busy) "Working…" else "Refresh") }
    }
}

private fun agoText(sec: Long): String {
    val d = System.currentTimeMillis() / 1000 - sec
    return when {
        d < 60 -> "just now"
        d < 3600 -> "${d / 60} min ago"
        d < 86400 -> "${d / 3600} h ago"
        else -> "${d / 86400} d ago"
    }
}

@Composable
private fun Unknown(what: String) = Hint("$what: not read yet. Connect the watch and tap Refresh.")

// ---------------------------------------------------------------- sleep & do not disturb

@Composable
internal fun SleepDndPage(vm: WatchViewModel) {
    val s by vm.extras.collectAsState()
    ReadBar(vm)
    Panel {
        SectionTitle("Do not disturb")
        if (s.dnd == null) Unknown("Do not disturb")
        else Toggle("Do not disturb", "Silences alerts and keeps the screen dark until you switch it off", s.dnd!!) { v ->
            vm.extra("Do not disturb") { ExtrasSync.setDnd(this, v) }
        }
    }
    Panel {
        SectionTitle("Sleep goal")
        val t = s.sleepTarget
        if (t == null) Unknown("Sleep goal")
        else {
            Row(verticalAlignment = Alignment.Bottom) {
                BigValue("${t / 60}", "h", size = 40.sp)
                Spacer(Modifier.width(6.dp))
                BigValue("%02d".format(t % 60), "min", size = 40.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(-30, -15, 15, 30).forEach { d ->
                    Chip(if (d > 0) "+$d" else "$d", false) {
                        val v = (t + d).coerceIn(Extras.SLEEP_MIN, Extras.SLEEP_MAX)
                        if (v != t) vm.extra("Sleep goal") { ExtrasSync.setSleepTarget(this, v) }
                    }
                }
            }
            Hint("The watch scores your night against this goal. From 4 to 24 hours.")
        }
    }
}

// ---------------------------------------------------------------- workouts

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkoutsPage(vm: WatchViewModel) {
    val s by vm.extras.collectAsState()
    var editing by remember { mutableStateOf<List<Int>?>(null) }
    var search by remember { mutableStateOf("") }
    ReadBar(vm)
    Panel {
        SectionTitle("Automatic detection")
        if (s.sportDetect == null) Unknown("Workout detection")
        else Toggle("Detect workouts", "Asks to record when you run, walk or cycle for a while", s.sportDetect!!) { v ->
            vm.extra("Workout detection") { ExtrasSync.setSportDetect(this, v) }
        }
    }
    Panel {
        SectionTitle("Workout list on the watch")
        val list = editing ?: s.sports
        if (list == null) Unknown("Workout list")
        else {
            Hint("${list.size} of ${Extras.MAX_SPORTS} workouts, in the order the watch shows them. Use ↑ to move one up.")
            list.forEachIndexed { i, code ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", color = Palette.Dim, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.width(26.dp))
                    Text(Extras.sportName(code), modifier = Modifier.weight(1f))
                    if (i > 0) TextButton(onClick = { editing = list.toMutableList().also { l -> l.add(i - 1, l.removeAt(i)) } }) { Text("↑") }
                    if (list.size > 1) TextButton(onClick = { editing = list - code }) { Text("Remove") }
                }
            }
            if (editing != null && editing != s.sports) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !vm.busy, onClick = {
                        val l = editing!!
                        vm.extra("Workout list") { ExtrasSync.setSports(this, l) }
                        editing = null
                    }) { Text("Save to watch") }
                    OutlinedButton(onClick = { editing = null }) { Text("Undo") }
                }
            }
        }
    }
    val list = editing ?: s.sports
    if (list != null && list.size < Extras.MAX_SPORTS) Panel {
        SectionTitle("Add a workout")
        OutlinedTextField(search, { search = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Extras.SPORTS.filter { it.first !in list && (search.isBlank() || it.second.contains(search.trim(), ignoreCase = true)) }
                .sortedBy { it.second }.take(if (search.isBlank()) 24 else 60).forEach { (code, name) ->
                    Chip("+ $name", false) { editing = list + code }
                }
        }
    }
}

// ---------------------------------------------------------------- world clock

@Composable
internal fun WorldClockPage(vm: WatchViewModel) {
    val s by vm.extras.collectAsState()
    var adding by remember { mutableStateOf(false) }
    ReadBar(vm)
    val ids = s.cities
    Panel {
        SectionTitle("Cities on the watch")
        if (ids == null) Unknown("World clock")
        else {
            if (ids.isEmpty()) Hint("No cities yet. Add up to ${Extras.MAX_CITIES}.")
            val fmt = remember { DateTimeFormatter.ofPattern(if (vm.settings.time24h) "HH:mm" else "h:mm a") }
            ids.forEach { id ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(Extras.cityName(id), fontWeight = FontWeight.Medium)
                        val zone = Extras.cityZone(id)?.let { runCatching { ZoneId.of(it) }.getOrNull() }
                        Text(zone?.let { fmt.format(Instant.now().atZone(it)) + " now" } ?: "", color = Palette.Dim, fontSize = 12.sp)
                    }
                    TextButton(enabled = !vm.busy, onClick = { vm.extra("World clock") { ExtrasSync.setCities(this, ids - id) } }) { Text("Remove") }
                }
            }
            if (ids.size < Extras.MAX_CITIES) Button(enabled = !vm.busy, onClick = { adding = true }) { Text("Add city") }
            Hint("City names follow our reading of the watch's firmware. After adding one, check the watch shows the same city; if it doesn't, tell Miss Potts which one it shows.", Palette.Accent)
        }
    }
    if (adding && ids != null) {
        var q by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add a city") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(q, { q = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Extras.CITY_CHOICES.filter { it.first !in ids && it.second.contains(q.trim(), ignoreCase = true) }.take(8).forEach { (id, name) ->
                        Text(name, modifier = Modifier.fillMaxWidth().clickable {
                            adding = false
                            vm.extra("World clock") { ExtrasSync.setCities(this, ids + id) }
                        }.padding(vertical = 10.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { adding = false }) { Text("Close") } },
        )
    }
}

// ---------------------------------------------------------------- quick replies

@Composable
internal fun QuickRepliesPage(vm: WatchViewModel) {
    val s by vm.extras.collectAsState()
    var draft by remember(s.replies) { mutableStateOf(s.replies ?: emptyList()) }
    var newText by remember { mutableStateOf("") }
    ReadBar(vm)
    Panel {
        SectionTitle("Replies on the watch")
        if (s.replies == null) Unknown("Quick replies")
        else {
            if (draft.isEmpty()) Hint("No replies. The watch then uses its built-in ones.")
            draft.forEachIndexed { i, r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("“$r”", modifier = Modifier.weight(1f))
                    TextButton(onClick = { draft = draft.toMutableList().also { it.removeAt(i) } }) { Text("Remove") }
                }
            }
            if (draft.size < Extras.MAX_REPLIES) Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(newText, { newText = it.take(120) }, label = { Text("New reply") }, singleLine = true, modifier = Modifier.weight(1f))
                TextButton(enabled = newText.isNotBlank(), onClick = { draft = draft + newText.trim(); newText = "" }) { Text("Add") }
            }
            if (draft != s.replies) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !vm.busy, onClick = { val d = draft; vm.extra("Quick replies") { ExtrasSync.setReplies(this, d) } }) { Text("Save to watch") }
                OutlinedButton(onClick = { draft = s.replies ?: emptyList() }) { Text("Undo") }
            }
        }
    }
    Panel {
        SectionTitle("How it works")
        Hint(
            "When a message arrives on the watch, pick a reply there. This app answers through the messaging app's own Reply " +
                "(WhatsApp, Messages, Telegram and others that offer one), so no SMS permission is needed. The watch then shows " +
                "Send success or Send fail. Needs notification access and the watch connected.",
        )
    }
}

// ---------------------------------------------------------------- to-do

@Composable
internal fun TodoPage(vm: WatchViewModel) {
    val ctx = LocalContext.current
    val s by vm.extras.collectAsState()
    var draft by remember(s.todos) { mutableStateOf(s.todos ?: emptyList()) }
    var text by remember { mutableStateOf("") }
    var time by remember { mutableStateOf(0L) }
    val zone = ZoneId.systemDefault()
    val fmt = remember { DateTimeFormatter.ofPattern(if (vm.settings.time24h) "EEE d MMM, HH:mm" else "EEE d MMM, h:mm a") }
    ReadBar(vm)
    Panel {
        SectionTitle("To-do list on the watch")
        if (s.todos == null) Unknown("To-do list")
        else {
            if (draft.isEmpty()) Hint("Nothing to do. Add items below; the watch reminds you at the time you set.")
            draft.forEachIndexed { i, t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.text, fontWeight = FontWeight.Medium)
                        Text(if (t.time > 0) fmt.format(Instant.ofEpochSecond(t.time).atZone(zone)) else "No reminder", color = Palette.Dim, fontSize = 12.sp)
                    }
                    TextButton(onClick = { draft = draft.toMutableList().also { it.removeAt(i) } }) { Text("Remove") }
                }
            }
            if (draft.size < Extras.MAX_TODOS) {
                OutlinedTextField(text, { text = it.take(100) }, label = { Text("New to-do") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = {
                        val now = java.time.LocalDateTime.now().plusHours(1)
                        DatePickerDialog(ctx, { _, y, mo, d ->
                            TimePickerDialog(ctx, { _, h, mi ->
                                time = java.time.LocalDateTime.of(y, mo + 1, d, h, mi).atZone(zone).toEpochSecond()
                            }, now.hour, 0, vm.settings.time24h).show()
                        }, now.year, now.monthValue - 1, now.dayOfMonth).show()
                    }) { Text(if (time > 0) fmt.format(Instant.ofEpochSecond(time).atZone(zone)) else "Remind me at…") }
                    TextButton(enabled = text.isNotBlank(), onClick = {
                        val id = ((draft.maxOfOrNull { it.id } ?: 0) + 1).coerceAtMost(255)
                        draft = draft + Extras.Todo(id, text.trim(), time)
                        text = ""; time = 0
                    }) { Text("Add") }
                }
            }
            if (draft != s.todos) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !vm.busy, onClick = { val d = draft; vm.extra("To-do list") { ExtrasSync.setTodos(this, d) } }) { Text("Save to watch") }
                OutlinedButton(onClick = { draft = s.todos ?: emptyList() }) { Text("Undo") }
            }
            Hint("First time: save one item, then check it on the watch. After saving, the app reads the list back from the watch.", Palette.Accent)
        }
    }
}

// ---------------------------------------------------------------- cards

@Composable
internal fun CardsPage(vm: WatchViewModel) {
    val s by vm.extras.collectAsState()
    var draft by remember(s.cards) { mutableStateOf(s.cards) }
    ReadBar(vm)
    Panel {
        SectionTitle("Cards (swipe from the watch face)")
        val d = draft
        if (d == null) Unknown("Cards")
        else {
            Toggle("Loop around", "After the last card, continue with the first", d.cycleScrolling) { v -> draft = d.copy(cycleScrolling = v) }
            d.cards.forEachIndexed { i, c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge("${i + 1}", Palette.Accent, 30.dp)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(if (c.type == 2) "Screen #${c.viewId}" else "Widget card", fontWeight = FontWeight.Medium)
                        Text(if (c.type == 2) "A full watch screen" else "${c.widgets.size} widgets: " + c.widgets.joinToString { "#${it.first}" }, color = Palette.Dim, fontSize = 12.sp)
                    }
                    if (i > 0) TextButton(onClick = { draft = d.copy(cards = d.cards.toMutableList().also { l -> l.add(i - 1, l.removeAt(i)) }) }) { Text("↑") }
                }
            }
            if (d != s.cards) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !vm.busy, onClick = { vm.extra("Cards") { ExtrasSync.setCards(this, d) } }) { Text("Save to watch") }
                OutlinedButton(onClick = { draft = s.cards }) { Text("Undo") }
            }
            Hint("The watch reports cards by number only. Reorder them here and check the watch to see which is which. Cards are only moved, never removed.")
        }
    }
}

// ---------------------------------------------------------------- calls & bluetooth audio

@Composable
internal fun CallsPage(vm: WatchViewModel) {
    val ctx = LocalContext.current
    Panel {
        SectionTitle("Two Bluetooth links")
        Hint(
            "This app talks to the watch over Bluetooth Low Energy (notifications, health data, settings). " +
                "Calls, the watch's speaker and microphone, the voice assistant and the camera shutter use a second, " +
                "classic Bluetooth link that Android manages itself.",
        )
    }
    Panel {
        SectionTitle("Set up calling from the watch")
        listOf(
            "On the watch: Settings → Bluetooth calling, switch it on.",
            "On the phone: Settings → Bluetooth → Pair new device.",
            "Pick the watch entry ending in \"-call\" or with a headset icon (not the one this app uses).",
            "Allow \"Phone calls\" and \"Contacts\" when Android asks.",
            "Calls now ring on the watch; answer and talk there. The dial pad and contacts on the watch call through the phone.",
        ).forEachIndexed { i, step ->
            Row {
                IconBadge("${i + 1}", Palette.Spo2, 26.dp)
                Spacer(Modifier.width(10.dp))
                Text(step, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(top = 3.dp))
            }
        }
        OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) { Text("Open Bluetooth settings") }
    }
    Panel {
        SectionTitle("Call alerts")
        Toggle("Ring the watch for calls", "The watch's incoming-call screen (works without classic pairing)", vm.settings.callAlerts) { v -> vm.change { callAlerts = v } }
        Hint("Without classic pairing the watch still shows who is calling; answering then happens on the phone.")
    }
}

// ---------------------------------------------------------------- camera

@Composable
internal fun CameraPage(vm: WatchViewModel) {
    val ctx = LocalContext.current
    Panel {
        SectionTitle("Camera remote")
        Hint("Opens the phone camera and tells the watch, so its Camera page shows the shutter. Press it on the watch to take the photo.")
        Button(enabled = !vm.busy, onClick = {
            vm.openCameraRemote {
                ctx.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }) { Text("Open camera") }
    }
    Panel {
        SectionTitle("Needs classic Bluetooth")
        Hint(
            "The watch's shutter is a Bluetooth keyboard press (like a selfie remote), sent over the classic Bluetooth link. " +
                "Pair the watch once as in Calls & Bluetooth audio; then the shutter works in any camera app.",
        )
    }
}

// ---------------------------------------------------------------- women's health

@Composable
internal fun WomenHealthPage(vm: WatchViewModel) {
    val s by vm.extras.collectAsState()
    ReadBar(vm)
    Panel {
        SectionTitle("Cycle tracking on the watch")
        val w = s.women
        if (w == null) Unknown("Women's health")
        else {
            Hint("The watch tracks cycles and shows period, fertile and ovulation predictions from these settings.")
            val df = DateTimeFormatter.ofPattern("d MMM yyyy")
            w.dates.forEachIndexed { i, d ->
                KeyValue("Date ${i + 1}", if (d > 946684800) df.format(Instant.ofEpochSecond(d).atZone(ZoneId.systemDefault())) else "not set")
            }
            KeyValue("Settings", w.bytes.joinToString(" "))
        }
    }
    Panel {
        SectionTitle("Editing")
        Hint(
            "Read-only for now. The watch stores ten settings and three dates, but which number is the cycle length is not known yet. " +
                "Set it once in Nothing X, tap Refresh here, and send Miss Potts the values: then editing can be switched on safely.",
        )
    }
}

// ---------------------------------------------------------------- face order (on the Watch faces page)

@Composable
internal fun FaceOrderPanel(vm: WatchViewModel, faces: List<WatchViewModel.FaceOnWatch>) {
    val ids = WatchSettings(LocalContext.current).watchFaceIds
    if (ids.size < 2) return
    var order by remember(ids) { mutableStateOf(ids) }
    val names = faces.associate { it.id to it.name }
    Panel {
        SectionTitle("Order and current face")
        Hint("The order you swipe through faces on the watch. Tap Show to switch to a face.")
        order.forEachIndexed { i, id ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", color = Palette.Dim, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.width(22.dp))
                Text(names[id] ?: "Face $id", modifier = Modifier.weight(1f))
                if (i > 0) TextButton(onClick = { order = order.toMutableList().also { l -> l.add(i - 1, l.removeAt(i)) } }) { Text("↑") }
                TextButton(enabled = !vm.busy, onClick = { vm.setFaceOrder(order, i) }) { Text("Show") }
            }
        }
        if (order != ids) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !vm.busy, onClick = { vm.setFaceOrder(order, 0) }) { Text("Save order") }
            OutlinedButton(onClick = { order = ids }) { Text("Undo") }
        }
    }
}
