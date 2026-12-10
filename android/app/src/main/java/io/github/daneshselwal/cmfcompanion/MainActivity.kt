package io.github.daneshselwal.cmfcompanion

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.daneshselwal.cmfcompanion.ai.ClaudeLink
import io.github.daneshselwal.cmfcompanion.records.WorkoutInfo
import io.github.daneshselwal.cmfcompanion.sync.WatchSync
import io.github.daneshselwal.cmfcompanion.ui.ActivityScreen
import io.github.daneshselwal.cmfcompanion.ui.AppTheme
import io.github.daneshselwal.cmfcompanion.ui.HealthScreen
import io.github.daneshselwal.cmfcompanion.ui.Palette
import io.github.daneshselwal.cmfcompanion.ui.SleepScreen
import io.github.daneshselwal.cmfcompanion.ui.TodayScreen
import io.github.daneshselwal.cmfcompanion.ui.WatchTab
import io.github.daneshselwal.cmfcompanion.ui.WatchViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    companion object {
        /** Set by the Flutter screens (FlutterHost) to open a Kotlin screen; "health" opens the Health tab. */
        const val EXTRA_PAGE = "page"
        /** Screen to open first, taken from EXTRA_PAGE (read once by the screens). */
        @Volatile var startPage: String? = null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleLink(intent)
        intent.getStringExtra(EXTRA_PAGE)?.let { startPage = it; recreate() }
    }

    /** cmfcompanion://link?server=…&token=… from the Claude connector's link page. */
    private fun handleLink(intent: Intent?) {
        if (intent?.data?.scheme != "cmfcompanion") return
        val ok = ClaudeLink.handleLink(this, intent.data)
        android.widget.Toast.makeText(this, if (ok) "Linked to Claude connector" else "That link didn't work, try again", android.widget.Toast.LENGTH_LONG).show()
        intent.data = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WatchSync.schedule(applicationContext)
        handleLink(intent)
        if (savedInstanceState == null) startPage = intent?.getStringExtra(EXTRA_PAGE)
        setContent {
            val vm: WatchViewModel = viewModel()
            AppTheme(vm.theme) {
                val dark = Palette.isDark
                LaunchedEffect(dark) {
                    val style = if (dark) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    enableEdgeToEdge(style, style)
                }
                App(vm)
            }
        }
    }
}

private val BLE_PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
private val ALL_PERMISSIONS = BLE_PERMISSIONS + Manifest.permission.POST_NOTIFICATIONS
// Nothing X: two tabs at the top, "My devices" and "Health"; everything else opens from tiles.
private val TABS = listOf("My devices", "Health")

@Composable
fun App(vm: WatchViewModel = viewModel()) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(if (MainActivity.startPage == "HEALTH_TAB") 1 else 0) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }   // Health tab sub-page
    var workout by remember { mutableStateOf<WorkoutInfo?>(null) }
    var showSetup by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(vm.askSetup) {
        if (vm.askSetup && !io.github.daneshselwal.cmfcompanion.ui.Perms.allEssential(ctx)) showSetup = true
        vm.askSetup = false
    }
    LaunchedEffect(Unit) {
        if (vm.paired && !io.github.daneshselwal.cmfcompanion.ui.Perms.allEssential(ctx)) showSetup = true
    }

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (BLE_PERMISSIONS.all { granted[it] != false }) pendingAction?.invoke()
        pendingAction = null
    }
    fun withPermissions(action: () -> Unit) {
        val missing = BLE_PERMISSIONS.any { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }
        if (missing) {
            pendingAction = action
            permissionLauncher.launch(ALL_PERMISSIONS)
        } else action()
    }
    val pickKeyFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            if (text != null) vm.importKey(text.take(200))
        }
    }
    val scope = rememberCoroutineScope()
    val sync = { withPermissions(vm::syncNow) }
    val connect = { withPermissions(vm::pairNewWatch) }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) vm.onOpen() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    BackHandler(enabled = workout != null || detail != null || tab != 0) {
        when {
            workout != null -> workout = null
            detail != null -> detail = null
            else -> tab = 0
        }
    }

    if (showSetup) {
        BackHandler { showSetup = false }
        Scaffold(containerColor = Palette.Bg) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                io.github.daneshselwal.cmfcompanion.ui.SetupScreen {
                    showSetup = false
                    io.github.daneshselwal.cmfcompanion.phone.NotifyListener.rebind(ctx)
                    vm.onOpen()
                }
            }
        }
        return
    }

    Scaffold(containerColor = Palette.Bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (detail == null && workout == null) TopTabs(tab) { tab = it; detail = null }
            else if (workout == null) Text(
                "←", fontSize = 26.sp, color = Palette.Text,
                modifier = Modifier.padding(start = 20.dp, top = 12.dp).clickable { detail = null },
            )
            Box(Modifier.fillMaxSize()) {
                when {
                    tab == 0 -> WatchTab(
                        vm, connect, sync, { withPermissions(vm::checkWatch) },
                        { pickKeyFile.launch(arrayOf("*/*")) }, { showSetup = true },
                    )
                    workout != null || detail == "workouts" -> ActivityScreen(vm, workout, { workout = it; if (it == null) detail = "workouts" }, sync)
                    detail == "activity" -> io.github.daneshselwal.cmfcompanion.ui.ActivityDetailsPage(vm) { detail = "workouts" }
                    detail == "sleep" -> io.github.daneshselwal.cmfcompanion.ui.SleepPage(vm)
                    detail == "heart" -> io.github.daneshselwal.cmfcompanion.ui.MetricPage(vm, io.github.daneshselwal.cmfcompanion.ui.Vital.HEART)
                    detail == "spo2" -> io.github.daneshselwal.cmfcompanion.ui.MetricPage(vm, io.github.daneshselwal.cmfcompanion.ui.Vital.SPO2)
                    detail == "stress" -> io.github.daneshselwal.cmfcompanion.ui.MetricPage(vm, io.github.daneshselwal.cmfcompanion.ui.Vital.STRESS)
                    detail == "vitals" -> HealthScreen(vm, sync)
                    else -> TodayScreen(vm, connect, sync, { showSetup = true }, { workout = it }) { detail = it }
                }
            }
        }
    }
}

/** "My devices   Health" in Nothing X's serif type, the chosen tab dark, the other grey. */
@Composable
private fun TopTabs(tab: Int, onTab: (Int) -> Unit) {
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = androidx.compose.ui.Alignment.Bottom,
    ) {
        TABS.forEachIndexed { i, label ->
            Text(
                label,
                fontSize = 24.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                color = if (tab == i) Palette.Text else Palette.Dim,
                modifier = Modifier.padding(end = 18.dp).clickable { onTab(i) },
            )
        }
    }
}
