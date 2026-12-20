package com.hyperlyric.status.common.ipc

import android.content.ContentResolver
import android.os.Bundle
import com.hyperlyric.status.common.ipc.LyricRequestProtocol.Reply
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** The state thread never acquires, calls or releases a ContentProviderClient. */
internal class AsyncLyricClient(private val timeoutMs: Long) {
    constructor() : this(25_000L)

    internal interface Provider {
        fun acquire(): Connection?
        fun cancel(id: String, sequence: Long)
    }

    internal interface Connection : AutoCloseable {
        fun submit(id: String, sequence: Long, receive: (Reply) -> Unit): Boolean
    }

    private val state = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "HyperBar-LyricIPC").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }

    private fun pool(name: String, size: Int, capacity: Int) = ThreadPoolExecutor(
        size, size, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(capacity)
    ) { task -> Thread(task, name).apply { isDaemon = true } }.apply { allowCoreThreadTimeOut(true) }

    // Only the current song can be queued. Two superseded Binder calls may still be unwinding.
    private val calls = pool("HyperBar-LyricCall", 3, 1)
    private val cancellations = pool("HyperBar-LyricCancel", 2, 3)
    @Volatile private var active: Request? = null

    fun cancel() = state.execute { active?.close(abort = true) }

    fun start(
        resolver: ContentResolver,
        metadata: TrackMetadata,
        isCurrent: () -> Boolean,
        explicitRematch: Boolean = false,
        deliver: (TimedLyricTrack?, Boolean) -> Unit
    ) = start(AndroidProvider(resolver, metadata, explicitRematch), metadata, isCurrent, deliver)

    internal fun start(
        provider: Provider,
        metadata: TrackMetadata,
        isCurrent: () -> Boolean,
        deliver: (TimedLyricTrack?, Boolean) -> Unit
    ) {
        val expires = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        state.execute {
            if (!isCurrent()) return@execute
            active?.close(abort = true)
            val request = Request(provider, metadata.stableKey, isCurrent, deliver, expires)
            active = request
            request.start()
        }
    }

    private inner class Request(
        private val provider: Provider,
        private val key: String,
        private val isCurrent: () -> Boolean,
        private val deliver: (TimedLyricTrack?, Boolean) -> Unit,
        private val expires: Long
    ) : Runnable {
        private val id = UUID.randomUUID().toString()
        private val sequence = LyricRequestProtocol.nextSequence()
        private var deadline: ScheduledFuture<*>? = null
        private var reference: TimedLyricTrack? = null
        private var version = 0
        private var recovering = 0
        @Volatile private var submitted = false
        // Only two possible commands per request: replay once, then release the lease.
        private val commands = ArrayBlockingQueue<Runnable>(2)
        private val release = Runnable {}
        private var cancelOnRelease = false

        fun start() {
            val remaining = expires - System.nanoTime()
            if (remaining <= 0L) return fail()
            deadline = state.schedule({ fail() }, remaining, TimeUnit.NANOSECONDS)
            try {
                calls.execute(this)
            } catch (_: RejectedExecutionException) {
                fail()
            }
        }

        override fun run() {
            if (active !== this) return
            try {
                val connection = provider.acquire() ?: return state.execute { fail() }
                connection.use {
                    submitted = true
                    if (active !== this || !isCurrent() || expires - System.nanoTime() <= 0L) {
                        state.execute { fail() }
                        return
                    }
                    val accepted = runCatching { connection.submit(id, sequence, ::receive) }.getOrDefault(false)
                    if (!accepted) state.execute { fail() }
                    // The sole owner keeps this unstable client alive for the lookup. A late
                    // ACK only consumes the queued release, never reactivating the request.
                    while (true) {
                        val command = commands.take()
                        if (command === release) break
                        if (active === this) command.run()
                    }
                }
            } catch (_: Exception) {
                state.execute { fail() }
            } finally {
                if (cancelOnRelease) cancelRemote()
            }
        }

        private fun receive(reply: Reply) = state.execute {
            if (active !== this || !isCurrent()) return@execute
            if (expires - System.nanoTime() <= 0L) return@execute fail()
            if (reply.sequence != 0L && reply.sequence != sequence) return@execute
            if (reply.version > 0 && reply.version < maxOf(version, recovering)) return@execute
            if (!reply.complete && reply.version > 0 && reply.version == version) return@execute
            if (reply.complete && reply.replay != null) {
                if (reply.sequence != sequence || reply.version <= 0) return@execute
                if (reply.version == version && reference != null) {
                    complete(reference)
                } else if (recovering == 0) {
                    // An earlier preview is not the version that was confirmed. If recovery
                    // also fails, let the controller retry instead of promoting that preview.
                    reference = null
                    recovering = reply.version
                    commands.add(Runnable { reply.replay.invoke() })
                }
                return@execute
            }
            val track = TimedLyricTrack.fromJson(reply.json)
                ?.takeIf { it.trackKey == key && it.lines.isNotEmpty() }
            when {
                reply.complete -> complete(if (track == null || track == reference) reference else track)
                track == null -> return@execute
                recovering != 0 && reply.version == recovering -> complete(track)
                else -> {
                    version = reply.version
                    reference = track
                    deliver(track, false)
                }
            }
        }

        private fun complete(track: TimedLyricTrack?) {
            close(abort = false)
            deliver(track, true)
        }

        private fun fail() {
            if (active !== this) return
            close(abort = true)
            if (isCurrent()) deliver(reference, true)
        }

        private fun cancelRemote() {
            runCatching { provider.cancel(id, sequence) }
        }

        fun close(abort: Boolean) {
            active = null
            deadline?.cancel(false)
            calls.remove(this)
            if (abort && submitted) {
                try {
                    cancellations.execute(::cancelRemote)
                } catch (_: RejectedExecutionException) {
                    // Bounded queue full: let this request's worker cancel after releasing.
                    cancelOnRelease = true
                }
            }
            commands.add(release)
        }
    }

    private class AndroidProvider(
        private val resolver: ContentResolver,
        private val metadata: TrackMetadata,
        private val explicitRematch: Boolean
    ) : Provider {
        override fun acquire(): Connection? {
            val client = resolver.acquireUnstableContentProviderClient(IpcContract.PROVIDER_URI) ?: return null
            return object : Connection {
                override fun submit(id: String, sequence: Long, receive: (Reply) -> Unit): Boolean {
                    val extras = Bundle().apply {
                        putLong(LyricRequestProtocol.KEY_SEQUENCE, sequence)
                        putParcelable(IpcContract.KEY_RECEIVER, LyricRequestProtocol.receiver(receive))
                        putBoolean(IpcContract.KEY_EXPLICIT_REMATCH, explicitRematch)
                        putString(IpcContract.KEY_TITLE, metadata.title)
                        putString(IpcContract.KEY_ARTIST, metadata.artist)
                        putString(IpcContract.KEY_ALBUM, metadata.album)
                        putLong(IpcContract.KEY_DURATION_MS, metadata.durationMs)
                        putString(IpcContract.KEY_PACKAGE_NAME, metadata.packageName)
                    }
                    val ack = client.call(IpcContract.METHOD_MATCH_LYRIC, id, extras)
                    return ack?.getBoolean(IpcContract.KEY_ACCEPTED) == true
                }

                override fun close() = client.close()
            }
        }

        override fun cancel(id: String, sequence: Long) {
            // The original client may still be executing submit. Never share it across threads.
            resolver.acquireUnstableContentProviderClient(IpcContract.PROVIDER_URI)?.use { client ->
                val extras = Bundle().apply { putLong(LyricRequestProtocol.KEY_SEQUENCE, sequence) }
                client.call(IpcContract.METHOD_CANCEL_MATCH, id, extras)
            }
        }
    }
}
