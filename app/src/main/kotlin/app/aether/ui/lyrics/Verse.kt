package app.aether.ui.lyrics

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.RuntimeShader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.audiofx.Visualizer
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.aether.core.lyrics.LyricsLine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

// AGSL Hyper-Realistic Beat Fire Shader (Domain-Warped FBM + Flame Tongues + Thermal Ramp)
// Runs on GPU (Android 13+ / API 33+). Intentionally ignores gyro tilt so fire stays locked.
private const val BEAT_FIRE_AGSL = """
uniform float2 iResolution;
uniform float iTime;
uniform float iSurge;     // 0..1.25 one-shot beat surge & retraction curve

float hash(float2 p) {
    p = fract(p * float2(127.1, 311.7));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash(i);
    float b = hash(i + float2(1.0, 0.0));
    float c = hash(i + float2(0.0, 1.0));
    float d = hash(i + float2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float fbm(float2 p) {
    float v = 0.0;
    float a = 0.52;
    float2x2 rot = float2x2(0.80, 0.60, -0.60, 0.80);
    for (int i = 0; i < 5; i++) {
        v += a * noise(p);
        p = rot * p * 2.06 + float2(1.9, 7.4);
        a *= 0.5;
    }
    return v;
}

half4 main(float2 fragCoord) {
    if (iSurge <= 0.005) {
        return half4(0.0);
    }

    float2 res = max(iResolution, float2(1.0, 1.0));
    float2 uv = fragCoord / res;
    // yBot: 0.0 at bottom edge, 1.0 at top edge
    float yBot = 1.0 - uv.y;

    // Covers at most ~half of the display at peak surge and retracts smoothly after the beat
    float maxReach = clamp(iSurge * 0.50, 0.0, 0.54);
    if (yBot > maxReach + 0.14) {
        return half4(0.0);
    }

    float aspect = res.x / res.y;
    // Centered coordinates with no gyro offset
    float2 p = float2((uv.x - 0.5) * aspect, yBot);

    // Upward convective draft + curling flame tongues
    float2 flowCoord = float2(p.x * 3.4, p.y * 4.2 - iTime * 5.2);
    float2 warp1 = float2(
        fbm(flowCoord + float2(0.0, -iTime * 1.4)),
        fbm(flowCoord + float2(4.7, -iTime * 2.1))
    );
    float2 warp2 = float2(
        fbm(flowCoord * 1.55 + 2.8 * warp1 + float2(1.3, -iTime * 2.8)),
        fbm(flowCoord * 1.55 + 2.8 * warp1 + float2(8.1, -iTime * 3.4))
    );

    // Taper flame width upward and pinch toward individual tongues near the tip
    float heightNorm = yBot / max(maxReach, 0.001);
    float xSpread = mix(1.0, 0.58, clamp(heightNorm, 0.0, 1.0));
    float flameTurb = fbm(float2(p.x * 4.2 * xSpread, p.y * 5.5 - iTime * 6.4) + 2.4 * warp2);

    // Multi-burner base distribution across bottom edge
    float burner1 = exp(-pow((uv.x - 0.22) * 3.6, 2.0));
    float burner2 = exp(-pow((uv.x - 0.50) * 3.1, 2.0));
    float burner3 = exp(-pow((uv.x - 0.78) * 3.6, 2.0));
    float baseProfile = clamp(0.55 + 0.65 * max(burner2, max(burner1, burner3)), 0.35, 1.25);

    // Retracting vertical envelope: pulls back toward bottom edge as iSurge drops
    float verticalMask = 1.0 - smoothstep(0.08, max(maxReach, 0.01), yBot);
    verticalMask = pow(verticalMask, 1.35);

    float heat = (flameTurb * 1.18 + 0.22 * warp2.x) * verticalMask * baseProfile * iSurge;
    if (heat <= 0.03) {
        return half4(0.0);
    }

    // Realistic blackbody-inspired fire gradient: deep crimson -> orange -> bright gold -> white-hot base
    float3 deepRed = float3(0.58, 0.05, 0.01);
    float3 flameOrange = float3(1.00, 0.32, 0.02);
    float3 brightGold = float3(1.00, 0.76, 0.18);
    float3 whiteCore = float3(1.00, 0.96, 0.80);

    float3 col = mix(deepRed, flameOrange, smoothstep(0.10, 0.36, heat));
    col = mix(col, brightGold, smoothstep(0.36, 0.66, heat));
    col = mix(col, whiteCore, smoothstep(0.66, 0.96, heat));

    // Hotter core near the bottom edge
    float bottomCore = exp(-yBot * 8.5) * iSurge;
    col = mix(col, whiteCore, clamp(bottomCore * 0.55, 0.0, 0.75));

    float alpha = clamp(smoothstep(0.05, 0.55, heat) * 0.94, 0.0, 0.95);
    return half4(col * alpha, alpha);
}
"""

