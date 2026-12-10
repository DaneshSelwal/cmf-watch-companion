package io.github.daneshselwal.cmfcompanion.ui

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.daneshselwal.cmfcompanion.phone.WeatherFetcher
import io.github.daneshselwal.cmfcompanion.protocol.WatchAlarm
import io.github.daneshselwal.cmfcompanion.sync.WatchLink
import io.github.daneshselwal.cmfcompanion.protocol.WatchContact

private enum class Page(val title: String, val sub: String, val glyph: String) {
    HOME("Watch", "", ""),
    // On your wrist
    FACES("Watch faces", "Install, order and switch faces", "◐"),
    CARDS("Widgets", "Order of the cards beside the face", "▤"),
    WORLD_CLOCK("World clock", "Cities and their time", "◎"),
    WORKOUTS("Workouts", "Workout list and auto-detection", "▲"),
    DISPLAY("Display & units", "Raise to wake, time format, units, goal", "☀"),
    // Phone link
    NOTIFICATIONS("Notifications", "Messages, calls and app alerts", "◉"),
    QUICK_REPLIES("Quick reply", "Answer messages from the watch", "❝"),
    CALLS("Calls & Bluetooth audio", "Talk on the watch, voice assistant", "✆"),
    MUSIC("Music & find phone", "Control music, ring your phone", "♫"),
    CAMERA("Camera remote", "Take photos from the watch", "◘"),
    CONTACTS("Frequent contacts", "Favourite contacts on the watch", "☺"),
    // Health
    HEALTH("Health monitoring", "Heart rate, SpO₂, stress, vitality, alerts", "♥"),
    SLEEP("Do Not Disturb & sleep", "Sleep goal, silence the watch", "☾"),
    REMINDERS("Reminders", "Stand up and drink water", "◷"),
    WOMEN("Women's health", "Cycle tracking on the watch", "✿"),
    // Plan
    ALARMS("Alarms", "Wake-up and repeating alarms", "⏰"),
    TODO("To-do", "Tasks with reminders on the watch", "✓"),
    WEATHER("Weather", "Forecast on the watch", "☁"),
    // App
    PROFILE("Health information", "Height, weight, age: for calories and distance", "♙"),
    CLAUDE("Claude", "Let Claude read your health data", "✳"),
    APPEARANCE("Appearance", "Light, dark or follow the phone", "◑"),
    ADVANCED("About", "Firmware, key, log, forget watch", "ⓘ"),
    DEVICE_SETTINGS("Device Settings", "", "⚙"),
    MY_PAGE("My page", "Claude, appearance, permissions", "☺"),
}

// Nothing X's device page: these eight tiles, in this order ("ChatGPT voice" becomes "Claude voice", a switch tile).
private val NX_TILES: List<Pair<String, Page?>> = listOf(
    "Common sports" to Page.WORKOUTS, "Claude voice" to null,
    "Health monitoring" to Page.HEALTH, "Notifications" to Page.NOTIFICATIONS,
    "Widgets" to Page.CARDS, "Reminder" to Page.REMINDERS,
    "Device Settings" to Page.DEVICE_SETTINGS, "About" to Page.ADVANCED,
)

// What Nothing X keeps under Device Settings, plus our extra watch features.
private val DEVICE_SETTINGS_PAGES = listOf(
    Page.CONTACTS, Page.QUICK_REPLIES, Page.SLEEP, Page.WORLD_CLOCK, Page.MUSIC,
    Page.DISPLAY, Page.WEATHER, Page.FACES, Page.ALARMS, Page.TODO, Page.WOMEN, Page.CALLS, Page.CAMERA,
)
private val MY_PAGE_PAGES = listOf(Page.PROFILE, Page.CLAUDE, Page.APPEARANCE)

private val GROUPS: List<Pair<String, List<Page>>> = listOf(
    "On your wrist" to listOf(Page.FACES, Page.CARDS, Page.WORLD_CLOCK, Page.WORKOUTS, Page.DISPLAY),
    "Phone link" to listOf(Page.NOTIFICATIONS, Page.QUICK_REPLIES, Page.CALLS, Page.MUSIC, Page.CAMERA, Page.CONTACTS),
    "Health" to listOf(Page.HEALTH, Page.SLEEP, Page.REMINDERS, Page.WOMEN),
    "Plan" to listOf(Page.ALARMS, Page.TODO, Page.WEATHER),
    "App" to listOf(Page.CLAUDE, Page.APPEARANCE, Page.ADVANCED),
)

private fun groupColor(group: String) = when (group) {
    "On your wrist" -> Palette.Accent
    "Phone link" -> Palette.Spo2
    "Health" -> Palette.Heart
    "Plan" -> Palette.Steps
    else -> Palette.Dim
}

private fun parentOf(p: Page) = when (p) {
    in DEVICE_SETTINGS_PAGES -> Page.DEVICE_SETTINGS
    in MY_PAGE_PAGES -> Page.MY_PAGE
    else -> Page.HOME
}

