package app.aether.ui.lyrics

import android.content.Context
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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

private data class StardustParticle(
    val orbitRadiusX: Float,
    val orbitRadiusY: Float,
    val phase: Float,
    val speed: Float,
    val size: Float,
    val band: Int,
    val driftOffset: Float
)

private data class OrbitalSlot(
    val xFrac: Float,
    val yFrac: Float,
    val rotY: Float,
    val rotX: Float,
    val rotZ: Float,
    val restScale: Float,
    val restBlurDp: Float
)

private val ORBITAL_SLOTS = listOf(
    OrbitalSlot(xFrac = -0.26f, yFrac = -0.30f, rotY = 20f, rotX = -9f, rotZ = -5.5f, restScale = 0.70f, restBlurDp = 5.5f),
    OrbitalSlot(xFrac = 0.27f, yFrac = -0.04f, rotY = -20f, rotX = -2f, rotZ = 4.5f, restScale = 0.73f, restBlurDp = 4.5f),
    OrbitalSlot(xFrac = -0.25f, yFrac = 0.25f, rotY = 18f, rotX = 9f, rotZ = -4.5f, restScale = 0.69f, restBlurDp = 6.0f),
    OrbitalSlot(xFrac = 0.26f, yFrac = -0.29f, rotY = -19f, rotX = -10f, rotZ = 5.5f, restScale = 0.70f, restBlurDp = 5.5f),
    OrbitalSlot(xFrac = -0.27f, yFrac = -0.02f, rotY = 21f, rotX = 2f, rotZ = -4.5f, restScale = 0.73f, restBlurDp = 4.5f),
    OrbitalSlot(xFrac = 0.25f, yFrac = 0.26f, rotY = -18f, rotX = 10f, rotZ = 4.5f, restScale = 0.69f, restBlurDp = 6.0f)
)

