// Ported from PODIUM (feature/nowplaying/line, GPL-3.0). Its comments still cite PODIUM's design notes (D-81, LYRICS_ARCHITECTURE.md).
package app.aether.ui.lyrics.line

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** What a piece of the pen's route draws. */
internal object Ink {
    /** The pen in the air: moves, draws nothing. */
    const val LIFT: Byte = 0

    /** Lettering. */
    const val LETTER: Byte = 1

    /** The hairline between two words. */
    const val HAIR: Byte = 2

    /** The line between phrases, and the instrumental motifs. */
    const val FLOURISH: Byte = 3

    /** How long the pen takes over a unit of each kind, relative to lettering: lifts are crisp and quick. */
    fun weight(kind: Byte): Float = when (kind) {
        LIFT -> 0.20f
        HAIR -> 0.72f
        FLOURISH -> 0.92f
        else -> 1f
    }
}

/**
 * The pen's route through one section of the composition, prepared once: [count] points, the kind
 * of each segment between consecutive points, and the cumulative pen-time [tau] at each point
 * (length weighted by [Ink.weight], so lifts pass quickly). [lines] holds every segment as
 * (x0, y0, x1, y1) so a revealed prefix is one `drawLines` call per [runs] entry, with no
 * allocation and no path building while drawing. Coordinates are em, y down.
 *
 * The glow around the line (D-82) is drawn from a simpler copy of the inked route: each run
 * simplified to within [GLOW_TOLERANCE] (sub-pixel smooth on high-DPI screens), as vertices
 * ([glowXs], [glowYs], with their pen-time in [glowTau]), cut into [glowStrokes] (first vertex,
 * last vertex, kind) of at most [STROKE_SEGMENTS] segments, consecutive strokes of a run sharing
 * their end vertex. The painter makes each into a platform path once.
 */
internal class InkPath(
    val xs: FloatArray,
    val ys: FloatArray,
    val count: Int,
    val kinds: ByteArray,
    val tau: FloatArray,
    val lines: FloatArray,
    /** Consecutive segments of one kind, as triples (first segment, end segment exclusive, kind). */
    val runs: IntArray,
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float,
    val glowXs: FloatArray = FloatArray(0),
    val glowYs: FloatArray = FloatArray(0),
    val glowTau: FloatArray = FloatArray(0),
    val glowStrokes: IntArray = IntArray(0),
) {
    val length: Float get() = if (count == 0) 0f else tau[count - 1]
    val segments: Int get() = (count - 1).coerceAtLeast(0)

    /** The segment containing pen-time [t]: the last i with tau[i] <= t, clamped to the segments. */
    fun segmentAt(t: Float): Int {
        if (count < 2 || t <= 0f) return 0
        if (t >= length) return count - 2
        var lo = 0
        var hi = count - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (tau[mid] <= t) lo = mid else hi = mid
        }
        return lo
    }

    /** How far along segment [segment] pen-time [t] is (0–1). */
    fun fractionIn(segment: Int, t: Float): Float {
        if (count < 2) return 0f
        val a = tau[segment]
        val b = tau[segment + 1]
        return if (b <= a) 1f else ((t - a) / (b - a)).coerceIn(0f, 1f)
    }

    fun xAt(t: Float): Float {
        if (count == 0) return 0f
        if (count == 1) return xs[0]
        val s = segmentAt(t)
        val f = fractionIn(s, t)
        return xs[s] + (xs[s + 1] - xs[s]) * f
    }

    fun yAt(t: Float): Float {
        if (count == 0) return 0f
        if (count == 1) return ys[0]
        val s = segmentAt(t)
        val f = fractionIn(s, t)
        return ys[s] + (ys[s + 1] - ys[s]) * f
    }

    /** Normalized X direction of pen travel at pen-time [t]. */
    fun tangentXAt(t: Float): Float {
        if (count < 2) return 1f
        val s = segmentAt(t)
        val dx = xs[s + 1] - xs[s]
        val dy = ys[s + 1] - ys[s]
        val len = hypot(dx, dy)
        return if (len < 1e-6f) 1f else dx / len
    }

    /** Normalized Y direction of pen travel at pen-time [t]. */
    fun tangentYAt(t: Float): Float {
        if (count < 2) return 0f
        val s = segmentAt(t)
        val dx = xs[s + 1] - xs[s]
        val dy = ys[s + 1] - ys[s]
        val len = hypot(dx, dy)
        return if (len < 1e-6f) 0f else dy / len
    }

    /** The [Ink] kind being drawn at pen-time [t]. */
    fun kindAt(t: Float): Byte = if (count < 2) Ink.LIFT else kinds[segmentAt(t)]

    /** Whether the pen is touching the paper at pen-time [t]. */
    fun inkAt(t: Float): Boolean = count >= 2 && kinds[segmentAt(t)] != Ink.LIFT

    companion object {
        val EMPTY = InkPath(
            FloatArray(0), FloatArray(0), 0, ByteArray(0), FloatArray(0), FloatArray(0),
            IntArray(0), 0f, 0f, 0f, 0f,
        )

        /** Tighter glow simplification tolerance in em so cursive loops glow cleanly on high-DPI screens. */
        const val GLOW_TOLERANCE = 0.007f

        /** Max segments per glow stroke: tuned for modern GPUs to minimize path switches. */
        const val STROKE_SEGMENTS = 64
    }
}

