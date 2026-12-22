package com.takto.app.playback

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Single-entry cache shared by Lyrics sheets using the same playback connection. */
internal class ActiveLyricsCache {
    private var key: Pair<String?, String?>? = null
    private var document = LrcLyrics.parse(null)

    suspend fun load(mediaId: String?, source: String?): LocalLyrics {
        val requested = mediaId to source
        if (key == requested) return document
        val parsed = withContext(Dispatchers.Default) { LrcLyrics.parse(source) }
        key = requested
        document = parsed
        return parsed
    }
}

internal data class LyricLine(val text: String, val positionMs: Long? = null)
internal data class LyricCue(val positionMs: Long, val lineIndex: Int)

internal class LocalLyrics(val lines: List<LyricLine>, private val cues: List<LyricCue>) {
    val synchronized: Boolean get() = cues.isNotEmpty()

    fun activeLine(positionMs: Long): Int = cueAt(positionMs)?.lineIndex ?: -1

    fun cueAt(positionMs: Long): LyricCue? {
        var low = 0
        var high = cues.lastIndex
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (cues[middle].positionMs <= positionMs) low = middle + 1 else high = middle - 1
        }
        return cues.getOrNull(high)
    }
}

internal object LrcLyrics {
    private val time = Regex("""\[(\d{1,8}):([0-5]?\d)(?:[.:](\d{1,3}))?\]""")
    private val metadata = Regex("""\[(ar|al|ti|au|by|re|ve|la|length|offset):([^\]]*)\]""", RegexOption.IGNORE_CASE)
    private val malformedTime = Regex("""\[\d+:\d+(?:[.:]\d*)?\]""")

    fun parse(source: String?): LocalLyrics {
        val ordinary = mutableListOf<LyricLine>()
        val timed = mutableListOf<LyricLine>()
        var offset = 0L
        var hasTimedCue = false
        var previous = emptyList<Int>()
        source.orEmpty().trimStart('\uFEFF').lineSequence().forEach { raw ->
            var text = raw.trim()
            var tag = metadata.matchAt(text, 0)
            var hadTag = false
            while (tag != null) {
                hadTag = true
                if (tag.groupValues[1].equals("offset", true)) {
                    tag.groupValues[2].trim().toIntOrNull()?.let { offset = it.toLong() }
                }
                text = text.drop(tag.value.length).trimStart()
                tag = metadata.matchAt(text, 0)
            }

            val timestamps = mutableListOf<Long>()
            while (true) {
                val stamp = time.matchAt(text, 0)
                if (stamp != null) {
                    val (minutes, seconds, fraction) = stamp.destructured
                    timestamps += minutes.toLong() * 60_000 + seconds.toLong() * 1_000 +
                        (fraction.padEnd(3, '0').toLong())
                    text = text.drop(stamp.value.length).trimStart()
                } else {
                    val malformed = malformedTime.matchAt(text, 0) ?: break
                    hadTag = true
                    text = text.drop(malformed.value.length).trimStart()
                }
            }
            when {
                timestamps.isNotEmpty() -> {
                    hasTimedCue = true
                    previous = timestamps.map {
                        timed += LyricLine(text, it)
                        timed.lastIndex
                    }.takeIf { text.isNotBlank() }.orEmpty()
                }
                hadTag && text.isEmpty() -> Unit
                previous.isNotEmpty() && text.isNotBlank() -> previous.forEach { index ->
                    val line = timed[index]
                    timed[index] = line.copy(text = listOf(line.text, text).filter(String::isNotEmpty).joinToString("\n"))
                }
                !hasTimedCue -> ordinary += LyricLine(text)
            }
        }
        val lines = ordinary.dropWhile { it.text.isBlank() }.dropLastWhile { it.text.isBlank() }.toMutableList()
        val cues = mutableListOf<LyricCue>()
        timed.groupBy { checkNotNull(it.positionMs) }.toSortedMap().forEach { (timestamp, group) ->
            val position = timestamp + offset
            val text = group.map { it.text }.filter(String::isNotBlank).distinct().joinToString("\n")
            val index = if (text.isBlank()) -1 else {
                lines += LyricLine(text, position)
                lines.lastIndex
            }
            cues += LyricCue(position, index)
        }
        return LocalLyrics(lines, cues)
    }
}
