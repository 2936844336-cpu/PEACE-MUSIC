package com.peace.nativeapp.player

import com.peace.nativeapp.data.LyricLine
import java.util.Locale

/**
 * Full-timeline LRC snapshot for vivo's island widget.
 *
 * The widget reads one complete LRC string from the legacy MediaSession extras and advances the
 * visible line itself, so this snapshot is replaced when PEACE's resolved lyrics change rather
 * than on every playback tick. Keeping it process-level also lets a recreated service republish it.
 */
internal object VivoIslandLyrics {
    @Volatile
    var mediaId: String? = null
        private set

    @Volatile
    var lrc: String = ""
        private set

    @Synchronized
    fun update(mediaId: String?, lines: List<LyricLine>?) {
        this.mediaId = mediaId
        lrc = lines?.let(::encode).orEmpty()
    }

    private fun encode(lines: List<LyricLine>): String = buildString {
        for (line in lines) {
            val text = line.text?.trim().orEmpty()
            if (text.isEmpty()) continue
            val centis = (line.startMs.coerceAtLeast(0).toLong() + 5L) / 10L
            val minutes = centis / 6000L
            val seconds = (centis / 100L) % 60L
            val fraction = centis % 100L
            append(String.format(Locale.US, "[%02d:%02d.%02d]", minutes, seconds, fraction))
            append(text.replace('\n', ' ').replace('\r', ' '))
            append('\n')
        }
    }
}
