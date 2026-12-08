// Ported from PODIUM (feature/nowplaying/line, GPL-3.0). Its comments still cite PODIUM's design notes (D-81, LYRICS_ARCHITECTURE.md).
package app.aether.ui.lyrics.line

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb

/**
 * The Continuous line palette, in AETHER's black and white: a black sheet and white ink, with no
 * colour of its own. Every ink is opaque (quieter lines are white mixed toward the paper, not
 * transparent) so overlapping segments never bead.
 */
internal object LineInk {
    val Paper = Color(0xFF000000)
    val White = Color(0xFFFFFFFF)

    /** Words already written, and the line between them. */
    val Settled = lerp(Paper, White, 0.42f)
    val Hair = lerp(Paper, White, 0.34f)
    val SettledHair = lerp(Paper, White, 0.18f)
    val Flourish = lerp(Paper, White, 0.80f)
    val SettledFlourish = lerp(Paper, White, 0.32f)

    /** The brightest moments: the pen, a bead just lit, a line catching the light. */
    val Spark = White

    /** The light around the line. Change this to any neon color (e.g. Color(0xFF00E5FF)) for colored glow. */
    val Halo = White
}

/**
 * Draws a [LineFrame] of a [LineComposition] onto a canvas: only sections near the pen and inside
 * the display, each as the revealed prefix of its prepared segments — a handful of `drawLines`
 * calls on arrays built before — plus the pen. The camera is a canvas transform; everything is
 * clipped to the display. Paints, paths and the glow's gradient are made once; no allocation per
 * frame.
 */
