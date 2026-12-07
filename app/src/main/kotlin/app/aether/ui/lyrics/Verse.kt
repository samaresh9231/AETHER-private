package app.aether.ui.lyrics

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.aether.core.lyrics.LyricsLine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Full-screen volumetric chiaroscuro light shafts + 6-octave double domain-warped ink mist.
 */
private const val CHIAROSCURO_STAGE_AGSL = """
uniform float2 iResolution;
uniform float iTime;
uniform float iProgress;
uniform float iBeamAngle;
uniform float3 iPrimary;
uniform float3 iSecondary;
uniform float3 iHighlight;

float2 rotS(float2 p) {
    return float2(p.x * 0.80 - p.y * 0.60, p.x * 0.60 + p.y * 0.80);
}

float hashS(float2 p) {
    float3 p3 = fract(float3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float noiseS(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hashS(i), hashS(i + float2(1.0, 0.0)), u.x),
        mix(hashS(i + float2(0.0, 1.0)), hashS(i + float2(1.0, 1.0)), u.x),
        u.y
    );
}

float fbm6(float2 p) {
    float v = 0.0;
    float a = 0.52;
    for (int i = 0; i < 6; i++) {
        v += a * noiseS(p);
        p = rotS(p) * 2.05 + float2(14.7, 29.3);
        a *= 0.49;
    }
    return v;
}

half4 main(float2 fragCoord) {
    float2 res = max(iResolution, float2(1.0));
    float2 centered = (fragCoord - res * 0.5) / max(min(res.x, res.y), 1.0);

    // Double domain-warped fBM dark smoke billowing upward
    float2 flow = float2(centered.x * 2.15, centered.y * 2.45 + iTime * 0.14);
    float2 q = float2(
        fbm6(flow),
        fbm6(flow + float2(5.2, 1.3))
    );
    float2 r = float2(
        fbm6(flow + 2.55 * q + float2(1.7, 9.2) + float2(0.08, 0.13) * iTime),
        fbm6(flow + 2.55 * q + float2(8.3, 2.8) + float2(-0.07, 0.11) * iTime)
    );
    float smoke = fbm6(flow + 2.75 * r);

    // Three volumetric diagonal cathedral light shafts sweeping with the active line
    float sweep = mix(-0.34, 0.34, clamp(iProgress, 0.0, 1.0));
    float ca = cos(iBeamAngle);
    float sa = sin(iBeamAngle);
    float2 beamSpace = float2(
        (centered.x - sweep) * ca - centered.y * sa,
        (centered.x - sweep) * sa + centered.y * ca
    );

    float rayMain = exp(-beamSpace.x * beamSpace.x * 11.0);
    float rayLeft = exp(-pow(beamSpace.x + 0.24 + sin(iTime * 0.42) * 0.05, 2.0) * 24.0) * 0.55;
    float rayRight = exp(-pow(beamSpace.x - 0.22 + cos(iTime * 0.37) * 0.05, 2.0) * 22.0) * 0.48;
    float godRays = (rayMain + rayLeft + rayRight) * (0.42 + 0.95 * smoke);

    // Chiaroscuro focus pool around center stage + deep painterly vignette
    float focusPool = exp(-dot(centered * float2(0.85, 1.35), centered * float2(0.85, 1.35)) * 2.4);
    float vignette = 1.0 - smoothstep(0.32, 1.08, length(centered * float2(0.92, 0.72)));

    // 35mm darkroom micro-grain
    float grain = (hashS(fragCoord + fract(iTime) * 197.0) - 0.5) * 0.035;

    float intensity = clamp((godRays * 0.48 + smoke * focusPool * 0.28) * vignette, 0.0, 0.82);
    float3 baseCol = mix(iSecondary * 0.72, iPrimary, clamp(q.y * 1.15 + smoke * 0.35, 0.0, 1.0));
    float3 beamCol = mix(baseCol, iHighlight, clamp(rayMain * 0.78 + r.x * 0.42, 0.0, 1.0));
    float3 rgb = clamp(beamCol + grain, 0.0, 1.0);

    return half4(rgb * intensity, intensity);
}
"""

