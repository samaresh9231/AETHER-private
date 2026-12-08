// Ported from PODIUM (feature/nowplaying/line, GPL-3.0). Its comments still cite PODIUM's design notes (D-81, LYRICS_ARCHITECTURE.md).
package app.aether.ui.lyrics.line

import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.aether.core.designsystem.glass.LocalReduceMotion
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lyrics as one line: a white line writes the words by hand on black, flows from each phrase's last
 * letter into the next, and draws instrumental line art between them, a single drawing the display
 * follows. The drawing is a function of the playback position; a seek makes the pen retrace its route
 * to the new place, never a new drawing. It's prepared off the main thread for each song and display
 * shape; each frame only maps the position to a cursor and draws what's prepared. Time comes from a
 * [LyricClock]: the display's own frame times, leaning onto [positionNow], so the pen moves the same
 * distance every frame.
 *
 * Enhanced with spatial 3D tilt parallax (interactive drag + subtle ambient float), Macro-to-Tapestry
 * dynamic camera zoom driven by [GapType] and playhead velocity, atmospheric depth lighting, and
 * bidirectional section pre-warming.
 */
@Composable
internal fun ContinuousLine(
    positionNow: () -> Long,
    script: LineScript,
    trackKey: String,
    advancing: Boolean,
    description: String,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReduceMotion.current
    val density = LocalDensity.current.density
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .semantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            },
    ) {
        val aspect = if (constraints.maxWidth > 0) constraints.maxHeight.toFloat() / constraints.maxWidth else 1f
        // Rounded so a resize by a pixel or two doesn't rebuild the drawing.
        val shape = (aspect * 50f).toInt() / 50f
        val outlines = remember { OutlineGlyphs() }
        val composition by produceState<LineComposition?>(null, script, trackKey, shape) {
            value = null
            value = withContext(Dispatchers.Default) {
                LineComposition(
                    script,
                    LineComposition.seedOf(trackKey),
                    shape,
                    { cp -> LineHand.glyph(cp) ?: outlines.glyph(cp) },
                    outlines::word,
                )
            }
        }
        val current = composition ?: return@BoxWithConstraints
        val painter = remember(density) { LinePainter(density) }
        val frame = remember(current) { LineFrame() }
        val playhead = remember(current) { LinePlayhead() }
        val clock = remember(current) { LyricClock() }

        var tick by remember { mutableLongStateOf(0L) }
        var dragTiltX by remember { mutableFloatStateOf(0f) }
        var dragTiltY by remember { mutableFloatStateOf(0f) }
        var isDragging by remember { mutableStateOf(false) }

        var stageTiltX by remember { mutableFloatStateOf(0f) }
        var stageTiltY by remember { mutableFloatStateOf(0f) }
        var cameraZoom by remember { mutableFloatStateOf(1f) }
        var ambientGlow by remember { mutableFloatStateOf(0.08f) }

        val isAdvancing by rememberUpdatedState(advancing)
        val isReduced by rememberUpdatedState(reduced)
        val position by rememberUpdatedState(positionNow)

        LaunchedEffect(current) {
            var first = true
            var prepared = -1
            var lastNanos = 0L

            // Pre-warm the opening section immediately off the main thread for zero first-frame hitch.
            if (current.sections.isNotEmpty()) {
                launch(Dispatchers.Default) { painter.prepare(current.geometry(0).path) }
            }

            while (isActive) {
                val nanos = withFrameNanos { it }
                val dtSec = if (lastNanos == 0L) 0.016f else ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNanos = nanos

                val at = clock.update(nanos, position(), isAdvancing)
                // A seek is what the clock couldn't explain by time passing.
                playhead.update(current.cursorAt(at), nanos / 1_000_000, clock.jumped && !first, isReduced)
                current.frameAt(playhead.shown, isReduced, frame)
                first = false

                // Determine active musical gap/phrasing state for Macro-to-Tapestry camera zoom.
                val gapType = currentGapType(script, at.toLong())
                val speedBoost = (abs(playhead.velocity).toFloat() * 0.045f).coerceIn(0f, 0.09f)

                val targetZoom = when {
                    isReduced -> 1f
                    playhead.travelling -> (0.93f - speedBoost).coerceAtLeast(0.84f)
                    gapType == GapType.INSTRUMENTAL -> 0.90f
                    gapType == GapType.PAUSE -> 0.97f
                    isAdvancing -> 1.035f
                    else -> 1f
                }

                val targetGlow = when {
                    isReduced -> 0.07f
                    playhead.travelling -> 0.14f
                    gapType == GapType.INSTRUMENTAL -> 0.12f
                    isAdvancing -> 0.095f
                    else -> 0.065f
                }

                // Spring-back drag tilt when released + gentle organic spatial hover while playing.
                if (!isDragging) {
                    val returnAlpha = 1f - exp(-9.5f * dtSec)
                    dragTiltX += (0f - dragTiltX) * returnAlpha
                    dragTiltY += (0f - dragTiltY) * returnAlpha
                    if (abs(dragTiltX) < 0.001f) dragTiltX = 0f
                    if (abs(dragTiltY) < 0.001f) dragTiltY = 0f
                }

                val timeSec = nanos / 1_000_000_000.0
                val idleHoverX = if (!isReduced && isAdvancing && !isDragging) (sin(timeSec * 0.55) * 0.16).toFloat() else 0f
                val idleHoverY = if (!isReduced && isAdvancing && !isDragging) (sin(timeSec * 0.42 + 1.1) * 0.12).toFloat() else 0f

                val desiredTiltX = if (isReduced) 0f else (dragTiltX + idleHoverX).coerceIn(-1f, 1f)
                val desiredTiltY = if (isReduced) 0f else (dragTiltY + idleHoverY).coerceIn(-1f, 1f)

                val cameraAlpha = if (isReduced) 1f else 1f - exp(-7.5f * dtSec)
                val tiltAlpha = if (isReduced) 1f else 1f - exp(-14f * dtSec)

                cameraZoom += (targetZoom - cameraZoom) * cameraAlpha
                ambientGlow += (targetGlow - ambientGlow) * cameraAlpha
                stageTiltX += (desiredTiltX - stageTiltX) * tiltAlpha
                stageTiltY += (desiredTiltY - stageTiltY) * tiltAlpha

                tick++

                // Prepare adjacent sections (ahead and behind) before the pen reaches them.
                if (frame.section != prepared) {
                    prepared = frame.section
                    val lo = (prepared - 1).coerceAtLeast(0)
                    val hi = (prepared + 2).coerceAtMost(current.sections.lastIndex)
                    if (lo <= hi) {
                        launch(Dispatchers.Default) {
                            for (i in lo..hi) painter.prepare(current.geometry(i).path)
                        }
                    }
                }

                val cameraSettled = abs(cameraZoom - targetZoom) < 0.001f &&
                    abs(stageTiltX - desiredTiltX) < 0.001f &&
                    abs(stageTiltY - desiredTiltY) < 0.001f

                // Paused and settled: poll gently for seeks instead of spinning at full refresh rate.
                if (!isAdvancing && !playhead.travelling && !isDragging && cameraSettled) {
                    lastNanos = 0L
                    delay(PAUSED_POLL_MS)
                }
            }
        }

        Canvas(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (!reduced) {
                        cameraDistance = 14f * density
                        rotationY = stageTiltX * 7.5f
                        rotationX = -stageTiltY * 5.5f
                        scaleX = cameraZoom
                        scaleY = cameraZoom
                        translationX = -stageTiltX * 10f * density
                        translationY = -stageTiltY * 8f * density
                    }
                }
                .pointerInput(current, reduced) {
                    if (reduced) return@pointerInput
                    detectDragGestures(
                        onDragStart = { isDragging = true },
                        onDragEnd = { isDragging = false },
                        onDragCancel = { isDragging = false },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val spanX = (size.width * 0.35f).coerceAtLeast(1f)
                            val spanY = (size.height * 0.35f).coerceAtLeast(1f)
                            dragTiltX = (dragTiltX + dragAmount.x / spanX).coerceIn(-1f, 1f)
                            dragTiltY = (dragTiltY + dragAmount.y / spanY).coerceIn(-1f, 1f)
                        },
                    )
                },
        ) {
            @Suppress("UNUSED_EXPRESSION")
            tick // read in the draw phase: a new frame redraws without recomposing
            drawRect(LineInk.Paper)

            if (size.width > 0f && size.height > 0f) {
                val maxDim = maxOf(size.width, size.height)
                val lightCenter = Offset(
                    x = size.width * (0.5f + stageTiltX * 0.14f),
                    y = size.height * (0.48f + stageTiltY * 0.14f),
                )

                // Soft atmospheric studio backlight behind the ink so white calligraphy floats with depth.
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF9EC5FF).copy(alpha = ambientGlow),
                            Color(0xFF4A6FA5).copy(alpha = ambientGlow * 0.35f),
                            Color.Transparent,
                        ),
                        center = lightCenter,
                        radius = maxDim * 0.72f,
                    ),
                )
            }

            drawIntoCanvas { painter.draw(it.nativeCanvas, size.width, size.height, current, frame, reduced) }

            if (size.width > 0f && size.height > 0f) {
                val maxDim = maxOf(size.width, size.height)
                // Subtle optical vignette to frame the 3D tilted stage cleanly.
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.38f),
                        ),
                        center = Offset(size.width * 0.5f, size.height * 0.5f),
                        radius = maxDim * 0.85f,
                    ),
                )
            }
        }
    }
}

