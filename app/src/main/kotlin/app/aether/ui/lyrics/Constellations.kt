@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.aether.ui.lyrics

import app.aether.ui.player.isVideo
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.component.DragState
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.Grabber
import app.aether.core.designsystem.component.GridDots
import app.aether.core.designsystem.component.LightCross
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.drawLightCross
import app.aether.core.designsystem.glass.LocalReduceMotion
import app.aether.core.designsystem.theme.FluidPoint
import app.aether.core.designsystem.theme.FluidSpring
import app.aether.core.designsystem.theme.FluidValue
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Sans
import app.aether.core.designsystem.theme.Serif
import app.aether.core.designsystem.theme.Type
import app.aether.core.lyrics.LyricsLine
import app.aether.core.lyrics.WordTiming
import app.aether.core.model.Track
import app.aether.ui.common.Load
import app.aether.ui.common.LocalContainer
import app.aether.ui.lyrics.line.ContinuousLine
import app.aether.ui.lyrics.line.LineScript
import app.aether.ui.player.rememberLyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** The song's words, as the lyrics view finds them ([wordsFor]), asked again when the consent changes. */
@Composable
private fun rememberWords(track: Track): Words {
    val container = LocalContainer.current
    val consent by container.settings.timedLyrics.collectAsStateWithLifecycle()
    val service = rememberLyrics(track, fetch = !track.isVideo)
    val result by produceState<Words>(Words.Waiting, track.id, consent, service) {
        value = wordsFor(container, track, (service as? Load.Ready)?.value, ownPending = service is Load.Loading)
    }
    return result
}

@Composable
fun LyricsStage(
    track: Track,
    pane: DragState,
    following: androidx.compose.runtime.MutableState<Boolean> = remember { androidx.compose.runtime.mutableStateOf(true) },
) {
    val container = LocalContainer.current
    val words = rememberWords(track)
    val position = container.playback.position.collectAsStateWithLifecycle()
    val playback by container.playback.state.collectAsStateWithLifecycle()
    val style by container.settings.lyricsStyle.collectAsStateWithLifecycle()
    val romanise by container.settings.romanise.collectAsStateWithLifecycle()
    val latinFirst by container.settings.latinFirst.collectAsStateWithLifecycle()
    val asLine = style == 1
    val asVerse = style == 2
    val positionNow = remember(container) { { container.playback.positionNow() } }
    val timedLines = (words as? Words.Timed)?.lines
    val glossState = remember(timedLines) { androidx.compose.runtime.mutableStateOf<List<String?>>(emptyList()) }
    LaunchedEffect(timedLines) {
        glossState.value = timedLines?.let { lines -> withContext(Dispatchers.Default) { Romaniser.lines(lines) } }.orEmpty()
    }
    val glosses = glossState.value
    val readable = glosses.any { it != null }
    val shownGlosses = if (romanise && readable) glosses else emptyList()
    Box(Modifier.fillMaxSize().background(Ink.Black)) {
        when (words) {
            Words.Waiting -> GridDots(Modifier.align(Alignment.Center))
            is Words.Timed -> when {
                asLine -> {
                    val lines = remember(words.lines, shownGlosses) {
                        if (shownGlosses.isEmpty()) words.lines
                        else words.lines.mapIndexed { i, l ->
                            shownGlosses.getOrNull(i)?.let { g -> l.copy(text = g, words = emptyList(), background = null) } ?: l
                        }
                    }
                    val script = remember(lines, track.durationMs) { LineScript.synced(lines, track.durationMs) }
                    ContinuousLine(positionNow, script, track.id.toString(), playback.isPlaying, "Lyrics of ${track.title}, written as one line")
                }
                asVerse -> {
                    Verse(
                        words.lines,
                        shownGlosses,
                        positionNow,
                        playback.isPlaying,
                        onSeek = { container.playback.seekTo(it) },
                        onFollowing = { following.value = it },
                        latinFirst = latinFirst,
                        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).padding(top = 44.dp),
                    )
                    Box(Modifier.fillMaxWidth().height(170.dp).align(Alignment.TopCenter).background(Brush.verticalGradient(0.45f to Ink.Black, 1f to Color.Transparent)))
                    Box(Modifier.fillMaxWidth().height(150.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(0f to Color.Transparent, 0.6f to Ink.Black)))
                }
                else -> Constellations(
                    words.lines,
                    if (shownGlosses.isEmpty()) null else Romaniser.japanese(words.lines.map { it.text }),
                    position,
                    playback.isPlaying,
                    Modifier.fillMaxSize(),
                )
            }
            is Words.Untimed -> {
                androidx.compose.runtime.SideEffect { following.value = false }
                Untimed(words.lines, Modifier.fillMaxSize())
            }
            Words.Instrumental -> if (asLine) {
                val script = remember(track.durationMs) { LineScript.instrumental(track.durationMs) }
                ContinuousLine(positionNow, script, track.id.toString(), playback.isPlaying, "Instrumental. This song has no words.")
            } else {
                Quiet("Instrumental", "No words: just listen.", Modifier.align(Alignment.Center))
            }
            is Words.Silent -> Quiet(words.title, words.body, Modifier.align(Alignment.Center))
        }
        Column(
            Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).padding(top = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Grabber(pane, touchHeight = 22.dp)
            Spacer(Modifier.height(8.dp))
            Txt(track.title, Type.Label, color = Ink.Grey, upper = true, maxLines = 1, modifier = Modifier.padding(horizontal = 96.dp))
        }
        if (readable) {
            GlassPill(
                "Latin",
                onClick = { container.settings.setRomanise(!romanise) },
                lit = romanise,
                small = true,
                modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).padding(top = 12.dp, end = 16.dp),
            )
        }
        val credit = when (words) {
            is Words.Timed -> "Words: ${words.credit}" + when {
                words.estimated -> "  ·  timed by AETHER"
                words.lines.any { it.words.isNotEmpty() } -> "  ·  word by word"
                else -> ""
            }
            is Words.Untimed -> "Words: ${words.credit}"
            Words.Instrumental -> if (asLine) "Instrumental" else null
            else -> null
        }
        if (credit != null) {
            Txt(
                credit,
                Type.Label,
                color = Ink.Dim,
                upper = true,
                modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility).padding(bottom = 18.dp),
            )
        }
    }
}