/**
 * Active-line AGSL glyph shader applied via RenderEffect.createRuntimeShaderEffect:
 * - Directional 3D bevel rim-lighting computed from alpha gradients
 * - Prismatic RGB chromatic dispersion at the sweeping light-beam edge
 * - 12-tap dual-ring volumetric bloom + 5-octave domain-warped smoke peeling off the letters
 */
private const val CHIAROSCURO_GLYPH_AGSL = """
uniform shader iContent;
uniform float2 iResolution;
uniform float iTime;
uniform float iLineProgress;
uniform float iBeamAngle;
uniform float3 iPrimary;
uniform float3 iSecondary;
uniform float3 iHighlight;

float2 rotG(float2 p) {
    return float2(p.x * 0.80 - p.y * 0.60, p.x * 0.60 + p.y * 0.80);
}

float hashG(float2 p) {
    float3 p3 = fract(float3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float noiseG(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hashG(i), hashG(i + float2(1.0, 0.0)), u.x),
        mix(hashG(i + float2(0.0, 1.0)), hashG(i + float2(1.0, 1.0)), u.x),
        u.y
    );
}

float fbm5(float2 p) {
    float v = 0.0;
    float a = 0.50;
    for (int i = 0; i < 5; i++) {
        v += a * noiseG(p);
        p = rotG(p) * 2.09 + float2(9.3, 17.1);
        a *= 0.50;
    }
    return v;
}

half4 main(float2 fragCoord) {
    float2 res = max(iResolution, float2(1.0));
    float2 uv = fragCoord / res;

    // Sweeping chiaroscuro beam moving left-to-right across the vocal line
    float beamCenter = mix(-0.18, 1.18, clamp(iLineProgress, 0.0, 1.0));
    float beamDelta = uv.x - beamCenter;
    float beamEdge = exp(-beamDelta * beamDelta * 26.0);
    float litSweep = smoothstep(beamCenter + 0.16, beamCenter - 0.14, uv.x);

    // Chromatic prism refraction right at the moving light crest
    float prismPx = (1.6 + beamEdge * 5.2);
    float2 lightDir = normalize(float2(cos(iBeamAngle), sin(iBeamAngle)));

    float aCore = clamp(iContent.eval(fragCoord).a, 0.0, 1.0);
    float aR = clamp(iContent.eval(fragCoord + lightDir * prismPx).a, 0.0, 1.0);
    float aB = clamp(iContent.eval(fragCoord - lightDir * prismPx).a, 0.0, 1.0);

    // Bevel normal approximation from neighboring glyph alpha
    float stepPx = max(min(res.x, res.y) * 0.012, 1.8);
    float aLitSide = clamp(iContent.eval(fragCoord + lightDir * stepPx).a, 0.0, 1.0);
    float aDarkSide = clamp(iContent.eval(fragCoord - lightDir * stepPx * 1.4).a, 0.0, 1.0);
    float bevelRim = clamp(aCore * (1.0 - aLitSide * 0.72) + aDarkSide * 0.25, 0.0, 1.0);

    // 12-tap dual-ring radial volumetric glow + upward-rising ink-smoke sampling
    float bloom = 0.0;
    float upwardTrail = 0.0;
    for (int i = 0; i < 12; i++) {
        float ang = float(i) * 0.52359877;
        float2 dir = float2(cos(ang), sin(ang));
        bloom += clamp(iContent.eval(fragCoord + dir * (stepPx * 2.8)).a, 0.0, 1.0) * 0.055;
        bloom += clamp(iContent.eval(fragCoord + dir * (stepPx * 6.2)).a, 0.0, 1.0) * 0.028;
    }

    // Domain-warped fBM turbulence pulling glowing ink wisps upward off the tops of letters
    float2 smokeUv = float2(uv.x * 4.2, uv.y * 5.5 + iTime * 0.42);
    float2 q = float2(fbm5(smokeUv), fbm5(smokeUv + float2(4.1, 7.9)));
    float wisps = fbm5(smokeUv * 1.65 + 2.35 * q + float2(0.0, iTime * 0.26));

    float2 riseOffset = float2((q.x - 0.5) * stepPx * 14.0, stepPx * (4.0 + q.y * 16.0));
    upwardTrail += clamp(iContent.eval(fragCoord + riseOffset).a, 0.0, 1.0) * 0.65;
    upwardTrail += clamp(iContent.eval(fragCoord + riseOffset * 1.75).a, 0.0, 1.0) * 0.35;

    float risingSmoke = clamp(upwardTrail * (1.0 - aCore * 0.82) * (0.30 + 1.35 * wisps), 0.0, 0.95);
    float chiaroscuro = clamp(0.18 + litSweep * 0.82 + beamEdge * 0.65, 0.0, 1.45);

    // Wet-obsidian ink base sculpted into molten cover-tinted highlights
    float3 shadowInk = iSecondary * 0.34;
    float3 midInk = mix(iSecondary, iPrimary, clamp(wisps * 0.95 + litSweep * 0.45, 0.0, 1.0));
    float3 hotEdge = mix(iPrimary, iHighlight, clamp(bevelRim * 0.85 + beamEdge * 0.65, 0.0, 1.0));
    float3 prismCol = float3(aR, aCore, aB) * mix(iPrimary, iHighlight, 0.55);

    float3 glyphRgb = mix(shadowInk, midInk, clamp(chiaroscuro * 0.85, 0.0, 1.0));
    glyphRgb = mix(glyphRgb, hotEdge, clamp(bevelRim * chiaroscuro * 0.92, 0.0, 1.0));
    glyphRgb = mix(glyphRgb, float3(1.0), clamp(bevelRim * beamEdge * 0.88 + aCore * litSweep * 0.42, 0.0, 0.92));
    glyphRgb += prismCol * beamEdge * 0.42;

    float3 wispRgb = mix(iSecondary, iHighlight, clamp(wisps * 0.72 + beamEdge * 0.48, 0.0, 1.0));
    float3 bloomRgb = mix(iPrimary, iHighlight, clamp(0.40 + beamEdge * 0.60, 0.0, 1.0));

    float glyphAlpha = aCore * clamp(0.32 + chiaroscuro * 0.72, 0.0, 1.0);
    float smokeAlpha = risingSmoke * (0.42 + 0.48 * chiaroscuro);
    float bloomAlpha = clamp(bloom * (0.45 + 0.85 * chiaroscuro), 0.0, 0.85);
    float totalAlpha = clamp(max(glyphAlpha, max(smokeAlpha, bloomAlpha)), 0.0, 1.0);

    float3 finalRgb =
        glyphRgb * glyphAlpha +
        wispRgb * smokeAlpha * (1.0 - glyphAlpha * 0.65) +
        bloomRgb * bloomAlpha * (1.0 - glyphAlpha * 0.55);

    if (totalAlpha <= 0.0005) {
        return half4(0.0);
    }
    return half4(clamp(finalRgb, 0.0, totalAlpha), totalAlpha);
}
"""