internal class LinePainter(private val density: Float) {

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    // Not anti-aliased: drawn by the GPU, never rasterised on the render thread.
    private val glowPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        // The pen's glow: radial gradient positioned by translating the canvas.
        shader = RadialGradient(
            0f, 0f, GLOW_DP * density,
            intArrayOf(
                LineInk.Halo.copy(alpha = 0.82f).toArgb(),
                LineInk.Halo.copy(alpha = 0.34f).toArgb(),
                LineInk.Halo.copy(alpha = 0.08f).toArgb(),
                0,
            ),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    private val ivory = LineInk.White.toArgb()
    private val settled = LineInk.Settled.toArgb()
    private val hair = LineInk.Hair.toArgb()
    private val settledHair = LineInk.SettledHair.toArgb()
    private val flourish = LineInk.Flourish.toArgb()
    private val settledFlourish = LineInk.SettledFlourish.toArgb()
    private val glint = LineInk.Spark.toArgb()
    private val spark = LineInk.Spark.toArgb()
    private val paper = LineInk.Paper.toArgb()
    private val halo = LineInk.Halo.toArgb()

    /** Draw counters for tests and diagnostics (the last frame). */
    var lastLineCalls = 0
        private set
    var lastSegments = 0
        private set
    var lastGlowSegments = 0
        private set

    /** One route's glow as platform paths: each glow stroke, and all of them together. */
    private class GlowPaths(val strokes: Array<Path>, val all: Path, val segments: Int)

    // A few routes' glow paths, least recently used out first (the composition keeps eight routes).
    private val glows = object : LinkedHashMap<InkPath, GlowPaths>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<InkPath, GlowPaths>?): Boolean = size > MAX_ROUTES
    }

    // The section being written: its finished glow strokes so far, and the one under the pen.
    private var growingOf: InkPath? = null
    private var growingStrokes = 0
    private var growingSegments = 0
    private val growing = Path()
    private val underPen = Path()
    private var underPenOn = false

    /** Makes [path]'s glow paths ahead of drawing it; any thread. */
    fun prepare(path: InkPath) {
        if (synchronized(glows) { glows.containsKey(path) }) return
        val built = build(path)
        synchronized(glows) { if (!glows.containsKey(path)) glows[path] = built }
    }

    private fun glowOf(path: InkPath): GlowPaths =
        synchronized(glows) { glows[path] } ?: build(path).also { synchronized(glows) { glows[path] = it } }

    private fun build(p: InkPath): GlowPaths {
        val gs = p.glowStrokes
        var segments = 0
        val strokes = Array(gs.size / 3) { k ->
            segments += gs[k * 3 + 1] - gs[k * 3]
            Path().apply {
                moveTo(p.glowXs[gs[k * 3]], p.glowYs[gs[k * 3]])
                for (i in gs[k * 3] + 1..gs[k * 3 + 1]) lineTo(p.glowXs[i], p.glowYs[i])
            }
        }
        val all = Path()
        for (g in strokes) all.addPath(g)
        return GlowPaths(strokes, all, segments)
    }

    /**
     * Brings the glow of the section being written up to [reveal]: finished glow strokes join the
     * growing path (all of them again after a step back), and the one under the pen is rebuilt.
     */
    private fun advance(path: InkPath, reveal: Float) {
        val glow = glowOf(path)
        val gs = path.glowStrokes
        val gt = path.glowTau
        if (growingOf !== path || (growingStrokes > 0 && gt[gs[(growingStrokes - 1) * 3 + 1]] > reveal)) {
            growingOf = path
            growingStrokes = 0
            growingSegments = 0
            growing.rewind()
        }
        val n = gs.size / 3
        while (growingStrokes < n && gt[gs[growingStrokes * 3 + 1]] <= reveal) {
            growing.addPath(glow.strokes[growingStrokes])
            growingSegments += gs[growingStrokes * 3 + 1] - gs[growingStrokes * 3]
            growingStrokes++
        }
        underPenOn = false
        if (growingStrokes < n) {
            val a = gs[growingStrokes * 3]
            val b = gs[growingStrokes * 3 + 1]
            if (gt[a] < reveal) {
                underPen.rewind()
                underPen.moveTo(path.glowXs[a], path.glowYs[a])
                var i = a + 1
                while (i <= b && gt[i] <= reveal) {
                    underPen.lineTo(path.glowXs[i], path.glowYs[i])
                    i++
                }
                underPen.lineTo(path.xAt(reveal), path.yAt(reveal))
                underPenOn = true
            }
        }
    }

    fun draw(canvas: Canvas, widthPx: Float, heightPx: Float, composition: LineComposition, frame: LineFrame, reduced: Boolean) {
        lastLineCalls = 0
        lastSegments = 0
        lastGlowSegments = 0
        val scale = widthPx / composition.viewWidth
        val viewH = heightPx / scale
        val left = frame.cameraX - composition.viewWidth / 2f
        val top = frame.cameraY - viewH / 2f
        val swell = if (reduced) 0f else frame.swell.coerceIn(0f, 1f)
        canvas.save()
        canvas.clipRect(0f, 0f, widthPx, heightPx)
        if (swell > 0f) {
            val grow = 1f + SWELL_SCALE * swell
            canvas.scale(grow, grow, widthPx / 2f, heightPx / 2f)
        }
        canvas.scale(scale, scale)
        canvas.translate(-left, -top)
        val px = 1f / scale // one pixel in em
        val sections = composition.sections
        val s = frame.section
        // The phrase being written (or last written): full ivory; earlier phrases settle.
        var currentPhrase = -1
        for (i in s downTo 0) if (sections[i].kind == SectionKind.PHRASE && (i < s || frame.tau > 0f)) {
            currentPhrase = i
            break
        }
        val right = left + composition.viewWidth
        val bottom = top + viewH
        val margin = 0.2f
        val first = maxOf(0, s - LOOKBACK)
        // Which sections are in view: one bit per section, counting back from the pen's.
        var visible = 0
        for (i in first..s) {
            val section = sections[i]
            if (section.maxX < left - margin || section.minX > right + margin || section.maxY < top - margin || section.minY > bottom + margin) continue
            visible = visible or (1 shl (s - i))
        }
        // The section being written, up to the pen (whether or not it is in view: it is where the pen is).
        advance(composition.geometry(s).path, frame.tau)
        // The glow first, outer then inner, so no line is ever under another's glow.
        val boost = 1f + GLOW_SWELL * swell
        val widthBreath = 1f + STROKE_SWELL * swell
        for (layer in (if (reduced) GLOW_LAYERS - 1 else 0) until GLOW_LAYERS) {
            for (i in first..s) {
                if (visible and (1 shl (s - i)) == 0) continue
                val phrase = sections[i].kind == SectionKind.PHRASE
                val lit = if (phrase) i == currentPhrase else i >= s - 1
                drawGlow(canvas, composition.geometry(i).path, i == s, phrase, lit, layer, boost, if (lit) widthBreath else 1f, px)
            }
        }
        for (i in first..s) {
            if (visible and (1 shl (s - i)) == 0) continue
            val geometry = composition.geometry(i)
            val reveal = if (i < s) Float.MAX_VALUE else frame.tau
            drawPath(canvas, geometry.path, reveal, i == currentPhrase, i >= s - 1, widthBreath, px)
            if (i == s || i == s - 1) drawBeads(canvas, geometry, reveal, reduced, px)
        }
        val section = sections[s]
        val geometry = composition.geometry(s)
        if (!reduced) {
            drawGlints(canvas, geometry, frame.tau, px)
            // As the pen leaves a phrase, a brief light runs across its last word.
            if (section.kind != SectionKind.PHRASE && s > 0 && sections[s - 1].kind == SectionKind.PHRASE && frame.tau < SHIMMER_SPAN) {
                drawShimmer(canvas, composition.geometry(s - 1), frame.tau / SHIMMER_SPAN, px)
            }
        }
        if (frame.penDown || (frame.tau > 0f && frame.tau < section.length)) drawPen(canvas, geometry.path, frame, reduced, swell, px)
        canvas.restore()
    }

    /**
     * One glow [layer] (0 the outermost) of [path], brightened by [boost]: a written section's whole
     * glow in one path; the section being written ([writing]), its finished glow strokes and the one
     * under the pen.
     */
    private fun drawGlow(
        canvas: Canvas,
        path: InkPath,
        writing: Boolean,
        phrase: Boolean,
        lit: Boolean,
        layer: Int,
        boost: Float,
        breath: Float,
        px: Float,
    ) {
        if (path.glowStrokes.isEmpty()) return
        glowPaint.strokeWidth = (if (phrase) LETTER_DP else FLOURISH_DP) * density * px * GLOW_WIDTHS[layer] * breath
        glowPaint.color = mix(paper, halo, GLOW_LIGHT[layer] * boost * (if (lit) 1f else SETTLED_GLOW) * (if (phrase) 1f else FLOURISH_GLOW))
        if (!writing) {
            val glow = glowOf(path)
            canvas.drawPath(glow.all, glowPaint)
            lastLineCalls++
            lastGlowSegments += glow.segments
            return
        }
        if (!growing.isEmpty) {
            canvas.drawPath(growing, glowPaint)
            lastLineCalls++
            lastGlowSegments += growingSegments
        }
        if (underPenOn) {
            canvas.drawPath(underPen, glowPaint)
            lastLineCalls++
        }
    }

    private fun drawPath(canvas: Canvas, path: InkPath, reveal: Float, current: Boolean, recent: Boolean, breath: Float, px: Float) {
        if (path.count < 2) return
        val full = reveal >= path.length
        val segment = if (full) path.segments else path.segmentAt(reveal)
        val fraction = if (full) 0f else path.fractionIn(segment, reveal)
        val runs = path.runs
        var r = 0
        while (r < runs.size) {
            val start = runs[r]
            val end = runs[r + 1]
            val kind = runs[r + 2].toByte()
            r += 3
            if (start >= segment && !(start == segment && fraction > 0f)) break
            if (kind == Ink.LIFT) continue
            style(kind, current, recent, breath, px)
            val whole = minOf(end, segment) - start
            if (whole > 0) {
                canvas.drawLines(path.lines, start * 4, whole * 4, stroke)
                lastLineCalls++
                lastSegments += whole
            }
            if (segment in start until end && fraction > 0f) {
                val i = segment * 4
                val l = path.lines
                canvas.drawLine(l[i], l[i + 1], l[i] + (l[i + 2] - l[i]) * fraction, l[i + 1] + (l[i + 3] - l[i + 1]) * fraction, stroke)
                lastLineCalls++
            }
        }
    }

    private fun style(kind: Byte, current: Boolean, recent: Boolean, breath: Float, px: Float) {
        when (kind) {
            Ink.LETTER -> {
                stroke.color = if (current) ivory else settled
                stroke.strokeWidth = LETTER_DP * density * px * (if (current) breath else 1f)
            }
            Ink.HAIR -> {
                stroke.color = if (current) hair else settledHair
                stroke.strokeWidth = HAIR_DP * density * px
            }
            else -> {
                stroke.color = if (recent) flourish else settledFlourish
                stroke.strokeWidth = FLOURISH_DP * density * px * (if (recent) breath else 1f)
            }
        }
    }

    /** Beat dots: lit as the pen passes; the latest one brightest with a quick expanding ripple. */
    private fun drawBeads(canvas: Canvas, geometry: SectionGeometry, reveal: Float, reduced: Boolean, px: Float) {
        val b = geometry.beads
        var latest = -1
        for (i in 0 until b.size / 3) if (b[i * 3] <= reveal) latest = i
        for (i in 0..latest) {
            val age = reveal - b[i * 3]
            val x = b[i * 3 + 1]
            val y = b[i * 3 + 2]
            val fresh = i == latest && age < BEAD_SPAN
            if (!reduced && age in 0f..BEAD_SPAN) {
                val p = age / BEAD_SPAN
                val rippleRadius = (BEAD_DP + 7.5f * p) * density * px
                stroke.color = mix(paper, halo, (1f - p) * 0.55f)
                stroke.strokeWidth = (1.1f * (1f - p * 0.5f)) * density * px
                canvas.drawCircle(x, y, rippleRadius, stroke)
            }
            fill.color = if (fresh) spark else flourish
            val radius = BEAD_DP * (if (fresh) 1.25f else 1f) * density * px
            canvas.drawCircle(x, y, radius, fill)
        }
    }

    /** Where a motif crosses itself, an 8-point sparkle glint as the pen closes the crossing. */
    private fun drawGlints(canvas: Canvas, geometry: SectionGeometry, reveal: Float, px: Float) {
        val g = geometry.glints
        for (i in 0 until g.size / 3) {
            val age = reveal - g[i * 3]
            if (age < 0f || age > GLINT_SPAN) continue
            val k = 1f - age / GLINT_SPAN
            val r = GLINT_DP * density * px * (0.45f + 0.75f * k)
            val diag = r * 0.45f
            val x = g[i * 3 + 1]
            val y = g[i * 3 + 2]
            // Soft halo behind the star
            fill.color = mix(paper, halo, 0.25f * k)
            canvas.drawCircle(x, y, r * 0.6f, fill)
            // Main horizontal/vertical cross
            stroke.color = glint
            stroke.strokeWidth = HAIR_DP * density * px * (0.7f + 0.3f * k)
            canvas.drawLine(x - r, y, x + r, y, stroke)
            canvas.drawLine(x, y - r, x, y + r, stroke)
            // Secondary diagonal cross
            stroke.color = mix(paper, glint, 0.7f * k)
            stroke.strokeWidth = HAIR_DP * 0.7f * density * px
            canvas.drawLine(x - diag, y - diag, x + diag, y + diag, stroke)
            canvas.drawLine(x - diag, y + diag, x + diag, y - diag, stroke)
            // Bright center core
            fill.color = spark
            canvas.drawCircle(x, y, BEAD_DP * density * px * k, fill)
            lastLineCalls += 4
        }
    }

    /** A short spark window travelling across the phrase's last word, [progress] 0–1. */
    private fun drawShimmer(canvas: Canvas, phrase: SectionGeometry, progress: Float, px: Float) {
        val path = phrase.path
        if (path.count < 2 || phrase.wordTaus.isEmpty()) return
        val from = phrase.wordTaus.last()
        val head = from + (path.length - from + SHIMMER_WINDOW) * progress
        // Soft glow layer under the shimmer
        drawWindow(canvas, path, head - SHIMMER_WINDOW, head, mix(paper, halo, 0.45f), LETTER_DP * 2.4f * density * px, Ink.LETTER)
        // Crisp bright shimmer core
        drawWindow(canvas, path, head - SHIMMER_WINDOW, head, glint, LETTER_DP * 1.15f * density * px, Ink.LETTER)
    }

    private fun drawPen(canvas: Canvas, path: InkPath, frame: LineFrame, reduced: Boolean, swell: Float, px: Float) {
        // Two-stage molten wet-ink trail behind the pen tip.
        if (!reduced && frame.penDown) {
            drawWindow(canvas, path, frame.tau - WET_SPAN * 1.8f, frame.tau, mix(paper, halo, 0.38f), LETTER_DP * 2.6f * density * px, null)
            drawWindow(canvas, path, frame.tau - WET_SPAN, frame.tau, glint, LETTER_DP * 1.25f * density * px, null)
        }
        if (!reduced) {
            canvas.save()
            canvas.translate(frame.penX, frame.penY)
            val bloom = 1f + PEN_SWELL * swell
            canvas.scale(px * bloom, px * bloom)
            canvas.drawCircle(0f, 0f, GLOW_DP * density, glow)
            canvas.restore()

            // Crisp 4-point star flare at the pen tip when actively writing.
            if (frame.penDown) {
                val flare = (6.5f + 3.5f * swell) * density * px
                stroke.color = mix(paper, spark, 0.75f)
                stroke.strokeWidth = 1.0f * density * px
                canvas.drawLine(frame.penX - flare, frame.penY, frame.penX + flare, frame.penY, stroke)
                canvas.drawLine(frame.penX, frame.penY - flare * 0.75f, frame.penX, frame.penY + flare * 0.75f, stroke)
                lastLineCalls += 2
            }
        }
        val penSize = PEN_DP * (1f + 0.12f * swell) * density * px
        fill.color = if (frame.penDown) ivory else flourish
        canvas.drawCircle(frame.penX, frame.penY, penSize, fill)
        if (!reduced) {
            fill.color = spark
            canvas.drawCircle(frame.penX, frame.penY, penSize * 0.6f, fill)
        }
    }

    /** The inked segments of [path] between pen-times [from] and [to], in [color]. */
    private fun drawWindow(canvas: Canvas, path: InkPath, from: Float, to: Float, color: Int, width: Float, only: Byte?) {
        if (path.count < 2 || to <= 0f) return
        stroke.color = color
        stroke.strokeWidth = width
        val a = path.segmentAt(from.coerceAtLeast(0f))
        val b = path.segmentAt(to.coerceAtMost(path.length))
        val l = path.lines
        for (i in a..b) {
            val kind = path.kinds[i]
            if (kind == Ink.LIFT || (only != null && kind != only)) continue
            val f0 = if (i == a) path.fractionIn(i, from) else 0f
            val f1 = if (i == b) path.fractionIn(i, to) else 1f
            if (f1 <= f0) continue
            val k = i * 4
            val dx = l[k + 2] - l[k]
            val dy = l[k + 3] - l[k + 1]
            canvas.drawLine(l[k] + dx * f0, l[k + 1] + dy * f0, l[k] + dx * f1, l[k + 1] + dy * f1, stroke)
            lastLineCalls++
        }
    }

    companion object {
        /** Sections before the pen's that may still be in view. */
        const val LOOKBACK = 4

        /** Routes whose glow paths are kept: the composition's eight, and some room. */
        private const val MAX_ROUTES = 12

        // The line, a little bolder than a fine pen's (D-82).
        const val LETTER_DP = 2.3f
        const val FLOURISH_DP = 1.8f
        const val HAIR_DP = 1.3f
        const val PEN_DP = 2.8f
        const val GLOW_DP = 20f
        const val BEAD_DP = 2.1f
        const val GLINT_DP = 5.5f

        /**
         * 3-layer neon glow: outer halo -> mid bloom -> inner bright core.
         * Drawn as GPU-accelerated opaque paths so crossings never bead and frame rate stays smooth.
         */
        const val GLOW_LAYERS = 3
        private val GLOW_WIDTHS = floatArrayOf(7.8f, 4.2f, 2.1f)
        private val GLOW_LIGHT = floatArrayOf(0.12f, 0.27f, 0.50f)

        /** Written phrases glow this much of the phrase being written; the instrumental line this much of the words. */
        const val SETTLED_GLOW = 0.50f
        const val FLOURISH_GLOW = 0.85f

        /** With a strong bass hit: how much the drawing swells, strokes breathe, glow brightens, and pen blooms. */
        const val SWELL_SCALE = 0.018f
        const val STROKE_SWELL = 0.09f
        const val GLOW_SWELL = 0.90f
        const val PEN_SWELL = 0.42f

        /** Pen-time spans (em) of the spark accents. */
        const val WET_SPAN = 0.16f
        const val GLINT_SPAN = 0.95f
        const val BEAD_SPAN = 0.75f
        const val SHIMMER_SPAN = 1.15f
        const val SHIMMER_WINDOW = 0.38f
    }
}

/** [from] mixed toward [to] by [k] (0–1), opaque, without allocating. */
internal fun mix(from: Int, to: Int, k: Float): Int {
    val t = k.coerceIn(0f, 1f)
    val r = mixChannel(from shr 16, to shr 16, t)
    val g = mixChannel(from shr 8, to shr 8, t)
    val b = mixChannel(from, to, t)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

private fun mixChannel(from: Int, to: Int, t: Float): Int {
    val a = from and 0xFF
    val b = to and 0xFF
    return (a + (b - a) * t + 0.5f).toInt().coerceIn(0, 255)
}