@Composable
private fun Quiet(title: String, body: String, modifier: Modifier) {
    Column(modifier.padding(horizontal = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        LightCross(size = 56.dp, intensity = 0.7f)
        Spacer(Modifier.height(18.dp))
        Txt(title, Type.Display, align = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Txt(body, Type.Body, color = Ink.Grey, align = TextAlign.Center)
    }
}

@Composable
private fun Untimed(lines: List<String>, modifier: Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 120.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        lines.forEach {
            Txt(it, Type.Title.copy(fontSize = 21.sp, lineHeight = 30.sp), color = Ink.White.copy(alpha = 0.85f), align = TextAlign.Center)
        }
    }
}

// Realistic stellar spectral classes (O/B blue-white, A white, F/G ivory, K pale amber).
private val SpectralPalette = listOf(
    Color(0xFFA8C7FF), // B-type blue-white
    Color(0xFFD5E4FF), // A-type cool white
    Color(0xFFF7F9FF), // A/F pure white
    Color(0xFFFFF4DC), // G-type warm white
    Color(0xFFFFD9B0), // K-type pale gold
)

private fun pickSpectralColor(rnd: Random): Color {
    val roll = rnd.nextFloat()
    return when {
        roll < 0.22f -> SpectralPalette[0]
        roll < 0.48f -> SpectralPalette[1]
        roll < 0.76f -> SpectralPalette[2]
        roll < 0.91f -> SpectralPalette[3]
        else -> SpectralPalette[4]
    }
}

/** A word's star with realistic spectral tint, apparent magnitude, and subtle orbital phase. */
private class Star(
    val at: Offset,
    val word: String,
    val start: Long,
    val reading: String,
    val spectral: Color,
    val magnitude: Float,
    val phase: Float,
)

/** A line's constellation: its stars, centre, and active time window. */
private class Figure(val centre: Offset, val stars: List<Star>, val start: Long, val end: Long)

private fun chart(lines: List<LyricsLine>, w: Float, h: Float, japanese: Boolean?): List<Figure> {
    val figures = ArrayList<Figure>()
    var centre = Offset.Zero
    var heading = 0f
    var n = 0
    lines.forEachIndexed { i, line ->
        if (line.text.isBlank()) return@forEachIndexed
        val next = lines.drop(i + 1).firstOrNull()?.startMs
        val units = WordTiming.units(line, next)
        if (units.isEmpty()) return@forEachIndexed
        val end = WordTiming.end(line, next)
        val rnd = Random(i * 7919 + 17)
        if (n > 0) {
            heading = (heading + (rnd.nextFloat() - 0.5f) * 2.1f).coerceIn(-1.25f, 1.25f)
            centre += Offset(cos(heading), sin(heading) * 0.85f) * (w * 0.95f)
        }
        val k = units.size
        val spread = min(w * 0.74f, k * w * 0.15f)
        var y = 0f
        val stars = units.mapIndexed { j, unit ->
            val x = if (k == 1) 0f else -spread / 2f + spread * j / (k - 1) + (rnd.nextFloat() - 0.5f) * w * 0.05f
            y = (y + (rnd.nextFloat() - 0.5f) * h * 0.16f).coerceIn(-h * 0.17f, h * 0.17f)
            val reading = japanese?.let { Romaniser.romanise(unit.text, it) } ?: unit.text
            val spectral = pickSpectralColor(rnd)
            val magnitude = 0.88f + rnd.nextFloat() * 0.34f
            val phase = rnd.nextFloat() * (2f * PI.toFloat())
            Star(centre + Offset(x, y), unit.text, unit.startMs, reading, spectral, magnitude, phase)
        }
        figures += Figure(centre, stars, line.startMs, end)
        n++
    }
    return figures
}

/** Multi-depth background stars with realistic atmospheric scintillation. */
private class SkyStar(
    val x: Float,
    val y: Float,
    val r: Float,
    val a: Float,
    val depth: Float,
    val color: Color,
    val phase: Float,
    val freq1: Float,
    val freq2: Float,
    val bright: Boolean,
)

/** Deep-space Milky Way / nebula dust cloud anchored at slow parallax. */
private class NebulaCloud(
    val x: Float,
    val y: Float,
    val extent: Float,
    val stretch: Float,
    val alpha: Float,
    val color: Color,
)

private val CameraSpring = FluidSpring(1.15f, 0.78f)
private val ZoomSpring = FluidSpring(0.7f, 0.82f)
private val PopSpring = FluidSpring(0.52f, 0.62f)
private val BloomSpring = FluidSpring(0.38f, 0.82f)
private val FadeSpring = FluidSpring(0.34f, 1f)
private val DrawSpring = FluidSpring(0.5f, 1f)
private val DimSpring = FluidSpring(0.95f, 1f)

private data class LabelKey(val big: Boolean, val text: String)

/**
 * Pre-rendered optical astrophotography sprites stamped with additive light:
 * - [cross]: sharp primary + faint 45-degree secondary diffraction spikes with Airy disk core
 * - [glow]: multi-stop atmospheric corona around active stars and lyrics
 * - [core]: crisp pinpoint stellar core for bright background stars and line sparks
 * - [nebula]: ultra-soft cosmic dust puff for the Milky Way backdrop
 */
private class Sprites(
    val cross: ImageBitmap,
    val glow: ImageBitmap,
    val core: ImageBitmap,
    val nebula: ImageBitmap,
)

private fun makeSprites(density: Density): Sprites {
    fun paint(px: Int, block: DrawScope.() -> Unit): ImageBitmap {
        val image = ImageBitmap(px, px)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), Size(px.toFloat(), px.toFloat()), block)
        return image
    }

    val cross = paint(256) {
        val r = size.minDimension / 2f
        // Faint atmospheric optical halo
        drawCircle(
            Brush.radialGradient(
                0f to Color.White.copy(alpha = 0.95f),
                0.08f to Color(0xFFDCEBFF).copy(alpha = 0.65f),
                0.24f to Color(0xFF9BBFFF).copy(alpha = 0.16f),
                0.55f to Color(0xFF6B8FD9).copy(alpha = 0.03f),
                1f to Color.Transparent,
                center = center,
                radius = r,
            ),
            radius = r,
        )
        // Subtle 45-degree secondary diffraction spikes (telescope spider vanes)
        rotate(45f, pivot = center) {
            drawLightCross(intensity = 0.34f, centre = center, extent = size.minDimension * 0.62f)
        }
        // Primary AETHER diffraction cross
        drawLightCross(intensity = 1f, centre = center, extent = size.minDimension)
        // Hot incandescent Airy core
        drawCircle(
            Brush.radialGradient(
                0f to Color.White,
                0.55f to Color.White.copy(alpha = 0.85f),
                1f to Color.Transparent,
                center = center,
                radius = r * 0.09f,
            ),
            radius = r * 0.09f,
        )
    }

    val glow = paint(192) {
        val r = size.minDimension / 2f
        drawCircle(
            Brush.radialGradient(
                0f to Color.White,
                0.22f to Color.White.copy(alpha = 0.45f),
                0.55f to Color.White.copy(alpha = 0.11f),
                1f to Color.Transparent,
                center = center,
                radius = r,
            ),
            radius = r,
        )
    }

    val core = paint(64) {
        val r = size.minDimension / 2f
        drawCircle(
            Brush.radialGradient(
                0f to Color.White,
                0.3f to Color.White.copy(alpha = 0.72f),
                0.7f to Color.White.copy(alpha = 0.14f),
                1f to Color.Transparent,
                center = center,
                radius = r,
            ),
            radius = r,
        )
    }

    val nebula = paint(256) {
        val r = size.minDimension / 2f
        drawCircle(
            Brush.radialGradient(
                0f to Color.White.copy(alpha = 0.55f),
                0.35f to Color.White.copy(alpha = 0.25f),
                0.7f to Color.White.copy(alpha = 0.07f),
                1f to Color.Transparent,
                center = center,
                radius = r,
            ),
            radius = r,
        )
    }

    return Sprites(cross, glow, core, nebula)
}

