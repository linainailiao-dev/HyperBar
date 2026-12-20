package com.hyperlyric.status.common.systemui.coordinator

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.ipc.ClockPositionFrame
import com.hyperlyric.status.common.ipc.ClockPreviewReceiver
import com.hyperlyric.status.common.ipc.IpcContract
import com.hyperlyric.status.common.ipc.IpcDiagnostics
import com.hyperlyric.status.lyric.engine.LrcParser
import com.hyperlyric.status.lyric.model.TimedLyricTrack

/**
 * Registers and dispatches SystemUI-side control, external-lyric, and screen lifecycle broadcasts.
 * Kept alive for the SystemUI process lifetime so a disabled module can re-enable without reboot.
 */
internal class SystemUiIntentRouter(private val callbacks: Callbacks) {
    private val preview = ClockPreviewReceiver()

    interface Callbacks {
        fun onCompanionInteraction()
        fun onConfigJson(config: AppConfig, configId: Long = 0L)
        fun onClockPosition(config: AppConfig)
        fun onReloadConfig()
        fun onStartTestDemo(track: TimedLyricTrack)
        fun onStopTestDemo()
        fun onPing(restartRequest: String?, probeId: Long)
        fun onRematchLyric()
        fun onExternalLyric(main: String, sub: String, durationMs: Long)
        fun onClearExternalLyric()
        fun onUserPresent()
        fun onScreenOff()
        fun onScreenOn()
    }

    fun register(ctx: Context) {
        val filter = IntentFilter().apply {
            addAction(IpcContract.ACTION_CONFIG_CHANGED)
            addAction(IpcContract.ACTION_CLOCK_POSITION)
            addAction(IpcContract.ACTION_TEST_LYRIC)
            addAction(IpcContract.ACTION_STOP_TEST)
            addAction(IpcContract.ACTION_PING_SYSTEMUI)
            addAction(IpcContract.ACTION_REMATCH_LYRIC)
            addAction(IpcContract.ACTION_EXTERNAL_LYRIC)
            addAction(IpcContract.ACTION_LYRIC_SERVER_COMPAT)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                handle(intent)
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                ctx.registerReceiver(receiver, filter)
            }
        } catch (t: Throwable) {
            HookBridge.logError("registerBroadcastReceivers", t)
        }
    }

    internal fun handle(intent: Intent?) {
        try {
            val action = intent?.action ?: return
            // External lyric, media, layout and screen events never open the IPC window.
            when (action) {
                IpcContract.ACTION_PING_SYSTEMUI,
                IpcContract.ACTION_CONFIG_CHANGED,
                IpcContract.ACTION_CLOCK_POSITION,
                IpcContract.ACTION_TEST_LYRIC,
                IpcContract.ACTION_STOP_TEST,
                IpcContract.ACTION_REMATCH_LYRIC -> callbacks.onCompanionInteraction()
            }
            when (action) {
                IpcContract.ACTION_CONFIG_CHANGED -> {
                    val json = intent.getStringExtra(IpcContract.KEY_CONFIG_JSON)
                    if (!json.isNullOrBlank()) {
                        val next = AppConfig.fromJson(json)
                        preview.begin(next, intent.getLongExtra(IpcContract.KEY_CLOCK_BASE, 0L))
                        callbacks.onConfigJson(next, intent.getLongExtra(IpcContract.KEY_CONFIG_ID, 0L))
                    } else {
                        preview.begin(null)
                        callbacks.onReloadConfig()
                    }
                }
                IpcContract.ACTION_CLOCK_POSITION -> {
                    val frame = ClockPositionFrame(
                        intent.getLongExtra(IpcContract.KEY_CLOCK_BASE, 0L),
                        intent.getLongExtra(IpcContract.KEY_CLOCK_FRAME, 0L),
                        intent.getStringExtra(IpcContract.KEY_CLOCK_NODE) ?: return,
                        intent.getFloatExtra(IpcContract.KEY_CLOCK_X, Float.NaN),
                        intent.getFloatExtra(IpcContract.KEY_CLOCK_Y, Float.NaN),
                        if (intent.hasExtra(IpcContract.KEY_CLOCK_REST_X))
                            intent.getFloatExtra(IpcContract.KEY_CLOCK_REST_X, Float.NaN) else null
                    )
                    preview.apply(frame)?.let(callbacks::onClockPosition)
                }
                IpcContract.ACTION_TEST_LYRIC -> {
                    val trackJson = intent.getStringExtra(IpcContract.EXTRA_TRACK_JSON)
                    val track = TimedLyricTrack.fromJson(trackJson) ?: return
                    callbacks.onStartTestDemo(track)
                }
                IpcContract.ACTION_STOP_TEST -> callbacks.onStopTestDemo()
                IpcContract.ACTION_PING_SYSTEMUI -> callbacks.onPing(
                    intent.getStringExtra(IpcContract.KEY_RESTART_REQUEST),
                    intent.getLongExtra(IpcContract.KEY_PROBE_ID, 0L)
                )
                IpcContract.ACTION_REMATCH_LYRIC -> callbacks.onRematchLyric()
                IpcContract.ACTION_EXTERNAL_LYRIC -> {
                    val playing = intent.getBooleanExtra(IpcContract.EXTRA_PLAYING, true)
                    if (!playing) {
                        callbacks.onClearExternalLyric()
                    } else {
                        val main = intent.getStringExtra(IpcContract.EXTRA_MAIN).orEmpty()
                        val sub = intent.getStringExtra(IpcContract.EXTRA_SUB).orEmpty()
                        val dur = intent.getLongExtra(IpcContract.EXTRA_DURATION_MS, 4000L)
                        if (main.isNotBlank()) callbacks.onExternalLyric(main, sub, dur)
                    }
                }
                IpcContract.ACTION_LYRIC_SERVER_COMPAT -> {
                    val type = intent.getStringExtra("Lyric_Type").orEmpty()
                    val data = intent.getStringExtra("Lyric_Data").orEmpty()
                    if (type.equals("stop", ignoreCase = true) || data.isBlank()) {
                        callbacks.onClearExternalLyric()
                    } else {
                        val (m, s) = LrcParser.splitBilingualInline(data)
                        callbacks.onExternalLyric(m, s, 4000L)
                    }
                }
                // SCREEN_ON can precede keyguard dismissal by an arbitrary amount. No media
                // rescan or companion IPC is needed when only the phone icons return.
                Intent.ACTION_USER_PRESENT -> callbacks.onUserPresent()
                Intent.ACTION_SCREEN_OFF -> callbacks.onScreenOff()
                Intent.ACTION_SCREEN_ON -> callbacks.onScreenOn()
            }
        } catch (t: Throwable) {
            IpcDiagnostics.record("处理控制广播失败", t)
        }
    }
}