private fun lerpF(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

private fun formatTimestamp(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    val mStr = if (min < 10L) "0$min" else "$min"
    val sStr = if (sec < 10L) "0$sec" else "$sec"
    return "[$mStr:$sStr]"
}

private fun findActiveVLineIndex(vLines: List<VLine>, posMs: Long): Int {
    if (vLines.isEmpty()) return -1
    var active = -1
    for (i in vLines.indices) {
        if (vLines[i].timeMs <= posMs) {
            active = i
        }
    }
    return active
}

private class SpatialTiltTarget {
    @Volatile var x: Float = 0f
    @Volatile var y: Float = 0f
}

@Composable
private fun rememberOptionalDrawableBitmap(drawableName: String): ImageBitmap? {
    val context = LocalContext.current
    return remember(context, drawableName) {
        runCatching {
            val resId = context.resources.getIdentifier(drawableName, "drawable", context.packageName)
            if (resId != 0) {
                BitmapFactory.decodeResource(context.resources, resId)?.asImageBitmap()
            } else {
                null
            }
        }.getOrNull()
    }
}

@Composable
private fun rememberSpatialTiltTarget(): SpatialTiltTarget {
    val context = LocalContext.current
    val target = remember { SpatialTiltTarget() }

    DisposableEffect(context) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        if (sensorManager == null) {
            return@DisposableEffect onDispose {}
        }

        val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        if (sensor == null) {
            return@DisposableEffect onDispose {}
        }

        val isRotationVector = sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR ||
            sensor.type == Sensor.TYPE_ROTATION_VECTOR

        val rotMatrix = FloatArray(9)
        var initialized = false
        var refX = 0f
        var refY = 0f
        var refZ = 1f
        var accelBaseX = 0f
        var accelBaseY = 0f

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (isRotationVector) {
                    SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                    if (!initialized) {
                        refX = rotMatrix[2]
                        refY = rotMatrix[5]
                        refZ = rotMatrix[8]
                        initialized = true
                        return
                    }

                    val dx = -(refX * rotMatrix[0] + refY * rotMatrix[3] + refZ * rotMatrix[6])
                    val dy = -(refX * rotMatrix[1] + refY * rotMatrix[4] + refZ * rotMatrix[7])

                    val recenter = 0.0055f
                    refX += (rotMatrix[2] - refX) * recenter
                    refY += (rotMatrix[5] - refY) * recenter
                    refZ += (rotMatrix[8] - refZ) * recenter
                    val norm = sqrt(refX * refX + refY * refY + refZ * refZ).coerceAtLeast(1e-5f)
                    refX /= norm
                    refY /= norm
                    refZ /= norm

                    target.x = (dx * 2.15f).coerceIn(-1f, 1f)
                    target.y = (dy * 2.15f).coerceIn(-1f, 1f)
                } else {
                    val gx = event.values.getOrNull(0) ?: 0f
                    val gy = event.values.getOrNull(1) ?: 0f
                    val gz = event.values.getOrNull(2) ?: 9.81f
                    val mag = sqrt(gx * gx + gy * gy + gz * gz).coerceAtLeast(1e-5f)
                    val nx = -gx / mag
                    val ny = gy / mag

                    if (!initialized) {
                        accelBaseX = nx
                        accelBaseY = ny
                        initialized = true
                        return
                    }

                    accelBaseX += (nx - accelBaseX) * 0.01f
                    accelBaseY += (ny - accelBaseY) * 0.01f

                    target.x = ((nx - accelBaseX) * 2.2f).coerceIn(-1f, 1f)
                    target.y = ((ny - accelBaseY) * 2.2f).coerceIn(-1f, 1f)
                }
            }

            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
        }

        runCatching {
            sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        }

        onDispose {
            runCatching { sensorManager.unregisterListener(listener) }
        }
    }

    return target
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
    val tiltTarget = rememberSpatialTiltTarget()
    val spidermanBitmap = rememberOptionalDrawableBitmap("spiderman_bg")

    LaunchedEffect(Unit) {
        onFollowing(true)
    }

    var timeSec by remember { mutableFloatStateOf(0f) }
    var smoothTiltX by remember { mutableFloatStateOf(0f) }
    var smoothTiltY by remember { mutableFloatStateOf(0f) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var activeIndex by remember { mutableIntStateOf(-1) }

    LaunchedEffect(vLines, playing) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                val dt = if (lastNanos != 0L) {
                    ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                } else {
                    0f
                }
                lastNanos = frameNanos

                timeSec += if (playing) dt else dt * 0.25f

                val follow = 1f - exp(-dt * 9.5f)
                smoothTiltX += (tiltTarget.x - smoothTiltX) * follow
                smoothTiltY += (tiltTarget.y - smoothTiltY) * follow

                val pos = positionNow()
                currentPosMs = pos
                activeIndex = findActiveVLineIndex(vLines, pos)
            }
        }
    }

    val particles = remember {
        val rng = Random(42)
        List(220) { i ->
            StardustParticle(
                orbitRadiusX = rng.nextFloat() * 0.42f + 0.08f,
                orbitRadiusY = rng.nextFloat() * 0.38f + 0.10f,
                phase = rng.nextFloat() * (2f * PI.toFloat()),
                speed = (rng.nextFloat() * 0.65f + 0.25f) * if (i % 2 == 0) 1f else -1f,
                size = rng.nextFloat() * 3.8f + 1.2f,
                band = if (i % 3 == 0) 1 else 0,
                driftOffset = rng.nextFloat() * 100f
            )
        }
    }

    val px = smoothTiltX
    val py = smoothTiltY

    val activeProgress = remember(activeIndex, currentPosMs, vLines) {
        val curr = vLines.getOrNull(activeIndex) ?: return@remember 0f
        val next = vLines.getOrNull(activeIndex + 1)
        val startMs = curr.timeMs
        val endMs = curr.sungUntilMs ?: next?.timeMs ?: (startMs + 4000L)
        val durationMs = (endMs - startMs).coerceAtLeast(300L)
        ((currentPosMs - startMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(RectangleShape)
    ) {
        // PLANE 0: OPTIONAL SPIDER-MAN SPATIAL BACKDROP (loads res/drawable/spiderman_bg.* if present)
        if (spidermanBitmap != null) {
            val bgScale = 1.18f + sin(timeSec * 0.55f) * 0.035f
            val bgTiltY = sin(timeSec * 0.4f) * 2.5f + px * 7.5f
            val bgTiltX = cos(timeSec * 0.35f) * 1.8f - py * 6.5f

            Image(
                bitmap = spidermanBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = bgScale
                        scaleY = bgScale
                        translationX = -px * 22f * density
                        translationY = -py * 18f * density
                        rotationY = bgTiltY
                        rotationX = bgTiltX
                        cameraDistance = 14f * density
                    }
            )
        }

        // PLANE 1A: CINEMATIC DEPTH VIGNETTE + TILT-REACTIVE GOLDEN BLOOM
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color(0x88080A0F),
                                Color(0x22080A0F),
                                Color(0x66080A0F),
                                Color(0xB8050608)
                            )
                        )
                    )
                    val pulse = 0.20f + 0.08f * sin(timeSec * 1.4f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFFFFD180).copy(alpha = pulse),
                                Color(0xFFFF9100).copy(alpha = pulse * 0.35f),
                                Color.Transparent
                            ),
                            center = Offset(
                                size.width * (0.68f - px * 0.07f),
                                size.height * (0.14f - py * 0.05f)
                            ),
                            radius = size.width * 0.72f
                        ),
                        blendMode = BlendMode.Screen
                    )
                }
        )

        // PLANE 1B: MID-BACK GOLDEN STARDUST RIBBON (Behind floating cards)
        StardustRibbonLayer(
            particles = particles,
            timeSec = timeSec,
            band = 0,
            parallaxOffsetX = -px * 12f * density,
            parallaxOffsetY = -py * 10f * density,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(1f)
        )

        // PLANE 2: FLOATING 3D CARDS — SURGE NEAR SCREEN WHEN ACTIVE, RETURN TO SLOT AFTER
        if (vLines.isNotEmpty()) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(2f),
                contentAlignment = Alignment.Center
            ) {
                val maxW = constraints.maxWidth.toFloat()
                val maxH = constraints.maxHeight.toFloat()

                val anchorIndex = activeIndex.coerceIn(0, vLines.lastIndex)
                val windowStart = (anchorIndex - 2).coerceAtLeast(0)
                val windowEnd = (windowStart + 5).coerceAtMost(vLines.lastIndex)

                for (index in windowStart..windowEnd) {
                    key(index) {
                        val vLine = vLines[index]
                        val isActive = index == activeIndex
                        val slot = ORBITAL_SLOTS[index % ORBITAL_SLOTS.size]

                        val focusAnim = remember { Animatable(0f) }
                        LaunchedEffect(isActive) {
                            focusAnim.animateTo(
                                targetValue = if (isActive) 1f else 0f,
                                animationSpec = spring(
                                    dampingRatio = if (isActive) 0.64f else 0.76f,
                                    stiffness = if (isActive) 145f else 125f
                                )
                            )
                        }

                        val appearAnim = remember { Animatable(0f) }
                        LaunchedEffect(Unit) {
                            appearAnim.animateTo(
                                targetValue = 1f,
                                animationSpec = spring(stiffness = Spring.StiffnessLow)
                            )
                        }

                        val focus = focusAnim.value
                        val focusClamped = focus.coerceIn(0f, 1f)

                        val flightArc = sin(focusClamped * PI.toFloat())
                        val sideSign = if (slot.xFrac < 0f) -1f else 1f

                        val idleAmp = lerpF(1f, 0.22f, focusClamped)
                        val floatX = sin(timeSec * 1.1f + index * 1.7f) * 18f * idleAmp
                        val floatY = cos(timeSec * 0.9f + index * 1.3f) * 14f * idleAmp

                        val homeX = slot.xFrac * maxW
                        val homeY = slot.yFrac * maxH

                        val posX = lerpF(homeX, 0f, focus) + (sideSign * flightArc * 22f * density)
                        val posY = lerpF(homeY, 0f, focus) - (flightArc * 16f * density)

                        val depthPlane = lerpF(-0.18f, 1.35f, focusClamped)
                        val cardParallaxX = px * 28f * density * depthPlane
                        val cardParallaxY = py * 22f * density * depthPlane

                        val scale = lerpF(slot.restScale, 1.24f, focus)
                        val blurRadius = lerpF(slot.restBlurDp, 0f, focusClamped).coerceAtLeast(0f)
                        val alpha = lerpF(0.64f, 1f, focusClamped) * appearAnim.value

                        val rotY = lerpF(slot.rotY, 0f, focus) +
                            sin(timeSec * 0.85f + index) * lerpF(5f, 1.5f, focusClamped) +
                            (px * lerpF(5f, 14f, focusClamped))
                        val rotX = lerpF(slot.rotX, 0f, focus) +
                            cos(timeSec * 0.75f + index) * lerpF(3.5f, 1.1f, focusClamped) -
                            (py * lerpF(4f, 11f, focusClamped))
                        val rotZ = lerpF(slot.rotZ, 0f, focus) +
                            sin(timeSec * 0.6f + index * 2f) * lerpF(2f, 0.5f, focusClamped)

                        val cardZ = 2f + (focusClamped * 24f) + (if (isActive) 4f else 0f)

                        val gloss = glosses.getOrNull(vLine.origin)?.takeIf { it.isNotBlank() }
                        val primaryText = if (latinFirst && gloss != null) gloss else vLine.text
                        val secondaryText = if (latinFirst && gloss != null) vLine.text else gloss

                        FloatingGlassLyricCard(
                            primaryText = primaryText,
                            secondaryText = secondaryText,
                            timestampLabel = formatTimestamp(vLine.timeMs),
                            thumbBitmap = spidermanBitmap,
                            focusAmount = focusClamped,
                            progress = if (isActive) activeProgress else if (index < activeIndex) 1f else 0f,
                            playing = playing,
                            shimmerPhase = timeSec * 1.4f + index * 1.1f + (px * 1.8f) + (py * 1.2f),
                            tiltX = px,
                            tiltY = py,
                            onClick = { onSeek(vLine.timeMs) },
                            modifier = Modifier
                                .zIndex(cardZ)
                                .width(268.dp)
                                .graphicsLayer {
                                    translationX = posX + floatX + cardParallaxX
                                    translationY = posY + floatY + cardParallaxY
                                    scaleX = scale
                                    scaleY = scale
                                    rotationX = rotX
                                    rotationY = rotY
                                    rotationZ = rotZ
                                    this.alpha = alpha
                                    cameraDistance = lerpF(12f, 8.5f, focusClamped) * density
                                }
                                .then(
                                    if (blurRadius > 0.35f) Modifier.blur(blurRadius.dp) else Modifier
                                )
                        )
                    }
                }
            }
        }

        // PLANE 3: FOREGROUND GOLDEN STARDUST
        StardustRibbonLayer(
            particles = particles,
            timeSec = timeSec,
            band = 1,
            parallaxOffsetX = px * 40f * density,
            parallaxOffsetY = py * 32f * density,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(25f)
        )
    }
}

