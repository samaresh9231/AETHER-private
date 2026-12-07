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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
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

private data class DustMote(
    val xFrac: Float,
    val yFrac: Float,
    val phase: Float,
    val speed: Float,
    val radiusDp: Float,
    val depth: Float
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

            // Downsample so big wallpapers don't blow memory on old phones
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(res, id, bounds)
            var sample = 1
            while (bounds.outHeight / (sample * 2) >= 1400) sample *= 2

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
            ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return@DisposableEffect onDispose {}

        val isRotVec = sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR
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

                    refX += (matrix[2] - refX) * 0.006f
                    refY += (matrix[5] - refY) * 0.006f
                    refZ += (matrix[8] - refZ) * 0.006f
                    val len = sqrt(refX * refX + refY * refY + refZ * refZ).coerceAtLeast(1e-5f)
                    refX /= len
                    refY /= len
                    refZ /= len

                    state.x = (dx * 2.0f).coerceIn(-1f, 1f)
                    state.y = (dy * 2.0f).coerceIn(-1f, 1f)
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
                    baseX += (nx - baseX) * 0.01f
                    baseY += (ny - baseY) * 0.01f
                    state.x = ((nx - baseX) * 2.0f).coerceIn(-1f, 1f)
                    state.y = ((ny - baseY) * 2.0f).coerceIn(-1f, 1f)
                }
            }

            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
        }

        runCatching {
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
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

    // These change every frame but are ONLY read inside draw/graphicsLayer lambdas,
    // so the whole screen doesn't recompose 60 times a second (big win on old phones).
    var timeSec by remember { mutableStateOf(0f) }
    var tiltX by remember { mutableStateOf(0f) }
    var tiltY by remember { mutableStateOf(0f) }
    var posMs by remember { mutableStateOf(0L) }
    // Changes only when the line changes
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

                val k = 1f - exp(-dt * 8.5f)
                tiltX += (tilt.x - tiltX) * k
                tiltY += (tilt.y - tiltY) * k

                val current = positionNow()
                posMs = current
                activeIndex = findActiveIndex(vLines, current)
            }
        }
    }

    val motes = remember {
        val rng = Random(7)
        List(40) {
            DustMote(
                xFrac = rng.nextFloat(),
                yFrac = rng.nextFloat(),
                phase = rng.nextFloat() * 6.28f,
                speed = rng.nextFloat() * 0.6f + 0.25f,
                radiusDp = rng.nextFloat() * 2.2f + 0.9f,
                depth = rng.nextFloat() * 0.9f + 0.3f
            )
        }
    }

    // Read inside the card's draw lambda only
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
            .clip(RectangleShape)
    ) {
        // Spider-Man wallpaper with Apple-style parallax (loads res/drawable/spiderman_bg.jpg)
        if (backdrop != null) {
            Image(
                bitmap = backdrop,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = 1.15f + sin(timeSec * 0.5f) * 0.02f
                        scaleX = s
                        scaleY = s
                        translationX = -tiltX * 18f * density
                        translationY = -tiltY * 14f * density
                        rotationY = tiltX * 6f
                        rotationX = -tiltY * 5f
                        cameraDistance = 14f * density
                    }
            )
        }

        // Soft vignette for card contrast
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0x7006070B),
                            Color(0x1806070B),
                            Color(0x5506070B),
                            Color(0x99050608)
                        )
                    )
                )
        )

        // Lightweight golden stardust layer
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(1f)
        ) {
            val w = size.width
            val h = size.height
            for (m in motes) {
                val angle = m.phase + timeSec * m.speed
                val cx = (m.xFrac * w + sin(angle) * 28f + tiltX * 22f * density * m.depth)
                    .mod(w.coerceAtLeast(1f))
                val cy = (m.yFrac * h + cos(angle * 0.8f) * 24f + tiltY * 18f * density * m.depth)
                    .mod(h.coerceAtLeast(1f))
                val twinkle = 0.25f + 0.75f * ((sin(timeSec * 3.2f + m.phase) + 1f) * 0.5f)
                val r = m.radiusDp.dp.toPx()

                drawCircle(
                    color = Color(0xFFFFD180).copy(alpha = 0.22f * twinkle),
                    radius = r * 2.6f,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = Color(0xFFFFF8E1).copy(alpha = 0.85f * twinkle),
                    radius = r,
                    center = Offset(cx, cy)
                )
            }
        }

        // Floating 3D lyric cards: the active card flies toward the screen,
        // then glides back to its slot while the next one comes forward.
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

                        val depth = mix(-0.15f, 1.15f, fClamped)
                        val idleAmp = mix(1f, 0.2f, fClamped)

                        val scale = mix(slot.restScale, 1.18f, focus)
                        val alpha = mix(0.55f, 1f, fClamped)

                        val rotYBase = mix(slot.rotY, 0f, focus)
                        val rotXBase = mix(slot.rotX, 0f, focus)
                        val rotZ = mix(slot.rotZ, 0f, focus)
                        val tiltYGain = mix(4f, 10f, fClamped)
                        val tiltXGain = mix(3f, 8f, fClamped)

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
                            playing = playing,
                            onClick = { onSeek(vLine.timeMs) },
                            modifier = Modifier
                                .zIndex(cardZ)
                                .width(248.dp)
                                .graphicsLayer {
                                    // time + tilt are read here, in the layer phase only
                                    val driftX = sin(timeSec * 1.0f + index * 1.6f) * 14f * idleAmp
                                    val driftY = cos(timeSec * 0.85f + index * 1.2f) * 10f * idleAmp
                                    translationX = baseX + driftX + tiltX * 22f * density * depth
                                    translationY = baseY + driftY + tiltY * 16f * density * depth
                                    scaleX = scale
                                    scaleY = scale
                                    rotationX = rotXBase - tiltY * tiltXGain
                                    rotationY = rotYBase + tiltX * tiltYGain
                                    rotationZ = rotZ
                                    this.alpha = alpha
                                    cameraDistance = camDist
                                }
                        )
                    }
                }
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
                        Color(0xFF231F1C).copy(alpha = mix(0.55f, 0.86f, focus)),
                        Color(0xFF141317).copy(alpha = mix(0.45f, 0.78f, focus)),
                        Color(0xFF2B241E).copy(alpha = mix(0.52f, 0.82f, focus))
                    )
                )
            )
            .border(
                width = mix(0.8f, 1.5f, focus).dp,
                brush = Brush.linearGradient(
                    listOf(
                        Color(0xFFFFE0A3).copy(alpha = mix(0.28f, 0.92f, focus)),
                        Color.White.copy(alpha = 0.14f),
                        Color(0xFFFFB74D).copy(alpha = mix(0.20f, 0.75f, focus))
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
                        .border(0.7.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(10.dp)),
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
                            color = Color(0xFFFFD180).copy(alpha = 0.85f),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 1
                    )
                    BasicText(
                        text = primary,
                        style = TextStyle(
                            color = Color.White.copy(alpha = mix(0.72f, 1f, focus)),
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
                                color = Color.White.copy(alpha = mix(0.4f, 0.68f, focus)),
                                fontSize = 11.sp,
                                lineHeight = 14.sp
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
            ) {
                val p = progress().coerceIn(0f, 1f)
                val y = size.height / 2f
                drawLine(
                    color = Color.White.copy(alpha = 0.22f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 2.4.dp.toPx(),
                    cap = StrokeCap.Round
                )
                val fill = size.width * p
                drawLine(
                    brush = Brush.horizontalGradient(listOf(Color(0xFFFFE082), Color.White)),
                    start = Offset(0f, y),
                    end = Offset(fill, y),
                    strokeWidth = 2.6.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawCircle(
                    color = Color.White,
                    radius = 3.2.dp.toPx(),
                    center = Offset(fill, y)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicText("«", style = TextStyle(color = Color.White.copy(alpha = 0.7f), fontSize = 16.sp))
                Spacer(Modifier.width(18.dp))
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = mix(0.7f, 0.95f, focus))),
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
                BasicText("»", style = TextStyle(color = Color.White.copy(alpha = 0.7f), fontSize = 16.sp))
            }
        }
    }
}
