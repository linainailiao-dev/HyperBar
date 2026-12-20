package com.hyperlyric.status.common.ipc

import android.os.Bundle
import android.os.Parcel
import android.os.ResultReceiver
import android.os.SystemClock
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import java.util.concurrent.atomic.AtomicBoolean

/** A positive sequence opts in. Older peers continue exchanging complete JSON payloads. */
internal object LyricRequestProtocol {
    const val KEY_SEQUENCE = "lyric_request_sequence"
    private const val KEY_VERSION = "lyric_preview_version"
    private const val KEY_REPLAY = "lyric_preview_replay"
    private var lastSequence = 0L

    @Synchronized fun nextSequence(): Long =
        maxOf(SystemClock.elapsedRealtimeNanos(), lastSequence + 1L).also { lastSequence = it }

    // Neither process has to load the other process's private ResultReceiver subclass.
    fun ResultReceiver.frameworkReceiver(): ResultReceiver {
        val parcel = Parcel.obtain()
        return try {
            writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            ResultReceiver.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    /** Only a confirmation carries [replay]. It is scoped to this receiver and exact version. */
    class Reply(
        val complete: Boolean,
        val json: String?,
        val sequence: Long = 0L,
        val version: Int = 0,
        val replay: (() -> Unit)? = null
    ) {
        fun sendTo(receiver: ResultReceiver) {
            val data = Bundle()
            if (json != null) data.putString(IpcContract.KEY_LYRIC_JSON, json)
            if (sequence > 0L) {
                data.putLong(KEY_SEQUENCE, sequence)
                data.putInt(KEY_VERSION, version)
            }
            if (replay != null) {
                val recovery = object : ResultReceiver(null) {
                    private val used = AtomicBoolean()
                    override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                        if (resultCode == version && used.compareAndSet(false, true)) replay.invoke()
                    }
                }
                data.putParcelable(KEY_REPLAY, recovery.frameworkReceiver())
            }
            receiver.send(if (complete) IpcContract.MATCH_COMPLETE else IpcContract.MATCH_PREVIEW, data)
        }
    }

    fun receiver(onReply: (Reply) -> Unit): ResultReceiver = object : ResultReceiver(null) {
        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
            if (resultCode != IpcContract.MATCH_PREVIEW && resultCode != IpcContract.MATCH_COMPLETE) return
            val version = resultData?.getInt(KEY_VERSION) ?: 0
            @Suppress("DEPRECATION")
            val recovery = resultData?.getParcelable<ResultReceiver>(KEY_REPLAY)
            onReply(Reply(
                complete = resultCode == IpcContract.MATCH_COMPLETE,
                json = resultData?.getString(IpcContract.KEY_LYRIC_JSON),
                sequence = resultData?.getLong(KEY_SEQUENCE) ?: 0L,
                version = version,
                replay = recovery?.let { { it.send(version, null) } }
            ))
        }
    }.frameworkReceiver()

    /** Owned by a single lookup. No preview or recovery data is shared between requests. */
    class Sender(private val sequence: Long, private val send: (Reply) -> Unit) {
        private var version = 0
        private var preview: TimedLyricTrack? = null
        private var encoded: String? = null

        fun deliver(track: TimedLyricTrack?, complete: Boolean) {
            if (sequence <= 0L) {
                send(Reply(complete, track?.toJson()))
                return
            }
            if (complete && track != null && track == preview) {
                // Keep the already encoded payload behind a one-shot callback in case the
                // preview was lost or its delivery is still pending in the other process.
                val full = Reply(true, encoded, sequence, version)
                send(Reply(true, null, sequence, version) { send(full) })
                return
            }
            val json = track?.toJson()
            if (!complete) {
                preview = track
                encoded = json
            }
            send(Reply(complete, json, sequence, ++version))
        }
    }
}