@Composable
private fun FloatingGlassLyricCard(
    primaryText: String,
    secondaryText: String?,
    timestampLabel: String,
    thumbBitmap: ImageBitmap?,
    focusAmount: Float,
    progress: Float,
    playing: Boolean,
    shimmerPhase: Float,
    tiltX: Float,
    tiltY: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isFocused = focusAmount > 0.5f
    val shape = RoundedCornerShape(22.dp)
    val glowAlpha = lerpF(0.16f, 0.65f + 0.25f * sin(shimmerPhase * 2f), focusAmount)

    val shimmerAngle = shimmerPhase % (2f * PI.toFloat())
    val borderBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFFFFE0A3).copy(alpha = lerpF(0.32f, 0.98f, focusAmount)),
            Color.White.copy(alpha = 0.14f),
            Color(0xFFFFB74D).copy(alpha = lerpF(0.24f, 0.86f, focusAmount)),
            Color.White.copy(alpha = 0.08f)
        ),
        start = Offset(cos(shimmerAngle) * 300f, sin(shimmerAngle) * 300f),
        end = Offset(-cos(shimmerAngle) * 300f + 400f, -sin(shimmerAngle) * 300f + 220f)
    )

    Box(
        modifier = modifier
            .drawBehind {
                val flareX = (0.22f + tiltX * 0.25f).coerceIn(0.05f, 0.95f)
                val flareY = (0.90f + tiltY * 0.12f).coerceIn(0.10f, 0.98f)
                drawRoundRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFFFCC66).copy(alpha = glowAlpha),
                            Color(0xFFFF6D00).copy(alpha = glowAlpha * 0.35f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * flareX, size.height * flareY),
                        radius = size.width * lerpF(0.55f, 0.78f, focusAmount)
                    ),
                    cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
                    blendMode = BlendMode.Screen
                )
            }
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF26221E).copy(alpha = lerpF(0.62f, 0.84f, focusAmount)),
                        Color(0xFF151418).copy(alpha = lerpF(0.50f, 0.76f, focusAmount)),
                        Color(0xFF2D2620).copy(alpha = lerpF(0.58f, 0.80f, focusAmount))
                    )
                )
            )
            .border(
                width = lerpF(0.8f, 1.6f, focusAmount).dp,
                brush = borderBrush,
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
                        .size(46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF3A2D21), Color(0xFF191519))
                            )
                        )
                        .border(
                            width = 0.7.dp,
                            color = Color.White.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(10.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (thumbBitmap != null) {
                        Image(
                            bitmap = thumbBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        BasicText(
                            text = "✦",
                            style = TextStyle(
                                color = Color(0xFFFFD180).copy(alpha = lerpF(0.55f, 1f, focusAmount)),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    BasicText(
                        text = timestampLabel,
                        style = TextStyle(
                            color = Color(0xFFFFD180).copy(alpha = 0.85f),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 1
                    )
                    BasicText(
                        text = primaryText,
                        style = TextStyle(
                            color = Color.White.copy(alpha = lerpF(0.75f, 1f, focusAmount)),
                            fontSize = if (isFocused) 15.sp else 13.5.sp,
                            lineHeight = 19.sp,
                            fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!secondaryText.isNullOrBlank()) {
                        BasicText(
                            text = secondaryText,
                            style = TextStyle(
                                color = Color.White.copy(alpha = lerpF(0.42f, 0.68f, focusAmount)),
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
                val barY = size.height / 2f
                drawLine(
                    color = Color.White.copy(alpha = 0.22f),
                    start = Offset(0f, barY),
                    end = Offset(size.width, barY),
                    strokeWidth = 2.5.dp.toPx(),
                    cap = StrokeCap.Round
                )
                val fillW = size.width * progress.coerceIn(0f, 1f)
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(Color(0xFFFFE082), Color.White)
                    ),
                    start = Offset(0f, barY),
                    end = Offset(fillW, barY),
                    strokeWidth = 2.8.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawCircle(
                    color = Color.White,
                    radius = 3.5.dp.toPx(),
                    center = Offset(fillW, barY)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicText(
                    text = "«",
                    style = TextStyle(
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 16.sp
                    )
                )
                Spacer(Modifier.width(20.dp))
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = lerpF(0.70f, 0.94f, focusAmount))),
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
                Spacer(Modifier.width(20.dp))
                BasicText(
                    text = "»",
                    style = TextStyle(
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 16.sp
                    )
                )
            }
        }
    }
}

@Composable
private fun StardustRibbonLayer(
    particles: List<StardustParticle>,
    timeSec: Float,
    band: Int,
    parallaxOffsetX: Float,
    parallaxOffsetY: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        if (band == 0) {
            for (ribbon in 0..2) {
                val path = Path()
                val steps = 48
                for (s in 0..steps) {
                    val t = s / steps.toFloat()
                    val x = w * (0.12f + 0.76f * t) +
                        sin(t * 7f + timeSec * (1.2f + ribbon * 0.35f) + ribbon * 2f) * (w * 0.14f) +
                        parallaxOffsetX
                    val y = h * (0.20f + 0.62f * t) +
                        cos(t * 5.5f - timeSec * (0.9f + ribbon * 0.2f) + ribbon) * (h * 0.12f) +
                        parallaxOffsetY
                    if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    brush = Brush.linearGradient(
                        listOf(
                            Color.Transparent,
                            Color(0xFFFFD54F).copy(alpha = 0.22f),
                            Color(0xFFFFAB40).copy(alpha = 0.35f),
                            Color.Transparent
                        )
                    ),
                    style = Stroke(width = (3.5f + ribbon * 2f).dp.toPx(), cap = StrokeCap.Round),
                    blendMode = BlendMode.Screen
                )
            }
        }

        particles.forEach { p ->
            if (p.band != band) return@forEach

            val angle = p.phase + timeSec * p.speed
            val swirlX = sin(angle * 1.4f + p.driftOffset) * (w * p.orbitRadiusX)
            val swirlY = cos(angle * 0.9f + p.driftOffset * 0.5f) * (h * p.orbitRadiusY)

            val cx = (w * 0.5f) + swirlX + sin(timeSec * 0.5f + p.phase) * 40f + parallaxOffsetX
            val cy = (h * 0.48f) + swirlY + cos(timeSec * 0.4f + p.phase) * 55f + parallaxOffsetY

            val twinkle = 0.35f + 0.65f * ((sin(timeSec * 4.5f + p.driftOffset) + 1f) * 0.5f)
            val radiusPx = p.size.dp.toPx() * (0.7f + 0.4f * twinkle)

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFFD180).copy(alpha = 0.55f * twinkle),
                        Color(0xFFFF9100).copy(alpha = 0.18f * twinkle),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = radiusPx * 4.2f
                ),
                radius = radiusPx * 4.2f,
                center = Offset(cx, cy),
                blendMode = BlendMode.Screen
            )

            drawCircle(
                color = Color(0xFFFFF8E1).copy(alpha = 0.92f * twinkle),
                radius = radiusPx * 0.65f,
                center = Offset(cx, cy),
                blendMode = BlendMode.Screen
            )
        }
    }
}
