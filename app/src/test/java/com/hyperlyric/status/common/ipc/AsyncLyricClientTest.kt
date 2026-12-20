package com.hyperlyric.status.common.ipc

import com.hyperlyric.status.common.ipc.LyricRequestProtocol.Reply
import com.hyperlyric.status.common.ipc.LyricRequestProtocol.Sender
import com.hyperlyric.status.lyric.model.LyricLine
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import com.hyperlyric.status.lyric.model.WordTiming
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AsyncLyricClientTest {
    private val song = TrackMetadata("player", "Title", "Artist")
    private val line = LyricLine(1000L, 3000L, "一句歌词")
    private val track = TimedLyricTrack(song.stableKey, song.title, song.artist, "LRC", listOf(line))
    private val upgrade = track.copy(source = "KRC", lines = listOf(
        line.copy(words = listOf(WordTiming(1000L, 1000L, line.main)))
    ))

    private class Ticket(val id: String, val sequence: Long, val send: (Reply) -> Unit)
    private class FakeProvider(
        blockAcquire: Boolean = false,
        blockAck: Boolean = false,
        blockCancel: Boolean = false
    ) : AsyncLyricClient.Provider {
        val acquiring = CountDownLatch(1)
        val acquired = CountDownLatch(if (blockAcquire) 1 else 0)
        val submitted = CompletableFuture<Ticket>()
        val ack = CountDownLatch(if (blockAck) 1 else 0)
        val cancelled = CompletableFuture<Pair<String, Long>>()
        val cancelReturn = CountDownLatch(if (blockCancel) 1 else 0)
        val closeCount = AtomicInteger()
        val closed = CountDownLatch(1)

        override fun acquire(): AsyncLyricClient.Connection {
            acquiring.countDown()
            check(acquired.await(8, TimeUnit.SECONDS))
            return object : AsyncLyricClient.Connection {
                override fun submit(id: String, sequence: Long, receive: (Reply) -> Unit): Boolean {
                    submitted.complete(Ticket(id, sequence, receive))
                    return ack.await(8, TimeUnit.SECONDS)
                }

                override fun close() {
                    closeCount.incrementAndGet()
                    closed.countDown()
                }
            }
        }

        override fun cancel(id: String, sequence: Long) {
            cancelled.complete(id to sequence)
            check(cancelReturn.await(8, TimeUnit.SECONDS))
        }

        fun ticket(): Ticket = submitted.get(2, TimeUnit.SECONDS)
        fun assertClosedOnce() {
            assertTrue(closed.await(2, TimeUnit.SECONDS))
            assertEquals(1, closeCount.get())
        }
    }

    private val events = LinkedBlockingQueue<Pair<TimedLyricTrack?, Boolean>>()
    private fun next() = requireNotNull(events.poll(3, TimeUnit.SECONDS))
    private fun start(client: AsyncLyricClient, provider: FakeProvider, metadata: TrackMetadata = song) {
        client.start(provider, metadata, { true }) { result, complete -> events.add(result to complete) }
    }

    @Test fun unchangedFinalUsesOneFullPayloadAndPromotesTheSameObject() {
        val provider = FakeProvider()
        start(AsyncLyricClient(), provider)
        val ticket = provider.ticket()
        val replies = mutableListOf<Reply>()
        val sender = Sender(ticket.sequence) { replies.add(it); ticket.send(it) }
        sender.deliver(track, false)
        sender.deliver(track.copy(), true)
        val preview = next()
        val final = next()
        assertEquals(track to false, preview)
        assertEquals(track to true, final)
        assertSame(preview.first, final.first)
        assertEquals(listOf(1, 1), replies.map { it.version })
        assertEquals(1, replies.count { it.json != null })
        assertNull(replies.last().json)
        provider.assertClosedOnce()
    }

    @Test fun newVersionSendsAnUpgradeAndLegacyPeersAlwaysExchangeFullTracks() {
        for (legacy in listOf(false, true)) {
            val provider = FakeProvider()
            start(AsyncLyricClient(), provider)
            val ticket = provider.ticket()
            val replies = mutableListOf<Reply>()
            val sender = Sender(if (legacy) 0L else ticket.sequence) { replies.add(it); ticket.send(it) }
            sender.deliver(track, false)
            sender.deliver(if (legacy) track else upgrade, true)
            val preview = next()
            val final = next()
            assertEquals(track to false, preview)
            assertEquals(2, replies.count { it.json != null })
            assertEquals(if (legacy) listOf(0, 0) else listOf(1, 2), replies.map { it.version })
            if (legacy) assertSame(preview.first, final.first) else assertEquals(upgrade to true, final)
            provider.assertClosedOnce()
        }
    }

    @Test fun missingLatestPreviewReplaysThatVersionAndIgnoresLatePreview() {
        val provider = FakeProvider()
        start(AsyncLyricClient(), provider)
        val ticket = provider.ticket()
        val dropped = CompletableFuture<Reply>()
        val replay = CompletableFuture<Reply>()
        val sender = Sender(ticket.sequence) { reply ->
            when {
                !reply.complete && reply.version == 2 -> dropped.complete(reply)
                reply.complete && reply.json != null -> { replay.complete(reply); ticket.send(reply) }
                else -> ticket.send(reply)
            }
        }
        sender.deliver(track, false)
        sender.deliver(upgrade, false)
        sender.deliver(upgrade, true)
        assertEquals(track to false, next())
        assertEquals(upgrade to true, next())
        assertSame(dropped.get(1, TimeUnit.SECONDS).json, replay.get(1, TimeUnit.SECONDS).json)
        ticket.send(dropped.get())
        provider.assertClosedOnce()
        assertTrue(events.isEmpty())
    }

    @Test fun latePreviewCanResolveConfirmationWhileAckAndReplayArePending() {
        val provider = FakeProvider(blockAck = true)
        start(AsyncLyricClient(), provider)
        val ticket = provider.ticket()
        try {
            val replies = mutableListOf<Reply>()
            val sender = Sender(ticket.sequence) { replies.add(it) }
            sender.deliver(track, false)
            sender.deliver(track, true)
            ticket.send(replies.last())
            ticket.send(replies.first())
            assertEquals(track to true, next())
        } finally {
            provider.ack.countDown()
        }
        provider.assertClosedOnce()
        assertTrue(events.isEmpty())
    }

    @Test fun failedRecoveryNeverPromotesAnEarlierVersion() {
        val provider = FakeProvider()
        start(AsyncLyricClient(), provider)
        val ticket = provider.ticket()
        ticket.send(Reply(false, track.toJson(), ticket.sequence, 1))
        ticket.send(Reply(true, null, ticket.sequence, 2) { error("provider died") })
        assertEquals(track to false, next())
        assertEquals(null to true, next())
        provider.assertClosedOnce()
    }

    @Test fun firstResultCanBeFinalWithoutAPreview() {
        val replies = mutableListOf<Reply>()
        Sender(3L) { replies.add(it) }.deliver(track, true)
        assertEquals(track, TimedLyricTrack.fromJson(replies.single().json))
        assertNull(replies.single().replay)
    }

    @Test fun blockedAcquireExpiresWithoutSubmittingAndReleasesLateConnection() {
        val client = AsyncLyricClient(600L)
        val old = FakeProvider(blockAcquire = true)
        start(client, old)
        try {
            assertTrue(old.acquiring.await(2, TimeUnit.SECONDS))
            assertEquals(null to true, next())
            val retry = FakeProvider()
            start(client, retry)
            val ticket = retry.ticket()
            Sender(ticket.sequence, ticket.send).deliver(track, true)
            assertEquals(track to true, next())
            retry.assertClosedOnce()
        } finally {
            old.acquired.countDown()
        }
        old.assertClosedOnce()
        assertTrue(!old.submitted.isDone)
    }

    @Test fun deadlineIncludesSubmitAndLateAckCannotRestoreExpiredPreview() {
        val client = AsyncLyricClient(800L)
        val old = FakeProvider(blockAck = true)
        start(client, old)
        val ticket = old.ticket()
        try {
            val sender = Sender(ticket.sequence, ticket.send)
            sender.deliver(track, false)
            val preview = next()
            assertEquals(track to false, preview)
            val timeout = next()
            assertEquals(track to true, timeout)
            assertSame(preview.first, timeout.first)
            assertEquals(ticket.id to ticket.sequence, old.cancelled.get(2, TimeUnit.SECONDS))
            sender.deliver(upgrade, true)
        } finally {
            old.ack.countDown()
        }
        old.assertClosedOnce()
        val retry = FakeProvider()
        start(client, retry)
        val fresh = retry.ticket()
        assertNotEquals(ticket.id, fresh.id)
        assertTrue(ticket.sequence < fresh.sequence)
        // An old receiver, an old sequence on the new receiver and a different song are stale.
        ticket.send(Reply(true, upgrade.toJson(), ticket.sequence, 2))
        fresh.send(Reply(true, upgrade.toJson(), ticket.sequence, 2))
        fresh.send(Reply(false, track.copy(trackKey = "different").toJson(), fresh.sequence, 1))
        Sender(fresh.sequence, fresh.send).deliver(track, true)
        assertEquals(track to true, next())
        retry.assertClosedOnce()
        assertTrue(events.isEmpty())
    }

    @Test fun newSongCompletesWhileOldSubmitAndCancellationAreBothBlocked() {
        val client = AsyncLyricClient()
        val old = FakeProvider(blockAck = true, blockCancel = true)
        start(client, old)
        val pending = old.ticket()
        try {
            val sender = Sender(pending.sequence, pending.send)
            sender.deliver(track, false)
            assertEquals(track to false, next())
            client.cancel()
            assertEquals(pending.id to pending.sequence, old.cancelled.get(2, TimeUnit.SECONDS))
            val newer = FakeProvider()
            val metadata = song.copy(title = "Another song")
            start(client, newer, metadata)
            val current = newer.ticket()
            sender.deliver(track, true)
            val result = track.copy(trackKey = metadata.stableKey, title = metadata.title)
            Sender(current.sequence, current.send).deliver(result, true)
            assertEquals(result to true, next())
            newer.assertClosedOnce()
            assertEquals(0, old.closeCount.get())
        } finally {
            old.ack.countDown()
            old.cancelReturn.countDown()
        }
        old.assertClosedOnce()
        assertTrue(events.isEmpty())
    }
}
