// Ported from PODIUM (feature/nowplaying/line, GPL-3.0). Its comments still cite PODIUM's design notes (D-81, LYRICS_ARCHITECTURE.md).
package app.aether.ui.lyrics.line

import app.aether.core.lyrics.LyricsLine
import app.aether.core.lyrics.WordTiming

/**
 * Classifies the visual space between two phrases so the renderer can adapt its stroke style.
 */
internal enum class GapType {
    /** Quick connective stroke between back-to-back lines. */
    BREATH,
    /** Short musical pause; pen drifts gently before the next entry. */
    PAUSE,
    /** Extended instrumental break; full generative line art. */
    INSTRUMENTAL,
}

/**
 * One lyric line the pen writes: [text] from [startMs], each word reached at [wordStarts] (one per
 * whitespace-separated word, as [WordTiming.words] splits them), the last word finished at
 * [endMs]. [estimated]: the words' pace inside the line is an estimate ([WordTiming]), not the
 * provider's word times — only the line's start is the provider's.
 */
internal class LinePhrase(
    /** Index of the line in the lyrics (for the Wheel and the details). */
    val line: Int,
    val text: String,
    val startMs: Long,
    val wordStarts: LongArray,
    val endMs: Long,
    val estimated: Boolean,
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(1L)
    val wordCount: Int get() = wordStarts.size

    /** Linear progress `[0f, 1f]` across this phrase at [timeMs]. */
    fun linearProgressAt(timeMs: Long): Float =
        ((timeMs - startMs).toFloat() / durationMs).coerceIn(0f, 1f)

    /** Smoothstep-eased progress `[0f, 1f]` for fluid pen acceleration and deceleration. */
    fun smoothProgressAt(timeMs: Long): Float {
        val t = linearProgressAt(timeMs)
        return t * t * (3f - 2f * t)
    }

    /** O(log W) lookup for the active word index at [timeMs], or `-1` before [startMs]. */
    fun activeWordAt(timeMs: Long): Int {
        if (wordStarts.isEmpty() || timeMs < startMs) return -1
        var low = 0
        var high = wordStarts.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val wordStart = wordStarts[mid]
            when {
                wordStart < timeMs -> low = mid + 1
                wordStart > timeMs -> high = mid - 1
                else -> return mid
            }
        }
        return (low - 1).coerceAtLeast(0)
    }

    internal fun withEndMs(newEndMs: Long): LinePhrase =
        LinePhrase(line, text, startMs, wordStarts, newEndMs, estimated)
}

/**
 * What the pen writes and when (LYRICS_ARCHITECTURE.md §12.3): the phrases in order and, when the
 * song's length is known, where it ends ([songEndMs]). Between and around the phrases the pen draws
 * instrumental line art. Timing comes only from the lyrics: provider word times when a line has
 * them, otherwise the line's own start and end with the words paced inside it. Nothing is invented
 * beyond what [WordTiming] already estimates (and labels).
 */
