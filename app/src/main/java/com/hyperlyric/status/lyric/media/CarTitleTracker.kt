package com.hyperlyric.status.lyric.media

/** A playing TITLE can already be a lyric on the first beat. Track identity, not age, decides. */
internal class CarTitleTracker {
    private var mediaId = ""
    private var queueId: Long? = null
    private var lastPosition = 0L

    fun observe(
        titleChanged: Boolean,
        sameSongFields: Boolean,
        playing: Boolean,
        newMediaId: String,
        newQueueId: Long?,
        positionMs: Long
    ): Boolean {
        val changedId = mediaId.isNotEmpty() && newMediaId.isNotEmpty() && mediaId != newMediaId
        val changedItem = queueId != null && newQueueId != null && queueId != newQueueId
        val restarted = positionMs < 1000L && lastPosition - positionMs > 1000L
        val lyric = titleChanged && playing && sameSongFields && !changedId && !changedItem && !restarted
        if (titleChanged && !lyric) {
            mediaId = newMediaId
            queueId = newQueueId
        } else {
            if (mediaId.isEmpty()) mediaId = newMediaId
            if (queueId == null) queueId = newQueueId
        }
        lastPosition = positionMs
        return lyric
    }
}