@Composable
fun WatchTab(
    vm: WatchViewModel,
    onConnect: () -> Unit,
    onSync: () -> Unit,
    onCheck: () -> Unit,
    onPickKeyFile: () -> Unit,
    onOpenSetup: () -> Unit,
) {
    var page by remember {
        // Opened from a Flutter tile: start on that screen (name of a Page, e.g. "FACES").
        val wanted = io.github.daneshselwal.cmfcompanion.MainActivity.startPage.also { io.github.daneshselwal.cmfcompanion.MainActivity.startPage = null }
        mutableStateOf(Page.entries.firstOrNull { it.name == wanted } ?: Page.HOME)
    }
    // Opened from a Flutter tile: going back from that screen returns to the Flutter screens.
    val entry = remember { page.takeIf { it != Page.HOME } }
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    fun back() { if (page == entry && activity != null) activity.finish() else page = parentOf(page) }
    BackHandler(enabled = page != Page.HOME) { back() }
    val settingsVersion = vm.settingsVersion // read so the screen redraws when settings change

    ScreenColumn {
        if (page == Page.HOME) {
            StatusLine(vm)
            if (!vm.paired) ConnectCard(vm, onConnect) else {
                DeviceCard(vm, onSync)
                FaceStrip(vm) { page = Page.FACES }
            }
            val ctx = LocalContext.current
            val allowed = Perms.allEssential(ctx)
            if (!allowed) MenuGroup("Setup") {
                MenuItem("!", Palette.Accent, "Permissions & setup", "Something still needs allowing", last = true, badge = "1", onClick = onOpenSetup)
            }
            if (vm.paired) TileGrid(NX_TILES) { (title, p), mod ->
                when {
                    // Nothing X's "ChatGPT voice" is hard-wired to ChatGPT by Nothing OS; Claude comes in
                    // through the watch's voice-assistant button instead (VoiceToClaudeActivity). Tap to try it.
                    p == null -> GridTile(
                        title, mod, sub = "Watch voice assistant → Claude",
                        glyph = "✳", glyphColor = androidx.compose.ui.graphics.Color(0xFFD97757), height = 140.dp,
                        onClick = {
                            runCatching {
                                ctx.startActivity(android.content.Intent(ctx, io.github.daneshselwal.cmfcompanion.ai.VoiceToClaudeActivity::class.java))
                            }
                        },
                    )
                    p == Page.WORKOUTS -> GridTile(title, mod, sub = "Workouts on the watch", glyph = "⤨", height = 140.dp, onClick = { page = p })
                    p == Page.REMINDERS -> GridTile(title, mod, sub = "Stand up, drink water", glyph = "☰", height = 140.dp, onClick = { page = p })
                    p == Page.ADVANCED -> GridTile(title, mod, sub = vm.info.name ?: "CMF watch", glyph = "ⓘ", height = 140.dp, onClick = { page = p })
                    p == Page.HEALTH -> GridTile(title, mod, glyph = "♡", height = 140.dp, onClick = { page = p })
                    p == Page.NOTIFICATIONS -> GridTile(title, mod, glyph = "🔔︎", height = 140.dp, onClick = { page = p })
                    p == Page.CARDS -> GridTile(title, mod, glyph = "▦", height = 140.dp, onClick = { page = p })
                    else -> GridTile(title, mod, glyph = "⚙", height = 140.dp, onClick = { page = p })
                }
            }
            MenuGroup("") {
                MenuItem("☺", Palette.Dim, "My page", "Claude, appearance, permissions", last = true) { page = Page.MY_PAGE }
            }
        } else {
            // Nothing X sub-page: a back arrow, then the title in large serif type
            Text("←", fontSize = 26.sp, modifier = Modifier.clickable { back() })
            Text(page.title, fontSize = 32.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif)
            if (vm.status.isNotEmpty()) Text(vm.status, color = Palette.Dim, fontSize = 12.sp)
            if (settingsVersion >= 0) when (page) {
                Page.NOTIFICATIONS -> NotificationsPage(vm)
                Page.HEALTH -> HealthPage(vm)
                Page.ALARMS -> AlarmsPage(vm)
                Page.FACES -> FacesPage(vm)
                Page.REMINDERS -> RemindersPage(vm)
                Page.DISPLAY -> DisplayPage(vm)
                Page.WEATHER -> WeatherPage(vm)
                Page.CONTACTS -> ContactsPage(vm)
                Page.MUSIC -> MusicPage(vm)
                Page.CLAUDE -> ClaudePage(vm)
                Page.PROFILE -> ProfilePage(vm)
                Page.ADVANCED -> AdvancedPage(vm, onCheck, onPickKeyFile)
                Page.CARDS -> CardsPage(vm)
                Page.WORLD_CLOCK -> WorldClockPage(vm)
                Page.WORKOUTS -> WorkoutsPage(vm)
                Page.QUICK_REPLIES -> QuickRepliesPage(vm)
                Page.CALLS -> CallsPage(vm)
                Page.CAMERA -> CameraPage(vm)
                Page.SLEEP -> SleepDndPage(vm)
                Page.WOMEN -> WomenHealthPage(vm)
                Page.TODO -> TodoPage(vm)
                Page.APPEARANCE -> Panel {
                    listOf("light" to "Light", "dark" to "Dark", "system" to "Follow the phone").forEach { (k, label) ->
                        Row(Modifier.fillMaxWidth().clickable { vm.chooseTheme(k) }, verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.RadioButton(vm.theme == k, { vm.chooseTheme(k) })
                            Text(label)
                        }
                    }
                }
                Page.DEVICE_SETTINGS -> MenuGroup("") {
                    DEVICE_SETTINGS_PAGES.forEachIndexed { i, p ->
                        MenuItem(p.glyph, Palette.Text, p.title, p.sub, last = i == DEVICE_SETTINGS_PAGES.lastIndex) { page = p }
                    }
                }
                Page.MY_PAGE -> {
                    MenuGroup("") {
                        MY_PAGE_PAGES.forEach { p -> MenuItem(p.glyph, Palette.Text, p.title, p.sub) { page = p } }
                        MenuItem("✓", Palette.Text, "Permissions & setup", "What the app is allowed to do", last = true, onClick = onOpenSetup)
                    }
                }
                Page.HOME -> {}
            }
        }
        Disclaimer()
    }
}