internal class LineScript(
    val phrases: List<LinePhrase>,
    val songEndMs: Long?,
    val timed: Boolean,
) {
    private val lineToPhraseIndex: Map<Int, Int> =
        phrases.withIndex().associate { (index, phrase) -> phrase.line to index }

    /** O(1) lookup for the phrase that writes lyric line [line], or `-1` if it has no words. */
    fun phraseOf(line: Int): Int = lineToPhraseIndex[line] ?: -1

    /** O(log N) lookup for the active or most recently started phrase at [timeMs], or `-1` before the first. */
    fun phraseIndexAt(timeMs: Long): Int {
        if (phrases.isEmpty() || timeMs < phrases.first().startMs) return -1
        var low = 0
        var high = phrases.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val start = phrases[mid].startMs
            when {
                start < timeMs -> low = mid + 1
                start > timeMs -> high = mid - 1
                else -> return mid
            }
        }
        return (low - 1).coerceAtLeast(0)
    }

    /** Milliseconds of instrumental/connector space after phrase [index]. */
    fun gapAfterMs(index: Int): Long {
        if (index !in phrases.indices) return 0L
        val current = phrases[index]
        val nextStart = phrases.getOrNull(index + 1)?.startMs
            ?: songEndMs
            ?: (current.endMs + OPEN_OUTRO_MS)
        return (nextStart - current.endMs).coerceAtLeast(0L)
    }

    /** Categorizes the visual gap after phrase [index] for connector vs. flourish rendering. */
    fun gapTypeAfter(index: Int): GapType {
        val gap = gapAfterMs(index)
        return when {
            gap >= INSTRUMENTAL_GAP_MS -> GapType.INSTRUMENTAL
            gap >= PAUSE_GAP_MS -> GapType.PAUSE
            else -> GapType.BREATH
        }
    }

    companion object {
        /** A connector between phrases gets at least this long, taken from the end of the phrase before. */
        const val MIN_CONNECTOR_MS = 260L

        /** Minimum hold time preserved on a phrase's final word so it never snaps shut. */
        const val MIN_LAST_WORD_HOLD_MS = 120L

        /** Thresholds for classifying visual gaps between phrases. */
        const val PAUSE_GAP_MS = 1_200L
        const val INSTRUMENTAL_GAP_MS = 4_000L

        /** Without the song's length, the line keeps drawing this long after the last phrase. */
        const val OPEN_OUTRO_MS = 12_000L

        /** Plain lyrics (no times at all) are laid out on a nominal clock; they are never auto-advanced. */
        const val PLAIN_STEP_MS = 6_000L

        fun synced(lines: List<LyricsLine>, durationMs: Long?): LineScript {
            val phrases = ArrayList<LinePhrase>(lines.size)
            for (i in lines.indices) {
                val line = lines[i]
                if (WordTiming.words(line).isEmpty()) continue
                val next = lines.getOrNull(i + 1)?.startMs?.takeIf { it > line.startMs }
                phrases += phrase(i, line, next)
            }

            // Leave every connector a smooth breath without starving the final word
            // or delaying the next phrase's exact entry.
            for (k in 0 until phrases.lastIndex) {
                val current = phrases[k]
                val next = phrases[k + 1]
                if (next.startMs - current.endMs < MIN_CONNECTOR_MS) {
                    val lastWordStart = current.wordStarts.lastOrNull() ?: current.startMs
                    val targetEnd = next.startMs - MIN_CONNECTOR_MS
                    val softenedEnd = lastWordStart + maxOf(
                        (current.endMs - lastWordStart) / 2,
                        MIN_LAST_WORD_HOLD_MS,
                    )
                    val clampedEnd = maxOf(softenedEnd, targetEnd)
                        .coerceAtMost(next.startMs)
                        .coerceAtLeast(lastWordStart)
                    phrases[k] = current.withEndMs(clampedEnd)
                }
            }

            return LineScript(
                phrases = phrases,
                songEndMs = durationMs?.takeIf { it > 0L },
                timed = true,
            )
        }

        /** Plain lyrics: one phrase per line on a nominal clock, so each line can be shown written. */
        fun plain(lines: List<String>): LineScript {
            val phrases = lines.mapIndexedNotNull { i, text ->
                val nominalStart = (i + 1) * PLAIN_STEP_MS
                val line = LyricsLine(nominalStart, text)
                if (WordTiming.words(line).isEmpty()) {
                    null
                } else {
                    phrase(i, line, nominalStart + PLAIN_STEP_MS / 2)
                }
            }
            return LineScript(phrases = phrases, songEndMs = null, timed = false)
        }

        /** A song without words: one instrumental composition across it. */
        fun instrumental(durationMs: Long?): LineScript =
            LineScript(
                phrases = emptyList(),
                songEndMs = durationMs?.takeIf { it > 0L },
                timed = true,
            )

        private fun phrase(index: Int, line: LyricsLine, next: Long?): LinePhrase {
            val starts = WordTiming.starts(line, next).toLongArray()
            val rawEnd = WordTiming.end(line, next)
            val safeEnd = maxOf(rawEnd, starts.lastOrNull() ?: line.startMs)
            return LinePhrase(
                line = index,
                text = line.text.trim(),
                startMs = line.startMs,
                wordStarts = starts,
                endMs = safeEnd,
                estimated = WordTiming.isEstimated(line),
            )
        }
    }
}
