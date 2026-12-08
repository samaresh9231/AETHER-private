package app.aether.ui.lyrics

import android.content.Context
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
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
import androidx.compose.runtime.mutableStateOf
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
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private data class AtmosphericParticle(
    val xFrac: Float,
    val yFrac: Float,
    val phase: Float,
    val speed: Float,
    val radiusDp: Float,
    val depth: Float, // 0.2 = far background, 1.0 = mid, 2.4 = close foreground bokeh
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
    CardSlot(xFrac = -0.31f, yFrac = -0.36f, rotY = 16f, rotX = -7f, rotZ = -4f, restScale = 0.74f),
    CardSlot(xFrac = 0.31f, yFrac = -0.22f, rotY = -16f, rotX = -3f, rotZ = 3.5f, restScale = 0.76f),
    CardSlot(xFrac = -0.31f, yFrac = -0.12f, rotY = 15f, rotX = 4f, rotZ = -3.5f, restScale = 0.72f),
    CardSlot(xFrac = 0.31f, yFrac = 0.30f, rotY = -15f, rotX = 8f, rotZ = 4f, restScale = 0.74f),
    CardSlot(xFrac = -0.31f, yFrac = 0.26f, rotY = 14f, rotX = 8f, rotZ = -3.5f, restScale = 0.72f)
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

                    // Slow recenter so big tilts hold their full depth range
                    refX += (matrix[2] - refX) * 0.0025f
                    refY += (matrix[5] - refY) * 0.0025f
                    refZ += (matrix[8] - refZ) * 0.0025f
                    val len = sqrt(refX * refX + refY * refY + refZ * refZ).coerceAtLeast(1e-5f)
                    refX /= len
                    refY /= len
                    refZ /= len

                    // High-gain gyro response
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
    val backdrop = rememberOptionalBackdrop("spiderman_bg")

    LaunchedEffect(Unit) {
        onFollowing(true)
    }

    var timeSec by remember { mutableStateOf(0f) }
    var tiltX by remember { mutableStateOf(0f) }
    var tiltY by remember { mutableStateOf(0f) }
    var posMs by remember { mutableStateOf(0L) }
    var activeIndex by remember { mutableStateOf(-1) }

    LaunchedEffect(vLines, playing) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (lastNanos != 0L) {
                    ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                } else {
                    0f
                }
                lastNanos = now

                timeSec += if (playing) dt else dt * 0.25f

                // Ultra-snappy gyro tracking
                val k = 1f - exp(-dt * 16f)
                tiltX += (tilt.x - tiltX) * k
                tiltY += (tilt.y - tiltY) * k

                val current = positionNow()
                posMs = current
                activeIndex = findActiveIndex(vLines, current)
            }
        }
    }

    // Heavy multi-plane particle field: background embers, mid dust, and foreground bokeh
    val bgParticles = remember {
        val rng = Random(42)
        List(95) {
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
        List(18) {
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

        // 2. Volumetric god rays + dynamic gyro-driven atmospheric lighting (GPU-heavy multi-pass)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(0.5f)
        ) {
            val w = size.width
            val h = size.height

            // Dynamic sun/rim light source driven strongly by gyro
            val lightX = w * 0.5f + tiltX * w * 0.45f + sin(timeSec * 0.6f) * w * 0.06f
            val lightY = h * 0.16f + tiltY * h * 0.28f

            // Volumetric radial bloom
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFFD580).copy(alpha = 0.28f),
                        Color(0xFFFF6D3A).copy(alpha = 0.12f),
                        Color.Transparent
                    ),
                    center = Offset(lightX, lightY),
                    radius = w * 0.95f
                ),
                radius = w * 0.95f,
                center = Offset(lightX, lightY),
                blendMode = BlendMode.Screen
            )

            // 5 Volumetric light shafts (god rays) sweeping with gyro
            for (i in 0 until 5) {
                val spread = (i - 2) * 0.24f
                val sway = sin(timeSec * 0.4f + i * 1.3f) * 0.05f
                val rayBottomX = lightX + (spread + sway - tiltX * 0.35f) * w * 1.3f
                val halfWidth = w * (0.10f + (i % 2) * 0.05f)

                val path = Path().apply {
                    moveTo(lightX, lightY - h * 0.1f)
                    lineTo(rayBottomX - halfWidth, h * 1.15f)
                    lineTo(rayBottomX + halfWidth, h * 1.15f)
                    close()
                }
                drawPath(
                    path = path,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFFFFE0A3).copy(alpha = 0.14f),
                            Color(0xFFFFAB40).copy(alpha = 0.05f),
                            Color.Transparent
                        ),
                        startY = lightY,
                        endY = h
                    ),
                    blendMode = BlendMode.Screen
                )
            }

            // Anamorphic horizontal lens flare streak
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF90CAF9).copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    center = Offset(w - lightX * 0.7f, h * 0.24f + tiltY * h * 0.15f),
                    radius = w * 0.55f
                ),
                blendMode = BlendMode.Screen
            )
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
                            Color(0xB3040507)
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

                // Soft outer bloom
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            glowColor.copy(alpha = 0.42f * twinkle),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = r * 4.2f
                    ),
                    radius = r * 4.2f,
                    center = Offset(cx, cy),
                    blendMode = BlendMode.Screen
                )
                // Bright core
                drawCircle(
                    color = coreColor.copy(alpha = 0.92f * twinkle),
                    radius = r,
                    center = Offset(cx, cy),
                    blendMode = BlendMode.Screen
                )
            }
        }

        // 5. Floating 3D lyric cards — LOCKED from gyro movement!
        // Only the specular glass reflection on the card surface reacts to gyro.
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
                                    dampingRatio = if (isActive) 0.68f else 0.78f,
                                    stiffness = if (isActive) 150f else 130f
                                )
                            )
                        }

                        val focus = focusAnim.value
                        val fClamped = focus.coerceIn(0f, 1f)
                        val arc = sin(fClamped * PI.toFloat())
                        val side = if (slot.xFrac < 0f) -1f else 1f

                        val baseX = mix(slot.xFrac * maxW, 0f, focus) + side * arc * 18f * density
                        val baseY = mix(slot.yFrac * maxH, FOCUS_Y_FRAC * maxH, focus) - arc * 12f * density

                        val idleAmp = mix(1f, 0.2f, fClamped)
                        val scale = mix(slot.restScale, 1.18f, focus)
                        val alpha = mix(0.58f, 1f, fClamped)

                        val rotYBase = mix(slot.rotY, 0f, focus)
                        val rotXBase = mix(slot.rotX, 0f, focus)
                        val rotZ = mix(slot.rotZ, 0f, focus)

                        val camDist = mix(12f, 9f, fClamped) * density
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
                                    // Cards float gently on timeSec ONLY — zero gyro translation or rotation
                                    val driftX = sin(timeSec * 1.0f + index * 1.6f) * 12f * idleAmp
                                    val driftY = cos(timeSec * 0.85f + index * 1.2f) * 9f * idleAmp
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

        // 6. Foreground out-of-focus bokeh layer (extreme gyro parallax in front of cards)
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

                val tint = if (b.isWarmEmber) Color(0xFFFFC107) else Color(0xFFFFE0B2)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            tint.copy(alpha = 0.14f * pulse),
                            tint.copy(alpha = 0.05f * pulse),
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
                        Color(0xFF26201C).copy(alpha = mix(0.56f, 0.88f, focus)),
                        Color(0xFF121116).copy(alpha = mix(0.48f, 0.82f, focus)),
                        Color(0xFF2E251E).copy(alpha = mix(0.54f, 0.85f, focus))
                    )
                )
            )
            // Live gyro-driven specular glass sheen (light moves across the glass, card stays still)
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
                            Color(0xFFFFF3D1).copy(alpha = mix(0.08f, 0.22f, focus)),
                            Color(0xFFFFCC80).copy(alpha = mix(0.02f, 0.07f, focus)),
                            Color.Transparent
                        ),
                        center = glareCenter,
                        radius = size.width * 0.85f
                    ),
                    blendMode = BlendMode.Screen
                )
            }
            .border(
                width = mix(0.85f, 1.6f, focus).dp,
                brush = Brush.linearGradient(
                    listOf(
                        Color(0xFFFFE5B4).copy(alpha = mix(0.32f, 0.96f, focus)),
                        Color.White.copy(alpha = mix(0.12f, 0.30f, focus)),
                        Color(0xFFFFB74D).copy(alpha = mix(0.22f, 0.82f, focus))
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
                        .background(Color(0xFF2B231D))
                        .border(0.8.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(10.dp)),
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
                                color = Color(0xFFFFD180).copy(alpha = mix(0.5f, 1f, focus)),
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
                            color = Color(0xFFFFD180).copy(alpha = 0.9f),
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
                    // Soft glow under the active bar
                    drawLine(
                        color = Color(0xFFFFC107).copy(alpha = 0.45f),
                        start = Offset(0f, y),
                        end = Offset(fill, y),
                        strokeWidth = 6.dp.toPx(),
                        cap = StrokeCap.Round,
                        blendMode = BlendMode.Screen
                    )
                    drawLine(
                        brush = Brush.horizontalGradient(listOf(Color(0xFFFFD54F), Color.White)),
                        start = Offset(0f, y),
                        end = Offset(fill, y),
                        strokeWidth = 2.6.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color.White, Color(0xFFFFD54F).copy(alpha = 0f)),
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
