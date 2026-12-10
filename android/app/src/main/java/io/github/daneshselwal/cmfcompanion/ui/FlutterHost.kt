package io.github.daneshselwal.cmfcompanion.ui

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.ViewModelProvider
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel
import io.github.daneshselwal.cmfcompanion.MainActivity
import io.github.daneshselwal.cmfcompanion.ai.ClaudeLink
import io.github.daneshselwal.cmfcompanion.ai.VoiceToClaudeActivity
import io.github.daneshselwal.cmfcompanion.sync.AppLog
import io.github.daneshselwal.cmfcompanion.sync.WatchLink
import io.github.daneshselwal.cmfcompanion.sync.WatchSettings
import io.github.daneshselwal.cmfcompanion.sync.WatchSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Everything X's Flutter screens. The Flutter side only draws; all watch work stays in the tested Kotlin
 * engine (WatchLink / WatchSync / WatchSettings), reached over the "everythingx/engine" channel.
 * Detail screens not yet rewritten open the Kotlin (Compose) screens via "openNative".
 */
class FlutterHost : FlutterFragmentActivity() {
    /** Same view model as the Kotlin screens: reconnects and syncs when the app comes to the front. */
    private val vm by lazy { ViewModelProvider(this)[WatchViewModel::class.java] }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var stateSink: EventChannel.EventSink? = null
    private var watching: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WatchSync.schedule(applicationContext)
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        MethodChannel(messenger, "everythingx/engine").setMethodCallHandler { call, result ->
            when (call.method) {
                "state" -> result.success(state())
                "health" -> scope.launch {
                    val days = call.argument<Int>("days") ?: 7
                    runCatching { ClaudeLink.buildPayload(WatchSync(applicationContext).dao, days).toString() }
                        .onSuccess { result.success(it) }.onFailure { result.error("health", it.message, null) }
                }
                "syncNow" -> run("Sync", result) { WatchSync(applicationContext).connect(download = true) { push() } }
                "findWatch" -> run("Find watch", result) { WatchLink.findWatch() }
                "setStepGoal" -> {
                    WatchSettings(applicationContext).stepGoal = call.argument<Int>("goal") ?: 8000
                    WatchLink.settingsChanged(); result.success(state())
                }
                "claudeVoice" -> { startActivity(Intent(this, VoiceToClaudeActivity::class.java)); result.success(null) }
                "openNative" -> {
                    startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_PAGE, call.argument<String>("page")))
                    result.success(null)
                }
                "log" -> result.success(AppLog.lines.value.take(80))
                else -> result.notImplemented()
            }
        }
        EventChannel(messenger, "everythingx/state").setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(args: Any?, sink: EventChannel.EventSink) {
                stateSink = sink
                watching = scope.launch { WatchLink.connected.collectLatest { push() } }
            }
            override fun onCancel(args: Any?) { stateSink = null; watching?.cancel() }
        })
    }

    private fun run(label: String, result: MethodChannel.Result, block: suspend () -> Any?) {
        scope.launch {
            runCatching { block() }
                .onSuccess { result.success(state()) }
                .onFailure { AppLog.add("$label failed: ${it.message}"); result.error(label, it.message, null) }
            push()
        }
    }

    private fun push() { stateSink?.success(state()) }

    private fun state(): Map<String, Any?> {
        val sync = WatchSync(applicationContext)
        val s = WatchSettings(applicationContext)
        val info = sync.info()
        return mapOf(
            "paired" to (sync.fingerprint() != null),
            "connected" to WatchLink.connected.value,
            "name" to (info.name ?: "CMF Watch Pro 2"),
            "battery" to info.battery,
            "charging" to info.charging,
            "firmware" to info.firmware,
            "seenAt" to info.seenAt,
            "stepGoal" to s.stepGoal,
            "lastLog" to AppLog.lines.value.firstOrNull(),
        )
    }

    override fun onResume() {
        super.onResume()
        vm.onOpen()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