/** Do not disturb and raise-to-wake right on the home screen. */
@Composable
private fun QuickSwitches(vm: WatchViewModel) {
    val x by vm.extras.collectAsState()
    val connected by vm.connected.collectAsState()
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        QuickTile(Modifier.weight(1f), "☾", "Do not disturb", x.dnd, enabled = connected && !vm.busy && x.dnd != null) {
            val v = !(x.dnd ?: false)
            vm.extra("Do not disturb") { io.github.daneshselwal.cmfcompanion.sync.ExtrasSync.setDnd(this, v) }
        }
        QuickTile(Modifier.weight(1f), "☀", "Raise to wake", vm.settings.liftToWake, enabled = true) {
            val v = !vm.settings.liftToWake
            vm.change { liftToWake = v }
        }
    }
}

@Composable
private fun QuickTile(modifier: Modifier, glyph: String, label: String, on: Boolean?, enabled: Boolean, onClick: () -> Unit) {
    val active = on == true
    Row(
        modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(22.dp))
            .background(if (active) Palette.Text else Palette.Card)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(glyph, color = if (active) Palette.Bg else Palette.Text, fontSize = 18.sp)
        Column(Modifier.padding(start = 10.dp)) {
            Text(label, color = if (active) Palette.Bg else Palette.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                when (on) { true -> "On"; false -> "Off"; null -> "Tap Refresh" },
                color = if (active) Palette.Bg.copy(alpha = 0.7f) else Palette.Dim, fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun DeviceCard(vm: WatchViewModel, onSync: () -> Unit) {
    val connected by vm.connected.collectAsState()
    LaunchedEffect(connected) { vm.refreshInfo() }
    val previews = rememberFacePreviews()
    val faceListVersion by WatchLink.faceListVersion.collectAsState()
    val current = remember(faceListVersion, vm.settingsVersion) { vm.facesOnWatch().firstOrNull { it.id == vm.settings.lastFaceId }?.name }
    val now = remember { java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")) }
    DeviceHero(vm.info.name ?: "CMF watch", vm.info.battery, connected, vm.info.charging, current?.let { previews[it] }, now)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        Chip("Find watch", false) { if (!vm.busy) vm.findWatch() }
        Chip("Sync now", false) { if (!vm.busy) onSync() }
        Chip("Watch report", false) { if (!vm.busy) vm.createReport() }
    }
    Panel {
        Toggle("Stay connected", "Needed for notifications, music, quick replies and find phone", vm.settings.keepConnected) { vm.setKeepConnected(it) }
        Text("Firmware ${vm.info.firmware ?: "—"}" + (vm.info.seenAt?.let { " · last seen ${vm.day(it)} ${vm.time(it)}" } ?: ""), color = Palette.Dim, fontSize = 12.sp)
    }
}

/** Face name to preview picture for the faces this app ships (read once). */
@Composable
private fun rememberFacePreviews(): Map<String, androidx.compose.ui.graphics.ImageBitmap> {
    val ctx = LocalContext.current
    return remember {
        runCatching { ctx.assets.list("faces")?.filter { it.endsWith(".bin") }.orEmpty() }.getOrDefault(emptyList()).mapNotNull { f ->
            runCatching {
                val bytes = ctx.assets.open("faces/$f").use { it.readBytes() }
                val name = io.github.daneshselwal.cmfcompanion.protocol.Features.checkWatchface(bytes)?.name ?: return@runCatching null
                val img = ctx.assets.open("faces/${f.removeSuffix(".bin")}.png").use { android.graphics.BitmapFactory.decodeStream(it).asImageBitmap() }
                name to img
            }.getOrNull()
        }.flatMap { (n, img) ->
            // "Claude Sun 2" also covers "Claude Sun" (each new build gets a new name so the watch reloads it)
            listOf(n to img, n.replace(Regex(" \\d+$"), "") to img)
        }.reversed().toMap()
    }
}

/** Nothing X's "Dial gallery": the faces on the watch, tap to manage. */
@Composable
private fun FaceStrip(vm: WatchViewModel, onOpen: () -> Unit) {
    val previews = rememberFacePreviews()
    val faceListVersion by WatchLink.faceListVersion.collectAsState()
    val faces = remember(faceListVersion, vm.settingsVersion) { vm.facesOnWatch() }
    val current = faces.firstOrNull { it.id == vm.settings.lastFaceId }?.name
    DialGallery(faces.map { it.name to previews[it.name] }, current, onOpen)
}

@Composable
private fun NotificationsPage(vm: WatchViewModel) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(vm.notificationAccessGranted()) }
    LaunchedEffect(Unit) { granted = vm.notificationAccessGranted() }
    Panel {
        Toggle("Send notifications to the watch", "WhatsApp, SMS, calls, email and other apps", vm.settings.forwardNotifications) { v -> vm.change(false) { forwardNotifications = v } }
        Toggle("Only when the phone is locked", "Skip alerts while the phone is unlocked and in use", vm.settings.forwardOnlyWhenScreenOff) { v -> vm.change(false) { forwardOnlyWhenScreenOff = v } }
        Toggle("Call alerts on the watch", "The watch's own incoming-call alert", vm.settings.callAlerts) { v -> vm.change { callAlerts = v } }
    }
    Panel {
        SectionTitle("Notification access")
        Text(
            if (granted) "Granted. Notifications are forwarded while the watch is connected."
            else "Android needs you to allow notification access for Everything X. Find it in the list and switch it on.",
            color = Palette.Dim, fontSize = 13.sp,
        )
        OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
            Text(if (granted) "Open notification access" else "Allow notification access")
        }
        TextButton(onClick = { granted = vm.notificationAccessGranted() }) { Text("Check again") }
        if (!granted) Text(
            "Switch greyed out? App info → ⋮ → Allow restricted settings, then try again. (Watch → Permissions & setup walks you through it.)",
            color = Palette.Dim, fontSize = 12.sp,
        )
    }
    Panel {
        SectionTitle("Test")
        Text("Sends a sample alert straight to the watch. If it arrives, the watch side works.", color = Palette.Dim, fontSize = 13.sp)
        OutlinedButton(enabled = !vm.busy, onClick = { vm.testNotification() }) { Text("Send test notification") }
    }
    MutedAppsPanel(vm)
}