private data class MoteSpec(
    val xSeed: Float,
    val ySeed: Float,
    val speed: Float,
    val radiusDp: Float,
    val driftAmp: Float,
    val phase: Float,
    val depth: Float,
    val warm: Boolean,
)

private data class ChiaroscuroLineItem(
    val primaryText: String,
    val secondaryText: String?,
    val timeMs: Long,
    val alignEnd: Boolean,
)

/**
 * Entry point called by [LyricsStage] in `Constellations.kt`.
 * Renders AETHER's synced lines through the heavy Chiaroscuro Ink & Light stage.
 */
@Composable
internal fun Verse(
    lines: List<LyricsLine>,
    glosses: List<String?>,
    positionNow: () -> Long,
    playing: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onFollowing: (Boolean) -> Unit = {},
    latinFirst: Boolean = false,
) {
    val shaped = remember(lines) { VLine.of(lines) }
    if (shaped.isEmpty()) {
        Box(modifier.fillMaxSize().background(Color.Black))
        return
    }

    LaunchedEffect(Unit) { onFollowing(true) }

    val clockState = remember { mutableFloatStateOf(0f) }
    val posState = remember { mutableLongStateOf(positionNow()) }

    LaunchedEffect(playing) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
            last = now
            clockState.floatValue += if (playing) dt else dt * 0.25f
            posState.longValue = positionNow()
        }
    }

    val posMs = posState.longValue
    var activeIndex = 0
    for (i in shaped.indices) {
        if (shaped[i].timeMs <= posMs) activeIndex = i else break
    }

    val activeLine = shaped[activeIndex]
    val nextStartMs = shaped.getOrNull(activeIndex + 1)?.timeMs
    val rawProgress = computeLineProgress(activeLine, nextStartMs, posMs)

    val items = remember(shaped, glosses, latinFirst) {
        shaped.map { vLine ->
            val gloss = glosses.getOrNull(vLine.origin)?.takeIf { it.isNotBlank() }
            val main = if (latinFirst && gloss != null) gloss else vLine.text
            val sub = if (latinFirst && gloss != null) {
                vLine.text.takeIf { it != gloss }
            } else {
                gloss?.takeIf { it != vLine.text }
            }
            ChiaroscuroLineItem(
                primaryText = main,
                secondaryText = sub,
                timeMs = vLine.timeMs,
                alignEnd = vLine.alignEnd,
            )
        }
    }

    ChiaroscuroInkStage(
        items = items,
        activeIndex = activeIndex,
        lineProgress = rawProgress,
        clockState = clockState,
        onSeek = onSeek,
        modifier = modifier,
    )
}

