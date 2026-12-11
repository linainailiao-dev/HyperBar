package com.hyperlyric.status.xposed

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.hyperlyric.status.model.TrackMetadata

/**
 * Tracks system-wide active MediaSessions directly inside com.android.systemui.
 *
 * Key sync safeguards:
 * - Never extrapolates time when playbackSpeed <= 0f (buffering/seeking) or position == PLAYBACK_POSITION_UNKNOWN
 * - Periodically resyncs live activeController.playbackState to prevent stale snapshot drift after seeks/buffers
 * - Strictly separates genuine new tracks (same artist / duration=0 / start of song) from Car Bluetooth Lyric TITLE updates
 */
class SystemMediaTracker(
    private val context: Context,
    private val listener: Listener
) {

    interface Listener {
        fun onTrackChanged(metadata: TrackMetadata)
        fun onPlaybackStateChanged(isPlaying: Boolean, positionMs: Long, speed: Float)
        fun onEmbeddedLrcReceived(metadata: TrackMetadata, rawLrc: String)
        fun onCarLyricLineReceived(packageName: String, lyricLine: String)
        fun onSessionStopped()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var sessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null

    @Volatile var attached: Boolean = false; private set
    @Volatile var activePackageName: String? = null; private set

    private var canonicalTitle: String = ""
    private var canonicalArtist: String = ""
    private var canonicalAlbum: String = ""
    private var canonicalDurationMs: Long = 0L
    private var lastRawTitle: String = ""
    private var lastEmbeddedLrc: String = ""
    private var lastPlaybackState: PlaybackState? = null
    private var lastLivePollElapsedMs: Long = 0L
    private var isPlaying: Boolean = false

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            updateActiveController(controllers)
        }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            handleMetadata(metadata)
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            handlePlaybackState(state)
        }

        override fun onSessionDestroyed() {
            refreshSessions()
        }
    }

    fun start() {
        try {
            val mgr = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            sessionManager = mgr
            mgr.addOnActiveSessionsChangedListener(sessionsChangedListener, null, mainHandler)
            refreshSessions()
            attached = true
            XposedEntry.log("SystemMediaTracker started via MediaSessionManager")
        } catch (t: Throwable) {
            XposedEntry.logError("SystemMediaTracker.start", t)
        }
    }

    fun refreshSessions() {
        try {
            val controllers = sessionManager?.getActiveSessions(null)
            updateActiveController(controllers)
        } catch (t: Throwable) {
            XposedEntry.logError("SystemMediaTracker.refreshSessions", t)
        }
    }

    /**
     * Computes live playback position in milliseconds.
     * Periodically polls activeController.playbackState (every 600ms) so seeks, buffering stalls,
     * and lazy player updates stay locked to the audio clock.
     */
    fun computeCurrentPositionMs(allowLivePoll: Boolean = true): Long {
        val now = SystemClock.elapsedRealtime()
        if (allowLivePoll && activeController != null && (now - lastLivePollElapsedMs) >= 600L) {
            lastLivePollElapsedMs = now
            try {
                val fresh = activeController?.playbackState
                if (fresh != null) {
                    val old = lastPlaybackState
                    if (old == null ||
                        fresh.lastPositionUpdateTime != old.lastPositionUpdateTime ||
                        fresh.position != old.position ||
                        fresh.state != old.state ||
                        fresh.playbackSpeed != old.playbackSpeed
                    ) {
                        lastPlaybackState = fresh
                        isPlaying = (fresh.state == PlaybackState.STATE_PLAYING)
                    }
                }
            } catch (_: Throwable) {
            }
        }

        val state = lastPlaybackState ?: return 0L
        val base = state.position
        if (base == PlaybackState.PLAYBACK_POSITION_UNKNOWN || base < 0L) return 0L

        // Crucial: ONLY extrapolate when STATE_PLAYING AND playbackSpeed > 0f!
        // During buffering/seeking, many players emit STATE_PLAYING with playbackSpeed == 0f.
        if (state.state == PlaybackState.STATE_PLAYING &&
            state.playbackSpeed > 0f &&
            state.lastPositionUpdateTime > 0L
        ) {
            val elapsed = (now - state.lastPositionUpdateTime).coerceAtLeast(0L)
            val computed = base + (elapsed * state.playbackSpeed).toLong()
            return if (canonicalDurationMs > 0L) {
                computed.coerceIn(0L, canonicalDurationMs)
            } else {
                computed.coerceAtLeast(0L)
            }
        }
        return base
    }

    fun isCurrentlyPlaying(): Boolean = isPlaying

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

    private fun updateActiveController(controllers: List<MediaController>?) {
        val list = controllers.orEmpty()
        fun hasTitle(c: MediaController): Boolean =
            !c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()

        // Prefer a playing session that actually carries song metadata so silent/non-music sessions
        // created by other apps (e.g. apps showing another Super Island) cannot hijack lyrics.
        val chosen = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING && hasTitle(it) }
            ?: list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_BUFFERING && hasTitle(it) }
            ?: list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_BUFFERING }
            ?: list.firstOrNull { it.sessionToken == activeController?.sessionToken }
            ?: list.firstOrNull { hasTitle(it) }
            ?: list.firstOrNull()

        if (chosen == null) {
            detachCurrentController()
            activePackageName = null
            canonicalTitle = ""
            canonicalArtist = ""
            canonicalAlbum = ""
            canonicalDurationMs = 0L
            isPlaying = false
            lastPlaybackState = null
            listener.onSessionStopped()
            return
        }

        if (chosen.sessionToken != activeController?.sessionToken) {
            detachCurrentController()
            activeController = chosen
            activePackageName = chosen.packageName
            canonicalTitle = ""
            canonicalArtist = ""
            canonicalAlbum = ""
            canonicalDurationMs = 0L
            lastRawTitle = ""
            lastEmbeddedLrc = ""
            chosen.registerCallback(controllerCallback, mainHandler)
            handlePlaybackState(chosen.playbackState)
            handleMetadata(chosen.metadata)
        } else {
            handlePlaybackState(chosen.playbackState)
        }
    }

    private fun detachCurrentController() {
        try {
            activeController?.unregisterCallback(controllerCallback)
        } catch (_: Throwable) {
        }
        activeController = null
    }

    private fun handlePlaybackState(state: PlaybackState?) {
        lastPlaybackState = state
        lastLivePollElapsedMs = SystemClock.elapsedRealtime()
        val playing = state?.state == PlaybackState.STATE_PLAYING
        isPlaying = playing
        val pos = computeCurrentPositionMs(allowLivePoll = false)
        val speed = state?.playbackSpeed ?: 0f
        listener.onPlaybackStateChanged(playing, pos, speed)
    }

    private fun handleMetadata(metadata: MediaMetadata?) {
        if (metadata == null) return
        val pkg = activeController?.packageName ?: return

        val rawTitle = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val rawArtist = (metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: "").trim()
        val rawAlbum = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty()
        val durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
        val embeddedLrc = metadata.getString(KEY_METADATA_LYRIC)?.trim().orEmpty()

        if (rawTitle.isNotEmpty()) {
            val sameArtist = canonicalArtist.isNotEmpty() && rawArtist == canonicalArtist
            val sameAlbum = canonicalAlbum.isEmpty() || rawAlbum.isEmpty() || rawAlbum == canonicalAlbum
            val sameDuration = canonicalDurationMs > 0L && durationMs == canonicalDurationMs
            val curPosMs = computeCurrentPositionMs(allowLivePoll = false)

            // Only treat a title change as Car Bluetooth Lyrics if ALL strict signals match:
            // same playing track (identical non-zero duration, same artist, same album) AND past track start (>3.5s)
            val looksLikeCarLyricUpdate = canonicalTitle.isNotEmpty() &&
                rawTitle != canonicalTitle &&
                isPlaying &&
                sameDuration &&
                sameArtist &&
                sameAlbum &&
                curPosMs > 3500L

            val metadataDurationUpdated = canonicalTitle == rawTitle &&
                canonicalDurationMs == 0L &&
                durationMs > 0L

            if (looksLikeCarLyricUpdate) {
                if (rawTitle != lastRawTitle) {
                    lastRawTitle = rawTitle
                    listener.onCarLyricLineReceived(pkg, rawTitle)
                }
            } else if (metadataDurationUpdated) {
                // Same song just resolved its real duration (common when streaming starts) -> re-notify for precise duration match!
                canonicalDurationMs = durationMs
                if (rawArtist.isNotEmpty()) canonicalArtist = rawArtist
                if (rawAlbum.isNotEmpty()) canonicalAlbum = rawAlbum
                listener.onTrackChanged(
                    TrackMetadata(
                        packageName = pkg,
                        title = canonicalTitle,
                        artist = canonicalArtist,
                        album = canonicalAlbum,
                        durationMs = canonicalDurationMs
                    )
                )
            } else if (rawTitle != canonicalTitle || (!sameDuration && durationMs > 0L) || (!sameArtist && rawArtist.isNotEmpty())) {
                canonicalTitle = rawTitle
                canonicalArtist = rawArtist
                canonicalAlbum = rawAlbum
                canonicalDurationMs = durationMs
                lastRawTitle = rawTitle
                lastEmbeddedLrc = ""
                listener.onTrackChanged(
                    TrackMetadata(
                        packageName = pkg,
                        title = canonicalTitle,
                        artist = canonicalArtist,
                        album = canonicalAlbum,
                        durationMs = canonicalDurationMs
                    )
                )
            }
        }

        if (embeddedLrc.isNotEmpty() && embeddedLrc != lastEmbeddedLrc) {
            lastEmbeddedLrc = embeddedLrc
            val track = getCurrentTrack() ?: TrackMetadata(pkg, rawTitle, rawArtist, rawAlbum, durationMs)
            listener.onEmbeddedLrcReceived(track, embeddedLrc)
        }
    }

    companion object {
        private const val KEY_METADATA_LYRIC = "android.media.metadata.LYRIC"
    }
}