/** Builds an [InkPath] from moves, lines, polylines and cubic curves. */
internal class InkPathBuilder {
    private var xs = FloatArray(256)
    private var ys = FloatArray(256)
    private var tau = FloatArray(256)
    private var kinds = ByteArray(256)
    private var n = 0
    private val scratch = FloatList(96)

    val isEmpty: Boolean get() = n == 0
    val x: Float get() = xs[n - 1]
    val y: Float get() = ys[n - 1]

    /** Pen-time so far (for timing keyframes). */
    val time: Float get() = if (n == 0) 0f else tau[n - 1]

    /** Starts the route at a point, or lifts the pen to it. */
    fun moveTo(x: Float, y: Float) {
        if (n == 0) add(x, y, Ink.LIFT) else lineTo(x, y, Ink.LIFT)
    }

    fun lineTo(x: Float, y: Float, kind: Byte) {
        if (n == 0) {
            add(x, y, kind)
            return
        }
        if (x == xs[n - 1] && y == ys[n - 1]) return
        add(x, y, kind)
    }

    /** A stroke given as (x, y) pairs, placed at ([dx], [dy]) and scaled by [scale]: lifts to its start. */
    fun stroke(points: FloatArray, dx: Float, dy: Float, scale: Float, kind: Byte) {
        if (points.size < 2) return
        moveTo(dx + points[0] * scale, dy + points[1] * scale)
        for (i in 2 until points.size step 2) {
            lineTo(dx + points[i] * scale, dy + points[i + 1] * scale, kind)
        }
    }

    fun cubicTo(
        c1x: Float,
        c1y: Float,
        c2x: Float,
        c2y: Float,
        x: Float,
        y: Float,
        kind: Byte,
        tolerance: Float = 0.0025f,
    ) {
        scratch.clear()
        cubic(scratch, this.x, this.y, c1x, c1y, c2x, c2y, x, y, tolerance)
        val p = scratch.raw
        for (i in 0 until scratch.size step 2) lineTo(p[i], p[i + 1], kind)
    }

    private fun add(x: Float, y: Float, kind: Byte) {
        if (n == xs.size) {
            val size = xs.size * 2
            xs = xs.copyOf(size)
            ys = ys.copyOf(size)
            tau = tau.copyOf(size)
            kinds = kinds.copyOf(size)
        }
        xs[n] = x
        ys[n] = y
        if (n == 0) {
            tau[0] = 0f
        } else {
            kinds[n - 1] = kind
            val dx = x - xs[n - 1]
            val dy = y - ys[n - 1]
            tau[n] = tau[n - 1] + sqrt(dx * dx + dy * dy) * Ink.weight(kind)
        }
        n++
    }

