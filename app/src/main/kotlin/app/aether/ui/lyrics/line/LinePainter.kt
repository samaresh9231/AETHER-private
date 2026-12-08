// Ported from PODIUM (feature/nowplaying/line, GPL-3.0).
// Enhanced for AETHER with spatial 3D depth parallax, nib glow, and beat-reactive strokes.
package app.aether.ui.lyrics.line

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * Visual configuration for drawing an [InkPath] in [LinePainter].
 *
 * All dimensions in [emPx] are scaled relative to the current lyric line's em size so the
 * calligraphy stays crisp across phones, tablets, and high-DPI displays.
 */
internal data class LinePaintStyle(
    val inkColor: Color = Color(0xFFF6F5F2),
    val flourishColor: Color = Color(0xFFD7E3FF),
    val hairColor: Color = Color(0xB8F6F5F2),
    val nibCoreColor: Color = Color(0xFFFFFFFF),
    val glowColor: Color = Color(0xFF8AB4F8),
    val letterWidthEm: Float = 0.056f,
    val hairWidthEm: Float = 0.022f,
    val flourishWidthEm: Float = 0.042f,
    val glowRadiusEm: Float = 0.24f,
    val glowAlpha: Float = 0.58f,
    val parallaxDepthEm: Float = 0.14f,
    val beatPulseStrength: Float = 0.35f,
    val enableNibBlur: Boolean = true,
)

/**
 * Spatial depth & audio energy state passed into [LinePainter] each frame.
 *
 * [tiltX] and [tiltY] should be normalized in `[-1f, 1f]` (e.g., from sensor tilt or pointer/scroll
 * offset). [beatEnergy] should be in `[0f, 1f]` where `0f` is calm and `1f` is a strong beat/peak.
 */
internal data class LineVisualState(
    val revealTau: Float,
    val tiltX: Float = 0f,
    val tiltY: Float = 0f,
    val beatEnergy: Float = 0f,
    val ageFade: Float = 1f,
)

/**
 * Renders an [InkPath] with spatial 3D parallax offset, multi-pass nib glow, and beat-reactive
 * stroke thickness.
 *
 * Designed for low overhead in Compose `DrawScope`: reuses a single [AndroidPath] instance across
 * glow strokes and avoids per-frame collection allocations.
 */