@Composable
private fun MutedAppsPanel(vm: WatchViewModel) {
    val ctx = LocalContext.current
    var show by remember { mutableStateOf(false) }
    Panel {
        SectionTitle("Apps")
        Text("${vm.settings.mutedApps.size} apps muted. All other apps are sent to the watch.", color = Palette.Dim, fontSize = 13.sp)
        TextButton(onClick = { show = !show }) { Text(if (show) "Hide app list" else "Choose apps") }
        if (show) {
            val apps = remember {
                val pm = ctx.packageManager
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                    .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                    .distinctBy { it.first }.filter { it.first != ctx.packageName }.sortedBy { it.second.lowercase() }
            }
            apps.forEach { (pkg, label) ->
                val on = pkg !in vm.settings.mutedApps
                Toggle(label, pkg, on) { v ->
                    vm.change(false) { mutedApps = if (v) mutedApps - pkg else mutedApps + pkg }
                }
            }
        }
    }
}

@Composable
private fun ProfilePage(vm: WatchViewModel) {
    vm.settingsVersion // redraw (and step from the new value) after every change
    val s = vm.settings
    Panel {
        SectionTitle("Health information")
        Text(
            "The watch uses these for calories and distance. They stay on this phone and the watch, nowhere else.",
            color = Palette.Dim, fontSize = 13.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Male", s.male) { vm.change { male = true; profileSet = true } }
            Chip("Female", !s.male) { vm.change { male = false; profileSet = true } }
        }
        Stepper("Height", s.heightCm, "cm", 120, 230, 1) { v -> vm.change { heightCm = v; profileSet = true } }
        Stepper("Weight", s.weightKg, "kg", 30, 200, 1) { v -> vm.change { weightKg = v; profileSet = true } }
        Stepper("Year of birth", s.birthYear, "", 1930, 2015, 1) { v -> vm.change { birthYear = v; profileSet = true } }
        Text(
            if (s.profileSet) "Sent to the watch: age ${s.age}." else "Not sent yet: change any value to send it.",
            color = Palette.Dim, fontSize = 12.sp,
        )
    }
}