private data class AtmosphericParticle(
    val xFrac: Float,
    val yFrac: Float,
    val phase: Float,
    val speed: Float,
    val radiusDp: Float,
    val depth: Float,
    val isWarmEmber: Boolean
)

private data class CardSlot(
    val xFrac: Float,
    val yFrac: Float,
    val rotY: Float,
    val rotX: Float,
    val rotZ: Float,
    val restScale: Float
)

// Resting spots sit on the left/right of the subject so Spider-Man stays visible in the middle.
private val CARD_SLOTS = listOf(
    CardSlot(xFrac = -0.31f, yFrac = -0.36f, rotY = 18f, rotX = -8f, rotZ = -4f, restScale = 0.74f),
    CardSlot(xFrac = 0.31f, yFrac = -0.22f, rotY = -18f, rotX = -4f, rotZ = 3.5f, restScale = 0.76f),
    CardSlot(xFrac = -0.31f, yFrac = -0.12f, rotY = 17f, rotX = 5f, rotZ = -3.5f, restScale = 0.72f),
    CardSlot(xFrac = 0.31f, yFrac = 0.30f, rotY = -17f, rotX = 9f, rotZ = 4f, restScale = 0.74f),
    CardSlot(xFrac = -0.31f, yFrac = 0.26f, rotY = 16f, rotX = 9f, rotZ = -3.5f, restScale = 0.72f)
)

// Where the active card flies to (fraction of height, below Spider-Man). 0f = dead center.
private const val FOCUS_Y_FRAC = 0.30f

private fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    val m = if (min < 10L) "0$min" else "$min"
    val s = if (sec < 10L) "0$sec" else "$sec"
    return "$m:$s"
}

private fun findActiveIndex(vLines: List<VLine>, posMs: Long): Int {
    var found = -1
    for (i in vLines.indices) {
        if (vLines[i].timeMs <= posMs) found = i else break
    }
    return found
}

private class TiltState {
    @Volatile var x: Float = 0f
    @Volatile var y: Float = 0f
}

private class BeatDetectorState {
    @Volatile var liveHitStrength: Float = 0f
    @Volatile var hasRealAudioSignal: Boolean = false
}

/**
 * Dual-channel beat detector (Sub-bass FFT flux + Waveform RMS peak).
 * Detects real drum kicks with a fast 240ms cooldown.
 */