private fun DrawScope.stamp(
    image: ImageBitmap,
    at: Offset,
    extent: Float,
    alpha: Float,
    stretch: Float = 1f,
    tint: Color? = null,
) {
    if (alpha <= 0.004f || extent <= 0.5f) return
    val sx = extent * stretch / image.width
    val sy = extent / image.height
    withTransform({
        translate(at.x - extent * stretch / 2f, at.y - extent / 2f)
        scale(sx, sy, pivot = Offset.Zero)
    }) {
        drawImage(
            image = image,
            alpha = alpha.coerceAtMost(1f),
            colorFilter = tint?.let { ColorFilter.tint(it, BlendMode.Modulate) },
            blendMode = BlendMode.Plus,
        )
    }
}

private fun FluidSpring.progress(ms: Long): Float = if (ms <= 0) 0f else (1f + solve(-1f, 0f, ms / 1000f).first)

@Composable
private fun Constellations(
    lines: List<LyricsLine>,
    japanese: Boolean?,
    position: State<Long>,
    playing: Boolean,
    modifier: Modifier,
) {
    val measurer = rememberTextMeasurer()
    val reduce = LocalReduceMotion.current
    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val figures = remember(lines, w, h, japanese) { chart(lines, w, h, japanese) }

        // 3-layer starfield: deep pinpoint dust, mid colored stars, and bright foreground beacons.
        val skyStars = remember(w, h) {
            val rnd = Random(2026)
            buildList {
                // Far deep field (130 tiny faint stars)
                repeat(130) {
                    add(
                        SkyStar(
                            x = rnd.nextFloat() * w,
                            y = rnd.nextFloat() * h,
                            r = 0.45f + rnd.nextFloat() * 0.65f,
                            a = 0.06f + rnd.nextFloat() * 0.18f,
                            depth = 0.08f,
                            color = pickSpectralColor(rnd),
                            phase = rnd.nextFloat() * 6.283f,
                            freq1 = 0.5f + rnd.nextFloat() * 0.7f,
                            freq2 = 1.1f + rnd.nextFloat() * 1.1f,
                            bright = false,
                        )
                    )
                }
                // Mid field (85 medium spectral stars)
                repeat(85) {
                    add(
                        SkyStar(
                            x = rnd.nextFloat() * w,
                            y = rnd.nextFloat() * h,
                            r = 0.8f + rnd.nextFloat() * 0.9f,
                            a = 0.16f + rnd.nextFloat() * 0.34f,
                            depth = 0.22f,
                            color = pickSpectralColor(rnd),
                            phase = rnd.nextFloat() * 6.283f,
                            freq1 = 0.75f + rnd.nextFloat() * 0.95f,
                            freq2 = 1.7f + rnd.nextFloat() * 1.5f,
                            bright = false,
                        )
                    )
                }
                // Bright foreground stars (20 with subtle diffraction flare)
                repeat(20) {
                    add(
                        SkyStar(
                            x = rnd.nextFloat() * w,
                            y = rnd.nextFloat() * h,
                            r = 1.2f + rnd.nextFloat() * 0.85f,
                            a = 0.42f + rnd.nextFloat() * 0.38f,
                            depth = 0.40f,
                            color = pickSpectralColor(rnd),
                            phase = rnd.nextFloat() * 6.283f,
                            freq1 = 1.1f + rnd.nextFloat() * 1.2f,
                            freq2 = 2.6f + rnd.nextFloat() * 1.8f,
                            bright = true,
                        )
                    )
                }
            }
        }

        // Subtle deep-space Milky Way nebula clouds
        val nebulae = remember(w, h) {
            val base = max(w, h)
            listOf(
                NebulaCloud(w * 0.22f, h * 0.32f, base * 0.85f, 1.55f, 0.075f, Color(0xFF1A2F5C)),
                NebulaCloud(w * 0.76f, h * 0.58f, base * 0.95f, 1.4f, 0.065f, Color(0xFF281F4D)),
                NebulaCloud(w * 0.50f, h * 0.45f, base * 0.78f, 1.8f, 0.045f, Color(0xFF1F3B52)),
                NebulaCloud(w * 0.15f, h * 0.78f, base * 0.70f, 1.35f, 0.042f, Color(0xFF3A293F)),
                NebulaCloud(w * 0.84f, h * 0.20f, base * 0.65f, 1.5f, 0.052f, Color(0xFF17274A)),
            )
        }

        val labels = remember(lines) { HashMap<LabelKey, TextLayoutResult>() }
        val density = LocalDensity.current
        val sprites = remember(density) { makeSprites(density) }

        var clock by remember { mutableLongStateOf(position.value) }
        val camera = remember(figures) { FluidPoint(figures.firstOrNull()?.centre ?: Offset.Zero, CameraSpring) }
        val zoom = remember(figures) { FluidValue(1f, ZoomSpring, unit = 1f / 400f) }
        var frame by remember { mutableLongStateOf(0L) }
        var seconds by remember { mutableFloatStateOf(0f) }

        LaunchedEffect(figures, playing, reduce) {
            var measuredUpTo = -1
            var base = position.value
            var baseAt = withFrameNanos { it }
            var last = baseAt
            while (true) {
                val now = withFrameNanos { it }
                val posNow = position.value
                val jumped = abs(posNow - base) > 2500L
                if (posNow != base) {
                    base = posNow
                    baseAt = now
                }
                clock = if (playing) base + (now - baseAt) / 1_000_000 else base
                val dt = ((now - last) / 1e9f).coerceIn(0f, 0.1f)
                last = now
                if (!reduce) seconds += dt

                val current = figures.indexOfLast { it.start <= clock }.coerceAtLeast(0)
                if (current != measuredUpTo) {
                    measuredUpTo = current
                    for (fi in current..minOf(current + 2, figures.lastIndex)) {
                        figures[fi].stars.forEach { star ->
                            label(measurer, labels, star.word, big = true, density = density)
                            label(measurer, labels, star.reading, big = false, density = density)
                        }
                    }
                }

                val target = figures.getOrNull(current)?.centre ?: Offset.Zero
                if (reduce) {
                    camera.snap(target)
                } else if (jumped) {
                    camera.snap(target)
                    zoom.retarget(1f)
                    zoom.step(dt)
                } else {
                    camera.retarget(target)
                    camera.step(dt)
                    val speed = hypot(camera.velocity.x, camera.velocity.y)
                    zoom.retarget(1f - (speed / (w * 3.1f)).coerceIn(0f, 0.15f))
                    zoom.step(dt)
                }
                frame++
                if (!playing && (reduce || (hypot(camera.velocity.x, camera.velocity.y) < 1f && zoom.resting))) break
            }
        }

        Canvas(Modifier.fillMaxSize()) {
            frame
            val t = clock
            val cam = camera.value
            val k = if (reduce) 1f else zoom.value
            val focus = Offset(size.width / 2f, size.height * 0.47f)
            val origin = focus - cam

            // 1. Deep atmospheric night-sky backdrop (subtle cosmic navy core fading to obsidian edges)
            drawRect(
                Brush.radialGradient(
                    0f to Color(0xFF070B14),
                    0.58f to Color(0xFF030509),
                    1f to Color.Black,
                    center = focus,
                    radius = max(size.width, size.height) * 0.85f,
                )
            )

            // 2. Ultra-slow Milky Way nebula clouds (0.06x parallax)
            nebulae.forEach { n ->
                val px = ((n.x - cam.x * 0.06f) % size.width + size.width) % size.width
                val py = ((n.y - cam.y * 0.06f) % size.height + size.height) % size.height
                stamp(sprites.nebula, Offset(px, py), n.extent, n.alpha, stretch = n.stretch, tint = n.color)
            }

            // 3. Multi-depth parallax starfield with realistic dual-frequency scintillation
            skyStars.forEach { d ->
                val px = ((d.x - cam.x * d.depth) % size.width + size.width) % size.width
                val py = ((d.y - cam.y * d.depth) % size.height + size.height) % size.height
                val twinkle = if (reduce) {
                    0.85f
                } else {
                    val wave1 = sin(seconds * d.freq1 + d.phase)
                    val wave2 = sin(seconds * d.freq2 + d.phase * 1.73f)
                    (0.58f + 0.28f * wave1 + 0.14f * wave1 * wave2).coerceIn(0.2f, 1.15f)
                }
                val alpha = (d.a * twinkle).coerceIn(0f, 1f)
                val pos = Offset(px, py)
                if (d.bright) {
                    stamp(sprites.cross, pos, (9.dp.toPx() + d.r * 3.5f) * (0.85f + 0.25f * twinkle), alpha * 0.55f, tint = d.color)
                    stamp(sprites.core, pos, d.r * 4.5f, alpha * 0.85f, tint = d.color)
                } else {
                    drawCircle(d.color.copy(alpha = alpha), radius = d.r, center = pos)
                }
            }

            // 4. Ambient shooting star (one brief streak every ~8.5 seconds)
            if (!reduce && playing) {
                drawShootingStar(seconds, sprites)
            }

            if (figures.isEmpty()) return@Canvas

            // 5. Constellation figures
            scale(k, k, pivot = focus) {
                val current = figures.indexOfLast { it.start <= t }

                // Faint starlight preview of the upcoming constellation before its first word lands
                val nextIdx = if (current >= 0) current + 1 else 0
                figures.getOrNull(nextIdx)?.let { nextFig ->
                    val leadMs = nextFig.start - t
                    if (leadMs in 1..2000) {
                        val leadProgress = 1f - (leadMs / 2000f)
                        val leadAlpha = leadProgress * leadProgress * 0.24f
                        nextFig.stars.forEach { s ->
                            val at = origin + s.at
                            stamp(sprites.core, at, 8.dp.toPx() * s.magnitude, leadAlpha, tint = s.spectral)
                            stamp(sprites.cross, at, 14.dp.toPx() * s.magnitude, leadAlpha * 0.7f, tint = s.spectral)
                        }
                    }
                }

                val from = max(0, current - 3)
                val to = min(figures.lastIndex, max(current, 0))
                for (fi in from..to) {
                    val f = figures[fi]
                    val alpha = when {
                        fi == current -> 1f
                        fi == current - 1 -> 1f - 0.72f * DimSpring.progress(t - figures[current].start)
                        fi < current -> 0.28f / (current - fi)
                        else -> 0f
                    }
                    if (alpha <= 0.01f) continue
                    drawFigure(f, fi == current, t, seconds, reduce, alpha, origin, measurer, labels, sprites)
                }
            }
        }
    }
}