@Composable
private fun HealthPage(vm: WatchViewModel) {
    LaunchedEffect(Unit) { vm.readExtrasIfStale() }
    HistoryImportPanel(vm)
    Panel {
        SectionTitle("All-day monitoring")
        Toggle("Heart rate", "Continuous heart rate through the day", vm.monitorHr) { vm.setMonitoring(hr = it) }
        Toggle("Blood oxygen (SpO₂)", "Periodic SpO₂, mostly while still / asleep", vm.monitorSpo2) { vm.setMonitoring(spo2 = it) }
        Toggle("Stress", "Stress estimate from heart-rate variability", vm.monitorStress) { vm.setMonitoring(stress = it) }
        val x by vm.extras.collectAsState()
        x.vitality?.let { v ->
            Toggle("Vitality score", "The watch's daily activity score from heart-rate zones", v) { on ->
                vm.extra("Vitality") { io.github.daneshselwal.cmfcompanion.sync.ExtrasSync.setVitality(this, on) }
            }
        }
        Text("Sleep is always tracked when you wear the watch to bed. More monitoring uses more battery.", color = Palette.Dim, fontSize = 11.sp)
    }
    Panel {
        SectionTitle("Alerts on the watch")
        Stepper("High heart rate alert", vm.settings.hrHigh, "bpm", 0, 200, 5, offText = "Off") { v -> vm.change { hrHigh = if (v < 100) 0 else v } }
        Stepper("Low heart rate alert", vm.settings.hrLow, "bpm", 0, 60, 5, offText = "Off") { v -> vm.change { hrLow = if (v < 30) 0 else v } }
        Stepper("Low SpO₂ alert", vm.settings.spo2Low, "%", 0, 95, 1, offText = "Off") { v -> vm.change { spo2Low = if (v < 80) 0 else v } }
        Text("Wellness alerts only, not a medical device.", color = Palette.Dim, fontSize = 11.sp)
    }
}

@Composable
private fun AlarmsPage(vm: WatchViewModel) {
    val ctx = LocalContext.current
    val alarms = vm.settings.alarms
    fun save(list: List<WatchAlarm>) = vm.change(false) { this.alarms = list }.also { io.github.daneshselwal.cmfcompanion.sync.WatchLink.settingsChanged() }
    Panel {
        if (alarms.isEmpty()) Text("No alarms. The list here replaces the alarms on the watch.", color = Palette.Dim, fontSize = 13.sp)
        alarms.forEachIndexed { i, a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable {
                    TimePickerDialog(ctx, { _, h, m -> save(alarms.toMutableList().also { it[i] = a.copy(hour = h, minute = m) }) }, a.hour, a.minute, vm.settings.time24h).show()
                }) {
                    BigValue("%02d:%02d".format(a.hour, a.minute), size = 28.sp, color = if (a.enabled) Palette.Text else Palette.Dim)
                    Text(repeatText(a.repeat), color = Palette.Dim, fontSize = 12.sp)
                }
                Switch(a.enabled, { v -> save(alarms.toMutableList().also { it[i] = a.copy(enabled = v) }) }, colors = SwitchDefaults.colors(checkedTrackColor = Palette.Accent))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf("M", "T", "W", "T", "F", "S", "S").forEachIndexed { d, label ->
                    val bit = 1 shl d
                    val on = a.repeat and bit != 0
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(if (on) Palette.Accent else Palette.CardHi)
                            .clickable { save(alarms.toMutableList().also { it[i] = a.copy(repeat = a.repeat xor bit) }) },
                        contentAlignment = Alignment.Center,
                    ) { Text(label, fontSize = 12.sp, color = if (on) Palette.OnAccent else Palette.Dim) }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { save(alarms.toMutableList().also { it.removeAt(i) }) }) { Text("Delete") }
            }
        }
        if (alarms.size < 10) {
            Button(onClick = { TimePickerDialog(ctx, { _, h, m -> save(alarms + WatchAlarm(h, m)) }, 7, 0, vm.settings.time24h).show() }) { Text("Add alarm") }
        }
    }
}

private fun repeatText(r: Int): String = when (r) {
    0 -> "Once"
    0x7f -> "Every day"
    0x1f -> "Weekdays"
    0x60 -> "Weekends"
    else -> listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").filterIndexed { i, _ -> r and (1 shl i) != 0 }.joinToString(" ")
}