@Composable
private fun rememberBeatDetector(playing: Boolean): BeatDetectorState {
    val state = remember { BeatDetectorState() }

    DisposableEffect(playing) {
        if (!playing) {
            state.hasRealAudioSignal = false
            return@DisposableEffect onDispose {}
        }

        var visualizer: Visualizer? = null
        var prevBass = 0f
        var rollingBass = 0.12f
        var rollingWave = 0.12f
        var lastHitMs = 0L

        runCatching {
            val v = Visualizer(0)
            v.captureSize = Visualizer.getCaptureSizeRange()[0].coerceAtLeast(256)
            v.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        visualizer: Visualizer?,
                        waveform: ByteArray?,
                        samplingRate: Int
                    ) {
                        if (waveform == null || waveform.isEmpty()) return
                        var energy = 0f
                        var nonZero = false
                        for (i in waveform.indices step 2) {
                            val centered = (waveform[i].toInt() and 0xFF) - 128
                            if (abs(centered) > 2) nonZero = true
                            energy += abs(centered)
                        }
                        if (!nonZero) return
                        state.hasRealAudioSignal = true

                        val norm = (energy / (waveform.size * 32f)).coerceIn(0f, 1.5f)
                        rollingWave = rollingWave * 0.85f + norm * 0.15f

                        val now = System.currentTimeMillis()
                        if (norm > 0.22f && norm > rollingWave * 1.18f && (now - lastHitMs) > 240L) {
                            lastHitMs = now
                            state.liveHitStrength = (norm * 1.25f).coerceIn(0.65f, 1.3f)
                        }
                    }

                    override fun onFftDataCapture(
                        visualizer: Visualizer?,
                        fft: ByteArray?,
                        samplingRate: Int
                    ) {
                        if (fft == null || fft.size < 16) return
                        var sum = 0f
                        for (bin in 1..6) {
                            val r = fft[bin * 2].toFloat()
                            val i = fft[bin * 2 + 1].toFloat()
                            sum += hypot(r, i)
                        }
                        if (sum > 3f) state.hasRealAudioSignal = true

                        val bass = (sum / (6f * 65f)).coerceIn(0f, 1.8f)
                        val flux = (bass - prevBass).coerceAtLeast(0f)
                        prevBass = bass
                        rollingBass = rollingBass * 0.86f + bass * 0.14f

                        val now = System.currentTimeMillis()
                        val isKick = (bass > 0.28f && bass > rollingBass * 1.15f) || flux > 0.22f
                        if (isKick && (now - lastHitMs) > 240L) {
                            lastHitMs = now
                            state.liveHitStrength = (bass + flux).coerceIn(0.75f, 1.4f)
                        }
                    }
                },
                Visualizer.getMaxCaptureRate(),
                true,
                true
            )
            v.enabled = true
            visualizer = v
        }

        onDispose {
            state.hasRealAudioSignal = false
            runCatching {
                visualizer?.enabled = false
                visualizer?.release()
            }
        }
    }

    return state
}

@Composable
private fun rememberOptionalBackdrop(name: String): ImageBitmap? {
    val context = LocalContext.current
    return remember(context, name) {
        runCatching {
            val res = context.resources
            val id = res.getIdentifier(name, "drawable", context.packageName)
            if (id == 0) return@runCatching null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(res, id, bounds)
            var sample = 1
            while (bounds.outHeight / (sample * 2) >= 2000) sample *= 2

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inScaled = false
            }
            BitmapFactory.decodeResource(res, id, opts)?.asImageBitmap()
        }.getOrNull()
    }
}

@Composable
private fun rememberParallaxTilt(): TiltState {
    val context = LocalContext.current
    val state = remember { TiltState() }

    DisposableEffect(context) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return@DisposableEffect onDispose {}

        val sensor = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return@DisposableEffect onDispose {}

        val isRotVec = sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR ||
            sensor.type == Sensor.TYPE_ROTATION_VECTOR
        val matrix = FloatArray(9)
        var ready = false
        var refX = 0f
        var refY = 0f
        var refZ = 1f
        var baseX = 0f
        var baseY = 0f

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (isRotVec) {
                    SensorManager.getRotationMatrixFromVector(matrix, event.values)
                    if (!ready) {
                        refX = matrix[2]
                        refY = matrix[5]
                        refZ = matrix[8]
                        ready = true
                        return
                    }
                    val dx = -(refX * matrix[0] + refY * matrix[3] + refZ * matrix[6])
                    val dy = -(refX * matrix[1] + refY * matrix[4] + refZ * matrix[7])

                    refX += (matrix[2] - refX) * 0.0025f
                    refY += (matrix[5] - refY) * 0.0025f
                    refZ += (matrix[8] - refZ) * 0.0025f
                    val len = sqrt(refX * refX + refY * refY + refZ * refZ).coerceAtLeast(1e-5f)
                    refX /= len
                    refY /= len
                    refZ /= len

                    state.x = (dx * 3.6f).coerceIn(-1.25f, 1.25f)
                    state.y = (dy * 3.6f).coerceIn(-1.25f, 1.25f)
                } else {
                    val gx = event.values.getOrNull(0) ?: 0f
                    val gy = event.values.getOrNull(1) ?: 0f
                    val gz = event.values.getOrNull(2) ?: 9.81f
                    val mag = sqrt(gx * gx + gy * gy + gz * gz).coerceAtLeast(1e-5f)
                    val nx = -gx / mag
                    val ny = gy / mag
                    if (!ready) {
                        baseX = nx
                        baseY = ny
                        ready = true
                        return
                    }
                    baseX += (nx - baseX) * 0.005f
                    baseY += (ny - baseY) * 0.005f
                    state.x = ((nx - baseX) * 3.4f).coerceIn(-1.25f, 1.25f)
                    state.y = ((ny - baseY) * 3.4f).coerceIn(-1.25f, 1.25f)
                }
            }

            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
        }

        runCatching {
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_FASTEST)
        }.onFailure {
            runCatching {
                manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
            }
        }

        onDispose {
            runCatching { manager.unregisterListener(listener) }
        }
    }

    return state
}