private fun currentGapType(script: LineScript, atMs: Long): GapType {
    if (script.phrases.isEmpty()) return GapType.INSTRUMENTAL
    val idx = script.phraseIndexAt(atMs)
    if (idx < 0) return GapType.INSTRUMENTAL
    val phrase = script.phrases[idx]
    return if (atMs > phrase.endMs) script.gapTypeAfter(idx) else GapType.BREATH
}

/**
 * Characters the hand doesn't write (another script, a symbol), traced from the system font's
 * outline so the pen still draws them as line (§12.2). Slanted like the hand, sized to its
 * x-height, cached; thread-safe (the composition is prepared off the main thread).
 */
internal class OutlineGlyphs {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = TEXT_SIZE
    }
    private val path = Path()
    private val cache = HashMap<Int, Glyph?>()
    private val words = HashMap<String, Glyph?>()

    fun glyph(codePoint: Int): Glyph? = synchronized(this) {
        if (cache.containsKey(codePoint)) return cache[codePoint]
        build(codePoint).also { cache[codePoint] = it }
    }

    /**
     * A word with letters the hand doesn't write, traced whole; null for a word it does. Joined
     * scripts only take their right shapes as words: traced one by one, Urdu's letters came out
     * unjoined and backwards, and Hindi's lost their vowel signs' places. Upright, as the script's own
     * forms are, and gone through in reading order.
     */
    fun word(word: String): Glyph? = synchronized(this) {
        if (handWrites(word)) return null
        if (words.containsKey(word)) return words[word]
        buildWord(word).also { words[word] = it }
    }

    private fun handWrites(word: String): Boolean {
        var i = 0
        while (i < word.length) {
            val cp = word.codePointAt(i)
            if (Character.isLetter(cp) && LineHand.glyph(cp) == null) return false
            i += Character.charCount(cp)
        }
        return true
    }

    private fun buildWord(word: String): Glyph? {
        path.reset()
        paint.getTextPath(word, 0, word.length, 0f, 0f, path)
        // Joined letters overlap: as one outline, the pen doesn't draw the seams between them.
        val whole = Path()
        val traced = contours(if (whole.op(path, Path.Op.UNION)) whole else path, slant = 0f)
        val ordered = if (LinePhraseSetter.isRightToLeft(word)) {
            traced.sortedByDescending { edge(it, right = true) }
        } else {
            traced.sortedBy { edge(it, right = false) }
        }
        return Glyph.traced(ordered, (paint.measureText(word) / 100f).coerceAtLeast(0.2f))
    }

    /** The contour's furthest x on one side (x and y alternate in it). */
    private fun edge(contour: FloatArray, right: Boolean): Float {
        var at = contour[0]
        for (i in contour.indices step 2) at = if (right) maxOf(at, contour[i]) else minOf(at, contour[i])
        return at
    }

    private fun build(codePoint: Int): Glyph? {
        if (Character.isWhitespace(codePoint) || Character.getType(codePoint) == Character.CONTROL.toInt()) return null
        val text = String(Character.toChars(codePoint))
        path.reset()
        paint.getTextPath(text, 0, text.length, 0f, 0f, path)
        val advance = paint.measureText(text) / 100f
        return Glyph.traced(contours(path, SLANT), advance.coerceAtLeast(0.2f))
    }

    private fun contours(path: Path, slant: Float): List<FloatArray> {
        val points = path.approximate(0.6f)
        val contours = ArrayList<FloatArray>()
        val current = FloatList(64)
        var lastFraction = -1f
        var i = 0
        while (i + 2 < points.size) {
            val fraction = points[i]
            // Two points with the same fraction: the path moves to a new contour.
            if (fraction == lastFraction && current.size > 0) {
                if (current.size >= 4) contours += current.toArray()
                current.clear()
            }
            val x = points[i + 1]
            val y = points[i + 2]
            current.add((x - y * slant) / 100f, y / 100f)
            lastFraction = fraction
            i += 3
        }
        if (current.size >= 4) contours += current.toArray()
        return contours
    }

    private companion object {
        /** Sized so the system font's x-height meets the hand's (half an em). */
        const val TEXT_SIZE = 92f
        const val SLANT = 0.16f
    }
}

private const val PAUSED_POLL_MS = 250L
