package com.hyperlyric.status.common.systemui.coordinator

import android.content.Context
import android.os.Handler
import com.hyperlyric.status.common.ipc.AsyncLyricClient
import com.hyperlyric.status.lyric.engine.LrcParser
import com.hyperlyric.status.lyric.engine.LyricRequestEpoch
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Independent from online lookup. Only one parse may run and one newer revision may wait. */
internal class EmbeddedLyricLoader(
    private val postToMain: (Runnable) -> Unit,
    private val executorOverride: Executor? = null,
    private val parse: (TrackMetadata, String) -> TimedLyricTrack? = { song, raw ->
        LrcParser.parseCombined(
            trackKey = song.stableKey, title = song.title, artist = song.artist,
            source = EMBEDDED_LYRIC_SOURCE, mainLrc = raw, durationMs = song.durationMs
        )
    }
) {
    private val epoch = LyricRequestEpoch()
    private val worker by lazy {
        ThreadPoolExecutor(
            1, 1, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(1),
            { task -> Thread(task, "HyperBar-Embedded").apply { isDaemon = true } },
            ThreadPoolExecutor.DiscardOldestPolicy()
        ).apply { allowCoreThreadTimeOut(true) }
    }

    fun invalidate() = epoch.invalidate()

    fun request(song: TrackMetadata, raw: String, deliver: (TimedLyricTrack) -> Unit) {
        val revision = epoch.begin()
        (executorOverride ?: worker).execute {
            if (!epoch.isCurrent(revision)) return@execute
            val parsed = runCatching { parse(song, raw) }.getOrNull() ?: return@execute
            if (!epoch.isCurrent(revision)) return@execute
            postToMain(Runnable {
                if (!epoch.isCurrent(revision)) return@Runnable
                epoch.finish(revision)
                deliver(parsed)
            })
        }
    }
}

/**
 * Manages asynchronous online lyric matching, epoch fencing, and bounded retry backoff.
 * Cross-song caching is intentionally absent; every lookup matches the active recording fresh.
 */