@Composable
fun Verse(
    lines: List<LyricsLine>,
    glosses: List<String?>,
    positionNow: () -> Long,
    playing: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onFollowing: (Boolean) -> Unit = {},
    latinFirst: Boolean = false
) {
    val vLines = remember(lines) { VLine.of(lines) }
    val density = LocalDensity.current.density
    val tilt = rememberParallaxTilt()
    val beatDetector = rememberBeatDetector(playing)
    val backdrop = rememberOptionalBackdrop("spiderman_bg")

    // Precompute fast/high-energy lyric sections once (zero per-frame regex/string allocations)
    val fastLineFlags = remember(vLines) {
        val whitespace = Regex("\\s+")
        BooleanArray(vLines.size) { i ->
            val curr = vLines[i]
            val next = vLines.getOrNull(i + 1)
            val spanMs = ((next?.timeMs ?: (curr.timeMs + 3000L)) - curr.timeMs).coerceAtLeast(400L)
            val words = curr.text.trim().takeIf { it.isNotEmpty() }?.split(whitespace)?.size ?: 1
            val wps = words / (spanMs / 1000f)
            spanMs <= 2700L || wps >= 2.2f
        }
    }

    val fireShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(BEAT_FIRE_AGSL) }.getOrNull()
        } else {
            null
        }
    }

    val rayPath = remember { Path() }

    LaunchedEffect(Unit) {
        onFollowing(true)
    }

    // Primitive state holders for zero-boxing 120fps updates
    var timeSec by remember { mutableFloatStateOf(0f) }
    var tiltX by remember { mutableFloatStateOf(0f) }
    var tiltY by remember { mutableFloatStateOf(0f) }
    var posMs by remember { mutableLongStateOf(0L) }
    var activeIndex by remember { mutableIntStateOf(-1) }
    // One-shot beat surge: shoots up from bottom on beat and retracts smoothly
    var fireSurge by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(vLines, playing) {
        var lastNanos = 0L
        var lastFallbackBeatSlot = -1L

        while (true) {
            withFrameNanos { now ->
                val dt = if (lastNanos != 0L) {
                    ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                } else {
                    0f
                }
                lastNanos = now

                timeSec += if (playing) dt else dt * 0.25f

                // Snappy 120fps-ready gyro tracking
                val k = 1f - exp(-dt * 18f)
                tiltX += (tilt.x - tiltX) * k
                tiltY += (tilt.y - tiltY) * k

                val current = positionNow()
                posMs = current
                val idx = findActiveIndex(vLines, current)
                activeIndex = idx

                // 1. Trigger once per beat hit (when Visualizer receives real audio)
                val liveHit = beatDetector.liveHitStrength
                if (liveHit > 0f) {
                    beatDetector.liveHitStrength = 0f
                    fireSurge = maxOf(fireSurge, liveHit.coerceIn(0.75f, 1.25f))
                } else if (playing && !beatDetector.hasRealAudioSignal && idx in fastLineFlags.indices) {
                    // 2. Fallback beat trigger on fast/drop lyric sections
                    if (fastLineFlags[idx]) {
                        val beatSlot = current / 484L
                        if (beatSlot != lastFallbackBeatSlot) {
                            lastFallbackBeatSlot = beatSlot
                            fireSurge = maxOf(fireSurge, 1.05f)
                        }
                    }
                }

                // Smooth retraction back down after the beat finishes
                fireSurge *= exp(-dt * 6.4f)
            }
        }
    }

    val bgParticles = remember {
        val rng = Random(42)
        List(90) {
            AtmosphericParticle(
                xFrac = rng.nextFloat(),
                yFrac = rng.nextFloat(),
                phase = rng.nextFloat() * 6.28f,
                speed = rng.nextFloat() * 0.7f + 0.2f,
                radiusDp = rng.nextFloat() * 2.4f + 0.8f,
                depth = rng.nextFloat() * 1.1f + 0.35f,
                isWarmEmber = rng.nextFloat() > 0.35f
            )
        }
    }

    val fgBokeh = remember {
        val rng = Random(99)
        List(16) {
            AtmosphericParticle(
                xFrac = rng.nextFloat(),
                yFrac = rng.nextFloat(),
                phase = rng.nextFloat() * 6.28f,
                speed = rng.nextFloat() * 0.45f + 0.15f,
                radiusDp = rng.nextFloat() * 14f + 8f,
                depth = rng.nextFloat() * 1.4f + 1.8f,
                isWarmEmber = rng.nextFloat() > 0.4f
            )
        }
    }

    fun progressFor(index: Int): Float {
        val a = activeIndex
        if (index < a) return 1f
        if (index > a) return 0f
        val curr = vLines.getOrNull(a) ?: return 0f
        val next = vLines.getOrNull(a + 1)
        val start = curr.timeMs
        val end = curr.sungUntilMs ?: next?.timeMs ?: (start + 4000L)
        val span = (end - start).coerceAtLeast(300L)
        return ((posMs - start).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF050609))
            .clip(RectangleShape)
    ) {
        // 1. Hyper-responsive 3D gyro backdrop
        if (backdrop != null) {
            Image(
                bitmap = backdrop,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = 1.24f + sin(timeSec * 0.55f) * 0.025f
                        scaleX = s
                        scaleY = s
                        translationX = -tiltX * 42f * density
                        translationY = -tiltY * 34f * density
                        rotationY = tiltX * 14f
                        rotationX = -tiltY * 12f
                        cameraDistance = 10f * density
                    }
            )
        }

        // 2. Subtle diagonal god rays (~23% intensity, top-down overhead light ray OFF)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(0.5f)
        ) {
            val w = size.width
            val h = size.height
            val originX = -w * 0.15f + tiltX * w * 0.25f
            val originY = h * 0.12f + tiltY * h * 0.15f

            for (i in 0 until 3) {
                val sway = sin(timeSec * 0.35f + i * 1.5f) * 0.04f
                val targetX = w * (0.28f + i * 0.30f + sway - tiltX * 0.22f)
                val halfWidth = w * (0.075f + (i % 2) * 0.03f)

                rayPath.reset()
                rayPath.moveTo(originX, originY + i * h * 0.06f)
                rayPath.lineTo(targetX - halfWidth, h * 1.1f)
                rayPath.lineTo(targetX + halfWidth, h * 1.1f)
                rayPath.close()

                drawPath(
                    path = rayPath,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFFE8EEF8).copy(alpha = 0.055f),
                            Color(0xFFD0DCF0).copy(alpha = 0.022f),
                            Color.Transparent
                        ),
                        start = Offset(originX, originY),
                        end = Offset(targetX, h)
                    ),
                    blendMode = BlendMode.Screen
                )
            }
        }

        // 3. Cinematic contrast vignette
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(0.8f)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0x7A050609),
                            Color(0x16050609),
                            Color(0x4D050609),
                            Color(0xB8040507)
                        )
                    )
                )
        )

        // 4. Mid & far-plane golden stardust + rising embers (hyper gyro-responsive)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(1f)
        ) {
            val w = size.width.coerceAtLeast(1f)
            val h = size.height.coerceAtLeast(1f)
            for (p in bgParticles) {
                val angle = p.phase + timeSec * p.speed
                val rise = if (p.isWarmEmber) -timeSec * 18f * p.speed else 0f
                val cx = (p.xFrac * w + sin(angle) * 32f + tiltX * 55f * density * p.depth).mod(w)
                val cy = (p.yFrac * h + cos(angle * 0.8f) * 26f + rise + tiltY * 45f * density * p.depth).mod(h)
                val twinkle = 0.25f + 0.75f * ((sin(timeSec * 3.6f + p.phase) + 1f) * 0.5f)
                val r = p.radiusDp.dp.toPx()

                val glowColor = if (p.isWarmEmber) Color(0xFFFF9100) else Color(0xFFFFD180)
                val coreColor = if (p.isWarmEmber) Color(0xFFFFF3E0) else Color(0xFFFFFFFF)

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            glowColor.copy(alpha = 0.40f * twinkle),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = r * 4.2f
                    ),
                    radius = r * 4.2f,
                    center = Offset(cx, cy),
                    blendMode = BlendMode.Screen
                )
                drawCircle(
                    color = coreColor.copy(alpha = 0.90f * twinkle),
                    radius = r,
                    center = Offset(cx, cy),
                    blendMode = BlendMode.Screen
                )
            }
        }

        // 5. Floating 3D lyric cards — 120fps tuned, 3D fly-in banking, LOCKED from gyro movement
        if (vLines.isNotEmpty()) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(2f),
                contentAlignment = Alignment.Center
            ) {
                val maxW = constraints.maxWidth.toFloat()
                val maxH = constraints.maxHeight.toFloat()

                val anchor = activeIndex.coerceIn(0, vLines.lastIndex)
                val startIdx = (anchor - 2).coerceAtLeast(0)
                val endIdx = (startIdx + 4).coerceAtMost(vLines.lastIndex)

                for (index in startIdx..endIdx) {
                    key(index) {
                        val vLine = vLines[index]
                        val isActive = index == activeIndex
                        val slot = CARD_SLOTS[index % CARD_SLOTS.size]

                        val focusAnim = remember { Animatable(0f) }
                        LaunchedEffect(isActive) {
                            focusAnim.animateTo(
                                targetValue = if (isActive) 1f else 0f,
                                animationSpec = spring(
                                    dampingRatio = if (isActive) 0.76f else 0.82f,
                                    stiffness = if (isActive) 220f else 175f
                                )
                            )
                        }

                        val focus = focusAnim.value
                        val fClamped = focus.coerceIn(0f, 1f)
                        val arc = sin(fClamped * PI.toFloat())
                        val side = if (slot.xFrac < 0f) -1f else 1f

                        val baseX = mix(slot.xFrac * maxW, 0f, focus) + side * arc * 24f * density
                        val baseY = mix(slot.yFrac * maxH, FOCUS_Y_FRAC * maxH, focus) - arc * 16f * density

                        val idleAmp = mix(1f, 0.18f, fClamped)
                        val scale = mix(slot.restScale, 1.20f, focus) + arc * 0.06f
                        val alpha = mix(0.58f, 1f, fClamped)

                        val rotYBase = mix(slot.rotY, 0f, focus) - side * arc * 22f
                        val rotXBase = mix(slot.rotX, 0f, focus) + arc * 14f
                        val rotZ = mix(slot.rotZ, 0f, focus) - side * arc * 4f

                        val camDist = mix(11f, 7.5f, fClamped) * density
                        val cardZ = 2f + fClamped * 20f + if (isActive) 3f else 0f

                        val gloss = glosses.getOrNull(vLine.origin)?.takeIf { it.isNotBlank() }
                        val primary = if (latinFirst && gloss != null) gloss else vLine.text
                        val secondary = if (latinFirst && gloss != null) vLine.text else gloss

                        LyricGlassCard(
                            primary = primary,
                            secondary = secondary,
                            timeLabel = formatTime(vLine.timeMs),
                            thumb = backdrop,
                            focus = fClamped,
                            progress = { progressFor(index) },
                            specularX = { tiltX },
                            specularY = { tiltY },
                            playing = playing,
                            onClick = { onSeek(vLine.timeMs) },
                            modifier = Modifier
                                .zIndex(cardZ)
                                .width(250.dp)
                                .graphicsLayer {
                                    // Zero gyro translation/rotation on cards
                                    val driftX = sin(timeSec * 1.0f + index * 1.6f) * 11f * idleAmp
                                    val driftY = cos(timeSec * 0.85f + index * 1.2f) * 8f * idleAmp
                                    translationX = baseX + driftX
                                    translationY = baseY + driftY
                                    scaleX = scale
                                    scaleY = scale
                                    rotationX = rotXBase
                                    rotationY = rotYBase
                                    rotationZ = rotZ
                                    this.alpha = alpha
                                    cameraDistance = camDist
                                }
                        )
                    }
                }
            }
        }

        // 6. Hyper-Realistic One-Shot Beat Fire (from bottom edge, up to ~half display, NO gyro movement)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(25f)
        ) {
            val surge = fireSurge.coerceIn(0f, 1.25f)
            if (surge <= 0.01f) return@Canvas

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && fireShader != null) {
                fireShader.setFloatUniform("iResolution", size.width, size.height)
                fireShader.setFloatUniform("iTime", timeSec)
                fireShader.setFloatUniform("iSurge", surge)
                drawRect(
                    brush = ShaderBrush(fireShader),
                    blendMode = BlendMode.Screen
                )
            } else {
                // Smooth retracting flame fallback for Android 12 and below
                val reachHeight = size.height * (surge * 0.48f).coerceIn(0f, 0.52f)
                val topY = (size.height - reachHeight).coerceAtLeast(size.height * 0.48f)
                val alpha = (surge * 0.85f).coerceIn(0f, 0.9f)
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(0xFFFF3D00).copy(alpha = alpha * 0.45f),
                            Color(0xFFFF9100).copy(alpha = alpha * 0.75f),
                            Color(0xFFFFEA00).copy(alpha = alpha)
                        ),
                        startY = topY,
                        endY = size.height
                    ),
                    blendMode = BlendMode.Screen
                )
            }
        }

        // 7. Foreground out-of-focus bokeh layer (extreme gyro parallax)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(30f)
        ) {
            val w = size.width.coerceAtLeast(1f)
            val h = size.height.coerceAtLeast(1f)
            for (b in fgBokeh) {
                val angle = b.phase + timeSec * b.speed
                val cx = (b.xFrac * w + sin(angle) * 44f + tiltX * 95f * density * b.depth).mod(w)
                val cy = (b.yFrac * h + cos(angle * 0.7f) * 36f + tiltY * 80f * density * b.depth).mod(h)
                val pulse = 0.35f + 0.65f * ((sin(timeSec * 1.8f + b.phase) + 1f) * 0.5f)
                val r = b.radiusDp.dp.toPx()

                val tint = if (b.isWarmEmber) Color(0xFFFFC107) else Color(0xFFE2E8F0)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            tint.copy(alpha = 0.12f * pulse),
                            tint.copy(alpha = 0.04f * pulse),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = r
                    ),
                    radius = r,
                    center = Offset(cx, cy),
                    blendMode = BlendMode.Screen
                )
            }
        }
    }
}

