package com.hyperlyric.status.common.ipc

import android.content.ContentProviderClient
import android.content.ContentResolver
import android.os.Bundle
import android.os.Parcel
import android.os.ResultReceiver
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import java.util.UUID
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Serialize start/cancel messages, never network waits. Keep the provider acquired until completion. */
internal class AsyncLyricClient {
    private val io = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "HyperBar-LyricIPC").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private var active: Request? = null // confined to io

    fun cancel() = io.execute { active?.close(abort = true) }

    fun start(
        resolver: ContentResolver,
        metadata: TrackMetadata,
        isCurrent: () -> Boolean,
        explicitRematch: Boolean = false,
        deliver: (TimedLyricTrack?, Boolean) -> Unit
    ) = io.execute {
        if (!isCurrent()) return@execute
        active?.close(abort = true)
        val request = Request(metadata, deliver)
        active = request
        request.submit(resolver, explicitRematch)
    }

    private inner class Request(
        val metadata: TrackMetadata,
        val deliver: (TimedLyricTrack?, Boolean) -> Unit
    ) : ResultReceiver(null) {
        private val id = UUID.randomUUID().toString()
        private var provider: ContentProviderClient? = null
        private var deadline: ScheduledFuture<*>? = null
        private var reference: TimedLyricTrack? = null

        // Bundle must name android.os.ResultReceiver, not a private Xposed class loaded in SystemUI.
        private fun frameworkReceiver(): ResultReceiver {
            val parcel = Parcel.obtain()
            return try {
                writeToParcel(parcel, 0)
                parcel.setDataPosition(0)
                ResultReceiver.CREATOR.createFromParcel(parcel)
            } finally {
                parcel.recycle()
            }
        }

        fun submit(resolver: ContentResolver, explicitRematch: Boolean) {
            try {
                val extras = Bundle().apply {
                    putParcelable(IpcContract.KEY_RECEIVER, frameworkReceiver())
                    putBoolean(IpcContract.KEY_EXPLICIT_REMATCH, explicitRematch)
                    putString(IpcContract.KEY_TITLE, metadata.title)
                    putString(IpcContract.KEY_ARTIST, metadata.artist)
                    putString(IpcContract.KEY_ALBUM, metadata.album)
                    putLong(IpcContract.KEY_DURATION_MS, metadata.durationMs)
                    putString(IpcContract.KEY_PACKAGE_NAME, metadata.packageName)
                }
                provider = resolver.acquireUnstableContentProviderClient(IpcContract.PROVIDER_URI)
                val ack = provider?.call(IpcContract.METHOD_MATCH_LYRIC, id, extras)
                if (ack?.getBoolean(IpcContract.KEY_ACCEPTED) == true) {
                    // A dead companion process cannot send a failure callback.
                    deadline = io.schedule({ fail() }, 25L, TimeUnit.SECONDS)
                    return
                }
            } catch (_: Exception) { }
            fail()
        }

        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
            io.execute {
                if (active !== this) return@execute
                val track = TimedLyricTrack.fromJson(resultData?.getString(IpcContract.KEY_LYRIC_JSON))
                    ?.takeIf { it.trackKey == metadata.stableKey && it.lines.isNotEmpty() }
                when (resultCode) {
                    IpcContract.MATCH_PREVIEW -> if (track != null) {
                        reference = track
                        deliver(track, false)
                    }
                    IpcContract.MATCH_COMPLETE -> {
                        close(abort = false)
                        // Keep object identity when the word-timing search produced no upgrade.
                        deliver(if (track == null || track == reference) reference else track, true)
                    }
                }
            }
        }

        private fun fail() {
            if (active !== this) return
            close(abort = true)
            deliver(reference, true)
        }

        fun close(abort: Boolean) {
            active = null
            deadline?.cancel(false)
            if (abort) runCatching { provider?.call(IpcContract.METHOD_CANCEL_MATCH, id, null) }
            runCatching { provider?.close() }
            provider = null
        }
    }
}