/** Brief, physically tapered meteor streaking across the upper sky. */
private fun DrawScope.drawShootingStar(seconds: Float, sprites: Sprites) {
    val cycle = 8.5f
    val duration = 0.65f
    val local = seconds % cycle
    if (local > duration) return
    val id = (seconds / cycle).toInt()
    val rnd = Random(id * 3571 + 91)
    val startX = size.width * (0.15f + rnd.nextFloat() * 0.75f)
    val startY = size.height * (0.06f + rnd.nextFloat() * 0.34f)
    val dirX = if (startX > size.width * 0.5f) -1f else 1f
    val angle = (0.32f + rnd.nextFloat() * 0.36f)
    val travel = min(size.width, size.height) * (0.34f + rnd.nextFloat() * 0.22f)

    val p = local / duration
    val ease = 1f - (1f - p) * (1f - p)
    val fade = sin(p * PI.toFloat()).coerceIn(0f, 1f)
    val dx = cos(angle) * dirX
    val dy = sin(angle)

    val head = Offset(startX + dx * travel * ease, startY + dy * travel * ease)
    val tailLen = travel * 0.36f * (1f - 0.35f * p)
    val tail = Offset(head.x - dx * tailLen, head.y - dy * tailLen)
    if (hypot(head.x - tail.x, head.y - tail.y) < 2f) return

    drawLine(
        brush = Brush.linearGradient(
            colors = listOf(Color.Transparent, Color(0xFFA8C7FF).copy(alpha = 0.28f * fade), Color.White.copy(alpha = 0.72f * fade)),
            start = tail,
            end = head,
        ),
        start = tail,
        end = head,
        strokeWidth = 1.4.dp.toPx(),
        cap = StrokeCap.Round,
        blendMode = BlendMode.Plus,
    )
    stamp(sprites.core, head, 10.dp.toPx(), 0.75f * fade, tint = Color(0xFFDCEBFF))
}