internal class LinePainter(
    private val style: LinePaintStyle = LinePaintStyle(),
) {
    private val scratchPath = AndroidPath()
    private val glowPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        isDither = true
        this.style = AndroidPaint.Style.STROKE
        strokeCap = AndroidPaint.Cap.ROUND
        strokeJoin = AndroidPaint.Join.ROUND
    }
    private var cachedBlurRadiusPx: Float = -1f
    private var cachedBlurColor: Int = 0

    /**
     * Draws [path] at origin ([originX], [originY]) with scale [emPx] according to [state].
     */
    fun draw(
        drawScope: DrawScope,
        path: InkPath,
        originX: Float,
        originY: Float,
        emPx: Float,
        state: LineVisualState,
    ) {
        if (path.count == 0 || emPx <= 0f) return

        val tau = state.revealTau.coerceAtLeast(0f)
        if (tau <= 0f) return

        val beat = state.beatEnergy.coerceIn(0f, 1f)
        val fade = state.ageFade.coerceIn(0f, 1f)
        if (fade <= 0.005f) return

        val beatScale = 1f + beat * style.beatPulseStrength
        val depthShift = style.parallaxDepthEm * emPx
        val parallaxX = state.tiltX.coerceIn(-1f, 1f) * depthShift
        val parallaxY = state.tiltY.coerceIn(-1f, 1f) * depthShift

        val baseX = originX + parallaxX
        val baseY = originY + parallaxY

        // 1. Pre-baked glow strokes behind the ink (D-82), revealed up to [tau].
        if (path.glowStrokes.isNotEmpty() && style.glowAlpha > 0.005f) {
            drawGlowStrokes(
                drawScope = drawScope,
                path = path,
                baseX = baseX,
                baseY = baseY,
                emPx = emPx,
                tau = tau,
                beat = beat,
                fade = fade,
            )
        }

        // 2. Crisp inked segments revealed up to [tau].
        drawInkRuns(
            drawScope = drawScope,
            path = path,
            baseX = baseX,
            baseY = baseY,
            emPx = emPx,
            tau = tau,
            beatScale = beatScale,
            fade = fade,
        )

        // 3. Hot nib highlight at the active tip when still drawing within [path.length].
        if (tau < path.length && path.inkAt(tau)) {
            drawNibTip(
                drawScope = drawScope,
                path = path,
                baseX = baseX,
                baseY = baseY,
                emPx = emPx,
                tau = tau,
                beat = beat,
                fade = fade,
            )
        }
    }

    private fun drawGlowStrokes(
        drawScope: DrawScope,
        path: InkPath,
        baseX: Float,
        baseY: Float,
        emPx: Float,
        tau: Float,
        beat: Float,
        fade: Float,
    ) {
        val gxs = path.glowXs
        val gys = path.glowYs
        val gTau = path.glowTau
        val strokes = path.glowStrokes
        if (gxs.size < 2 || strokes.size < 3) return

        val glowRadiusPx = max(1f, style.glowRadiusEm * emPx * (1f + beat * 0.45f * style.beatPulseStrength))
        val effectiveAlpha = (style.glowAlpha * fade * (0.85f + 0.25f * beat)).coerceIn(0f, 1f)
        val argbColor = style.glowColor.copy(alpha = effectiveAlpha).toArgb()

        val canvas = drawScope.drawContext.canvas.nativeCanvas
        if (style.enableNibBlur) {
            if (abs(glowRadiusPx - cachedBlurRadiusPx) > 0.5f || argbColor != cachedBlurColor) {
                glowPaint.maskFilter = BlurMaskFilter(glowRadiusPx, BlurMaskFilter.Blur.NORMAL)
                cachedBlurRadiusPx = glowRadiusPx
                cachedBlurColor = argbColor
            }
        } else {
            glowPaint.maskFilter = null
        }

        glowPaint.color = argbColor
        glowPaint.strokeWidth = max(1.5f, style.flourishWidthEm * emPx * (1.35f + beat * 0.35f))

        var i = 0
        while (i + 2 < strokes.size) {
            val first = strokes[i]
            val last = strokes[i + 1]
            i += 3

            if (first >= last || last >= gTau.size) continue
            if (gTau[first] > tau) continue

            scratchPath.rewind()
            var added = 0
            for (v in first until last) {
                val t0 = gTau[v]
                val t1 = gTau[v + 1]
                val x0 = baseX + gxs[v] * emPx
                val y0 = baseY + gys[v] * emPx

                if (tau >= t1) {
                    if (added == 0) scratchPath.moveTo(x0, y0)
                    else scratchPath.lineTo(x0, y0)
                    added++

                    if (v + 1 == last) {
                        scratchPath.lineTo(baseX + gxs[last] * emPx, baseY + gys[last] * emPx)
                        added++
                    }
                } else {
                    val frac = if (t1 <= t0) 1f else ((tau - t0) / (t1 - t0)).coerceIn(0f, 1f)
                    val ix = x0 + (baseX + gxs[v + 1] * emPx - x0) * frac
                    val iy = y0 + (baseY + gys[v + 1] * emPx - y0) * frac
                    if (added == 0) scratchPath.moveTo(x0, y0)
                    else scratchPath.lineTo(x0, y0)
                    scratchPath.lineTo(ix, iy)
                    added += 2
                    break
                }
            }

            if (added >= 2) {
                canvas.drawPath(scratchPath, glowPaint)
            }
        }
    }

    private fun drawInkRuns(
        drawScope: DrawScope,
        path: InkPath,
        baseX: Float,
        baseY: Float,
        emPx: Float,
        tau: Float,
        beatScale: Float,
        fade: Float,
    ) {
        val runs = path.runs
        val segTau = path.tau
        val lines = path.lines
        if (runs.size < 3 || lines.size < 4) return

        var idx = 0
        while (idx + 2 < runs.size) {
            val startSeg = runs[idx]
            val endSegExclusive = runs[idx + 1]
            val kind = runs[idx + 2].toByte()
            idx += 3

            if (kind == Ink.LIFT || startSeg >= endSegExclusive) continue
            if (segTau[startSeg] > tau) continue

            val strokeWidthPx = strokeWidthForKind(kind, emPx, beatScale)
            val color = colorForKind(kind, fade)

            var seg = startSeg
            while (seg < endSegExclusive) {
                val sStartTau = segTau[seg]
                val sEndTau = segTau[seg + 1]
                if (sStartTau > tau) break

                val baseIdx = seg * 4
                val sx0 = baseX + lines[baseIdx] * emPx
                val sy0 = baseY + lines[baseIdx + 1] * emPx
                val sx1 = baseX + lines[baseIdx + 2] * emPx
                val sy1 = baseY + lines[baseIdx + 3] * emPx

                if (tau >= sEndTau) {
                    drawScope.drawLine(
                        color = color,
                        start = Offset(sx0, sy0),
                        end = Offset(sx1, sy1),
                        strokeWidth = strokeWidthPx,
                        cap = StrokeCap.Round,
                    )
                } else {
                    val frac = if (sEndTau <= sStartTau) 1f else ((tau - sStartTau) / (sEndTau - sStartTau)).coerceIn(0f, 1f)
                    val px = sx0 + (sx1 - sx0) * frac
                    val py = sy0 + (sy1 - sy0) * frac
                    drawScope.drawLine(
                        color = color,
                        start = Offset(sx0, sy0),
                        end = Offset(px, py),
                        strokeWidth = strokeWidthPx,
                        cap = StrokeCap.Round,
                    )
                    break
                }
                seg++
            }
        }
    }

    private fun drawNibTip(
        drawScope: DrawScope,
        path: InkPath,
        baseX: Float,
        baseY: Float,
        emPx: Float,
        tau: Float,
        beat: Float,
        fade: Float,
    ) {
        val rawX = path.xAt(tau)
        val rawY = path.yAt(tau)
        val tipX = baseX + rawX * emPx
        val tipY = baseY + rawY * emPx

        val prevTau = (tau - 0.02f).coerceAtLeast(0f)
        val dx = rawX - path.xAt(prevTau)
        val dy = rawY - path.yAt(prevTau)
        val dirLen = hypot(dx, dy)

        val coreRadius = max(2f, (style.letterWidthEm * 0.65f + beat * 0.025f) * emPx)
        val haloRadius = coreRadius * (2.2f + beat * 0.9f)

        drawScope.drawCircle(
            color = style.glowColor.copy(alpha = (0.42f * fade * (0.8f + 0.4f * beat)).coerceIn(0f, 1f)),
            radius = haloRadius,
            center = Offset(tipX, tipY),
            blendMode = BlendMode.Plus,
        )

        drawScope.drawCircle(
            color = style.nibCoreColor.copy(alpha = (0.95f * fade).coerceIn(0f, 1f)),
            radius = coreRadius,
            center = Offset(tipX, tipY),
            blendMode = BlendMode.Plus,
        )

        // Subtle directional streak along travel vector for high-speed pen motion.
        if (dirLen > 0.0005f) {
            val tx = dx / dirLen
            val ty = dy / dirLen
            val tailLen = coreRadius * (1.4f + beat * 1.1f)
            drawScope.drawLine(
                color = style.nibCoreColor.copy(alpha = (0.55f * fade).coerceIn(0f, 1f)),
                start = Offset(tipX - tx * tailLen, tipY - ty * tailLen),
                end = Offset(tipX, tipY),
                strokeWidth = max(1.5f, coreRadius * 0.85f),
                cap = StrokeCap.Round,
                blendMode = BlendMode.Plus,
            )
        }
    }

    private fun strokeWidthForKind(kind: Byte, emPx: Float, beatScale: Float): Float {
        val baseEm = when (kind) {
            Ink.HAIR -> style.hairWidthEm
            Ink.FLOURISH -> style.flourishWidthEm
            else -> style.letterWidthEm
        }
        return max(1f, baseEm * emPx * beatScale)
    }

    private fun colorForKind(kind: Byte, fade: Float): Color {
        val raw = when (kind) {
            Ink.HAIR -> style.hairColor
            Ink.FLOURISH -> style.flourishColor
            else -> style.inkColor
        }
        return raw.copy(alpha = (raw.alpha * fade).coerceIn(0f, 1f))
    }

    private fun Color.toArgb(): Int {
        val a = (alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
        val r = (red * 255f + 0.5f).toInt().coerceIn(0, 255)
        val g = (green * 255f + 0.5f).toInt().coerceIn(0, 255)
        val b = (blue * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Optional helper to draw a subtle debug/preview bounding ring if needed during UI tuning. */
    fun drawBoundsOutline(
        drawScope: DrawScope,
        path: InkPath,
        originX: Float,
        originY: Float,
        emPx: Float,
        color: Color = Color(0x33FFFFFF),
    ) {
        if (path.count == 0 || emPx <= 0f) return
        val left = originX + path.minX * emPx
        val top = originY + path.minY * emPx
        val width = max(0f, (path.maxX - path.minX) * emPx)
        val height = max(0f, (path.maxY - path.minY) * emPx)
        drawScope.drawRect(
            color = color,
            topLeft = Offset(left, top),
            size = Size(width, height),
            style = Stroke(width = 1f),
        )
    }
}