private fun computeLineProgress(line: VLine, nextLineMs: Long?, posMs: Long): Float {
    if (line.words.isNotEmpty()) {
        var totalChars = 0f
        var sungChars = 0f
        for (word in line.words) {
            val len = word.text.length.coerceAtLeast(1).toFloat()
            totalChars += len
            sungChars += word.charsSungAt(posMs).coerceIn(0f, len)
        }
        if (totalChars > 0f) return (sungChars / totalChars).coerceIn(0f, 1f)
    }
    val start = line.timeMs
    val end = line.sungUntilMs
        ?: nextLineMs?.takeIf { it > start }
        ?: (start + 4000L)
    val span = (end - start).coerceAtLeast(350L)
    return ((posMs - start).toFloat() / span.toFloat()).coerceIn(0f, 1f)
}

/**
 * Spatial Chiaroscuro Ink & Light lyrics stage.
 */
@Composable
private fun ChiaroscuroInkStage(
    items: List<ChiaroscuroLineItem>,
    activeIndex: Int,
    lineProgress: Float,
    clockState: State<Float>,
    onSeek: (Long) -> Unit,
    primaryColor: Color = Color(0xFFD9383A),
    secondaryColor: Color = Color(0xFF2855D6),
    highlightColor: Color = Color(0xFFFFE1A8),
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return

    val clampedIndex = activeIndex.coerceIn(0, items.lastIndex)
    val smoothProgress by animateFloatAsState(
        targetValue = lineProgress.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.92f),
        label = "chiaroscuroProgress",
    )

    val stageShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(CHIAROSCURO_STAGE_AGSL) }.getOrNull()
        } else {
            null
        }
    }
    val stageBrush = remember(stageShader) { stageShader?.let { ShaderBrush(it) } }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // Layer 1A: Full-screen volumetric god-rays & double-warped ink fog (Android 13+ AGSL)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && stageShader != null && stageBrush != null) {
            Canvas(Modifier.fillMaxSize()) {
                if (size.width <= 1f || size.height <= 1f) return@Canvas
                val t = clockState.value
                val beamAngle = -0.44f + sin(t * 0.36f) * 0.12f
                stageShader.setFloatUniform("iResolution", size.width, size.height)
                stageShader.setFloatUniform("iTime", t)
                stageShader.setFloatUniform("iProgress", smoothProgress)
                stageShader.setFloatUniform("iBeamAngle", beamAngle)
                stageShader.setFloatUniform("iPrimary", primaryColor.red, primaryColor.green, primaryColor.blue)
                stageShader.setFloatUniform("iSecondary", secondaryColor.red, secondaryColor.green, secondaryColor.blue)
                stageShader.setFloatUniform("iHighlight", highlightColor.red, highlightColor.green, highlightColor.blue)
                drawRect(brush = stageBrush, size = size)
            }
        }

        // Layer 1B: Full-screen additive volumetric beam sweeps (runs on ALL Android versions)
        ChiaroscuroVolumetricSweeps(
            clockState = clockState,
            progress = smoothProgress,
            primaryColor = primaryColor,
            secondaryColor = secondaryColor,
            highlightColor = highlightColor,
            modifier = Modifier.fillMaxSize(),
        )

        // Layer 2: 240 dual-halo additive atmospheric motes & embers catching the chiaroscuro beam
        ChiaroscuroMotes(
            clockState = clockState,
            progress = smoothProgress,
            primaryColor = primaryColor,
            highlightColor = highlightColor,
            modifier = Modifier.fillMaxSize(),
        )

        // Layer 3: 3D spatial depth lyric field
        val windowStart = max(0, clampedIndex - 2)
        val windowEnd = min(items.lastIndex, clampedIndex + 3)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            for (idx in windowStart..windowEnd) {
                val item = items[idx]
                val delta = idx - clampedIndex
                val isActive = delta == 0
                ChiaroscuroLyricLine(
                    item = item,
                    distanceFromActive = delta,
                    lineProgress = if (isActive) smoothProgress else if (delta < 0) 1f else 0f,
                    clockState = clockState,
                    primaryColor = primaryColor,
                    secondaryColor = secondaryColor,
                    highlightColor = highlightColor,
                    onClick = { onSeek(item.timeMs) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ChiaroscuroVolumetricSweeps(
    clockState: State<Float>,
    progress: Float,
    primaryColor: Color,
    secondaryColor: Color,
    highlightColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        val t = clockState.value
        val beamX = size.width * (0.18f + progress * 0.64f)
        val center = Offset(beamX, size.height * 0.48f)

        // Stacked rotating additive cathedral light shafts
        for (i in 0 until 3) {
            val angleDeg = -22f + i * 11f + sin(t * (0.42f + i * 0.17f) + i) * 7f
            val shaftCol = when (i) {
                0 -> highlightColor.copy(alpha = 0.16f)
                1 -> primaryColor.copy(alpha = 0.15f)
                else -> secondaryColor.copy(alpha = 0.18f)
            }
            rotate(degrees = angleDeg, pivot = center) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            shaftCol,
                            Color.Transparent,
                        ),
                        startX = beamX - size.width * (0.34f - i * 0.06f),
                        endX = beamX + size.width * (0.34f - i * 0.06f),
                    ),
                    blendMode = BlendMode.Plus,
                )
            }
        }

        // Breathing radial focus pool behind the active line
        val poolRadius = max(size.width, size.height) * (0.46f + sin(t * 1.1f) * 0.04f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    highlightColor.copy(alpha = 0.14f),
                    primaryColor.copy(alpha = 0.11f),
                    secondaryColor.copy(alpha = 0.06f),
                    Color.Transparent,
                ),
                center = center,
                radius = poolRadius,
            ),
            radius = poolRadius,
            center = center,
            blendMode = BlendMode.Plus,
        )
    }
}

