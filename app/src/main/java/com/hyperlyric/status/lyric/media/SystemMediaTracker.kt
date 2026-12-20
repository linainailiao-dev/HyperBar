package com.hyperlyric.status.lyric.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.lyric.model.TrackMetadata

/**
 * Tracks ALL active MediaSessions directly inside com.android.systemui so switching between
 * music apps (QQ Music, NetEase, Kugou, Apple Music, etc.) is detected instantaneously even when
 * the target app's MediaSession was already registered in paused state and Android does not
 * re-fire OnActiveSessionsChangedListener.
 *
 * Key sync safeguards:
 * - Attaches a lightweight MediaController.Callback to EVERY active session simultaneously
 * - Promotes whichever titled session most recently entered STATE_PLAYING (handles audio-focus overlap)
 * - Re-scans active sessions immediately whenever the active session pauses/stops/destroys
 * - Never extrapolates time when playbackSpeed <= 0f (buffering/seeking) or position == PLAYBACK_POSITION_UNKNOWN
 * - Strictly separates genuine new tracks from Car Bluetooth Lyric TITLE updates
 */
class SystemMediaTracker(
    private val context: Context,
    private val listener: Listener
) {

    interface Listener {
        fun onSessionSwitched(newPackageName: String)
        fun onTrackChanged(metadata: TrackMetadata)
        fun onPlaybackStateChanged(isPlaying: Boolean, positionMs: Long, speed: Float)
        fun onPlaybackAnchorAdjusted() {}
        fun canReadTrackAnchor(): Boolean
        fun onEmbeddedLrcReceived(metadata: TrackMetadata, rawLrc: String)
        fun onCarLyricLineReceived(packageName: String, lyricLine: String)
        fun onArtworkChanged(artwork: Bitmap?, accentColor: Int)
        fun onSessionStopped()
    }

    private class WatchedSession(
        val token: MediaSession.Token,
        val controller: MediaController,
        val callback: MediaController.Callback,
        val activity: MediaSessionActivity
    )

    // Only lives for the duration of one selection. Don't keep full-size artwork in watchedSessions.
    private class SessionRead(controller: MediaController) {
        val state = controller.playbackState
        val metadata by lazy(LazyThreadSafetyMode.NONE) { controller.metadata }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var sessionManager: MediaSessionManager? = null
    private val watchedSessions = LinkedHashMap<MediaSession.Token, WatchedSession>()
    private var activeController: MediaController? = null
    private var playingSignalOrder: Long = 0L

    @Volatile var attached: Boolean = false; private set
    @Volatile var activePackageName: String? = null; private set

    private val carTitles = CarTitleTracker()
    private var xiaomiLocal: XiaomiMusic.Local? = null
    private var pendingXiaomiLine = ""
    private var canonicalTitle: String = ""
    private var canonicalArtist: String = ""
    private var canonicalAlbum: String = ""
    private var canonicalDurationMs: Long = 0L
    private var lastRawTitle: String = ""
    private var lastEmbeddedLrc: String = ""
    // Binder may return different MediaMetadata objects for an identical song. Keep the fields
    // consumed by our parsers, not a reference to a player's full-size artwork.
    private data class MetadataSnapshot(
        val raw: TrackMetadata,
        val mediaId: String,
        val lyric: String,
        val songTitle: String,
        val displayArtist: String,
        val description: String,
        val local: XiaomiMusic.Local?
    )
    private var lastMetadata: MetadataSnapshot? = null
    private val activeQueueId get() = lastPlaybackState?.activeQueueItemId?.takeIf { it >= 0L }
    private var lastPlaybackState: PlaybackState? = null
    private val clock = PlaybackClock()
    private var isPlaying: Boolean = false
    private val artworkGate = ArtworkGate()
    private var currentArtwork: Bitmap? = null
    private var currentAccentColor: Int = DEFAULT_ACCENT_COLOR

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            if (attached) syncWatchedSessions(controllers)
        }

    fun setArtworkEnabled(enabled: Boolean) {
        if (enabled == artworkGate.enabled) return
        artworkGate.enabled = enabled
        if (!enabled) {
            currentArtwork = null
            currentAccentColor = DEFAULT_ACCENT_COLOR
            listener.onArtworkChanged(null, DEFAULT_ACCENT_COLOR)
        } else if (attached) {
            val metadata = runCatching { activeController?.metadata }.getOrNull()
            dispatchMetadataIfChanged(metadata)
        }
    }

    fun stop() {
        attached = false
        runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener) }
        sessionManager = null
        for (session in watchedSessions.values) {
            runCatching { session.controller.unregisterCallback(session.callback) }
        }
        watchedSessions.clear()
        mainHandler.removeCallbacksAndMessages(null)
        setArtworkEnabled(false)
        reselectActiveController(null)
    }

    fun start() {
        if (attached) return
        try {
            val mgr = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            sessionManager = mgr
            mgr.addOnActiveSessionsChangedListener(sessionsChangedListener, null, mainHandler)
            attached = true
            refreshSessions()
            HookBridge.log("SystemMediaTracker started (multi-session live watcher)")
        } catch (t: Throwable) {
            stop()
            HookBridge.logError("SystemMediaTracker.start", t)
        }
    }

    fun refreshSessions() {
        if (!attached) return
        try {
            val controllers = sessionManager?.getActiveSessions(null)
            syncWatchedSessions(controllers)
        } catch (t: Throwable) {
            HookBridge.logError("SystemMediaTracker.refreshSessions", t)
        }
    }

    /** Only an actual read consumes the poll budget. Callback traffic never postpones it. */
    private fun readPlaybackAnchor() {
        val ctrl = activeController ?: return
        val fresh = try {
            ctrl.playbackState
        } catch (_: Throwable) {
            null
        } finally {
            // Throttle failing Binder reads as well. A dead controller must not be queried at 30fps.
            clock.pollFinished(SystemClock.elapsedRealtime())
        }
        if (fresh != null) dispatchPlaybackIfChanged(fresh)
    }

    fun untilLivePollMs(allowLivePoll: Boolean): Long = clock.untilPollMs(
        SystemClock.elapsedRealtime(), allowLivePoll && isPlaying && activeController != null
    )

    fun computeCurrentPositionMs(allowLivePoll: Boolean = false): Long {
        if (allowLivePoll && untilLivePollMs(true) == 0L) readPlaybackAnchor()
        // The service may stamp its reply during IPC, after the time we checked the deadline.
        val evalNow = SystemClock.elapsedRealtime()
        val state = lastPlaybackState ?: return 0L
        return clock.positionMs(
            state.position, state.lastPositionUpdateTime, if (isPlaying) state.playbackSpeed else 0f,
            evalNow, canonicalDurationMs
        )
    }

    fun isCurrentlyPlaying(): Boolean = isPlaying

    /** Zero also covers buffering and unknown position; neither should drive a sweep. */
    fun positionSpeed(positionMs: Long): Float {
        val state = lastPlaybackState ?: return 0f
        if (positionMs == 0L && state.position > 0L) return 0f // quarantined previous anchor
        if (canonicalDurationMs > 0L && positionMs >= canonicalDurationMs) return 0f
        return if (isPlaying && state.position >= 0L && state.lastPositionUpdateTime > 0L &&
            state.playbackSpeed > 0f && state.playbackSpeed.isFinite()
        ) state.playbackSpeed else 0f
    }

    fun getCurrentArtwork(): Bitmap? = currentArtwork

    fun getCurrentAccentColor(): Int = currentAccentColor

    fun togglePlayPause(): Boolean {
        val ctrl = activeController ?: return false
        return try {
            if (isPlaying) {
                ctrl.transportControls.pause()
            } else {
                ctrl.transportControls.play()
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun skipToPrevious(): Boolean {
        val ctrl = activeController ?: return false
        return try {
            ctrl.transportControls.skipToPrevious()
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun skipToNext(): Boolean {
        val ctrl = activeController ?: return false
        return try {
            ctrl.transportControls.skipToNext()
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun seekTo(positionMs: Long): Boolean {
        val ctrl = activeController ?: return false
        return try {
            ctrl.transportControls.seekTo(positionMs.coerceAtLeast(0L))
            clock.beginConvergence(SystemClock.elapsedRealtime())
            if (isPlaying) listener.onPlaybackAnchorAdjusted()
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun openActiveMusicApp(): Boolean {
        val ctrl = activeController ?: return false
        try {
            val pi = ctrl.sessionActivity
            if (pi != null) {
                pi.send()
                return true
            }
        } catch (_: Throwable) {
        }
        val pkg = ctrl.packageName ?: return false
        return try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            } ?: return false
            context.startActivity(launchIntent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun getCurrentTrack(): TrackMetadata? {
        val pkg = activePackageName ?: return null
        if (canonicalTitle.isBlank()) return null
        return TrackMetadata(
            packageName = pkg,
            title = canonicalTitle,
            artist = canonicalArtist,
            album = canonicalAlbum,
            durationMs = canonicalDurationMs
        )
    }

    private fun syncWatchedSessions(controllers: List<MediaController>?) {
        val list = controllers.orEmpty()
        val liveTokens = HashSet<MediaSession.Token>(list.size)
        // Sessions discovered in one snapshot share an order so the system list breaks initial ties.
        val signalOrder = ++playingSignalOrder

        for (ctrl in list) {
            val token = ctrl.sessionToken
            liveTokens.add(token)
            if (token !in watchedSessions) {
                val cb = createPerSessionCallback(token, ctrl)
                try {
                    ctrl.registerCallback(cb, mainHandler)
                } catch (_: Throwable) {
                }
                watchedSessions[token] = WatchedSession(
                    token = token,
                    controller = ctrl,
                    callback = cb,
                    activity = MediaSessionActivity(initiallyPlaying = false)
                )
            }
        }

        // Clean up destroyed / removed sessions
        val iter = watchedSessions.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key !in liveTokens) {
                try {
                    entry.value.controller.unregisterCallback(entry.value.callback)
                } catch (_: Throwable) {
                }
                iter.remove()
            }
        }

        reselectActiveController(preferToken = null, snapshotOrder = signalOrder)
    }

    private fun createPerSessionCallback(
        token: MediaSession.Token,
        controller: MediaController
    ): MediaController.Callback = object : MediaController.Callback() {

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            val ws = watchedSessions[token] ?: return
            val st = state?.state
            val enteredPlaying = ws.activity.observe(
                isPlaying = st == PlaybackState.STATE_PLAYING,
                signalOrder = ++playingSignalOrder
            )

            if (activeController?.sessionToken == token) {
                val previous = lastPlaybackState?.state
                dispatchPlaybackIfChanged(state, fromCallback = true)
                // Only an actual transition can change focus. The coordinator owns the bounded
                // delayed session recheck; repeated PAUSED callbacks must not re-arm it.
                if (previous != st && st != PlaybackState.STATE_PLAYING && st != PlaybackState.STATE_BUFFERING) {
                    reselectActiveController(preferToken = null)
                }
            } else if (enteredPlaying) {
                reselectActiveController(preferToken = token)
            } else if (st == PlaybackState.STATE_BUFFERING) {
                reselectActiveController(preferToken = null)
            }
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            if (watchedSessions[token]?.callback !== this) return
            if (activeController?.sessionToken == token) {
                dispatchMetadataIfChanged(metadata)
            } else {
                val st = controller.playbackState?.state
                val hasTitle = hasSongTitle(controller, metadata)
                if (hasTitle && (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING)) {
                    // A late title can make an earlier playback edge eligible without creating a new edge.
                    reselectActiveController(preferToken = null)
                }
            }
        }

        override fun onExtrasChanged(extras: Bundle?) {
            if (activePackageName != XiaomiMusic.PACKAGE || activeController?.sessionToken != token) return
            val local = XiaomiMusic.readLocal(extras) ?: return
            val previous = xiaomiLocal
            if (local.song == previous?.song && (local.lrc.isEmpty() || local.lrc == previous.lrc)) return
            xiaomiLocal = local
            // Extras can lead or follow metadata. resolve() verifies the pair in both orders.
            dispatchMetadataIfChanged(runCatching { controller.metadata }.getOrNull())
        }

        override fun onSessionDestroyed() {
            watchedSessions.remove(token)?.let { removed ->
                try {
                    removed.controller.unregisterCallback(removed.callback)
                } catch (_: Throwable) {
                }
            }
            refreshSessions()
        }
    }

    private fun hasSongTitle(controller: MediaController, metadata: MediaMetadata?): Boolean {
        if (metadata == null) return false
        return !metadata.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() ||
            (controller.packageName == XiaomiMusic.PACKAGE && !metadata.getString(XiaomiMusic.SONG_TITLE).isNullOrBlank())
    }

    private fun reselectActiveController(preferToken: MediaSession.Token?, snapshotOrder: Long? = null) {
        if (watchedSessions.isEmpty()) {
            if (activeController == null && activePackageName == null && !isPlaying && canonicalTitle.isEmpty()) return
            activeController = null
            activePackageName = null
            xiaomiLocal = null
            pendingXiaomiLine = ""
            canonicalTitle = ""
            canonicalArtist = ""
            canonicalAlbum = ""
            canonicalDurationMs = 0L
            lastRawTitle = ""
            lastEmbeddedLrc = ""
            isPlaying = false
            lastPlaybackState = null
            clock.reset()
            lastMetadata = null
            artworkGate.reset()
            currentArtwork = null
            currentAccentColor = DEFAULT_ACCENT_COLOR
            listener.onSessionStopped()
            return
        }

        // Read playback state first. Background metadata may carry a full-size Bitmap over Binder.
        val reads = HashMap<MediaSession.Token, SessionRead>(watchedSessions.size)
        val current = activeController?.sessionToken
        val needPausedTitle = current == null || !watchedSessions.containsKey(current)
        val candidates = watchedSessions.values.mapTo(ArrayList()) { session ->
            val read = SessionRead(session.controller)
            reads[session.token] = read
            val state = read.state?.state
            if (snapshotOrder != null) session.activity.observe(state == PlaybackState.STATE_PLAYING, snapshotOrder)
            MediaSessionCandidate(
                token = session.token,
                isPlaying = state == PlaybackState.STATE_PLAYING,
                isBuffering = state == PlaybackState.STATE_BUFFERING,
                hasTitle = (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) &&
                    hasSongTitle(session.controller, read.metadata),
                lastPlayingOrder = session.activity.lastPlayingOrder
            )
        }
        // Only cold-start/removed-current fallback needs the first titled paused session.
        if (needPausedTitle && candidates.none { it.isPlaying || (it.isBuffering && it.hasTitle) }) {
            for (i in candidates.indices) {
                val candidate = candidates[i]
                if (candidate.isBuffering) continue
                val controller = watchedSessions[candidate.token]?.controller ?: continue
                if (hasSongTitle(controller, reads[candidate.token]?.metadata)) {
                    candidates[i] = candidate.copy(hasTitle = true)
                    break
                }
            }
        }
        val chosenToken = MediaSessionSelection.choose(
            sessions = candidates,
            currentToken = activeController?.sessionToken,
            preferToken = preferToken
        ) ?: return
        val chosen = watchedSessions[chosenToken]?.controller ?: return
        if (chosen.sessionToken != activeController?.sessionToken) {
            val prevPkg = activePackageName
            activeController = chosen
            activePackageName = chosen.packageName
            xiaomiLocal = if (chosen.packageName == XiaomiMusic.PACKAGE) {
                runCatching { XiaomiMusic.readLocal(chosen.extras) }.getOrNull()
            } else null
            pendingXiaomiLine = ""
            canonicalTitle = ""
            canonicalArtist = ""
            canonicalAlbum = ""
            canonicalDurationMs = 0L
            lastRawTitle = ""
            lastEmbeddedLrc = ""
            lastPlaybackState = null
            clock.reset()
            lastMetadata = null
            isPlaying = false
            artworkGate.reset()
            currentArtwork = null
            currentAccentColor = DEFAULT_ACCENT_COLOR
            HookBridge.log("Active MediaSession switched: ${prevPkg ?: "none"} -> ${chosen.packageName}")
            listener.onSessionSwitched(chosen.packageName)
            listener.onArtworkChanged(null, DEFAULT_ACCENT_COLOR)
        }
        val read = reads[chosenToken] ?: return
        dispatchPlaybackIfChanged(read.state)
        dispatchMetadataIfChanged(read.metadata)
    }

    private fun dispatchPlaybackIfChanged(state: PlaybackState?, fromCallback: Boolean = false) {
        val old = lastPlaybackState
        if (old?.state == state?.state && old?.playbackSpeed == state?.playbackSpeed &&
            old?.lastPositionUpdateTime == state?.lastPositionUpdateTime && old?.position == state?.position
        ) {
            // Queue id can change independently of progress (car lyric disambiguation).
            lastPlaybackState = state
            return
        }
        handlePlaybackState(state, fromCallback)
    }

    private fun handlePlaybackState(state: PlaybackState?, fromCallback: Boolean) {
        val old = lastPlaybackState
        val wasPlaying = isPlaying
        lastPlaybackState = state
        isPlaying = state?.state == PlaybackState.STATE_PLAYING
        // MediaSessionService often returns a projected position and a new timestamp at every
        // read. Keep that anchor without rescheduling the UI if the timeline didn't actually jump.
        val speedChanged = isPlaying && state?.playbackSpeed != old?.playbackSpeed
        val driftMs = when {
            !isPlaying || state == null -> 0L
            old == null || !wasPlaying || speedChanged -> {
                clock.beginConvergence(SystemClock.elapsedRealtime())
                0L
            }
            else -> clock.observeProgress(
                old.position, old.lastPositionUpdateTime, old.playbackSpeed,
                state.position, state.lastPositionUpdateTime, SystemClock.elapsedRealtime(), fromCallback
            )
        }
        if (isPlaying != wasPlaying || speedChanged || driftMs == null || driftMs >= 33L) {
            listener.onPlaybackStateChanged(isPlaying, computeCurrentPositionMs(false), state?.playbackSpeed ?: 0f)
        } else if (fromCallback && driftMs > 1L) {
            // Sub-frame corrections still matter to an 800ms static wait. Ignore rounding noise.
            listener.onPlaybackAnchorAdjusted()
        }
        dispatchPendingXiaomiLine()
    }

    private fun dispatchPendingXiaomiLine() {
        if (!isPlaying || pendingXiaomiLine.isEmpty()) return
        lastRawTitle = pendingXiaomiLine
        pendingXiaomiLine = ""
        listener.onCarLyricLineReceived(XiaomiMusic.PACKAGE, lastRawTitle)
    }

    private fun adoptTrack(incoming: TrackMetadata) {
        val previous = getCurrentTrack()
        val song = TrackIdentity.resolve(previous, incoming)
        if (song == previous) return
        val changedSong = previous != null && !TrackIdentity.continues(previous, song)
        if (changedSong || previous == null) {
            val adoptedAt = SystemClock.elapsedRealtime()
            val previousPositionMs = if (changedSong) computeCurrentPositionMs(allowLivePoll = false) else 0L
            clock.adoptTrack(adoptedAt, previousPositionMs)
            artworkGate.reset()
            lastEmbeddedLrc = ""
            lastRawTitle = song.title
            pendingXiaomiLine = ""
        }
        canonicalTitle = song.title
        canonicalArtist = song.artist
        canonicalAlbum = song.album
        canonicalDurationMs = song.durationMs
        // Reconcile before an embedded line renders, not on a partial update of this track.
        if (changedSong && isPlaying && listener.canReadTrackAnchor()) readPlaybackAnchor()
        listener.onTrackChanged(song)
    }

    private fun dispatchMetadataIfChanged(metadata: MediaMetadata?) {
        if (metadata == null) return
        val pkg = activePackageName ?: return
        val miui = pkg == XiaomiMusic.PACKAGE
        val raw = TrackMetadata(
            pkg,
            metadata.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty(),
            (metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))?.trim().orEmpty(),
            metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty(),
            metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
        )
        val next = MetadataSnapshot(
            raw, metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty(),
            metadata.getString(KEY_METADATA_LYRIC)?.trim().orEmpty(),
            if (miui) metadata.getString(XiaomiMusic.SONG_TITLE).orEmpty().trim() else "",
            if (miui) metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty().trim() else "",
            if (miui) metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION)
                ?.takeIf { it.length <= 120_000 }.orEmpty() else "",
            xiaomiLocal
        )
        if (next != lastMetadata) {
            lastMetadata = next
            handleMetadata(next)
        } else if (raw.title.isNotEmpty() && raw.title == canonicalTitle) {
            // A repeated standard title can confirm a new queue ID carried only by PlaybackState.
            // A state callback alone could still refer to the title of the preceding song.
            carTitles.observe(false, true, isPlaying, next.mediaId, activeQueueId, computeCurrentPositionMs())
        }
        if (!artworkGate.enabled || canonicalTitle.isEmpty()) return
        val hasBitmapKey = metadata.containsKey(MediaMetadata.METADATA_KEY_ALBUM_ART) ||
            metadata.containsKey(MediaMetadata.METADATA_KEY_ART) ||
            metadata.containsKey(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        artworkGate.update(
            hasBitmapKey = hasBitmapKey,
            thumbnail = {
                metadata.thumbnailFor(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: metadata.thumbnailFor(MediaMetadata.METADATA_KEY_ART)
                    ?: metadata.thumbnailFor(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            },
            fallback = { loadAppIconThumb(pkg, 64) },
            publish = ::notifyArtwork
        )
    }

    private fun handleMetadata(metadata: MetadataSnapshot) {
        val (pkg, rawTitle, rawArtist, rawAlbum, durationMs) = metadata.raw
        val xiaomi = if (pkg == XiaomiMusic.PACKAGE) {
            XiaomiMusic.resolve(metadata.raw, metadata.songTitle, metadata.displayArtist, getCurrentTrack(), metadata.local)
        } else null

        if (xiaomi != null) {
            // Stable title wins even when paused or skipping to another track of equal length.
            if (xiaomi.song != getCurrentTrack()) adoptTrack(xiaomi.song)
            pendingXiaomiLine = xiaomi.line.takeUnless { it == lastRawTitle }.orEmpty()
            dispatchPendingXiaomiLine()
        } else if (rawTitle.isNotEmpty()) {
            val sameArtist = canonicalArtist.isNotEmpty() && rawArtist == canonicalArtist
            val sameAlbum = canonicalAlbum.isEmpty() || rawAlbum.isEmpty() || rawAlbum == canonicalAlbum
            val sameDuration = canonicalDurationMs > 0L && durationMs == canonicalDurationMs
            val looksLikeCarLyricUpdate = carTitles.observe(
                titleChanged = rawTitle != canonicalTitle,
                sameSongFields = canonicalTitle.isNotEmpty() && sameDuration && sameArtist && sameAlbum,
                playing = isPlaying,
                newMediaId = metadata.mediaId,
                newQueueId = activeQueueId,
                positionMs = computeCurrentPositionMs(allowLivePoll = false)
            )

            if (looksLikeCarLyricUpdate) {
                if (rawTitle != lastRawTitle) {
                    lastRawTitle = rawTitle
                    listener.onCarLyricLineReceived(pkg, rawTitle)
                }
            } else {
                adoptTrack(metadata.raw)
            }
        }

        val embeddedLrc = metadata.lyric
            .ifEmpty { xiaomi?.lrc.orEmpty() }
            .ifEmpty {
                // The remote engine may provide a full LRC in DISPLAY_DESCRIPTION while casting.
                if (xiaomi == null) "" else metadata.description.takeIf { XiaomiMusic.hasTimeTags(it) }.orEmpty()
            }
        if (embeddedLrc.isNotEmpty() && embeddedLrc != lastEmbeddedLrc) {
            val track = getCurrentTrack() ?: return // don't consume early LRC before the title arrives
            lastEmbeddedLrc = embeddedLrc
            listener.onEmbeddedLrcReceived(track, embeddedLrc)
        }
    }

    private fun MediaMetadata.thumbnailFor(key: String): Bitmap? {
        return try {
            val raw = getBitmap(key) ?: return null
            if (raw.isRecycled || raw.width <= 0 || raw.height <= 0) return null
            scaleDownCenterCrop(raw, 64)
        } catch (_: Throwable) {
            // An invalid or concurrently recycled bitmap must not mask another key or a later cover.
            null
        }
    }

    private fun notifyArtwork(thumb: Bitmap?) {
        val accent = if (thumb == null) DEFAULT_ACCENT_COLOR else try {
            extractVibrantAccent(thumb)
        } catch (_: Throwable) { DEFAULT_ACCENT_COLOR }
        currentArtwork = thumb
        currentAccentColor = accent
        runCatching { listener.onArtworkChanged(thumb, accent) }
    }

    private fun scaleDownCenterCrop(src: Bitmap, targetSize: Int): Bitmap {
        val w = src.width
        val h = src.height
        val side = minOf(w, h)
        val x = (w - side) / 2
        val y = (h - side) / 2
        // Draw the crop directly into a thumbnail instead of allocating another full-resolution bitmap.
        val size = minOf(side, targetSize)
        val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(result).drawBitmap(src, android.graphics.Rect(x, y, x + side, y + side),
            android.graphics.Rect(0, 0, size, size), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        return result
    }

    private fun loadAppIconThumb(pkg: String, targetSize: Int): Bitmap? {
        return try {
            val drawable = context.packageManager.getApplicationIcon(pkg)
            if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
                return scaleDownCenterCrop(drawable.bitmap, targetSize)
            }
            val bmp = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, targetSize, targetSize)
            drawable.draw(canvas)
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractVibrantAccent(bmp: Bitmap): Int {
        val hsv = FloatArray(3)
        var bestColor = DEFAULT_ACCENT_COLOR
        var bestScore = -1f
        val stepX = (bmp.width / 8).coerceAtLeast(1)
        val stepY = (bmp.height / 8).coerceAtLeast(1)
        var y = stepY / 2
        while (y < bmp.height) {
            var x = stepX / 2
            while (x < bmp.width) {
                val px = bmp.getPixel(x, y)
                if (Color.alpha(px) >= 180) {
                    Color.colorToHSV(px, hsv)
                    val sat = hsv[1]
                    val value = hsv[2]
                    if (sat >= 0.22f && value >= 0.25f) {
                        val score = sat * 1.4f + value * 0.6f
                        if (score > bestScore) {
                            bestScore = score
                            hsv[1] = sat.coerceIn(0.45f, 0.92f)
                            hsv[2] = value.coerceIn(0.72f, 0.98f)
                            bestColor = Color.HSVToColor(hsv)
                        }
                    }
                }
                x += stepX
            }
            y += stepY
        }
        return bestColor
    }

    companion object {
        private const val KEY_METADATA_LYRIC = "android.media.metadata.LYRIC"
        private const val DEFAULT_ACCENT_COLOR = 0xFFFFB240.toInt()
    }
}