@Composable
private fun FacesPage(vm: WatchViewModel) {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<ByteArray?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null && bytes.size < 8_000_000) pending = bytes else error = "Couldn't read that file (or it is larger than 8 MB)."
        }
    }
    val faces = remember {
        runCatching { ctx.assets.list("faces")?.filter { it.endsWith(".bin") }?.sorted() }.getOrNull().orEmpty().map { f ->
            val preview = runCatching {
                ctx.assets.open("faces/${f.removeSuffix(".bin")}.png").use { android.graphics.BitmapFactory.decodeStream(it).asImageBitmap() }
            }.getOrNull()
            f to preview
        }
    }
    val faceListVersion by WatchLink.faceListVersion.collectAsState()
    val onWatch = remember(faceListVersion, vm.busy) { vm.facesOnWatch() }
    var confirmDelete by remember { mutableStateOf<WatchViewModel.FaceOnWatch?>(null) }
    Panel {
        SectionTitle("Faces on your watch")
        if (onWatch.isEmpty()) {
            Text("The list arrives when the watch connects. Open this page again after it connects.", color = Palette.Dim, fontSize = 13.sp)
        }
        onWatch.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.name + if (f.id == vm.settings.lastFaceId) "  · current" else "", fontWeight = FontWeight.Medium)
                    Text(if (f.ours) "Added by this app" else "From the watch / Nothing X", color = Palette.Dim, fontSize = 12.sp)
                }
                if (f.deletable) TextButton(enabled = !vm.busy && vm.faceProgress == null, onClick = { confirmDelete = f }) { Text("Delete") }
            }
        }
        Text(
            "The watch only reports face ids, not pictures. Faces added by other phones or apps may be missing here. It holds about 6 faces; " +
                "when you install, you choose which one to replace.",
            color = Palette.Dim, fontSize = 12.sp,
        )
    }
    FaceOrderPanel(vm, onWatch)
    if (faces.isNotEmpty()) {
        Panel {
            SectionTitle("Made for you")
            faces.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { (file, preview) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (preview != null) {
                                Image(preview, file, Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape))
                            }
                            val bytes = remember(file) { ctx.assets.open("faces/$file").use { it.readBytes() } }
                            val name = io.github.daneshselwal.cmfcompanion.protocol.Features.checkWatchface(bytes)?.name ?: file
                            Text(name, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                            OutlinedButton(enabled = !vm.busy && vm.faceProgress == null, onClick = { error = null; pending = bytes }) {
                                Text(if (name in vm.settings.installedFaces) "Reinstall" else "Install")
                            }
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Text("Drawn for this app. Time, date, steps, distance, heart rate and weather; dimmer always-on mode.", color = Palette.Dim, fontSize = 12.sp)
        }
    }
    Panel {
        Text(
            "Or install a CMF Watch Pro 2 watch-face file (.bin). To put Nothing's original faces back (Sun Circle, Prismatic Time, " +
                "SlopeTime, Dichotomy, Activity Mood, Multifunction), choose a Nothing_….bin file from Downloads. The app checks the " +
                "file's structure and checksums first, so firmware or other files are never sent.",
            color = Palette.Dim, fontSize = 13.sp,
        )
        Button(enabled = !vm.busy && vm.faceProgress == null, onClick = { error = null; pick.launch(arrayOf("*/*")) }) { Text("Choose watch-face file") }
        vm.faceProgress?.let {
            Text("Installing… $it%")
            LinearProgressIndicator(progress = { it / 100f }, modifier = Modifier.fillMaxWidth(), color = Palette.Accent)
            Text("Keep the watch close until it finishes.", color = Palette.Dim, fontSize = 12.sp)
        }
        error?.let { Text(it, color = Palette.Heart, fontSize = 13.sp) }
    }
    pending?.let { bytes ->
        val face = io.github.daneshselwal.cmfcompanion.protocol.Features.checkWatchface(bytes)
        val choices = onWatch.filter { it.deletable && (face == null || it.id != face.id.toLong()) }
        var replace by remember(bytes) {
            mutableStateOf(choices.firstOrNull { it.id == vm.settings.lastFaceId }?.id)
        }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(if (face != null) "Install \"${face.name}\"?" else "Not a watch face") },
            text = {
                if (face == null) Text("This file failed the watch-face checks, so it will not be sent.")
                else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${bytes.size / 1024} KB. Takes a minute or two; keep the watch next to the phone.", fontSize = 13.sp)
                    Text("Replace which face?", fontWeight = FontWeight.Medium)
                    choices.forEach { f ->
                        Row(Modifier.fillMaxWidth().clickable { replace = f.id }, verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.RadioButton(replace == f.id, { replace = f.id })
                            Text(f.name + if (f.id == vm.settings.lastFaceId) " (current)" else "", fontSize = 14.sp)
                        }
                    }
                    Row(Modifier.fillMaxWidth().clickable { replace = null }, verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(replace == null, { replace = null })
                        Text("Don't replace: add as a new face (needs a free slot)", fontSize = 14.sp)
                    }
                    if (replace != null && choices.firstOrNull { it.id == replace }?.ours == false) {
                        Text("That face came with the watch or Nothing X. This app can't put it back after it's deleted.", color = Palette.Accent, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                if (face != null) TextButton(onClick = { error = vm.uploadWatchface(bytes, replace); pending = null }) { Text(if (replace != null) "Replace" else "Install") }
                else TextButton(onClick = { pending = null }) { Text("OK") }
            },
            dismissButton = { if (face != null) TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
    confirmDelete?.let { f ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete \"${f.name}\" from the watch?") },
            text = {
                Text(
                    if (f.ours) "You can install it again from this page any time."
                    else "This face came with the watch or Nothing X. This app can't put it back after it's deleted.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.deleteFace(f); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RemindersPage(vm: WatchViewModel) {
    val ctx = LocalContext.current
    val s = vm.settings
    Panel {
        Toggle("Stand-up reminder", "Nudge when you've been still too long", s.standOn) { v -> vm.change { standOn = v } }
        Stepper("Every", s.standMinutes, "min", 30, 180, 15) { v -> vm.change { standMinutes = v } }
    }
    Panel {
        Toggle("Drink-water reminder", "Regular hydration nudges", s.waterOn) { v -> vm.change { waterOn = v } }
        Stepper("Every", s.waterMinutes, "min", 30, 180, 15) { v -> vm.change { waterMinutes = v } }
    }
    Panel {
        SectionTitle("Quiet hours (no reminders)")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { TimePickerDialog(ctx, { _, h, m -> vm.change { quietStart = h * 60 + m } }, s.quietStart / 60, s.quietStart % 60, s.time24h).show() }) {
                Text("From %02d:%02d".format(s.quietStart / 60, s.quietStart % 60))
            }
            TextButton(onClick = { TimePickerDialog(ctx, { _, h, m -> vm.change { quietEnd = h * 60 + m } }, s.quietEnd / 60, s.quietEnd % 60, s.time24h).show() }) {
                Text("To %02d:%02d".format(s.quietEnd / 60, s.quietEnd % 60))
            }
        }
    }
}

@Composable
private fun DisplayPage(vm: WatchViewModel) {
    val s = vm.settings
    Panel {
        Toggle("Raise to wake", "Screen turns on when you lift your wrist", s.liftToWake) { v -> vm.change { liftToWake = v } }
        Toggle("24-hour time", "Otherwise 12-hour with AM/PM", s.time24h) { v -> vm.change { time24h = v } }
        Toggle("Metric units", "Kilometres (off: miles)", s.metric) { v -> vm.change { metric = v } }
        Toggle("Celsius", "Off: Fahrenheit", s.celsius) { v -> vm.change { celsius = v } }
        Stepper("Daily step goal", s.stepGoal, "steps", 1000, 50000, 1000) { v -> vm.change { stepGoal = v } }
    }
    OutlinedButton(enabled = !vm.busy, onClick = { vm.resendSettings() }) { Text("Send all settings to the watch again") }
}

@Composable
private fun WeatherPage(vm: WatchViewModel) {
    val ctx = LocalContext.current
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        vm.change(false) { weatherEnabled = ok }
        if (ok) vm.sendWeatherNow()
    }
    val hasPerm = WeatherFetcher.hasLocationPermission(ctx)
    Panel {
        Toggle("Weather on the watch", "Sent when the watch connects and every hour", vm.settings.weatherEnabled && hasPerm) { v ->
            if (v && !WeatherFetcher.hasLocationPermission(ctx)) perm.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
            else vm.change(false) { weatherEnabled = v }
        }
        Text(
            "Uses Open-Meteo (free, no account). Only your approximate position (rounded to about 1 km) is sent to it, nothing else.",
            color = Palette.Dim, fontSize = 12.sp,
        )
        if (vm.settings.weatherEnabled && !hasPerm) {
            Text("Weather needs your rough location. Tap the switch to allow it.", color = Palette.Accent, fontSize = 13.sp)
        }
        if (vm.settings.weatherEnabled && hasPerm) OutlinedButton(enabled = !vm.busy, onClick = { vm.sendWeatherNow() }) { Text("Update weather now") }
    }
}

@Composable
private fun ContactsPage(vm: WatchViewModel) {
    val ctx = LocalContext.current
    val contacts = vm.settings.contacts
    fun save(list: List<WatchContact>) {
        vm.change(false) { this.contacts = list }
        io.github.daneshselwal.cmfcompanion.sync.WatchLink.settingsChanged()
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data ?: return@rememberLauncherForActivityResult
        ctx.contentResolver.query(
            uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null,
        )?.use { c ->
            if (c.moveToFirst()) save(contacts + WatchContact(c.getString(0) ?: "", c.getString(1) ?: ""))
        }
    }
    Panel {
        if (contacts.isEmpty()) Text("No contacts on the watch yet. The list here replaces the watch's contacts.", color = Palette.Dim, fontSize = 13.sp)
        contacts.forEachIndexed { i, c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.name)
                    Text(c.number, color = Palette.Dim, fontSize = 12.sp)
                }
                TextButton(onClick = { save(contacts.toMutableList().also { it.removeAt(i) }) }) { Text("Remove") }
            }
        }
        if (contacts.size < 20) {
            Button(onClick = { pick.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) }) { Text("Add contact") }
        }
    }
}