@Composable
private fun LyricGlassCard(
    primary: String,
    secondary: String?,
    timeLabel: String,
    thumb: ImageBitmap?,
    focus: Float,
    progress: () -> Float,
    specularX: () -> Float,
    specularY: () -> Float,
    playing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(20.dp)
    val isFocused = focus > 0.5f

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        Color(0xFF1E2128).copy(alpha = mix(0.56f, 0.88f, focus)),
                        Color(0xFF101218).copy(alpha = mix(0.48f, 0.82f, focus)),
                        Color(0xFF1B1F27).copy(alpha = mix(0.54f, 0.85f, focus))
                    )
                )
            )
            // Neutral crystal-glass specular sheen (no yellow tint)
            .drawWithContent {
                drawContent()
                val sx = specularX()
                val sy = specularY()
                val glareCenter = Offset(
                    x = size.width * (0.5f + sx * 0.65f),
                    y = size.height * (0.35f + sy * 0.65f)
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = mix(0.06f, 0.16f, focus)),
                            Color(0xFFD6E0F0).copy(alpha = mix(0.02f, 0.05f, focus)),
                            Color.Transparent
                        ),
                        center = glareCenter,
                        radius = size.width * 0.85f
                    ),
                    blendMode = BlendMode.Screen
                )
            }
            // Clean frosted-glass neutral edge (yellow edge lighting removed)
            .border(
                width = mix(0.75f, 1.35f, focus).dp,
                brush = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = mix(0.18f, 0.52f, focus)),
                        Color.White.copy(alpha = mix(0.06f, 0.16f, focus)),
                        Color(0xFFC8D4E6).copy(alpha = mix(0.12f, 0.34f, focus))
                    )
                ),
                shape = shape
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF1D2028))
                        .border(0.8.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (thumb != null) {
                        Image(
                            bitmap = thumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            alignment = BiasAlignment(0f, 0.15f),
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        BasicText(
                            text = "✦",
                            style = TextStyle(
                                color = Color.White.copy(alpha = mix(0.5f, 0.95f, focus)),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    BasicText(
                        text = timeLabel,
                        style = TextStyle(
                            color = Color(0xFFB8C4D8).copy(alpha = 0.85f),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 1
                    )
                    BasicText(
                        text = primary,
                        style = TextStyle(
                            color = Color.White.copy(alpha = mix(0.74f, 1f, focus)),
                            fontSize = if (isFocused) 15.sp else 13.5.sp,
                            lineHeight = 19.sp,
                            fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!secondary.isNullOrBlank()) {
                        BasicText(
                            text = secondary,
                            style = TextStyle(
                                color = Color.White.copy(alpha = mix(0.42f, 0.72f, focus)),
                                fontSize = 11.sp,
                                lineHeight = 14.sp
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Glowing progress bar
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
            ) {
                val p = progress().coerceIn(0f, 1f)
                val y = size.height / 2f
                drawLine(
                    color = Color.White.copy(alpha = 0.20f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 2.4.dp.toPx(),
                    cap = StrokeCap.Round
                )
                val fill = size.width * p
                if (fill > 0f) {
                    drawLine(
                        color = Color.White.copy(alpha = 0.35f),
                        start = Offset(0f, y),
                        end = Offset(fill, y),
                        strokeWidth = 6.dp.toPx(),
                        cap = StrokeCap.Round,
                        blendMode = BlendMode.Screen
                    )
                    drawLine(
                        brush = Brush.horizontalGradient(listOf(Color(0xFFC8D8F0), Color.White)),
                        start = Offset(0f, y),
                        end = Offset(fill, y),
                        strokeWidth = 2.6.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color.White, Color.White.copy(alpha = 0f)),
                            center = Offset(fill, y),
                            radius = 7.dp.toPx()
                        ),
                        radius = 7.dp.toPx(),
                        center = Offset(fill, y),
                        blendMode = BlendMode.Screen
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 3.2.dp.toPx(),
                        center = Offset(fill, y)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicText("«", style = TextStyle(color = Color.White.copy(alpha = 0.72f), fontSize = 16.sp))
                Spacer(Modifier.width(18.dp))
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = mix(0.72f, 0.96f, focus))),
                    contentAlignment = Alignment.Center
                ) {
                    BasicText(
                        text = if (playing) "❚❚" else "▶",
                        style = TextStyle(
                            color = Color(0xFF141210),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Black
                        )
                    )
                }
                Spacer(Modifier.width(18.dp))
                BasicText("»", style = TextStyle(color = Color.White.copy(alpha = 0.72f), fontSize = 16.sp))
            }
        }
    }
}
