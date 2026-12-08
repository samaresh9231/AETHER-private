// Ported from PODIUM (feature/nowplaying/line, GPL-3.0). Its comments still cite PODIUM's design notes (D-81, LYRICS_ARCHITECTURE.md).
package app.aether.ui.lyrics.line

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/** Color palette and zero-allocation integer blending for the continuous ink stage. */
internal object LineInk {
    /** Deep obsidian paper background (Compose Color for Canvas.drawRect). */
    val Paper: Color = Color(0xFF000000)

    /** Hot crisp white ink for active lettering. */
    const val White: Int = 0xFFFFFFFF.toInt()

    /** Cooled silver-white ink for completed phrases receding in depth. */
    const val Settled: Int = 0xFFB8C4D8.toInt()

    /** Delicate translucent hairline connecting consecutive words. */
    const val Hair: Int = 0x99DCE6F7.toInt()

    /** Luminous ice-silver ink for inter-phrase connectors and instrumental motifs. */
    const val Flourish: Int = 0xD9DDE9FF.toInt()

    /** Celestial blue-white aura for the outer ink glow (D-82). */
    const val GlowOuter: Int = 0xFF7FB2FF.toInt()

    /** Bright ice-cyan inner halo hugging active strokes. */
    const val GlowInner: Int = 0xFFC7E0FF.toInt()

    /** Warm white-gold core at the active pen nib. */
    const val NibHot: Int = 0xFFFFF4DC.toInt()

    /** Pearlescent ink droplets along instrumental motifs. */
    const val Bead: Int = 0xFFF2F7FF.toInt()

    /** Starlight sparkle glints along instrumental motifs. */
    const val Glint: Int = 0xFFFFFFFF.toInt()

    /** Zero-allocation ARGB linear interpolation between [a] and [b] by [t] in `0f..1f`. */
    fun mix(a: Int, b: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val inv = 1f - f
        val aa = (a ushr 24) and 0xFF
        val ar = (a ushr 16) and 0xFF
        val ag = (a ushr 8) and 0xFF
        val ab = a and 0xFF

        val ba = (b ushr 24) and 0xFF
        val br = (b ushr 16) and 0xFF
        val bg = (b ushr 8) and 0xFF
        val bb = b and 0xFF

        val oa = (aa * inv + ba * f + 0.5f).toInt().coerceIn(0, 255)
        val or = (ar * inv + br * f + 0.5f).toInt().coerceIn(0, 255)
        val og = (ag * inv + bg * f + 0.5f).toInt().coerceIn(0, 255)
        val ob = (ab * inv + bb * f + 0.5f).toInt().coerceIn(0, 255)
        return (oa shl 24) or (or shl 16) or (og shl 8) or ob
    }

    /** Returns [argb] with its alpha channel scaled by [alphaScale] in `0f..1f`. */
    fun withAlpha(argb: Int, alphaScale: Float): Int {
        val a = (((argb ushr 24) and 0xFF) * alphaScale.coerceIn(0f, 1f) + 0.5f).toInt().coerceIn(0, 255)
        return (a shl 24) or (argb and 0x00FFFFFF)
    }
}

/**
 * Renders [LineComposition] onto an Android [Canvas] using pre-built [InkPath] geometry and
 * thread-safe pre-cached glow paths.
 *
 * Features:
 * - Multi-pass atmospheric glow (D-82) with bass-swell reactivity (`frame.swell`).
 * - Molten-to-cool ink lifecycle: active lines burn crisp white; past lines cool into silver-slate depth.
 * - Zero-allocation batch rendering via `Canvas.drawLines` per run.
 * - Luminous motif pearls (`beads`), twinkling 4-point star `glints`, and a directional nib flare.
 */
internal class LinePainter(private val density: Float) {

    private val cacheLock = Any()
    private val preparedPaths = ArrayList<Pair<InkPath, Array<Path>>>(MAX_PREPARED_PATHS)

    private val scratchGlowPath = Path()