@Composable
private fun ChiaroscuroLyricLine(
    item: ChiaroscuroLineItem,
    distanceFromActive: Int,
    lineProgress: Float,
    clockState: State<Float>,
    primaryColor: Color,
    secondaryColor: Color,
    highlightColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isActive = distanceFromActive == 0
    val absDist = abs(distanceFromActive).toFloat()

    val targetScale = when {
        isActive -> 1.04f
        distanceFromActive < 0 -> (0.86f - absDist * 0.06f).coerceAtLeast(0.68f)
        else -> (0.88f - absDist * 0.05f).coerceAtLeast(0.72f)
    }
    val animScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessLow),
        label = "lineScale",
    )

    val targetAlpha = when {
        isActive -> 1.0f
        distanceFromActive < 0 -> (0.32f / absDist).coerceIn(0.06f, 0.32f)
        else -> (0.26f / absDist).coerceIn(0.06f, 0.26f)
    }
    val animAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "lineAlpha",
    )

    val targetTiltX = when {
        isActive -> 0f
        distanceFromActive < 0 -> -16f * min(absDist, 2f)
        else -> 12f * min(absDist, 2f)
    }
    val animTiltX by animateFloatAsState(
        targetValue = targetTiltX,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessLow),
        label = "lineTilt",
    )

    val inkShader = remember(isActive) {
        if (isActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(CHIAROSCURO_GLYPH_AGSL) }.getOrNull()
        } else {
            null
        }
    }

    val align = if (item.alignEnd && !isActive) TextAlign.End else TextAlign.Center

    val textStyle = remember(isActive, highlightColor, align) {
        if (isActive) {
            TextStyle(
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontStyle = FontStyle.Normal,
                fontSize = 30.sp,
                lineHeight = 38.sp,
                letterSpacing = 0.02.em,
                textAlign = TextAlign.Center,
                color = Color.White,
                shadow = Shadow(
                    color = highlightColor.copy(alpha = 0.65f),
                    offset = Offset(0f, 0f),
                    blurRadius = 26f,
                ),
            )
        } else {
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Medium,
                fontSize = 18.sp,
                lineHeight = 25.sp,
                letterSpacing = 0.03.em,
                textAlign = align,
                color = Color(0xFFB4B4BE),
            )
        }
    }

    val subStyle = remember(isActive) {
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = if (isActive) 13.sp else 11.sp,
            lineHeight = if (isActive) 18.sp else 15.sp,
            letterSpacing = 0.04.em,
            textAlign = TextAlign.Center,
            color = if (isActive) Color(0xFFD8D8E4).copy(alpha = 0.78f) else Color(0xFF9090A0).copy(alpha = 0.55f),
        )
    }

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .graphicsLayer {
                val t = clockState.value
                val breathe = if (isActive) sin(t * 2.1f) * 0.018f + sin(lineProgress * PI.toFloat()) * 0.03f else 0f
                scaleX = animScale + breathe
                scaleY = animScale + breathe
                rotationX = animTiltX
                cameraDistance = 14f * density
                translationY = if (isActive) {
                    sin(t * 1.4f) * 3.5f * density
                } else {
                    distanceFromActive * 4f * density + sin(t * 0.85f + distanceFromActive) * 2.5f * density
                }
                alpha = animAlpha
                clip = false
                compositingStrategy = CompositingStrategy.Offscreen

                if (isActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && inkShader != null && size.width > 1f && size.height > 1f) {
                    val beamAngle = -0.44f + sin(t * 0.36f) * 0.12f
                    inkShader.setFloatUniform("iResolution", size.width, size.height)
                    inkShader.setFloatUniform("iTime", t)
                    inkShader.setFloatUniform("iLineProgress", lineProgress)
                    inkShader.setFloatUniform("iBeamAngle", beamAngle)
                    inkShader.setFloatUniform("iPrimary", primaryColor.red, primaryColor.green, primaryColor.blue)
                    inkShader.setFloatUniform("iSecondary", secondaryColor.red, secondaryColor.green, secondaryColor.blue)
                    inkShader.setFloatUniform("iHighlight", highlightColor.red, highlightColor.green, highlightColor.blue)
                    renderEffect = RenderEffect
                        .createRuntimeShaderEffect(inkShader, "iContent")
                        .asComposeRenderEffect()
                } else if (!isActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val blurPx = (absDist * 5.2f).coerceIn(1.5f, 18f)
                    renderEffect = RenderEffect
                        .createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                        .asComposeRenderEffect()
                }
            }
            .padding(vertical = if (isActive) 28.dp else 4.dp, horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (isActive) {
                    // Multi-pass offscreen chromatic & kinetic glow echo layers
                    for (pass in 0 until 3) {
                        val echoColor = when (pass) {
                            0 -> primaryColor
                            1 -> secondaryColor
                            else -> highlightColor
                        }
                        BasicText(
                            text = item.primaryText,
                            style = textStyle.copy(
                                color = echoColor.copy(alpha = 0.28f),
                                shadow = Shadow(
                                    color = echoColor.copy(alpha = 0.65f),
                                    offset = Offset.Zero,
                                    blurRadius = 32f + pass * 14f,
                                ),
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    val t = clockState.value
                                    val spread = (2.2f + sin(lineProgress * PI.toFloat()) * 3.8f) * density
                                    translationX = when (pass) {
                                        0 -> -spread * cos(t * 1.3f)
                                        1 -> spread * cos(t * 1.1f)
                                        else -> 0f
                                    }
                                    translationY = when (pass) {
                                        0 -> -spread * 0.45f
                                        1 -> spread * 0.35f
                                        else -> -spread * 0.9f
                                    }
                                    compositingStrategy = CompositingStrategy.Offscreen
                                },
                        )
                    }
                }
                BasicText(
                    text = item.primaryText,
                    style = textStyle,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (item.secondaryText != null) {
                Spacer(Modifier.height(4.dp))
                BasicText(
                    text = item.secondaryText,
                    style = subStyle,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ChiaroscuroMotes(
    clockState: State<Float>,
    progress: Float,
    primaryColor: Color,
    highlightColor: Color,
    modifier: Modifier = Modifier,
) {
    val motes = remember {
        List(240) { i ->
            val h1 = fractFloat(sin(i * 12.9898f + 1.23f) * 43758.5453f)
            val h2 = fractFloat(sin(i * 78.233f + 4.56f) * 24634.6345f)
            val h3 = fractFloat(sin(i * 39.425f + 7.89f) * 19283.7465f)
            MoteSpec(
                xSeed = h1,
                ySeed = h2,
                speed = 0.032f + h3 * 0.11f,
                radiusDp = 1.2f + h3 * 4.2f,
                driftAmp = 14f + h1 * 44f,
                phase = h2 * (2f * PI.toFloat()),
                depth = 0.32f + h3 * 0.68f,
                warm = i % 3 != 0,
            )
        }
    }

    Canvas(modifier) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        val t = clockState.value
        val beamXNorm = 0.18f + progress * 0.64f

        for (m in motes) {
            val yNorm = 1f - fractFloat(m.ySeed + t * m.speed)
            val y = yNorm * size.height
            val curl = sin(t * (0.7f + m.speed * 4f) + m.phase + yNorm * 4f) * m.driftAmp * density
            val x = m.xSeed * size.width + curl

            // Motes flare brightly when passing inside the diagonal chiaroscuro light shaft
            val beamTargetX = (beamXNorm + (yNorm - 0.5f) * 0.35f) * size.width
            val distToBeam = abs(x - beamTargetX) / (size.width * 0.30f).coerceAtLeast(1f)
            val beamLit = (1f - distToBeam * distToBeam).coerceIn(0f, 1f)
            val edgeFade = sin(yNorm * PI.toFloat()).coerceIn(0f, 1f)
            val alpha = (0.05f + beamLit * 0.78f) * edgeFade * m.depth
            if (alpha <= 0.012f) continue

            val r = m.radiusDp.dp.toPx() * (0.85f + beamLit * 0.7f)
            val coreColor = if (m.warm) highlightColor else primaryColor
            val center = Offset(x, y)

            // Outer soft volumetric halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        coreColor.copy(alpha = alpha * 0.34f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = r * 5.8f,
                ),
                radius = r * 5.8f,
                center = center,
                blendMode = BlendMode.Plus,
            )

            // Bright hot core
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = alpha * 0.92f),
                        coreColor.copy(alpha = alpha * 0.58f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = r * 2.8f,
                ),
                radius = r * 2.8f,
                center = center,
                blendMode = BlendMode.Plus,
            )
        }
    }
}

private fun fractFloat(v: Float): Float = v - floor(v)