/** One constellation at [t]: spectral-blended light filaments, diffraction stars, optical halos, and crisp lyrics. */
private fun DrawScope.drawFigure(
    f: Figure,
    live: Boolean,
    t: Long,
    seconds: Float,
    reduceMotion: Boolean,
    alpha: Float,
    origin: Offset,
    measurer: TextMeasurer,
    labels: HashMap<LabelKey, TextLayoutResult>,
    sprites: Sprites,
) {
    val shown = if (live) f.stars.count { it.start <= t } else f.stars.size
    if (shown == 0) return

    // Subtle lock-in energy pulse across the whole constellation once the line completes
    val completed = !live || t >= f.end
    val lockPulse = if (completed && !reduceMotion) {
        val sinceEnd = (t - f.end).coerceAtLeast(0L)
        if (sinceEnd < 750L) sin((sinceEnd / 750f) * PI.toFloat()) * 0.38f else 0f
    } else 0f

    val glowWidth = (7.dp + 3.dp * lockPulse).toPx()
    val lineWidth = (1.1.dp + 0.6.dp * lockPulse).toPx()

    fun starPos(idx: Int): Offset {
        val s = f.stars[idx]
        val drift = if (reduceMotion) Offset.Zero else Offset(
            x = sin(seconds * 0.65f + s.phase) * 1.3.dp.toPx(),
            y = cos(seconds * 0.52f + s.phase * 1.2f) * 1.3.dp.toPx(),
        )
        return origin + s.at + drift
    }

    // 1. Connecting starlight filaments with spectral color blend and comet-tip drawing spark
    for (j in 1 until shown) {
        val prevStar = f.stars[j - 1]
        val currStar = f.stars[j]
        val a = starPos(j - 1)
        val b = starPos(j)
        val reach = if (live) DrawSpring.progress(t - currStar.start).coerceIn(0f, 1f) else 1f
        if (reach <= 0.004f) continue
        val end = a + (b - a) * reach
        val dist = hypot(end.x - a.x, end.y - a.y)
        if (dist < 1f) continue

        // Wide atmospheric light scatter
        drawLine(
            brush = Brush.linearGradient(
                colors = listOf(
                    prevStar.spectral.copy(alpha = (0.09f + lockPulse * 0.14f) * alpha),
                    currStar.spectral.copy(alpha = (0.12f + lockPulse * 0.14f) * alpha),
                ),
                start = a,
                end = end,
            ),
            start = a,
            end = end,
            strokeWidth = glowWidth,
            cap = StrokeCap.Round,
            blendMode = BlendMode.Plus,
        )
        // Crisp star-chart filament tapering slightly near nodes
        drawLine(
            brush = Brush.linearGradient(
                0f to prevStar.spectral.copy(alpha = (0.28f + lockPulse * 0.25f) * alpha),
                0.5f to Color.White.copy(alpha = (0.58f + lockPulse * 0.28f) * alpha),
                1f to currStar.spectral.copy(alpha = (0.45f + lockPulse * 0.25f) * alpha),
                start = a,
                end = end,
            ),
            start = a,
            end = end,
            strokeWidth = lineWidth,
            cap = StrokeCap.Round,
            blendMode = BlendMode.Plus,
        )
        // Leading spark flare while the beam is travelling across space
        if (live && reach < 0.96f) {
            val sparkFade = (1f - reach) * alpha
            stamp(sprites.core, end, 14.dp.toPx(), 0.9f * sparkFade, tint = currStar.spectral)
            stamp(sprites.glow, end, 34.dp.toPx(), 0.28f * sparkFade, tint = currStar.spectral)
        }
    }

    // 2. Stars, optical bloom, and lyric typography
    for (j in 0 until shown) {
        val s = f.stars[j]
        val at = starPos(j)
        val over = if (j + 1 < shown) f.stars[j + 1].start else if (live && t >= f.end) f.end else Long.MAX_VALUE
        val singing = live && t < over
        val small = label(measurer, labels, s.reading, big = false, density = this)
        val shimmer = if (reduceMotion) 1f else (0.90f + 0.10f * sin(seconds * 2.1f + s.phase))

        if (singing) {
            val since = t - s.start
            val pop = PopSpring.progress(since)
            val bloom = BloomSpring.progress(since)
            val seen = FadeSpring.progress(since)

            // Wide atmospheric corona tinted by star's spectral class
            stamp(sprites.glow, at, 220.dp.toPx() * s.magnitude, 0.11f * seen, tint = s.spectral)
            // Subtle expanding optical lens ring when the star ignites
            if (!reduceMotion && bloom < 0.98f) {
                val ringRadius = (12.dp + 32.dp * bloom).toPx() * s.magnitude
                val ringAlpha = (1f - bloom) * 0.22f * seen
                drawCircle(
                    color = s.spectral.copy(alpha = ringAlpha),
                    radius = ringRadius,
                    center = at,
                    style = Stroke(width = 0.9.dp.toPx()),
                    blendMode = BlendMode.Plus,
                )
            }
            // Diffraction cross + incandescent white core
            stamp(sprites.cross, at, 48.dp.toPx() * s.magnitude * (1.65f - 0.65f * bloom) * shimmer, 1f, tint = s.spectral)
            stamp(sprites.core, at, 16.dp.toPx() * s.magnitude, 0.95f * seen)

            val big = label(measurer, labels, s.word, big = true, density = this)
            val grow = 0.72f + 0.28f * pop
            val rise = (1f - pop) * 10.dp.toPx()
            scale(grow, grow, pivot = at) {
                val topLeft = at + Offset(-big.size.width / 2f, -big.size.height - 15.dp.toPx() + rise)
                val wordCenter = topLeft + Offset(big.size.width / 2f, big.size.height / 2f)
                // Soft spectral bloom behind the active lyric for optical depth
                stamp(
                    sprites.glow,
                    wordCenter,
                    big.size.height * 2.3f,
                    0.32f * seen,
                    stretch = (big.size.width / big.size.height.toFloat() * 0.66f).coerceAtLeast(1f),
                    tint = s.spectral,
                )
                drawText(big, color = Color.White, topLeft = topLeft, alpha = seen)
            }
        } else {
            val since = if (over == Long.MAX_VALUE) Long.MAX_VALUE else t - over
            val settled = if (since == Long.MAX_VALUE) 1f else FadeSpring.progress(since)
            val starSize = ((19.dp + 4.dp * lockPulse).toPx() + 22.dp.toPx() * (1f - settled)) * s.magnitude * shimmer

            stamp(sprites.glow, at, 34.dp.toPx() * s.magnitude, (0.14f + lockPulse * 0.12f) * alpha, tint = s.spectral)
            stamp(sprites.cross, at, starSize, (0.76f + lockPulse * 0.22f) * alpha, tint = s.spectral)
            stamp(sprites.core, at, 8.dp.toPx() * s.magnitude, 0.78f * alpha)

            if (settled < 0.999f && live) {
                val big = label(measurer, labels, s.word, big = true, density = this)
                val shrink = 1f - 0.45f * settled
                scale(shrink, shrink, pivot = at) {
                    drawText(
                        big,
                        color = Color.White,
                        topLeft = at + Offset(-big.size.width / 2f, -big.size.height - 15.dp.toPx()),
                        alpha = (1f - settled) * alpha,
                    )
                }
            }
            drawText(
                small,
                color = Ink.Grey,
                topLeft = at + Offset(6.dp.toPx(), 5.dp.toPx()),
                alpha = 0.92f * alpha * settled,
            )
        }
    }
}

private val BigWord = TextStyle(fontFamily = Serif, fontWeight = FontWeight.W500, fontSize = 34.sp, lineHeight = 38.sp)
private val SmallWord = TextStyle(fontFamily = Sans, fontWeight = FontWeight.W500, fontSize = 10.sp, lineHeight = 12.sp)

private fun label(
    measurer: TextMeasurer,
    cache: HashMap<LabelKey, TextLayoutResult>,
    word: String,
    big: Boolean,
    density: Density,
): TextLayoutResult = cache.getOrPut(LabelKey(big, word)) {
    measurer.measure(word, if (big) BigWord else SmallWord, density = density)
}