@Composable
private fun MusicPage(vm: WatchViewModel) {
    Panel {
        Toggle("Music control", "Show the playing track on the watch; play, pause, skip, volume from the watch", vm.settings.musicControl) { v -> vm.change(false) { musicControl = v } }
        Toggle("Find my phone", "The watch can make this phone ring loudly", vm.settings.findPhone) { v -> vm.change(false) { findPhone = v } }
        Text("Both need Stay connected and notification access (Android gives media control through it).", color = Palette.Dim, fontSize = 12.sp)
    }
    Panel {
        SectionTitle("Find my watch")
        Text("Makes the watch ring and vibrate.", color = Palette.Dim, fontSize = 13.sp)
        OutlinedButton(enabled = !vm.busy, onClick = { vm.findWatch() }) { Text("Ring the watch") }
    }
}

@Composable
private fun AdvancedPage(vm: WatchViewModel, onCheck: () -> Unit, onPickKeyFile: () -> Unit) {
    val log by vm.log.collectAsState()
    val history by remember { vm.dao.syncHistory() }.collectAsState(initial = emptyList())
    var pasting by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var confirmForget by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    Panel {
        Toggle("Auto-sync every hour", "Backup sync even if the connection service is stopped", vm.autoSync) { vm.updateAutoSync(it) }
        vm.keyFingerprint?.let { Text("Key fingerprint $it (the key itself never leaves this phone)", color = Palette.Dim, fontSize = 12.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(enabled = !vm.busy && vm.paired, onClick = onCheck) { Text("Check watch") }
            TextButton(onClick = { pasting = !pasting }) { Text(if (pasting) "Cancel" else "Paste key") }
            TextButton(onClick = onPickKeyFile) { Text("Key file") }
        }
        if (pasting) {
            OutlinedTextField(pasted, { pasted = it }, label = { Text("32 hex characters") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = { vm.importKey(pasted); pasted = ""; pasting = false }) { Text("Save key") }
        }
        if (vm.paired) TextButton(enabled = !vm.busy, onClick = { confirmForget = true }) { Text("Forget watch", color = Palette.Heart) }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            Text("Tip: allow notifications for this app so the connection status and find-my-phone alert can show.", color = Palette.Dim, fontSize = 12.sp)
        }
    }
    if (history.isNotEmpty()) {
        Panel {
            SectionTitle("Recent syncs")
            history.take(8).forEach { h -> KeyValue("${vm.day(h.finishedAt)} ${vm.time(h.finishedAt)}", "${h.records} records") }
        }
    }
    Panel {
        SectionTitle("Log")
        OutlinedButton(onClick = {
            val text = log.reversed().joinToString("\n")
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share log"))
        }) { Text("Share log") }
        log.take(120).forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Palette.Dim) }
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
}