    private val outerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val innerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val beadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val nibPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private var cachedBlurRadiusEm = -1f

    /**
     * Pre-builds native [Path] objects for [path]'s simplified glow strokes off the main thread.
     * Safe to call concurrently from `Dispatchers.Default`.
     */
    fun prepare(path: InkPath) {
        if (path.glowStrokes.isEmpty() || path.glowXs.size < 2) return
        synchronized(cacheLock) {
            for (i in preparedPaths.indices) {
                if (preparedPaths[i].first === path) return
            }
        }

        val strokes = path.glowStrokes
        val gxs = path.glowXs
        val gys = path.glowYs
        val count = strokes.size / 3
        val built = Array(count) { idx ->
            val base = idx * 3
            val first = strokes[base]
            val last = strokes[base + 1].coerceAtMost(gxs.lastIndex)
            Path().apply {
                if (first <= last && first >= 0) {
                    moveTo(gxs[first], gys[first])
                    for (v in (first + 1)..last) {
                        lineTo(gxs[v], gys[v])
                    }
                }
            }
        }

        synchronized(cacheLock) {
            for (i in preparedPaths.indices) {
                if (preparedPaths[i].first === path) return
            }
            if (preparedPaths.size >= MAX_PREPARED_PATHS) {
                preparedPaths.removeAt(0)
            }
            preparedPaths.add(path to built)
        }
    }

    private fun getOrPrepareGlowPaths(path: InkPath): Array<Path> {
        synchronized(cacheLock) {
            for (i in preparedPaths.indices) {
                if (preparedPaths[i].first === path) {
                    val hit = preparedPaths.removeAt(i)
                    preparedPaths.add(hit)
                    return hit.second
                }
            }
        }
        prepare(path)
        synchronized(cacheLock) {
            for (i in preparedPaths.indices) {
                if (preparedPaths[i].first === path) return preparedPaths[i].second
            }
        }
        return emptyArray()
    }