    fun build(): InkPath {
        if (n == 0) return InkPath.EMPTY
        val segments = (n - 1).coerceAtLeast(0)
        val lines = FloatArray(segments * 4)
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE

        for (i in 0 until n) {
            val px = xs[i]
            val py = ys[i]
            if (px < minX) minX = px
            if (py < minY) minY = py
            if (px > maxX) maxX = px
            if (py > maxY) maxY = py
        }

        for (i in 0 until segments) {
            val base = i * 4
            lines[base] = xs[i]
            lines[base + 1] = ys[i]
            lines[base + 2] = xs[i + 1]
            lines[base + 3] = ys[i + 1]
        }

        val runs = IntBuffer(64)
        var start = 0
        for (i in 1..segments) {
            if (i == segments || kinds[i] != kinds[start]) {
                runs.addTriple(start, i, kinds[start].toInt())
                start = i
            }
        }

        val glow = glow(segments)
        return InkPath(
            xs.copyOf(n),
            ys.copyOf(n),
            n,
            kinds.copyOf(segments),
            tau.copyOf(n),
            lines,
            runs.toArray(),
            minX,
            minY,
            maxX,
            maxY,
            glow.xs,
            glow.ys,
            glow.tau,
            glow.strokes,
        )
    }

    private class Glow(val xs: FloatArray, val ys: FloatArray, val tau: FloatArray, val strokes: IntArray)

    /**
     * The inked runs simplified (Douglas–Peucker, [InkPath.GLOW_TOLERANCE]) for the glow: each kept
     * vertex keeps its pen-time, so the glow is revealed with the line.
     */
    private fun glow(segments: Int): Glow {
        val gxs = FloatList(128)
        val gys = FloatList(128)
        val taus = FloatList(128)
        val strokes = IntBuffer(64)
        val keep = BooleanArray(n)
        val stack = IntArray(n * 2 + 2)

        var start = 0
        while (start < segments) {
            var end = start
            while (end < segments && kinds[end] == kinds[start]) end++
            val runKind = kinds[start]
            if (runKind != Ink.LIFT) {
                simplify(start, end, keep, stack)
                var first = taus.size
                for (i in start..end) {
                    if (!keep[i]) continue
                    gxs.add(xs[i])
                    gys.add(ys[i])
                    taus.add(tau[i])
                    if (taus.size - 1 - first == InkPath.STROKE_SEGMENTS) {
                        strokes.addTriple(first, taus.size - 1, runKind.toInt())
                        first = taus.size - 1
                    }
                }
                if (taus.size - 1 > first) {
                    strokes.addTriple(first, taus.size - 1, runKind.toInt())
                }
            }
            start = end
        }

        return Glow(gxs.toArray(), gys.toArray(), taus.toArray(), strokes.toArray())
    }

    private fun simplify(from: Int, to: Int, keep: BooleanArray, stack: IntArray) {
        for (i in from..to) keep[i] = false
        keep[from] = true
        keep[to] = true
        var top = 0
        stack[top++] = from
        stack[top++] = to
        val tolerance = InkPath.GLOW_TOLERANCE
        val toleranceSq = tolerance * tolerance

        while (top > 0) {
            val b = stack[--top]
            val a = stack[--top]
            if (b - a < 2) continue
            val ax = xs[a]
            val ay = ys[a]
            val dx = xs[b] - ax
            val dy = ys[b] - ay
            val lenSq = dx * dx + dy * dy
            var worst = -1f
            var at = -1

            if (lenSq < 1e-12f) {
                for (i in a + 1 until b) {
                    val px = xs[i] - ax
                    val py = ys[i] - ay
                    val dSq = px * px + py * py
                    if (dSq > worst) {
                        worst = dSq
                        at = i
                    }
                }
                if (worst > toleranceSq) {
                    keep[at] = true
                    stack[top++] = a
                    stack[top++] = at
                    stack[top++] = at
                    stack[top++] = b
                }
            } else {
                val threshold = tolerance * sqrt(lenSq)
                for (i in a + 1 until b) {
                    val cross = abs((xs[i] - ax) * dy - (ys[i] - ay) * dx)
                    if (cross > worst) {
                        worst = cross
                        at = i
                    }
                }
                if (worst > threshold) {
                    keep[at] = true
                    stack[top++] = a
                    stack[top++] = at
                    stack[top++] = at
                    stack[top++] = b
                }
            }
        }
    }

    /** Primitive growable int buffer to avoid Integer boxing during path builds. */
    private class IntBuffer(initialCapacity: Int) {
        private var data = IntArray(initialCapacity)
        private var size = 0

        fun addTriple(a: Int, b: Int, c: Int) {
            if (size + 3 > data.size) {
                data = data.copyOf(maxOf(data.size * 2, size + 3))
            }
            data[size++] = a
            data[size++] = b
            data[size++] = c
        }

        fun toArray(): IntArray = data.copyOf(size)
    }
}