@Composable
internal fun Toggle(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(sub, color = Palette.Dim, fontSize = 12.sp)
        }
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = Palette.Accent))
    }
}

@Composable
internal fun Stepper(title: String, value: Int, unit: String, min: Int, max: Int, step: Int, offText: String? = null, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(if (value == 0 && offText != null) offText else "$value $unit", color = Palette.Dim, fontSize = 12.sp)
        }
        TextButton(onClick = { onChange((value - step).coerceIn(min, max)) }) { Text("−", fontSize = 20.sp) }
        TextButton(onClick = {
            val start = if (value == 0 && offText != null) maxOf(min, when (unit) { "%" -> 90; else -> if (title.contains("High")) 120 else 40 }) else value + step
            onChange(start.coerceIn(min, max))
        }) { Text("+", fontSize = 20.sp) }
    }
}


/** Bring in the history Nothing X saved in Health Connect before this app took over. */
@Composable
private fun HistoryImportPanel(vm: WatchViewModel) {
    val ctx = LocalContext.current
    val hc = io.github.daneshselwal.cmfcompanion.sync.HealthConnectImport
    if (!remember { hc.available(ctx) }) return
    val ask = rememberLauncherForActivityResult(
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract(),
    ) { granted -> if (granted.containsAll(hc.PERMISSIONS)) vm.importHealthConnect() }
    Panel {
        SectionTitle("Your Nothing X history")
        Text(
            "Nothing X saved your past steps, heart rate, blood oxygen and sleep in Health Connect. Copy them here so your " +
                "charts start from the beginning. Only Nothing X's data from before this app's first sync is read, so nothing " +
                "is counted twice, and Health Connect itself is never changed.",
            color = Palette.Dim, fontSize = 13.sp,
        )
        Button(enabled = !vm.busy, onClick = { ask.launch(hc.PERMISSIONS) }) { Text("Import history") }
    }
}