internal class LyricLookupController(
    private val host: Host,
    private val clientFactory: () -> AsyncLyricClient = ::AsyncLyricClient
) {
    interface Host {
        val context: Context?
        val handler: Handler?
        val config: LyricConfig
        val activeTrackKey: String
        val activeTimedTrack: TimedLyricTrack?
        val playbackActive: Boolean
        val isTestMode: Boolean
        fun applyTimedTrack(track: TimedLyricTrack)
        fun promotePreviewTrack(track: TimedLyricTrack)
        fun reportStatus()
    }

    private val client by lazy(clientFactory)
    val epoch = LyricRequestEpoch()

    @Volatile var inFlightTrackKey: String = ""
    var exhaustedTrackKey: String = ""
    var pendingRetryRunnable: Runnable? = null
    var lastScheduledRetryDelayMs: Long = 0L; private set
    var requestAutomaticLookup: (TrackMetadata) -> Unit = { request(it) }

    val hasPendingRetry: Boolean get() = pendingRetryRunnable != null

    fun invalidate() {
        epoch.invalidate()
        if (inFlightTrackKey.isNotEmpty()) client.cancel()
        inFlightTrackKey = ""
    }

    fun cancelPendingRetry() {
        pendingRetryRunnable?.let { host.handler?.removeCallbacks(it) }
        pendingRetryRunnable = null
    }

    fun onOnlineDisabled() {
        invalidate()
        exhaustedTrackKey = ""
        cancelPendingRetry()
    }

    fun ensurePlayingLookup(metadata: TrackMetadata?, embeddedSource: String) {
        val cfg = host.config
        if (!cfg.enabled || !cfg.enableOnlineLookup || host.isTestMode || !host.playbackActive ||
            pendingRetryRunnable != null || inFlightTrackKey.isNotEmpty()
        ) return
        if (metadata == null) return
        val key = host.activeTrackKey
        val loaded = host.activeTimedTrack
        if (metadata.title.isBlank() || key == exhaustedTrackKey ||
            (loaded?.trackKey == key && loaded.source != embeddedSource)
        ) return
        requestAutomaticLookup(metadata)
    }

    fun request(
        metadata: TrackMetadata,
        explicitRematch: Boolean = false,
        retryAttempt: Int = 0
    ) {
        val cfg = host.config
        if (!cfg.enabled || !cfg.enableOnlineLookup) return
        val ctx = host.context ?: return
        val requestedKey = metadata.stableKey
        val requestEpoch = epoch.begin()
        inFlightTrackKey = requestedKey
        client.start(
            ctx.contentResolver,
            metadata,
            isCurrent = { epoch.isCurrent(requestEpoch) },
            explicitRematch = explicitRematch
        ) { track, complete ->
            host.handler?.post {
                if (!epoch.isCurrent(requestEpoch)) return@post
                if (!complete) {
                    if (track != null && host.activeTrackKey == requestedKey && track.trackKey == requestedKey) {
                        host.applyTimedTrack(track)
                    }
                } else if (track != null) {
                    handleSuccess(requestEpoch, requestedKey, explicitRematch, track)
                } else {
                    handleFailure(metadata, requestEpoch, requestedKey, explicitRematch, retryAttempt)
                }
            }
        }
    }

    fun handleSuccess(
        requestEpoch: Long,
        requestedKey: String,
        explicitRematch: Boolean,
        track: TimedLyricTrack
    ) {
        if (!epoch.isCurrent(requestEpoch)) return
        if (inFlightTrackKey == requestedKey) inFlightTrackKey = ""
        epoch.finish(requestEpoch)
        if (host.activeTrackKey != requestedKey || track.trackKey != requestedKey) return
        cancelPendingRetry()
        exhaustedTrackKey = ""
        val selected = if (explicitRematch) track.copy(userRematched = true) else track
        if (host.activeTimedTrack !== track) {
            host.applyTimedTrack(selected)
        } else {
            // The IPC client reuses the preview object when no word upgrade was found.
            // Mark completion without restarting the line animation.
            host.promotePreviewTrack(selected)
        }
    }

    fun handleFailure(
        metadata: TrackMetadata,
        requestEpoch: Long,
        requestedKey: String,
        explicitRematch: Boolean,
        retryAttempt: Int
    ) {
        if (!epoch.isCurrent(requestEpoch)) return
        if (inFlightTrackKey == requestedKey) inFlightTrackKey = ""
        if (host.activeTrackKey == requestedKey && host.config.enableOnlineLookup && retryAttempt < MAX_RETRIES) {
            val delayMs = if (retryAttempt == 0) FIRST_RETRY_DELAY_MS else SECOND_RETRY_DELAY_MS
            cancelPendingRetry()
            val retryTask = Runnable {
                if (!epoch.isCurrent(requestEpoch)) return@Runnable
                pendingRetryRunnable = null
                if (host.activeTrackKey == requestedKey && host.config.enableOnlineLookup &&
                    (explicitRematch || (host.playbackActive && !host.isTestMode))
                ) {
                    request(
                        metadata = metadata,
                        explicitRematch = explicitRematch,
                        retryAttempt = retryAttempt + 1
                    )
                } else {
                    epoch.finish(requestEpoch)
                }
            }
            pendingRetryRunnable = retryTask
            lastScheduledRetryDelayMs = delayMs
            host.handler?.postDelayed(retryTask, delayMs)
        } else {
            cancelPendingRetry()
            epoch.finish(requestEpoch)
            if (host.activeTrackKey == requestedKey) exhaustedTrackKey = requestedKey
        }
        host.reportStatus()
    }

    fun statusTag(activeTrackKey: String, track: TimedLyricTrack?): String = when {
        activeTrackKey.isNotEmpty() && inFlightTrackKey == activeTrackKey -> "（匹配中）"
        pendingRetryRunnable != null -> "（等待重试）"
        activeTrackKey.isNotEmpty() && exhaustedTrackKey == activeTrackKey -> "（匹配失败）"
        track?.userRematched == true -> "（手动重匹）"
        else -> ""
    }

    fun reset() {
        cancelPendingRetry()
        invalidate()
        exhaustedTrackKey = ""
        lastScheduledRetryDelayMs = 0L
        requestAutomaticLookup = { request(it) }
    }

    companion object {
        const val MAX_RETRIES = 2
        const val FIRST_RETRY_DELAY_MS = 1_800L
        const val SECOND_RETRY_DELAY_MS = 4_000L
    }
}