    /**
     * Draws all visible sections of [composition] up to [frame] onto [canvas].
     */
    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
        composition: LineComposition,
        frame: LineFrame,
        reduced: Boolean,
    ) {
        if (width <= 0f || height <= 0f || composition.sections.isEmpty()) return

        val emPx = width / composition.viewWidth
        if (emPx <= 0f) return

        val activeIdx = frame.section.coerceIn(0, composition.sections.lastIndex)
        val swell = if (reduced) 0f else frame.swell.coerceIn(0f, 1f)

        val halfW = composition.viewWidth * 0.5f + CULL_MARGIN_EM
        val halfH = composition.viewHeight * 0.5f + CULL_MARGIN_EM
        val viewLeft = frame.cameraX - halfW
        val viewRight = frame.cameraX + halfW
        val viewTop = frame.cameraY - halfH
        val viewBottom = frame.cameraY + halfH

        // Ensure minimum 1px hairline visibility even on high-DPI displays.
        val minHairEm = (1.15f / emPx).coerceAtLeast(0.014f)

        // Update blur filter only when radius changes meaningfully to avoid GPU shader churn.
        val targetBlurEm = (0.15f + swell * 0.08f).coerceAtLeast(0.06f)
        if (!reduced && abs(targetBlurEm - cachedBlurRadiusEm) > 0.004f) {
            outerGlowPaint.maskFilter = BlurMaskFilter(targetBlurEm, BlurMaskFilter.Blur.NORMAL)
            cachedBlurRadiusEm = targetBlurEm
        } else if (reduced && cachedBlurRadiusEm != 0f) {
            outerGlowPaint.maskFilter = null
            cachedBlurRadiusEm = 0f
        }

        canvas.save()
        canvas.translate(width * 0.5f, height * 0.5f)
        canvas.scale(emPx, emPx)
        canvas.translate(-frame.cameraX, -frame.cameraY)

        try {
            val firstVisible = (activeIdx - MAX_BACK_SECTIONS).coerceAtLeast(0)
            for (s in firstVisible..activeIdx) {
                val section = composition.sections[s]
                if (section.maxX < viewLeft || section.minX > viewRight ||
                    section.maxY < viewTop || section.minY > viewBottom
                ) {
                    continue
                }

                val isActive = s == activeIdx
                val tau = if (isActive) frame.tau.coerceIn(0f, section.length) else section.length
                if (tau <= 0f) continue

                val geom = composition.geometry(s)
                val path = geom.path
                if (path.count < 2) continue

                val age = activeIdx - s
                // Past sections cool and soften subtly so the active line commands full visual focus.
                val ageFactor = when {
                    isActive -> 1f
                    age == 1 -> 0.78f
                    age == 2 -> 0.60f
                    else -> (0.48f - (age - 3) * 0.06f).coerceAtLeast(0.24f)
                }

                // 1. Atmospheric glow aura behind the ink (D-82).
                drawGlow(
                    canvas = canvas,
                    path = path,
                    tau = tau,
                    isSettled = !isActive,
                    ageFactor = ageFactor,
                    swell = if (isActive) swell else swell * 0.35f,
                    reduced = reduced,
                )

                // 2. Crisp primary calligraphic strokes.
                drawInkRuns(
                    canvas = canvas,
                    path = path,
                    tau = tau,
                    isSettled = !isActive,
                    ageFactor = ageFactor,
                    swell = if (isActive) swell else 0f,
                    minHairEm = minHairEm,
                )

                // 3. Instrumental motif pearls (beads) & starlight glints.
                if (geom.beads.isNotEmpty() || geom.glints.isNotEmpty()) {
                    drawMotifOrnaments(
                        canvas = canvas,
                        geom = geom,
                        tau = tau,
                        isSettled = !isActive,
                        ageFactor = ageFactor,
                        swell = swell,
                        reduced = reduced,
                    )
                }

                // 4. White-hot directional pen nib flare at the active writing tip.
                if (isActive && frame.penDown && tau < section.length) {
                    drawPenNib(
                        canvas = canvas,
                        path = path,
                        frame = frame,
                        swell = swell,
                        reduced = reduced,
                    )
                }
            }
        } finally {
            canvas.restore()
        }
    }

    private fun drawGlow(
        canvas: Canvas,
        path: InkPath,
        tau: Float,
        isSettled: Boolean,
        ageFactor: Float,
        swell: Float,
        reduced: Boolean,
    ) {
        val strokes = path.glowStrokes
        val gxs = path.glowXs
        val gys = path.glowYs
        val gTau = path.glowTau
        if (strokes.isEmpty() || gxs.size < 2) return

        val cached = getOrPrepareGlowPaths(path)
        val strokeCount = strokes.size / 3

        val outerAlpha = ((if (isSettled) 0.24f else 0.48f) * ageFactor * (1f + swell * 0.35f)).coerceIn(0f, 0.85f)
        val innerAlpha = ((if (isSettled) 0.14f else 0.34f) * ageFactor * (1f + swell * 0.25f)).coerceIn(0f, 0.75f)

        outerGlowPaint.color = LineInk.withAlpha(LineInk.GlowOuter, outerAlpha)
        outerGlowPaint.strokeWidth = (if (isSettled) 0.11f else 0.145f) * (1f + swell * 0.28f)

        innerGlowPaint.color = LineInk.withAlpha(LineInk.GlowInner, innerAlpha)
        innerGlowPaint.strokeWidth = (if (isSettled) 0.068f else 0.088f) * (1f + swell * 0.18f)

        for (idx in 0 until strokeCount) {
            val base = idx * 3
            val first = strokes[base]
            val last = strokes[base + 1].coerceAtMost(gTau.lastIndex)
            if (first >= last || first < 0) continue
            if (!isSettled && gTau[first] > tau) break

            if (isSettled || tau >= gTau[last]) {
                val p = cached.getOrNull(idx) ?: continue
                if (!reduced) canvas.drawPath(p, outerGlowPaint)
                canvas.drawPath(p, innerGlowPaint)
            } else {
                scratchGlowPath.rewind()
                scratchGlowPath.moveTo(gxs[first], gys[first])
                for (v in first until last) {
                    val t0 = gTau[v]
                    val t1 = gTau[v + 1]
                    if (tau >= t1) {
                        scratchGlowPath.lineTo(gxs[v + 1], gys[v + 1])
                    } else {
                        val frac = if (t1 <= t0) 1f else ((tau - t0) / (t1 - t0)).coerceIn(0f, 1f)
                        val ix = gxs[v] + (gxs[v + 1] - gxs[v]) * frac
                        val iy = gys[v] + (gys[v + 1] - gys[v]) * frac
                        scratchGlowPath.lineTo(ix, iy)
                        break
                    }
                }
                if (!reduced) canvas.drawPath(scratchGlowPath, outerGlowPaint)
                canvas.drawPath(scratchGlowPath, innerGlowPaint)
            }
        }
    }

    private fun drawInkRuns(
        canvas: Canvas,
        path: InkPath,
        tau: Float,
        isSettled: Boolean,
        ageFactor: Float,
        swell: Float,
        minHairEm: Float,
    ) {
        val runs = path.runs
        val segTau = path.tau
        val lines = path.lines
        if (runs.isEmpty() || lines.size < 4) return

        val beatScale = 1f + swell * 0.24f
        var idx = 0
        while (idx + 2 < runs.size) {
            val firstSeg = runs[idx]
            val endSegExclusive = runs[idx + 1]
            val kind = runs[idx + 2].toByte()
            idx += 3

            if (kind == Ink.LIFT || firstSeg >= endSegExclusive) continue
            if (!isSettled && segTau[firstSeg] >= tau) break

            inkPaint.strokeWidth = when (kind) {
                Ink.HAIR -> max(minHairEm, 0.020f * beatScale)
                Ink.FLOURISH -> max(minHairEm, 0.036f * beatScale)
                else -> max(minHairEm, 0.050f * beatScale)
            }

            val baseColor = when (kind) {
                Ink.HAIR -> LineInk.Hair
                Ink.FLOURISH -> LineInk.Flourish
                else -> if (isSettled) LineInk.mix(LineInk.White, LineInk.Settled, 1f - ageFactor) else LineInk.White
            }
            inkPaint.color = LineInk.withAlpha(baseColor, if (isSettled) (0.42f + 0.58f * ageFactor) else 1f)

            if (isSettled || tau >= segTau[endSegExclusive]) {
                val segCount = endSegExclusive - firstSeg
                canvas.drawLines(lines, firstSeg * 4, segCount * 4, inkPaint)
            } else {
                val activeSeg = path.segmentAt(tau).coerceIn(firstSeg, endSegExclusive - 1)
                val fullSegs = activeSeg - firstSeg
                if (fullSegs > 0) {
                    canvas.drawLines(lines, firstSeg * 4, fullSegs * 4, inkPaint)
                }
                val sBase = activeSeg * 4
                val frac = path.fractionIn(activeSeg, tau)
                val x0 = lines[sBase]
                val y0 = lines[sBase + 1]
                val x1 = x0 + (lines[sBase + 2] - x0) * frac
                val y1 = y0 + (lines[sBase + 3] - y0) * frac
                canvas.drawLine(x0, y0, x1, y1, inkPaint)
                break
            }
        }
    }

    private fun drawMotifOrnaments(
        canvas: Canvas,
        geom: SectionGeometry,
        tau: Float,
        isSettled: Boolean,
        ageFactor: Float,
        swell: Float,
        reduced: Boolean,
    ) {
        // Luminous beads (pearls along flourishes).
        val beads = geom.beads
        var i = 0
        while (i + 2 < beads.size) {
            val bTau = beads[i]
            val bx = beads[i + 1]
            val by = beads[i + 2]
            i += 3

            if (!isSettled && tau < bTau) break
            val reveal = if (isSettled) 1f else ((tau - bTau) / ORNAMENT_BLOOM_TAU).coerceIn(0f, 1f)
            val radius = (0.044f + swell * 0.016f) * reveal

            if (!reduced) {
                beadPaint.color = LineInk.withAlpha(LineInk.GlowOuter, 0.34f * ageFactor * reveal)
                canvas.drawCircle(bx, by, radius * 2.3f, beadPaint)
            }
            beadPaint.color = LineInk.withAlpha(LineInk.Bead, 0.92f * ageFactor * reveal)
            canvas.drawCircle(bx, by, radius, beadPaint)
        }

        // Four-point starlight glints along flourishes.
        val glints = geom.glints
        var g = 0
        while (g + 2 < glints.size) {
            val gTau = glints[g]
            val gx = glints[g + 1]
            val gy = glints[g + 2]
            g += 3

            if (!isSettled && tau < gTau) break
            val reveal = if (isSettled) 1f else ((tau - gTau) / ORNAMENT_BLOOM_TAU).coerceIn(0f, 1f)
            val twinkle = if (reduced) 1f else (0.78f + 0.22f * sin((tau * 3.2f + g * 1.3f).toDouble()).toFloat())
            val arm = (0.085f + swell * 0.035f) * reveal * twinkle

            glintPaint.strokeWidth = 0.016f
            glintPaint.color = LineInk.withAlpha(LineInk.Glint, 0.88f * ageFactor * reveal)
            canvas.drawLine(gx - arm, gy, gx + arm, gy, glintPaint)
            canvas.drawLine(gx, gy - arm, gx, gy + arm, glintPaint)

            val diag = arm * 0.45f
            glintPaint.strokeWidth = 0.011f
            glintPaint.color = LineInk.withAlpha(LineInk.GlowInner, 0.55f * ageFactor * reveal)
            canvas.drawLine(gx - diag, gy - diag, gx + diag, gy + diag, glintPaint)
            canvas.drawLine(gx - diag, gy + diag, gx + diag, gy - diag, glintPaint)
        }
    }

    private fun drawPenNib(
        canvas: Canvas,
        path: InkPath,
        frame: LineFrame,
        swell: Float,
        reduced: Boolean,
    ) {
        val px = frame.penX
        val py = frame.penY
        val coreR = 0.044f + swell * 0.018f

        if (!reduced) {
            // Wide celestial outer bloom.
            nibPaint.color = LineInk.withAlpha(LineInk.GlowOuter, 0.28f + swell * 0.16f)
            canvas.drawCircle(px, py, coreR * 4.4f, nibPaint)

            // Tighter inner halo.
            nibPaint.color = LineInk.withAlpha(LineInk.GlowInner, 0.52f + swell * 0.18f)
            canvas.drawCircle(px, py, coreR * 2.2f, nibPaint)

            // Subtle directional comet tail along pen travel vector.
            val tx = path.tangentXAt(frame.tau)
            val ty = path.tangentYAt(frame.tau)
            if (hypot(tx, ty) > 0.01f) {
                val tailLen = coreR * (3.2f + swell * 1.8f)
                inkPaint.strokeWidth = coreR * 1.15f
                inkPaint.color = LineInk.withAlpha(LineInk.NibHot, 0.62f)
                canvas.drawLine(px - tx * tailLen, py - ty * tailLen, px, py, inkPaint)
            }
        }

        // White-hot nib core.
        nibPaint.color = LineInk.NibHot
        canvas.drawCircle(px, py, coreR, nibPaint)
    }

    private companion object {
        /** Max prepared glow path arrays kept in memory (matches LineComposition's 8-section cache). */
        const val MAX_PREPARED_PATHS = 12

        /** Extra viewport margin in em so wide glows never clip abruptly at screen edges. */
        const val CULL_MARGIN_EM = 1.4f

        /** Maximum historical sections considered for on-screen rendering. */
        const val MAX_BACK_SECTIONS = 14

        /** Pen-time span over which motif beads and glints bloom open once touched. */
        const val ORNAMENT_BLOOM_TAU = 0.35f
    }
}
