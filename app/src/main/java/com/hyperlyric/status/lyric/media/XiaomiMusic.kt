package com.hyperlyric.status.lyric.media

import android.os.Bundle
import com.hyperlyric.status.lyric.model.TrackMetadata

/** com.miui.player has two different MediaSession producers. Do not infer a song from a scrolling TITLE. */
internal object XiaomiMusic {
    const val PACKAGE = "com.miui.player"
    const val SONG_TITLE = "android.media.metadata.CUSTOM_FIELD_TITLE"

    private val timeTag = Regex("""\[\d{1,3}:\d{1,2}(?:[.:]\d+)?]""")
    fun hasTimeTags(text: String): Boolean = timeTag.containsMatchIn(text)

    data class Local(val song: TrackMetadata, val lrc: String)
    data class Frame(val song: TrackMetadata, val line: String, val lrc: String = "")

    // The local player also emits ordinary playback extras without lyric arrays.
    fun readLocal(extras: Bundle?): Local? = runCatching {
        val title = extras?.getString("track")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val song = TrackMetadata(
            PACKAGE, title, extras.getString("artist").orEmpty().trim(),
            extras.getString("album").orEmpty().trim(), extras.getLong("duration").coerceAtLeast(0L)
        )
        val times = extras.getIntArray("lyric_time")
        val lrc = if (times == null) "" else toLrc(extras.getCharSequenceArrayList("lyric"), times)
        Local(song, lrc)
    }.getOrNull()

    fun resolve(
        raw: TrackMetadata,
        songTitle: String,
        displayArtist: String,
        previous: TrackMetadata?,
        local: Local?
    ): Frame? {
        if (raw.packageName != PACKAGE) return null
        // QQ engine: TITLE and DISPLAY_TITLE both scroll, ARTIST changes to "title-singer".
        if (songTitle.isNotBlank()) {
            val singer = displayArtist.ifBlank {
                raw.artist.removePrefix("$songTitle - ").removePrefix("$songTitle-").trim()
            }
            val known = previous?.takeIf {
                it.title == songTitle && (singer.isEmpty() || it.artist == singer) &&
                    (raw.album.isEmpty() || raw.album == it.album) &&
                    (raw.durationMs == 0L || raw.durationMs == it.durationMs)
            }
            val song = raw.copy(
                title = songTitle,
                artist = singer.ifBlank { known?.artist.orEmpty() },
                album = raw.album.ifBlank { known?.album.orEmpty() },
                durationMs = raw.durationMs.takeIf { it > 0 } ?: known?.durationMs ?: 0L
            )
            return frame(song, raw.title)
        }

        // Local engine: when lyrics are enabled, both ARTIST and ALBUM become "title - singer".
        // Extras and metadata arrive separately. Never apply old extras based on duration alone.
        val composite = raw.artist.isNotEmpty() && raw.artist == raw.album && " - " in raw.artist
        val native = local?.song?.takeIf { song ->
            (raw.durationMs == 0L || song.durationMs == 0L || raw.durationMs == song.durationMs) &&
                if (composite) raw.artist == "${song.title} - ${song.artist}"
                else raw.title == song.title && raw.artist == song.artist &&
                    (raw.album.isBlank() || song.album.isBlank() || raw.album == song.album)
        }
        if (native != null) {
            val song = native.copy(
                durationMs = raw.durationMs.takeIf { it > 0 } ?: native.durationMs,
                album = if (composite) native.album else raw.album.ifBlank { native.album }
            )
            return frame(song, raw.title, local.lrc)
        }
        if (!composite) return null
        val known = previous?.takeIf {
            raw.artist == "${it.title} - ${it.artist}" &&
                (raw.durationMs == 0L || it.durationMs == 0L || raw.durationMs == it.durationMs)
        }
        val song = known?.copy(durationMs = raw.durationMs.takeIf { it > 0 } ?: known.durationMs)
            ?: raw.copy(title = raw.artist.substringBeforeLast(" - ").trim(),
                artist = raw.artist.substringAfterLast(" - ").trim(), album = "")
        if (song.title.isBlank() || song.artist.isBlank()) return null
        return frame(song, raw.title)
    }

    private fun frame(song: TrackMetadata, title: String, lrc: String = ""): Frame {
        val line = when (title) {
            song.title, "${song.title}-${song.artist}", "${song.title} - ${song.artist}" -> ""
            else -> title
        }
        return Frame(song, line, lrc)
    }

    /** Native lyric_time already includes the file's offset. Keep milliseconds, including empty boundaries. */
    fun toLrc(lines: List<CharSequence>?, times: IntArray?): String {
        if (times == null || lines == null || times.size !in 1..1500 || lines.size != times.size) return ""
        return buildString {
            for (i in times.indices) {
                val ms = times[i].coerceAtLeast(0)
                if (i > 0 && ms < times[i - 1]) return ""
                append('[').append((ms / 60000).toString().padStart(2, '0')).append(':')
                    .append((ms / 1000 % 60).toString().padStart(2, '0')).append('.')
                    .append((ms % 1000).toString().padStart(3, '0')).append(']')
                appendLine(lines[i].toString().replace('\n', ' ').replace('\r', ' '))
                if (length > 120000) return ""
            }
        }
    }
}
