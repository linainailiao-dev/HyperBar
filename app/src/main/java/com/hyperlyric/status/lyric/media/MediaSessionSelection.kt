package com.hyperlyric.status.lyric.media

internal class MediaSessionActivity(
    initiallyPlaying: Boolean,
    initialPlayingOrder: Long = 0L
) {
    private var wasPlaying = initiallyPlaying
    var lastPlayingOrder: Long = if (initiallyPlaying) initialPlayingOrder else 0L
        private set

    fun observe(isPlaying: Boolean, signalOrder: Long): Boolean {
        val enteredPlaying = isPlaying && !wasPlaying
        wasPlaying = isPlaying
        if (enteredPlaying) lastPlayingOrder = signalOrder
        return enteredPlaying
    }
}

internal data class MediaSessionCandidate<T : Any>(
    val token: T,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val hasTitle: Boolean,
    val lastPlayingOrder: Long
)

internal object MediaSessionSelection {
    fun <T : Any> choose(
        sessions: List<MediaSessionCandidate<T>>,
        currentToken: T?,
        preferToken: T? = null
    ): T? {
        if (sessions.isEmpty()) return null

        val playingTitled = sessions.filter { it.isPlaying && it.hasTitle }
        val bufferingTitled = sessions.filter { it.isBuffering && it.hasTitle }
        val playingAny = sessions.filter { it.isPlaying }
        val eligible = when {
            playingTitled.isNotEmpty() -> playingTitled
            bufferingTitled.isNotEmpty() -> bufferingTitled
            playingAny.isNotEmpty() -> playingAny
            else -> return sessions.firstOrNull { it.token == currentToken }?.token
                ?: sessions.firstOrNull { it.hasTitle }?.token
                ?: sessions.first().token
        }

        eligible.firstOrNull { it.token == preferToken }?.let { return it.token }
        val latestOrder = eligible.maxOf { it.lastPlayingOrder }
        val latest = eligible.filter { it.lastPlayingOrder == latestOrder }
        return latest.firstOrNull { it.token == currentToken }?.token ?: latest.first().token
    }
}
