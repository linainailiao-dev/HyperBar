package com.hyperlyric.status.lyric

import android.content.Context
import com.hyperlyric.status.model.TimedLyricTrack
import java.io.File
import java.security.MessageDigest

class LyricCacheStore(context: Context) {

    private val cacheDir = File(context.filesDir, "lyric_cache").apply {
        if (!exists()) mkdirs()
    }

    fun get(trackKey: String): TimedLyricTrack? {
        val file = fileForKey(trackKey)
        if (!file.exists()) return null
        return try {
            file.setLastModified(System.currentTimeMillis())
            TimedLyricTrack.fromJson(file.readText(Charsets.UTF_8))
        } catch (_: Throwable) {
            null
        }
    }

    fun put(track: TimedLyricTrack) {
        try {
            val file = fileForKey(track.trackKey)
            file.writeText(track.toJson(), Charsets.UTF_8)
            pruneIfNeeded()
        } catch (_: Throwable) {
        }
    }

    fun remove(trackKey: String) {
        try {
            fileForKey(trackKey).delete()
        } catch (_: Throwable) {
        }
    }

    fun count(): Int = cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.size ?: 0

    fun clearAll() {
        cacheDir.listFiles()?.forEach { it.delete() }
    }

    private fun pruneIfNeeded(maxEntries: Int = 300) {
        val files = cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return
        if (files.size <= maxEntries) return
        files.sortBy { it.lastModified() }
        val toRemove = files.size - maxEntries
        for (i in 0 until toRemove) {
            files[i].delete()
        }
    }

    private fun fileForKey(key: String): File {
        val versioned = "v7_artist_sync|$key"
        val digest = MessageDigest.getInstance("SHA-256").digest(versioned.toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            for (b in digest) append("%02x".format(b))
        }
        return File(cacheDir, "$hex.json")
    }
}
