package app.aether.ui.lyrics

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.lyrics.LyricsLine
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

// Quick toggles
private const val ENABLE_RANDOM_BURSTS = true
private const val ENABLE_CHAT_WIDGETS = true
private const val ENABLE_TYPING_INDICATOR = true
private const val ENABLE_VIBE_EMOJIS = true
private const val ENABLE_TAPBACK_PILLS = true

// Handwritten italic font family
private val HandwrittenFontFamily = FontFamily.Cursive

// Chat bubble palette (Purple outgoing + Dark Glass incoming)
private val OutgoingPurpleTop = Color(0xFFA855F7)
private val OutgoingPurpleBottom = Color(0xFF7C3AED)
private val OutgoingPurpleDimTop = Color(0xFF6B3AA0)
private val OutgoingPurpleDimBottom = Color(0xFF43216E)
private val OutgoingPurpleBorderActive = Color(0xFFD8B4FE)
private val OutgoingPurpleBorderDim = Color(0xFFC084FC)
private val OutgoingPurpleGlow = Color(0xFFA855F7)
private val IncomingGlassTop = Color(0xFF34343A)
private val IncomingGlassBottom = Color(0xFF1F1F24)
private val WidgetCardSurface = Color(0xFF171722)
private val WidgetCardSurfaceDim = Color(0xFF12121A)

private enum class ChatWidgetKind {
    STANDARD,
    APPLE_MAP,
    VOICE_NOTE,
    MEMORY_CARD,
    VINYL_LINK,
}

private data class BubblePlan(
    val alignRight: Boolean,
    val isFirstInBurst: Boolean,
    val isLastInBurst: Boolean,
    val widgetKind: ChatWidgetKind,
    val emoji: String,
    val tapbackEmoji: String?,
    val mapLocationLabel: String,
    val mood: SongMood,
)

@Composable
fun Verse(
    lines: List<LyricsLine>,
    glosses: List<String?>,
    positionNow: () -> Long,
    playing: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onFollowing: (Boolean) -> Unit = {},
    latinFirst: Boolean = false,
) {
    val vLines = remember(lines) { VLine.of(lines) }
    val hasExplicitAlignment = remember(vLines) { vLines.any { it.alignEnd } }
    val plans = remember(vLines, glosses, hasExplicitAlignment) {
        buildBubblePlans(vLines, glosses, hasExplicitAlignment)
    }
    val listState = rememberLazyListState()

    var posMs by remember { mutableLongStateOf(positionNow()) }
    var isFollowing by remember { mutableStateOf(true) }

    LaunchedEffect(playing, positionNow) {
        while (this.isActive) {
            if (playing) {
                withFrameMillis {
                    posMs = positionNow()
                }
            } else {
                posMs = positionNow()
                delay(120L)
            }
        }
    }

    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(isDragged) {
        if (isDragged) {
            isFollowing = false
            onFollowing(false)
        }
    }

    LaunchedEffect(isFollowing, isDragged) {
        if (!isFollowing && !isDragged) {
            delay(4500L)
            isFollowing = true
            onFollowing(true)
        }
    }

    val activeIndex = remember(vLines, posMs) {
        vLines.indexOfLast { posMs >= it.timeMs }
    }

    LaunchedEffect(activeIndex, isFollowing) {
        if (isFollowing && activeIndex in vLines.indices) {
            listState.animateScrollToItem(
                index = activeIndex,
                scrollOffset = -250,
            )
        }
    }

    if (vLines.isEmpty()) {
        Box(modifier = modifier.fillMaxSize())
        return
    }

    val showIntroTyping = ENABLE_TYPING_INDICATOR && playing && activeIndex < 0
    val nextIndex = activeIndex + 1
    val showNextTyping = remember(activeIndex, posMs, playing, vLines) {
        if (!ENABLE_TYPING_INDICATOR || !playing || activeIndex !in vLines.indices) {
            false
        } else {
            val nextLine = vLines.getOrNull(nextIndex) ?: return@remember false
            val currentLine = vLines[activeIndex]
            val currentEnd = currentLine.sungUntilMs
                ?.takeIf { it > currentLine.timeMs }
                ?: (nextLine.timeMs - 900L).coerceAtLeast(currentLine.timeMs + 1200L)
            val timeUntilNext = nextLine.timeMs - posMs
            posMs >= currentEnd || timeUntilNext in 1L..1600L
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 15.dp,
            end = 15.dp,
            top = 140.dp,
            bottom = 260.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showIntroTyping) {
            item(key = "intro_typing") {
                TypingIndicatorRow(alignRight = plans.firstOrNull()?.alignRight ?: false)
            }
        }

        itemsIndexed(
            items = vLines,
            key = { index, line -> "${index}_${line.timeMs}" },
        ) { index, vLine ->
            val plan = plans[index]
            val isLineActive = index == activeIndex
            val isPast = activeIndex >= 0 && index < activeIndex
            val nextStartMs = vLines.getOrNull(index + 1)?.timeMs
            val gloss = glosses.getOrNull(index)?.takeIf { it.isNotBlank() }

            val bottomGap = if (plan.isLastInBurst) 10.dp else 2.dp

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = bottomGap),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ChatBubbleOrWidgetRow(
                    index = index,
                    vLine = vLine,
                    plan = plan,
                    nextStartMs = nextStartMs,
                    gloss = gloss,
                    posMs = posMs,
                    playing = playing,
                    isLineActive = isLineActive,
                    isPast = isPast,
                    latinFirst = latinFirst,
                    onTap = {
                        posMs = vLine.timeMs
                        isFollowing = true
                        onFollowing(true)
                        onSeek(vLine.timeMs)
                    },
                )

                if (isLineActive && showNextTyping && nextIndex in plans.indices) {
                    TypingIndicatorRow(alignRight = plans[nextIndex].alignRight)
                }
            }
        }
    }
}

// ---------- Burst & Widget Planner ----------

private val MAP_TRIGGER_WORDS = setOf(
    "road", "roads", "street", "streets", "highway", "city", "town", "home", "house",
    "drive", "driving", "ride", "car", "away", "far", "near", "close", "here", "there",
    "where", "lost", "find", "map", "world", "place", "meet", "come", "back", "leave",
    "rasta", "raasta", "sadak", "shehar", "shahar", "ghar", "safar", "manzil", "door",
    "paas", "kareeb", "gali", "galiyan", "gaadi", "kahan", "yahan", "wahan", "duniya",
    "रास्ता", "सड़क", "शहर", "घर", "सफर", "मंज़िल", "मंजिल", "दूर", "पास", "गली", "दुनिया", "कहाँ",
)

private val VOICE_TRIGGER_WORDS = setOf(
    "call", "phone", "voice", "whisper", "hear", "listen", "say", "said", "talk", "tell",
    "sing", "song", "melody", "beat", "sound", "music", "echo", "ring", "message", "note",
    "aawaz", "awaaz", "sun", "suno", "bol", "baat", "baatein", "gaana", "dhun", "pukaar", "naam",
    "आवाज़", "आवाज", "सुन", "सुनो", "बोल", "बात", "गाना", "धुन", "पुकार",
)

private val MEMORY_TRIGGER_WORDS = setOf(
    "moon", "star", "stars", "sky", "night", "rain", "sunset", "sunrise", "photo", "picture",
    "dream", "memory", "memories", "eyes", "smile", "rose", "flower", "ocean", "sea", "cloud",
    "chaand", "chand", "raat", "barish", "baarish", "taare", "khwaab", "sapna", "yaad",
    "yaadein", "tasveer", "naina", "aankhein", "gulab", "sham", "shaam",
    "चाँद", "चांद", "रात", "बारिश", "तारे", "ख़्वाब", "सपना", "याद", "यादें", "तस्वीर", "नैना", "आँखें",
)

private val MAP_LABELS_BY_MOOD: Map<SongMood, List<String>> = mapOf(
    SongMood.ROMANTIC to listOf(
        "On My Way To You · Live",
        "0.2 km · Heartbeat Blvd",
        "Closer Than Yesterday · Live",
        "Our Favorite Spot · Now",
    ),
    SongMood.HEARTBREAK to listOf(
        "Miles Apart · Last Seen",
        "2:14 AM · Empty Highway",
        "Where You Left Me · Live",
        "Rainy Street · 1.8 km",
    ),
    SongMood.HYPE to listOf(
        "Downtown Drift · Live",
        "Midnight Expressway · 92 km/h",
        "Neon District · Now",
        "City Lights · Live",
    ),
    SongMood.NIGHT_CHILL to listOf(
        "Midnight Drive · Live",
        "Moonlit Avenue · 0.4 km",
        "3 AM Rooftop · Live",
        "Stargaze Point · Now",
    ),
    SongMood.HAPPY_VIBES to listOf(
        "Golden Hour Drive · Live",
        "Sunset Boulevard · Now",
        "Good Vibes Only · 0.3 km",
        "Skyline View · Live",
    ),
)

private val TAPBACK_BY_MOOD: Map<SongMood, List<String>> = mapOf(
    SongMood.ROMANTIC to listOf("💜", "🫶", "🥹", "❤️‍🔥"),
    SongMood.HEARTBREAK to listOf("💔", "🥹", "🥀", "🖤"),
    SongMood.HYPE to listOf("🔥", "⚡", "👑", "💯"),
    SongMood.NIGHT_CHILL to listOf("🌙", "✨", "💜", "🫧"),
    SongMood.HAPPY_VIBES to listOf("✨", "💜", "🎵", "🥳"),
)

private fun buildBubblePlans(
    vLines: List<VLine>,
    glosses: List<String?>,
    hasExplicitAlignment: Boolean,
): List<BubblePlan> {
    if (vLines.isEmpty()) return emptyList()

    val dominantMood = detectDominantMood(vLines, glosses)
    val emojis = if (ENABLE_VIBE_EMOJIS) buildSongLineEmojis(vLines, glosses) else List(vLines.size) { "" }

    // Deterministic per-song seed so burst & widget pattern feels organic yet never flickers
    val songSeed = vLines.take(8).fold(42L) { acc, line ->
        acc * 31L + line.text.hashCode().toLong() + line.timeMs
    }
    val rng = Random(songSeed)

    // 1. Assign chat sides with natural random bursts (e.g., 2 from left, 3-4 from right, etc.)
    val burstOptions = intArrayOf(2, 2, 3, 3, 4, 2, 3, 1, 4, 2)
    val sides = BooleanArray(vLines.size)
    if (hasExplicitAlignment) {
        for (i in vLines.indices) sides[i] = vLines[i].alignEnd
    } else if (!ENABLE_RANDOM_BURSTS) {
        for (i in vLines.indices) sides[i] = i % 2 == 1
    } else {
        var currentRight = rng.nextBoolean()
        var remaining = if (rng.nextBoolean()) 2 else 1
        var lastBurstSize = remaining
        for (i in vLines.indices) {
            sides[i] = currentRight
            remaining--
            if (remaining <= 0) {
                currentRight = !currentRight
                var nextBurst = burstOptions[rng.nextInt(burstOptions.size)]
                if (nextBurst == lastBurstSize) {
                    nextBurst = burstOptions[(rng.nextInt(burstOptions.size) + 2) % burstOptions.size]
                }
                lastBurstSize = nextBurst
                remaining = nextBurst
            }
        }
    }

    // 2. Pick aesthetic chat widgets interleaved naturally among standard bubbles
    val widgetKinds = Array(vLines.size) { ChatWidgetKind.STANDARD }
    if (ENABLE_CHAT_WIDGETS) {
        val widgetRotation = listOf(
            ChatWidgetKind.APPLE_MAP,
            ChatWidgetKind.VOICE_NOTE,
            ChatWidgetKind.MEMORY_CARD,
            ChatWidgetKind.VINYL_LINK,
        )
        var rotationCursor = 0
        var lastWidgetIndex = -3
        var mapShown = false

        for (i in vLines.indices) {
            val text = vLines[i].text.trim()
            if (text.length < 6) continue

            val gap = i - lastWidgetIndex
            if (gap < 3) continue

            val words = extractNormalizedWords(
                text + " " + (glosses.getOrNull(i).orEmpty()),
            ).toSet()

            val chosenKind: ChatWidgetKind? = when {
                // Guarantee an Apple Maps widget appears early in the song
                !mapShown && (words.any { it in MAP_TRIGGER_WORDS } || i in 2..4) -> {
                    mapShown = true
                    ChatWidgetKind.APPLE_MAP
                }
                words.any { it in MAP_TRIGGER_WORDS } && gap >= 4 -> ChatWidgetKind.APPLE_MAP
                words.any { it in VOICE_TRIGGER_WORDS } && gap >= 4 -> ChatWidgetKind.VOICE_NOTE
                words.any { it in MEMORY_TRIGGER_WORDS } && gap >= 4 -> ChatWidgetKind.MEMORY_CARD
                gap >= 5 || (gap >= 4 && rng.nextFloat() < 0.45f) -> {
                    val next = widgetRotation[rotationCursor % widgetRotation.size]
                    rotationCursor++
                    if (next == ChatWidgetKind.APPLE_MAP) mapShown = true
                    next
                }
                else -> null
            }

            if (chosenKind != null) {
                widgetKinds[i] = chosenKind
                lastWidgetIndex = i
            }
        }
    }

    val mapLabels = MAP_LABELS_BY_MOOD[dominantMood] ?: listOf("Midnight Drive · Live")
    val tapbacks = TAPBACK_BY_MOOD[dominantMood] ?: listOf("💜", "✨")

    return vLines.indices.map { i ->
        val alignRight = sides[i]
        val isFirst = i == 0 || sides[i - 1] != alignRight || widgetKinds[i - 1] != ChatWidgetKind.STANDARD
        val isLast = i == vLines.lastIndex || sides[i + 1] != alignRight || widgetKinds[i + 1] != ChatWidgetKind.STANDARD
        val kind = widgetKinds[i]

        val tapback = if (
            ENABLE_TAPBACK_PILLS &&
            kind == ChatWidgetKind.STANDARD &&
            isLast &&
            rng.nextFloat() < 0.36f
        ) {
            tapbacks[(i + rng.nextInt(tapbacks.size)) % tapbacks.size]
        } else {
            null
        }

        BubblePlan(
            alignRight = alignRight,
            isFirstInBurst = isFirst,
            isLastInBurst = isLast,
            widgetKind = kind,
            emoji = emojis[i],
            tapbackEmoji = tapback,
            mapLocationLabel = mapLabels[(i / 2) % mapLabels.size],
            mood = dominantMood,
        )
    }
}

// ---------- Full Android Vibe Emoji Engine (English + Hinglish + Hindi Devanagari) ----------

private enum class SongMood {
    ROMANTIC,
    HEARTBREAK,
    HYPE,
    NIGHT_CHILL,
    HAPPY_VIBES,
}

private data class LyricEmojiCategory(
    val mood: SongMood,
    val exactWords: Set<String>,
    val stems: List<String>,
    val emojis: List<String>,
)

private val EMOJI_CATEGORIES = listOf(
    LyricEmojiCategory(
        mood = SongMood.ROMANTIC,
        exactWords = setOf(
            "love", "loved", "loving", "lover", "heart", "hearts", "baby", "babe", "darling",
            "honey", "sweetheart", "forever", "yours", "mine", "soulmate", "crush", "adore",
            "hug", "hugs", "kiss", "kisses", "lips", "embrace", "romance", "romantic", "cuddle",
            "pyar", "pyaar", "ishq", "dil", "jaan", "jaanu", "mohabbat", "sanam", "mehboob",
            "chahat", "dhadkan", "haseen", "sohni", "sohniye", "heeriye", "mahi", "yaara", "jaaneman",
            "aashiqui", "ashiq", "humdum", "humsafar", "saajan", "piya", "sajna", "dildar",
            "प्यार", "इश्क़", "इश्क", "दिल", "जान", "मोहब्बत", "सनम", "महबूब", "चाहत",
            "धड़कन", "आशिकी", "हमसफर", "साजन", "पिया", "सजना", "हीरिये", "माही", "यारा",
        ),
        stems = listOf("love", "heart", "kiss", "darl", "roman", "pyar", "pyaa", "ishq", "mohabb", "chahat", "dhadk", "प्यार", "इश्", "मोहब्ब", "धड़क"),
        emojis = listOf("❤️", "💖", "💗", "💓", "💞", "💕", "💘", "💝", "❤️‍🔥", "🫶", "😍", "🥰", "😘", "🫂", "💌", "💍", "🤍", "🩷", "💜"),
    ),
    LyricEmojiCategory(
        mood = SongMood.HEARTBREAK,
        exactWords = setOf(
            "cry", "cries", "crying", "cried", "tear", "tears", "broken", "break", "broke",
            "heartbreak", "hurt", "hurts", "hurting", "pain", "painful", "lonely", "alone",
            "empty", "scar", "scars", "bleed", "bleeding", "goodbye", "bye", "farewell",
            "miss", "missed", "missing", "sorry", "regret", "lost", "sad", "ache", "drown",
            "shatter", "shattered", "leaving", "left", "gone", "betray", "cheated",
            "dard", "rona", "roya", "royi", "rote", "aasu", "aansu", "ansoo", "tanha", "tanhai",
            "akela", "akeli", "toota", "tooti", "tuta", "judai", "alvida", "bewafa", "zakhm",
            "khoya", "bichhad", "udaas", "udas", "gham", "gam", "bikhar", "bikhra", "saza",
            "दर्द", "रोना", "रोया", "आँसू", "आंसू", "तन्हा", "तन्हाई", "अकेला", "अकेली",
            "टूटा", "टूटी", "जुदाई", "अलविदा", "बेवफा", "जख्म", "ज़ख्म", "खोया", "उदास", "गम", "ग़म", "बिखर",
        ),
        stems = listOf("cry", "tear", "brok", "hurt", "pain", "lone", "miss", "sad", "shatt", "dard", "aans", "tanha", "toot", "bewaf", "zakhm", "दर्द", "आंसू", "आँसू", "तन्हा", "टूट", "जुदा", "बेवफ", "उदास"),
        emojis = listOf("💔", "❤️‍🩹", "😢", "😭", "🥹", "😔", "😞", "😟", "😥", "😰", "🥀", "🖤", "🩹", "😿", "😣", "😖"),
    ),
    LyricEmojiCategory(
        mood = SongMood.NIGHT_CHILL,
        exactWords = setOf(
            "rain", "raining", "rainy", "raindrop", "drop", "drops", "water", "ocean", "sea",
            "wave", "waves", "river", "storm", "thunder", "lightning", "wet", "drip", "dripping",
            "flood", "shore", "beach", "tide", "umbrella", "puddle", "splash", "mist", "fog",
            "barish", "baarish", "barsaat", "barsat", "boond", "boondein", "paani", "pani",
            "samundar", "samandar", "leher", "lehrein", "nadi", "toofan", "tufan", "bheega", "bheegi",
            "बारिश", "बरसात", "बूंद", "बूँद", "पानी", "समंदर", "समुंदर", "लहर", "नदी", "तूफान", "तूफ़ान", "भीगा", "भीगी",
        ),
        stems = listOf("rain", "water", "ocean", "wave", "storm", "thund", "barish", "baarish", "barsa", "boond", "samund", "toofan", "बारिश", "बरसात", "समंद", "तूफ"),
        emojis = listOf("🌧️", "💧", "💦", "🌊", "☔", "☂️", "⛈️", "🌩️", "🫧", "🐚", "🏝️", "⚓", "🌫️"),
    ),
    LyricEmojiCategory(
        mood = SongMood.HYPE,
        exactWords = setOf(
            "fire", "burn", "burns", "burning", "burnt", "flame", "flames", "hot", "lit",
            "smoke", "smoking", "spark", "sparks", "heat", "blaze", "explode", "explosion",
            "ashes", "wildfire", "lava", "boom", "ignite", "spicy",
            "aag", "jal", "jala", "jalta", "jalti", "shola", "sholay", "dhua", "dhuan", "chingari", "garmi",
            "आग", "जल", "जला", "जलता", "शोला", "धुआं", "धुआँ", "चिंगारी", "गर्मी",
        ),
        stems = listOf("fire", "burn", "flam", "smok", "spark", "blaz", "explod", "aag", "shola", "dhua", "आग", "जल", "शोल", "धुआ"),
        emojis = listOf("🔥", "❤️‍🔥", "💥", "☄️", "🌋", "🧨", "🥵", "🌶️", "⚡", "🎇", "🎆"),
    ),
    LyricEmojiCategory(
        mood = SongMood.NIGHT_CHILL,
        exactWords = setOf(
            "moon", "moonlight", "night", "nights", "midnight", "dark", "darkness", "shadow",
            "shadows", "late", "3am", "2am", "4am", "evening", "dusk", "twilight", "eclipse",
            "raat", "raatein", "ratein", "chaand", "chand", "chandni", "andhera", "andheri",
            "shaam", "sham", "saanjh", "sanjh", "saya", "saaya", "parchai", "parchhai",
            "रात", "रातें", "चाँद", "चांद", "चांदनी", "अंधेरा", "अँधेरा", "शाम", "साया", "परछाई",
        ),
        stems = listOf("moon", "night", "dark", "shado", "raat", "chaand", "chand", "andher", "shaam", "रात", "चांद", "चाँद", "अंधेर", "शाम"),
        emojis = listOf("🌙", "🌒", "🌔", "🌕", "🌌", "🌃", "🌆", "🌉", "🕯️", "🌑", "🦉", "💜"),
    ),
    LyricEmojiCategory(
        mood = SongMood.HAPPY_VIBES,
        exactWords = setOf(
            "star", "stars", "sky", "skies", "heaven", "galaxy", "universe", "space", "cosmos",
            "shine", "shines", "shining", "glow", "glowing", "light", "lights", "bright",
            "sun", "sunshine", "sunlight", "sunrise", "sunset", "morning", "dawn", "rainbow", "sparkle",
            "taare", "tare", "sitare", "sitara", "aasman", "aasmaan", "asman", "roshni", "chamak",
            "suraj", "sooraj", "kiran", "subah", "savera", "ujala", "jhilmil", "falak",
            "तारे", "सितारे", "आसमान", "रोशनी", "चमक", "सूरज", "किरण", "सुबह", "सवेरा", "उजाला", "फलक",
        ),
        stems = listOf("star", "galax", "shin", "glow", "bright", "sun", "sparkl", "sitar", "aasma", "roshn", "chamak", "suraj", "सितार", "आसमान", "रोशन", "सूरज"),
        emojis = listOf("✨", "⭐", "🌟", "💫", "🌠", "☀️", "🌤️", "🌅", "🌄", "🌇", "🌈", "🔆", "💡", "🪩"),
    ),
    LyricEmojiCategory(
        mood = SongMood.ROMANTIC,
        exactWords = setOf(
            "eye", "eyes", "look", "looks", "looking", "stare", "staring", "watch", "watching",
            "see", "seeing", "sight", "vision", "blink", "glance", "wink", "gaze",
            "aankh", "aankhein", "ankh", "ankhein", "naina", "nain", "nazar", "nazrein",
            "dekh", "dekha", "dekhu", "dekhna", "palkein", "kajal", "kaajal", "surma",
            "आँख", "आंख", "आँखें", "आंखें", "नैना", "नैन", "नजर", "नज़र", "नज़रें", "देख", "देखा", "पलकें", "काजल",
        ),
        stems = listOf("eye", "look", "watch", "aankh", "ankh", "nain", "nazar", "dekh", "kajal", "आँख", "आंख", "नैन", "नजर", "नज़र", "देख", "काजल"),
        emojis = listOf("👀", "👁️", "🥹", "😍", "🫣", "😉", "😌", "🥺", "🤩", "😏", "✨"),
    ),
    LyricEmojiCategory(
        mood = SongMood.HAPPY_VIBES,
        exactWords = setOf(
            "smile", "smiles", "smiling", "laugh", "laughs", "laughing", "happy", "happiness",
            "joy", "joyful", "cheer", "glad", "bliss", "fun", "funny", "giggle", "awesome",
            "muskaan", "muskan", "muskurana", "hasi", "hansi", "hasna", "khushi", "khush", "masti", "maza",
            "मुस्कान", "मुस्कुराना", "हंसी", "हँसी", "खुशी", "ख़ुशी", "खुश", "मस्ती", "मज़ा",
        ),
        stems = listOf("smil", "laugh", "happ", "joy", "musk", "hasi", "hansi", "khush", "मुस्क", "हंसी", "हँसी", "खुश", "ख़ुश"),
        emojis = listOf("😊", "😁", "😄", "😃", "😆", "😂", "🤣", "😇", "🥳", "🤩", "😋", "🤗", "🙌", "👏"),
    ),
    LyricEmojiCategory(
        mood = SongMood.ROMANTIC,
        exactWords = setOf(
            "rose", "roses", "flower", "flowers", "bloom", "blooming", "petal", "petals",
            "garden", "spring", "butterfly", "butterflies", "leaf", "leaves", "tree", "trees",
            "forest", "woods", "mountain", "mountains", "valley", "nature", "green", "autumn",
            "phool", "phul", "gulab", "gulaab", "kali", "bagh", "baag", "bahar", "bahaar",
            "titli", "patte", "ped", "pahad", "pahaad", "wadi", "vaadi", "khushboo", "khushbu", "mahak",
            "फूल", "गुलाब", "कली", "बाग", "बहार", "तितली", "पत्ते", "पेड़", "पहाड़", "वादी", "खुशबू", "महक",
        ),
        stems = listOf("rose", "flow", "bloom", "butterfl", "gard", "mount", "phool", "gulab", "bahar", "titli", "khushb", "फूल", "गुलाब", "तितल", "बहार", "खुशबू"),
        emojis = listOf("🌹", "🌷", "🌸", "🌺", "🌻", "🌼", "💐", "🪷", "🪻", "🦋", "🍃", "🌿", "🍀", "🍁", "🍂"),
    ),
    LyricEmojiCategory(
        mood = SongMood.HAPPY_VIBES,
        exactWords = setOf(
            "music", "song", "songs", "beat", "beats", "bass", "dance", "dancing", "dancer",
            "club", "party", "vibe", "vibes", "rhythm", "sound", "sing", "singing", "singer",
            "voice", "melody", "tempo", "dj", "stage", "concert", "guitar", "piano", "drum",
            "lyrics", "tune", "chorus", "speaker", "volume", "groove",
            "gaana", "gana", "sangeet", "naach", "nach", "nachna", "dhun", "aawaz", "awaaz",
            "mehfil", "jashn", "dhol", "taal", "sur", "raag", "geet", "saaz",
            "गाना", "संगीत", "नाच", "धुन", "आवाज़", "आवाज", "महफ़िल", "महफिल", "जश्न", "ढोल", "ताल", "सुर", "गीत", "साज़",
        ),
        stems = listOf("music", "song", "danc", "part", "sing", "melod", "guit", "pian", "gaana", "sangeet", "naach", "awaaz", "mehfil", "गाना", "संगीत", "नाच", "आवा"),
        emojis = listOf("🎵", "🎶", "🎧", "🎤", "🎸", "🎹", "🥁", "🎷", "🎻", "🪩", "🎉", "🎊", "💃", "🕺", "🔊", "🎙️"),
    ),
    LyricEmojiCategory(
        mood = SongMood.HYPE,
        exactWords = setOf(
            "car", "cars", "drive", "driving", "ride", "riding", "road", "roads", "highway",
            "fast", "speed", "wheel", "wheels", "street", "streets", "city", "town", "bike",
            "motorcycle", "drift", "race", "racing", "flight", "plane", "train", "journey", "trip",
            "gaadi", "gaddi", "gadi", "rasta", "raasta", "sadak", "shehar", "shahar", "safar",
            "manzil", "raahi", "rahi", "musafir", "gali", "galiyan", "tez",
            "गाड़ी", "रास्ता", "सड़क", "शहर", "सफर", "सफ़र", "मंज़िल", "मंजिल", "मुसाफिर", "गली", "गलियां", "तेज़",
        ),
        stems = listOf("driv", "rid", "road", "highw", "speed", "stree", "race", "journ", "gaad", "gadd", "raast", "safar", "manzil", "musaf", "गाड़ी", "रास्त", "सफर", "मंजिल", "मुसाफ"),
        emojis = listOf("🏎️", "🚗", "🏍️", "🛣️", "🚦", "🌆", "🏙️", "✈️", "🗺️", "🧭", "💨", "🌍"),
    ),
    LyricEmojiCategory(
        mood = SongMood.HYPE,
        exactWords = setOf(
            "king", "queen", "crown", "throne", "money", "cash", "rich", "wealth", "gold",
            "golden", "diamond", "diamonds", "ice", "flex", "boss", "win", "winner", "winning",
            "champion", "power", "empire", "drip", "legend", "royal", "luxury", "famous", "fame",
            "million", "billion", "gucci", "rolex", "level", "top", "goat",
            "raja", "rani", "badshah", "baadshah", "paisa", "paise", "sona", "heera", "jeet",
            "shaan", "sher", "taqat", "takat", "daulat", "shohrat", "sultan", "nawabi", "swag",
            "राजा", "रानी", "बादशाह", "पैसा", "पैसे", "सोना", "हीरा", "जीत", "शान", "शेर", "ताकत", "दौलत", "शोहरत", "सुल्तान",
        ),
        stems = listOf("king", "queen", "crown", "money", "gold", "diam", "boss", "champ", "legen", "royal", "badsh", "paisa", "daulat", "sultan", "बादश", "पैस", "दौलत", "सुल्तान"),
        emojis = listOf("👑", "💎", "💍", "💸", "💰", "💵", "🏆", "🥇", "🕶️", "😎", "🦁", "🦅", "💯", "🥂"),
    ),
    LyricEmojiCategory(
        mood = SongMood.HYPE,
        exactWords = setOf(
            "devil", "demon", "toxic", "poison", "danger", "dangerous", "killer", "kill",
            "blood", "ghost", "crazy", "mad", "wild", "savage", "monster", "villain", "hell",
            "chaos", "psycho", "insane", "angry", "rage", "hate", "revenge", "enemy", "curse",
            "zeher", "zahar", "pagal", "paagal", "deewana", "deewani", "diwana", "junoon",
            "nasha", "nashila", "shaitan", "khatra", "khatarnak", "khoon", "dushman", "badla", "gussa", "tabahi",
            "ज़हर", "जहर", "पागल", "दीवाना", "दीवानी", "जुनून", "नशा", "शैतान", "खतरा", "खून", "दुश्मन", "बदला", "गुस्सा", "तबाही",
        ),
        stems = listOf("devil", "demon", "toxic", "pois", "dang", "kill", "craz", "savag", "monst", "vill", "pagal", "deewan", "junoon", "nasha", "shait", "पागल", "दीवान", "जुनून", "शैतान", "खतर"),
        emojis = listOf("😈", "👿", "💀", "👻", "🃏", "🌪️", "🐍", "🖤", "🩸", "⛓️", "💣", "😤", "🤯", "🤪"),
    ),
    LyricEmojiCategory(
        mood = SongMood.NIGHT_CHILL,
        exactWords = setOf(
            "dream", "dreams", "dreaming", "sleep", "sleeping", "asleep", "cloud", "clouds",
            "float", "floating", "fly", "flying", "wing", "wings", "high", "free", "freedom",
            "magic", "magical", "wonder", "fantasy", "fairy", "wish", "wishes", "imagine", "breeze", "wind",
            "khwaab", "khwab", "sapna", "sapne", "neend", "nind", "baadal", "badal", "udna",
            "udd", "udaan", "pankh", "aazad", "azad", "aazadi", "jadu", "jaadu", "hawa", "hawayein", "pari",
            "ख़्वाब", "ख्वाब", "सपना", "सपने", "नींद", "बादल", "उड़ना", "उड़ान", "पंख", "आज़ाद", "आजाद", "जादू", "हवा", "हवाएं", "परी",
        ),
        stems = listOf("dream", "sleep", "cloud", "float", "wing", "free", "magic", "khwa", "sapn", "neend", "baad", "udaa", "aaza", "jaad", "ख्वाब", "ख़्वाब", "सपन", "बादल", "उड़", "आजाद", "आज़ाद", "जादू"),
        emojis = listOf("💭", "💤", "😴", "☁️", "⛅", "🕊️", "🦅", "🪽", "🎈", "🪄", "🔮", "🧚", "🌬️"),
    ),
    LyricEmojiCategory(
        mood = SongMood.NIGHT_CHILL,
        exactWords = setOf(
            "cold", "colder", "ice", "icy", "freeze", "freezing", "frozen", "snow", "snowing",
            "winter", "chill", "chilly", "frost", "shiver", "numb",
            "thand", "thanda", "thandi", "barf", "baraf", "sardi", "sard", "mausam", "kohra", "dhund",
            "ठंड", "ठंडा", "ठंडी", "बर्फ", "बर्फ़", "सर्दी", "सर्द", "मौसम", "कोहरा", "धुंध",
        ),
        stems = listOf("cold", "freez", "froz", "snow", "wint", "chill", "frost", "thand", "barf", "sard", "ठंड", "बर्फ", "सर्द"),
        emojis = listOf("❄️", "🧊", "🥶", "🌨️", "🌬️", "🏔️", "🫧", "🩵", "🤍"),
    ),
    LyricEmojiCategory(
        mood = SongMood.NIGHT_CHILL,
        exactWords = setOf(
            "time", "clock", "wait", "waiting", "moment", "moments", "second", "seconds",
            "hour", "hours", "minute", "minutes", "always", "never", "yesterday", "tomorrow",
            "today", "memory", "memories", "remember", "past", "future", "forever", "eternity", "story",
            "pal", "waqt", "wakt", "samay", "lamha", "lamhe", "intezaar", "intezar", "kal",
            "aaj", "yaad", "yaadein", "yadein", "kahani", "kahaani", "daastan", "dastan", "umr", "umar", "zindagi",
            "पल", "वक़्त", "वक्त", "समय", "लम्हा", "लम्हे", "इंतज़ार", "इंतजार", "कल", "आज", "याद", "यादें", "कहानी", "दास्तान", "ज़िंदगी", "जिंदगी",
        ),
        stems = listOf("time", "clock", "wait", "momen", "memor", "remem", "waqt", "lamh", "intez", "yaad", "kahan", "zindag", "वक़्त", "वक्त", "लम्ह", "इंतज", "याद", "कहान", "ज़िंदग", "जिंदग"),
        emojis = listOf("⏳", "⌛", "⏰", "🕰️", "♾️", "📸", "🎞️", "📖", "📝"),
    ),
    LyricEmojiCategory(
        mood = SongMood.ROMANTIC,
        exactWords = setOf(
            "call", "calling", "phone", "text", "texting", "message", "talk", "talking",
            "tell", "say", "saying", "whisper", "word", "words", "name", "secret", "secrets",
            "ring", "reply", "seen", "chat", "listen", "hear", "silence", "quiet",
            "baat", "baatein", "batein", "naam", "pukaar", "pukar", "bol", "bolo", "sun",
            "suno", "kaha", "kehna", "raaz", "raz", "khamosh", "khamoshi", "chup", "alfaz", "alfaaz", "lafz",
            "बात", "बातें", "नाम", "पुकार", "बोल", "सुन", "सुनो", "कहना", "राज़", "राज", "खामोश", "खामोशी", "चुप", "अल्फ़ाज़", "लफ़्ज़",
        ),
        stems = listOf("call", "phon", "text", "messag", "talk", "whisp", "secr", "baat", "puka", "khamo", "alfaa", "बात", "पुकार", "खामोश", "अल्फ़"),
        emojis = listOf("💬", "📱", "📞", "💌", "📩", "🗣️", "🤫", "🔔"),
    ),
    LyricEmojiCategory(
        mood = SongMood.ROMANTIC,
        exactWords = setOf(
            "angel", "angels", "god", "lord", "pray", "prayer", "praying", "bless", "blessed",
            "blessing", "fate", "destiny", "soul", "spirit", "miracle", "faith", "believe", "halo", "karma",
            "khuda", "rab", "rabb", "rabba", "dua", "duaa", "duaayein", "kismat", "qismat",
            "naseeb", "farishta", "ishwar", "bhagwan", "maula", "ibadat", "ibaadat", "rooh", "ruh", "mannat", "sajda",
            "खुदा", "ख़ुदा", "रब", "रब्बा", "दुआ", "किस्मत", "क़िस्मत", "नसीब", "फरिश्ता", "भगवान", "मौला", "इबादत", "रूह", "मन्नत", "सजदा",
        ),
        stems = listOf("angel", "pray", "bless", "destin", "miracl", "khuda", "rabba", "kismat", "qismat", "naseeb", "ibada", "mannat", "sajda", "खुदा", "ख़ुदा", "किस्म", "नसीब", "इबाद", "मन्नत"),
        emojis = listOf("🪽", "🙏", "👼", "😇", "✨", "🕊️", "🕯️", "🧿", "🤍", "🌟"),
    ),
    LyricEmojiCategory(
        mood = SongMood.NIGHT_CHILL,
        exactWords = setOf(
            "wine", "drink", "drinks", "drinking", "drunk", "bottle", "glass", "champagne",
            "whiskey", "vodka", "beer", "bar", "cheers", "coffee", "tea", "cup", "sip", "toast",
            "sharab", "sharaab", "jaam", "jam", "paimana", "chai", "peena", "piya", "madhosh", "behosh",
            "शराब", "जाम", "पैमाना", "चाय", "पीना", "मदहोश",
        ),
        stems = listOf("wine", "drink", "drunk", "bottl", "champag", "whisk", "coff", "sharab", "sharaab", "madhos", "शराब", "मदहोश"),
        emojis = listOf("🍷", "🥂", "🍸", "🍹", "🥃", "🍾", "☕", "🍵", "🧋"),
    ),
    LyricEmojiCategory(
        mood = SongMood.ROMANTIC,
        exactWords = setOf(
            "hand", "hands", "touch", "touching", "hold", "holding", "finger", "fingers",
            "promise", "swear", "trust", "together", "side", "close", "closer", "near", "hug",
            "haath", "hath", "haathon", "hathon", "chhuna", "chhua", "thama", "thaam", "wada",
            "waada", "kasam", "qasam", "bharosa", "saath", "sath", "kareeb", "qareeb", "paas", "gale",
            "हाथ", "हाथों", "छूना", "थाम", "वादा", "कसम", "क़सम", "भरोसा", "साथ", "करीब", "क़रीब", "पास", "गले",
        ),
        stems = listOf("hand", "touch", "hold", "promis", "togeth", "haath", "waada", "kasam", "bharos", "karee", "हाथ", "वादा", "कसम", "भरोस", "करीब"),
        emojis = listOf("🤝", "🤞", "🫶", "🫂", "🙌", "✌️", "🤟", "🤍"),
    ),
    LyricEmojiCategory(
        mood = SongMood.HYPE,
        exactWords = setOf(
            "war", "fight", "fighting", "battle", "soldier", "warrior", "strong", "stronger",
            "strength", "hustle", "grind", "rise", "rising", "conquer", "victory", "unstoppable",
            "bullet", "gun", "sword", "shield", "target", "beast", "wolf", "tiger", "lion", "fearless",
            "jang", "jung", "ladai", "ladaai", "himmat", "hosla", "hausla", "junoon", "mehnat",
            "yoddha", "shikar", "shikaar", "nishana", "goli", "bandook", "talwar", "baazi",
            "जंग", "लड़ाई", "हिम्मत", "हौसला", "मेहनत", "योद्धा", "शिकार", "निशाना", "गोली", "बंदूक", "तलवार", "बाज़ी",
        ),
        stems = listOf("fight", "battl", "warri", "stron", "hustl", "grind", "victo", "fearl", "himmat", "hausl", "mehnat", "bandook", "लड़ाई", "हिम्मत", "हौसल", "मेहनत"),
        emojis = listOf("⚔️", "🛡️", "🥊", "🎯", "💪", "🦁", "🐺", "🦅", "🚀", "🏁", "🏆", "🔥", "⚡"),
    ),
    LyricEmojiCategory(
        mood = SongMood.ROMANTIC,
        exactWords = setOf(
            "shy", "blush", "blushing", "cute", "pretty", "beautiful", "gorgeous", "angel",
            "sweet", "sugar", "candy", "chocolate", "cherry", "strawberry", "flirt", "tease",
            "charm", "magic", "crush", "butterflies", "melt", "melting",
            "sharma", "sharm", "sharmili", "pyari", "pyaari", "khubsurat", "khoobsurat",
            "sundar", "ada", "adaayein", "nakhra", "nakhre", "meetha", "meethi", "chori", "ishara",
            "शर्म", "शर्मा", "प्यारी", "खूबसूरत", "ख़ूबसूरत", "सुंदर", "अदा", "नखरे", "नखरा", "मीठा", "मीठी", "इशारा",
        ),
        stems = listOf("blush", "cute", "prett", "beaut", "gorge", "sweet", "flirt", "sharm", "khubsu", "khoobsu", "nakhra", "nakhr", "खूबसूर", "सुंदर", "नखर"),
        emojis = listOf("🫣", "🤭", "😳", "🥺", "🫠", "😏", "😉", "🥰", "💓", "🎀", "🧸", "🍓", "🍒", "🌸"),
    ),
    LyricEmojiCategory(
        mood = SongMood.NIGHT_CHILL,
        exactWords = setOf(
            "mind", "head", "think", "thinking", "overthink", "thought", "thoughts", "confused",
            "dizzy", "spinning", "spiral", "blur", "blurry", "numb", "stuck", "trapped", "question",
            "why", "what", "how", "maybe", "wonder", "doubt", "maze",
            "dimag", "dimaag", "soch", "socha", "sochta", "uljhan", "uljha", "paheli", "sawal",
            "sawaal", "kyun", "kyu", "kaise", "kahan", "bhool", "bhula", "khayal", "khayaal",
            "दिमाग", "सोच", "उलझन", "पहेली", "सवाल", "क्यों", "कैसे", "कहाँ", "भूल", "ख़याल", "ख्याल",
        ),
        stems = listOf("think", "though", "confus", "dizz", "spinn", "quest", "dimaa", "uljh", "sawa", "khayaa", "दिमाग", "उलझ", "सवाल", "खयाल", "ख़याल"),
        emojis = listOf("😵‍💫", "🤯", "🤔", "😶‍🌫️", "🫥", "🫤", "😕", "🙃", "🌀", "💭"),
    ),
    LyricEmojiCategory(
        mood = SongMood.HAPPY_VIBES,
        exactWords = setOf(
            "home", "house", "room", "door", "window", "friend", "friends", "homie", "homies",
            "bro", "brother", "sister", "family", "crew", "squad", "gang", "team", "people",
            "ghar", "kamra", "darwaza", "khidki", "dost", "dosti", "yaar", "yaari", "bhai",
            "apne", "apna", "parivar", "duniya", "jag",
            "घर", "कमरा", "दरवाज़ा", "खिड़की", "दोस्त", "दोस्ती", "यार", "यारी", "भाई", "अपने", "परिवार", "दुनिया",
        ),
        stems = listOf("home", "hous", "frien", "famil", "squad", "dost", "yaar", "pariv", "duniy", "दोस्त", "यारी", "परिवार", "दुनिया"),
        emojis = listOf("🏠", "🏡", "🫂", "👯", "🫶", "🤝", "🌍", "💜", "🎉"),
    ),
    LyricEmojiCategory(
        mood = SongMood.HAPPY_VIBES,
        exactWords = setOf(
            "color", "colors", "colour", "colours", "paint", "red", "blue", "black", "white",
            "pink", "purple", "green", "yellow", "silver", "neon", "art", "picture", "frame", "mirror",
            "rang", "rangeen", "laal", "lal", "neela", "nila", "kala", "kaala", "safed", "gulabi",
            "tasveer", "tasvir", "aaina", "aina", "sheesha", "shisha", "chaandi", "chandi",
            "रंग", "रंगीन", "लाल", "नीला", "काला", "सफेद", "गुलाबी", "तस्वीर", "आईना", "शीशा", "चांदी",
        ),
        stems = listOf("colo", "paint", "pictu", "mirro", "rang", "gulab", "tasve", "aaina", "sheesh", "रंग", "तस्वीर", "आईन", "शीश"),
        emojis = listOf("🌈", "🎨", "🔮", "🪩", "✨", "💫", "🫧", "🦋", "🪞", "💜", "🩷", "🩵", "🖤", "🤍"),
    ),
)

private val MOOD_FALLBACK_POOLS: Map<SongMood, List<String>> = mapOf(
    SongMood.ROMANTIC to listOf("💜", "💖", "💗", "💕", "💘", "🫶", "🥰", "😍", "🌹", "🦋", "✨", "🤍", "🩷", "💌", "🫂"),
    SongMood.HEARTBREAK to listOf("💔", "❤️‍🩹", "😢", "🥹", "😔", "🥀", "🖤", "🌧️", "💧", "🌙", "🌫️", "🕯️", "💭", "⏳"),
    SongMood.HYPE to listOf("🔥", "⚡", "💥", "👑", "💎", "😎", "😈", "🚀", "🏆", "💯", "🦁", "🏎️", "🔊", "🪩", "🎯"),
    SongMood.NIGHT_CHILL to listOf("🌙", "✨", "⭐", "🌟", "🌌", "🌃", "🌊", "🫧", "☁️", "💭", "🎧", "🕊️", "🦋", "💫", "🔮"),
    SongMood.HAPPY_VIBES to listOf("🎵", "🎶", "🎧", "✨", "😊", "🥳", "🎉", "🌸", "🌺", "☀️", "🌈", "🦋", "💫", "🪩", "🫶"),
)

private val NON_WORD_REGEX = Regex("[^\\p{L}\\p{N}\\p{M}]")
private val WHITESPACE_REGEX = Regex("\\s+")

private fun extractNormalizedWords(text: String): List<String> =
    text.lowercase()
        .split(WHITESPACE_REGEX)
        .map { it.replace(NON_WORD_REGEX, "") }
        .filter { it.isNotEmpty() }

private fun scoreLineAgainstCategory(
    words: List<String>,
    joinedLine: String,
    category: LyricEmojiCategory,
): Int {
    var score = 0
    for (w in words) {
        if (w in category.exactWords) {
            score += 5
        } else if (w.length >= 3 && category.stems.any { stem -> w.startsWith(stem) || w.contains(stem) }) {
            score += 2
        }
    }
    if (score == 0 && joinedLine.length >= 4) {
        for (w in category.exactWords) {
            if (w.length >= 4 && joinedLine.contains(w)) {
                score += 1
            }
        }
    }
    return score
}

private fun detectDominantMood(vLines: List<VLine>, glosses: List<String?>): SongMood {
    val totals = mutableMapOf(
        SongMood.ROMANTIC to 0,
        SongMood.HEARTBREAK to 0,
        SongMood.HYPE to 0,
        SongMood.NIGHT_CHILL to 0,
        SongMood.HAPPY_VIBES to 0,
    )
    vLines.forEachIndexed { idx, line ->
        val combined = buildString {
            append(line.text)
            val gloss = glosses.getOrNull(idx)
            if (!gloss.isNullOrBlank()) {
                append(' ')
                append(gloss)
            }
        }
        val words = extractNormalizedWords(combined)
        val joined = words.joinToString(" ")
        for (cat in EMOJI_CATEGORIES) {
            totals[cat.mood] = (totals[cat.mood] ?: 0) + scoreLineAgainstCategory(words, joined, cat)
        }
    }
    return totals.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key ?: SongMood.NIGHT_CHILL
}

private fun buildSongLineEmojis(vLines: List<VLine>, glosses: List<String?>): List<String> {
    if (vLines.isEmpty()) return emptyList()
    val dominantMood = detectDominantMood(vLines, glosses)
    val fallbackPool = MOOD_FALLBACK_POOLS[dominantMood] ?: listOf("🎵", "✨", "🎶", "💫")
    val recent = ArrayDeque<String>()

    return vLines.mapIndexed { index, vLine ->
        val combined = buildString {
            append(vLine.text)
            val gloss = glosses.getOrNull(index)
            if (!gloss.isNullOrBlank()) {
                append(' ')
                append(gloss)
            }
        }
        val words = extractNormalizedWords(combined)
        if (words.isEmpty()) {
            ""
        } else {
            val joined = words.joinToString(" ")
            val bestCategory = EMOJI_CATEGORIES
                .map { cat -> cat to scoreLineAgainstCategory(words, joined, cat) }
                .filter { it.second > 0 }
                .maxByOrNull { it.second }
                ?.first

            val candidates = bestCategory?.emojis ?: fallbackPool
            val seed = ((joined.hashCode() + index * 31) and 0x7FFFFFFF)
            var picked = candidates[seed % candidates.size]

            if (picked in recent && candidates.size > 1) {
                for (offset in 1 until candidates.size) {
                    val alt = candidates[(seed + offset) % candidates.size]
                    if (alt !in recent) {
                        picked = alt
                        break
                    }
                }
            }

            recent.addLast(picked)
            if (recent.size > 4) recent.removeFirst()
            picked
        }
    }
}

// ---------- Typing Indicator Bubble ----------

@Composable
private fun TypingIndicatorRow(alignRight: Boolean) {
    val infinite = rememberInfiniteTransition(label = "typingDots")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI.toFloat()),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "typingPhase",
    )

    val bubbleShape = remember(alignRight) {
        if (alignRight) {
            RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 5.dp,
            )
        } else {
            RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = 5.dp,
                bottomEnd = 20.dp,
            )
        }
    }

    val bubbleBrush = remember(alignRight) {
        if (alignRight) {
            Brush.linearGradient(
                colors = listOf(
                    OutgoingPurpleTop.copy(alpha = 0.72f),
                    OutgoingPurpleBottom.copy(alpha = 0.65f),
                ),
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    IncomingGlassTop.copy(alpha = 0.80f),
                    IncomingGlassBottom.copy(alpha = 0.72f),
                ),
            )
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (alignRight) Arrangement.End else Arrangement.Start,
    ) {
        Row(
            modifier = Modifier
                .clip(bubbleShape)
                .background(bubbleBrush)
                .border(
                    width = 0.8.dp,
                    color = Color.White.copy(alpha = 0.25f),
                    shape = bubbleShape,
                )
                .padding(horizontal = 15.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (dot in 0 until 3) {
                val wave = ((sin(phase - dot * 0.95f) + 1f) * 0.5f)
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .graphicsLayer {
                            translationY = -wave * 5.5f
                            val s = 0.84f + wave * 0.26f
                            scaleX = s
                            scaleY = s
                            alpha = 0.42f + wave * 0.58f
                        }
                        .clip(CircleShape)
                        .background(Color.White),
                )
            }
        }
    }
}

// ---------- Shared TimedWord + Container Wrapper ----------

private data class TimedWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

@Composable
private fun ChatBubbleOrWidgetRow(
    index: Int,
    vLine: VLine,
    plan: BubblePlan,
    nextStartMs: Long?,
    gloss: String?,
    posMs: Long,
    playing: Boolean,
    isLineActive: Boolean,
    isPast: Boolean,
    latinFirst: Boolean,
    onTap: () -> Unit,
) {
    val alignRight = plan.alignRight
    val swingAngle = remember { Animatable(0f) }
    val popScale = remember { Animatable(1f) }
    val slideY = remember { Animatable(0f) }

    val lineDurationMs = remember(vLine, nextStartMs) {
        val estEnd = vLine.sungUntilMs?.takeIf { it > vLine.timeMs + 300L }
            ?: nextStartMs?.let { (it - 220L).coerceAtLeast(vLine.timeMs + 700L) }
            ?: (vLine.timeMs + 2800L)
        (estEnd - vLine.timeMs).coerceIn(650L, 9000L)
    }

    val timedWords = remember(vLine, nextStartMs, lineDurationMs) {
        if (vLine.words.isNotEmpty()) {
            vLine.words.mapIndexed { wIdx, w ->
                val fallbackEnd = vLine.words.getOrNull(wIdx + 1)?.startMs
                    ?: vLine.sungUntilMs?.takeIf { it > w.startMs }
                    ?: (w.startMs + 520L)
                val endMs = if (w.endMs > w.startMs) w.endMs else fallbackEnd
                TimedWord(text = w.text, startMs = w.startMs, endMs = endMs)
            }
        } else {
            val split = vLine.text.trim().split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
            if (split.isEmpty()) {
                emptyList()
            } else {
                val totalChars = split.sumOf { it.length.coerceAtLeast(2) }.coerceAtLeast(1)
                var cursor = vLine.timeMs
                split.map { token ->
                    val share = ((token.length.coerceAtLeast(2).toFloat() / totalChars) * lineDurationMs)
                        .toLong()
                        .coerceAtLeast(90L)
                    val start = cursor
                    val end = (cursor + share).coerceAtMost(vLine.timeMs + lineDurationMs)
                    cursor = end
                    TimedWord(text = token, startMs = start, endMs = end)
                }
            }
        }
    }

    LaunchedEffect(isLineActive) {
        if (isLineActive) {
            val tiltMag = if (plan.widgetKind == ChatWidgetKind.STANDARD) 7.8f else 5.2f
            val initialTilt = if (alignRight) tiltMag else -tiltMag
            swingAngle.snapTo(initialTilt)
            popScale.snapTo(0.86f)
            slideY.snapTo(26f)

            launch {
                swingAngle.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.38f,
                        stiffness = 230f,
                    ),
                )
            }
            launch {
                popScale.animateTo(
                    targetValue = 1.025f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = 320f,
                    ),
                )
            }
            launch {
                slideY.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.56f,
                        stiffness = 280f,
                    ),
                )
            }
        } else {
            launch { swingAngle.animateTo(0f, tween(220)) }
            launch { popScale.animateTo(if (isPast) 0.95f else 0.92f, tween(260)) }
            launch { slideY.animateTo(0f, tween(220)) }
        }
    }

    val bubbleAlpha by animateFloatAsState(
        targetValue = when {
            isLineActive -> 1f
            isPast -> 0.58f
            else -> 0.35f
        },
        animationSpec = tween(260),
        label = "bubbleAlpha",
    )

    val borderColor by animateColorAsState(
        targetValue = when {
            isLineActive && alignRight -> OutgoingPurpleBorderActive.copy(alpha = 0.72f)
            isLineActive -> Color.White.copy(alpha = 0.42f)
            alignRight -> OutgoingPurpleBorderDim.copy(alpha = 0.25f)
            else -> Color.White.copy(alpha = 0.13f)
        },
        animationSpec = tween(260),
        label = "borderColor",
    )

    val glowColor = if (alignRight) OutgoingPurpleGlow else Color(0xFFC084FC)

    val animatedContainerModifier = Modifier
        .graphicsLayer {
            transformOrigin = if (alignRight) {
                TransformOrigin(1f, 0.90f)
            } else {
                TransformOrigin(0f, 0.90f)
            }
            rotationZ = swingAngle.value
            scaleX = popScale.value
            scaleY = popScale.value
            translationY = slideY.value
            alpha = bubbleAlpha
        }
        .drawBehind {
            if (isLineActive) {
                val glowRadius = size.maxDimension.coerceAtLeast(1f) * 0.76f
                drawRoundRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            glowColor.copy(alpha = if (alignRight) 0.36f else 0.22f),
                            Color.Transparent,
                        ),
                        center = center,
                        radius = glowRadius,
                    ),
                    cornerRadius = CornerRadius(26.dp.toPx(), 26.dp.toPx()),
                )
            }
        }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (alignRight) Arrangement.End else Arrangement.Start,
    ) {
        when (plan.widgetKind) {
            ChatWidgetKind.APPLE_MAP -> {
                AppleMapLyricWidget(
                    index = index,
                    vLine = vLine,
                    plan = plan,
                    timedWords = timedWords,
                    gloss = gloss,
                    posMs = posMs,
                    playing = playing,
                    isLineActive = isLineActive,
                    isPast = isPast,
                    latinFirst = latinFirst,
                    borderColor = borderColor,
                    containerModifier = animatedContainerModifier,
                    onTap = onTap,
                )
            }

            ChatWidgetKind.VOICE_NOTE -> {
                VoiceNoteLyricWidget(
                    index = index,
                    vLine = vLine,
                    plan = plan,
                    timedWords = timedWords,
                    gloss = gloss,
                    lineDurationMs = lineDurationMs,
                    posMs = posMs,
                    playing = playing,
                    isLineActive = isLineActive,
                    isPast = isPast,
                    latinFirst = latinFirst,
                    borderColor = borderColor,
                    containerModifier = animatedContainerModifier,
                    onTap = onTap,
                )
            }

            ChatWidgetKind.MEMORY_CARD -> {
                MemoryPhotoLyricWidget(
                    index = index,
                    vLine = vLine,
                    plan = plan,
                    timedWords = timedWords,
                    gloss = gloss,
                    posMs = posMs,
                    isLineActive = isLineActive,
                    isPast = isPast,
                    latinFirst = latinFirst,
                    borderColor = borderColor,
                    containerModifier = animatedContainerModifier,
                    onTap = onTap,
                )
            }

            ChatWidgetKind.VINYL_LINK -> {
                VinylTrackLyricWidget(
                    vLine = vLine,
                    plan = plan,
                    timedWords = timedWords,
                    gloss = gloss,
                    posMs = posMs,
                    playing = playing,
                    isLineActive = isLineActive,
                    isPast = isPast,
                    latinFirst = latinFirst,
                    borderColor = borderColor,
                    containerModifier = animatedContainerModifier,
                    onTap = onTap,
                )
            }

            ChatWidgetKind.STANDARD -> {
                StandardChatBubble(
                    vLine = vLine,
                    plan = plan,
                    timedWords = timedWords,
                    gloss = gloss,
                    posMs = posMs,
                    isLineActive = isLineActive,
                    isPast = isPast,
                    latinFirst = latinFirst,
                    borderColor = borderColor,
                    containerModifier = animatedContainerModifier,
                    onTap = onTap,
                )
            }
        }
    }
}

// ---------- 1. Standard Grouped Chat Bubble + Tapback Reaction ----------

@Composable
private fun StandardChatBubble(
    vLine: VLine,
    plan: BubblePlan,
    timedWords: List<TimedWord>,
    gloss: String?,
    posMs: Long,
    isLineActive: Boolean,
    isPast: Boolean,
    latinFirst: Boolean,
    borderColor: Color,
    containerModifier: Modifier,
    onTap: () -> Unit,
) {
    val alignRight = plan.alignRight
    val bubbleShape = remember(alignRight, plan.isFirstInBurst, plan.isLastInBurst) {
        if (alignRight) {
            RoundedCornerShape(
                topStart = 22.dp,
                topEnd = if (plan.isFirstInBurst) 22.dp else 10.dp,
                bottomStart = 22.dp,
                bottomEnd = if (plan.isLastInBurst) 5.dp else 10.dp,
            )
        } else {
            RoundedCornerShape(
                topStart = if (plan.isFirstInBurst) 22.dp else 10.dp,
                topEnd = 22.dp,
                bottomStart = if (plan.isLastInBurst) 5.dp else 10.dp,
                bottomEnd = 22.dp,
            )
        }
    }

    val bubbleFill = remember(isLineActive, alignRight) {
        when {
            alignRight && isLineActive -> Brush.verticalGradient(
                colors = listOf(
                    OutgoingPurpleTop.copy(alpha = 0.94f),
                    OutgoingPurpleBottom.copy(alpha = 0.88f),
                ),
            )
            alignRight -> Brush.verticalGradient(
                colors = listOf(
                    OutgoingPurpleDimTop.copy(alpha = 0.68f),
                    OutgoingPurpleDimBottom.copy(alpha = 0.56f),
                ),
            )
            isLineActive -> Brush.verticalGradient(
                colors = listOf(
                    IncomingGlassTop.copy(alpha = 0.88f),
                    IncomingGlassBottom.copy(alpha = 0.80f),
                ),
            )
            else -> Brush.verticalGradient(
                colors = listOf(
                    IncomingGlassTop.copy(alpha = 0.48f),
                    IncomingGlassBottom.copy(alpha = 0.40f),
                ),
            )
        }
    }

    val showTapback = plan.tapbackEmoji != null && (isLineActive || isPast)
    val tapbackScale by animateFloatAsState(
        targetValue = if (showTapback) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.42f,
            stiffness = 380f,
        ),
        label = "tapbackScale",
    )

    Box(modifier = containerModifier) {
        Box(
            modifier = Modifier
                .padding(top = if (plan.tapbackEmoji != null) 10.dp else 0.dp)
                .widthIn(max = 312.dp)
                .clip(bubbleShape)
                .background(bubbleFill)
                .border(
                    width = if (isLineActive) 1.2.dp else 0.7.dp,
                    color = borderColor,
                    shape = bubbleShape,
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onTap,
                )
                .padding(horizontal = 18.dp, vertical = 12.dp),
        ) {
            LyricContentBlock(
                vLine = vLine,
                timedWords = timedWords,
                gloss = gloss,
                emoji = plan.emoji,
                posMs = posMs,
                isLineActive = isLineActive,
                isPast = isPast,
                alignRight = alignRight,
                latinFirst = latinFirst,
            )
        }

        if (plan.tapbackEmoji != null && tapbackScale > 0.02f) {
            Box(
                modifier = Modifier
                    .align(if (alignRight) Alignment.TopStart else Alignment.TopEnd)
                    .graphicsLayer {
                        scaleX = tapbackScale
                        scaleY = tapbackScale
                    }
                    .clip(CircleShape)
                    .background(
                        if (alignRight) Color(0xFF2B1C42) else Color(0xFF282834),
                    )
                    .border(
                        width = 1.dp,
                        color = OutgoingPurpleBorderActive.copy(alpha = 0.55f),
                        shape = CircleShape,
                    )
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    text = plan.tapbackEmoji,
                    style = TextStyle(
                        fontFamily = FontFamily.Default,
                        fontStyle = FontStyle.Normal,
                        fontSize = 13.sp,
                    ),
                )
            }
        }
    }
}

// ---------- 2. Apple Maps Live Location Widget ----------

@Composable
private fun AppleMapLyricWidget(
    index: Int,
    vLine: VLine,
    plan: BubblePlan,
    timedWords: List<TimedWord>,
    gloss: String?,
    posMs: Long,
    playing: Boolean,
    isLineActive: Boolean,
    isPast: Boolean,
    latinFirst: Boolean,
    borderColor: Color,
    containerModifier: Modifier,
    onTap: () -> Unit,
) {
    val alignRight = plan.alignRight
    val cardShape = RoundedCornerShape(
        topStart = 22.dp,
        topEnd = 22.dp,
        bottomStart = if (alignRight) 22.dp else 6.dp,
        bottomEnd = if (alignRight) 6.dp else 22.dp,
    )

    val infinite = rememberInfiniteTransition(label = "appleMapBeacon")
    val pulse by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "beaconPulse",
    )

    val activePulse = if (isLineActive && playing) pulse else 0.25f

    Column(
        modifier = containerModifier
            .widthIn(min = 252.dp, max = 304.dp)
            .clip(cardShape)
            .background(if (isLineActive) WidgetCardSurface else WidgetCardSurfaceDim)
            .border(
                width = if (isLineActive) 1.3.dp else 0.8.dp,
                color = borderColor,
                shape = cardShape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            ),
    ) {
        // Dark Apple Maps Vector Preview
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(122.dp),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val shift = ((index * 19) % 30) / 100f

                // Base dark Apple Maps asphalt canvas
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF131826), Color(0xFF0E1320)),
                    ),
                )

                // Subtle night park patch
                drawRoundRect(
                    color = Color(0xFF142A27).copy(alpha = 0.72f),
                    topLeft = Offset(w * 0.06f, h * 0.10f),
                    size = Size(w * 0.28f, h * 0.34f),
                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                )

                // Night river / waterfront curve
                val river = Path().apply {
                    moveTo(w * 0.72f, 0f)
                    cubicTo(w * 0.65f, h * 0.35f, w * 0.88f, h * 0.62f, w * 0.78f, h)
                    lineTo(w, h)
                    lineTo(w, 0f)
                    close()
                }
                drawPath(path = river, color = Color(0xFF14243D).copy(alpha = 0.82f))

                // City block subtle fills
                drawRoundRect(
                    color = Color(0xFF1B2236),
                    topLeft = Offset(w * 0.38f, h * 0.16f),
                    size = Size(w * 0.22f, h * 0.28f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                )
                drawRoundRect(
                    color = Color(0xFF1B2236),
                    topLeft = Offset(w * 0.12f, h * 0.56f),
                    size = Size(w * 0.26f, h * 0.30f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                )

                // Secondary streets
                val minorRoad = Color(0xFF28314A)
                drawLine(minorRoad, Offset(0f, h * 0.26f), Offset(w, h * 0.20f), strokeWidth = 2.dp.toPx())
                drawLine(minorRoad, Offset(0f, h * 0.74f), Offset(w, h * 0.66f), strokeWidth = 2.dp.toPx())
                drawLine(minorRoad, Offset(w * 0.22f, 0f), Offset(w * 0.30f, h), strokeWidth = 2.dp.toPx())
                drawLine(minorRoad, Offset(w * 0.62f, 0f), Offset(w * 0.56f, h), strokeWidth = 2.dp.toPx())

                // Main Apple Maps avenues
                val majorRoad = Color(0xFF394568)
                drawLine(majorRoad, Offset(0f, h * 0.48f), Offset(w, h * 0.42f), strokeWidth = 4.5.dp.toPx())
                drawLine(majorRoad, Offset(w * 0.42f, 0f), Offset(w * 0.49f, h), strokeWidth = 4.dp.toPx())

                // Glowing purple dashed route path
                val pinCenter = Offset(w * (0.46f + shift * 0.35f), h * 0.46f)
                val routePath = Path().apply {
                    moveTo(w * 0.08f, h * 0.76f)
                    quadraticBezierTo(w * 0.28f, h * 0.50f, pinCenter.x, pinCenter.y)
                }
                drawPath(
                    path = routePath,
                    color = OutgoingPurpleTop.copy(alpha = if (isLineActive) 0.42f else 0.18f),
                    style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round),
                )
                drawPath(
                    path = routePath,
                    color = Color(0xFFE9D5FF).copy(alpha = if (isLineActive) 0.90f else 0.45f),
                    style = Stroke(
                        width = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f),
                    ),
                )

                // Pulsing live location radar ring
                val ringRadius = (10.dp.toPx() + 30.dp.toPx() * activePulse)
                drawCircle(
                    color = OutgoingPurpleTop.copy(alpha = (1f - activePulse) * 0.48f),
                    radius = ringRadius,
                    center = pinCenter,
                )
                drawCircle(
                    color = OutgoingPurpleBorderActive.copy(alpha = (1f - activePulse) * 0.70f),
                    radius = ringRadius,
                    center = pinCenter,
                    style = Stroke(width = 1.5.dp.toPx()),
                )

                // Crisp Apple-style location beacon dot
                drawCircle(
                    color = Color.White,
                    radius = 8.dp.toPx(),
                    center = pinCenter,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFC084FC), OutgoingPurpleBottom),
                        center = pinCenter,
                        radius = 6.dp.toPx(),
                    ),
                    radius = 5.8.dp.toPx(),
                    center = pinCenter,
                )
            }

            // Top-left frosted Apple Maps badge
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.52f))
                    .border(0.6.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (isLineActive) Color(0xFF4ADE80) else Color(0xFFC084FC)),
                )
                BasicText(
                    text = "MAPS · LIVE",
                    style = TextStyle(
                        color = Color.White.copy(alpha = 0.90f),
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 10.sp,
                        letterSpacing = 1.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                )
            }
        }

        // Frosted Footer with Location Subtitle + Synced Lyrics
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (alignRight) {
                        Brush.verticalGradient(
                            colors = listOf(
                                OutgoingPurpleBottom.copy(alpha = if (isLineActive) 0.88f else 0.52f),
                                Color(0xFF4C1D95).copy(alpha = if (isLineActive) 0.92f else 0.58f),
                            ),
                        )
                    } else {
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF262634).copy(alpha = 0.94f),
                                Color(0xFF1A1A25).copy(alpha = 0.96f),
                            ),
                        )
                    },
                )
                .padding(horizontal = 15.dp, vertical = 11.dp),
            horizontalAlignment = if (alignRight) Alignment.End else Alignment.Start,
        ) {
            BasicText(
                text = plan.mapLocationLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    color = OutgoingPurpleBorderActive.copy(alpha = 0.92f),
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 11.sp,
                    letterSpacing = 0.4.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            Spacer(modifier = Modifier.height(5.dp))
            LyricContentBlock(
                vLine = vLine,
                timedWords = timedWords,
                gloss = gloss,
                emoji = plan.emoji,
                posMs = posMs,
                isLineActive = isLineActive,
                isPast = isPast,
                alignRight = alignRight,
                latinFirst = latinFirst,
            )
        }
    }
}

// ---------- 3. iMessage Voice Note Waveform Widget ----------

@Composable
private fun VoiceNoteLyricWidget(
    index: Int,
    vLine: VLine,
    plan: BubblePlan,
    timedWords: List<TimedWord>,
    gloss: String?,
    lineDurationMs: Long,
    posMs: Long,
    playing: Boolean,
    isLineActive: Boolean,
    isPast: Boolean,
    latinFirst: Boolean,
    borderColor: Color,
    containerModifier: Modifier,
    onTap: () -> Unit,
) {
    val alignRight = plan.alignRight
    val cardShape = RoundedCornerShape(
        topStart = 22.dp,
        topEnd = 22.dp,
        bottomStart = if (alignRight) 22.dp else 6.dp,
        bottomEnd = if (alignRight) 6.dp else 22.dp,
    )

    val infinite = rememberInfiniteTransition(label = "voiceWave")
    val wavePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI.toFloat()),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wavePhase",
    )

    val barHeights = remember(index) {
        List(22) { b ->
            val raw = abs(sin((b + 1) * 0.72f + index * 1.3f))
            0.25f + raw * 0.75f
        }
    }

    val lineProgress = remember(posMs, vLine.timeMs, lineDurationMs, isLineActive, isPast) {
        when {
            isPast -> 1f
            !isLineActive -> 0f
            else -> ((posMs - vLine.timeMs).toFloat() / lineDurationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
        }
    }

    val secs = ((lineDurationMs / 1000L).coerceIn(1L, 59L)).toInt()
    val durationLabel = remember(secs) { "0:${secs.toString().padStart(2, '0')}" }

    val cardFill = remember(isLineActive, alignRight) {
        when {
            alignRight && isLineActive -> Brush.linearGradient(
                colors = listOf(OutgoingPurpleTop.copy(alpha = 0.94f), OutgoingPurpleBottom.copy(alpha = 0.90f)),
            )
            alignRight -> Brush.linearGradient(
                colors = listOf(OutgoingPurpleDimTop.copy(alpha = 0.70f), OutgoingPurpleDimBottom.copy(alpha = 0.60f)),
            )
            isLineActive -> Brush.linearGradient(
                colors = listOf(Color(0xFF333042).copy(alpha = 0.92f), Color(0xFF1F1E2A).copy(alpha = 0.90f)),
            )
            else -> Brush.linearGradient(
                colors = listOf(IncomingGlassTop.copy(alpha = 0.52f), IncomingGlassBottom.copy(alpha = 0.44f)),
            )
        }
    }

    Column(
        modifier = containerModifier
            .widthIn(min = 248.dp, max = 308.dp)
            .clip(cardShape)
            .background(cardFill)
            .border(
                width = if (isLineActive) 1.2.dp else 0.8.dp,
                color = borderColor,
                shape = cardShape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            )
            .padding(horizontal = 15.dp, vertical = 12.dp),
        horizontalAlignment = if (alignRight) Alignment.End else Alignment.Start,
    ) {
        // Voice waveform bar row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Play / Active indicator circle
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = if (isLineActive) 0.24f else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(12.dp)) {
                    if (isLineActive && playing) {
                        val barW = size.width * 0.26f
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(size.width * 0.16f, 0f),
                            size = Size(barW, size.height),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                        )
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(size.width * 0.58f, 0f),
                            size = Size(barW, size.height),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                        )
                    } else {
                        val playPath = Path().apply {
                            moveTo(size.width * 0.20f, 0f)
                            lineTo(size.width * 0.95f, size.height * 0.5f)
                            lineTo(size.width * 0.20f, size.height)
                            close()
                        }
                        drawPath(playPath, color = Color.White)
                    }
                }
            }

            // Live animated audio bars
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(26.dp),
            ) {
                val count = barHeights.size
                val slotW = size.width / count
                val barW = (slotW * 0.54f).coerceIn(2.dp.toPx(), 4.dp.toPx())
                val centerY = size.height / 2f

                barHeights.forEachIndexed { idx, baseH ->
                    val frac = idx.toFloat() / count
                    val isPlayed = frac <= lineProgress
                    val animBoost = if (isLineActive && playing) {
                        0.72f + 0.28f * ((sin(wavePhase + idx * 0.55f) + 1f) * 0.5f)
                    } else {
                        1f
                    }
                    val h = (size.height * baseH * animBoost).coerceAtLeast(4.dp.toPx())
                    val x = idx * slotW + (slotW - barW) / 2f
                    drawRoundRect(
                        color = if (isPlayed) {
                            Color.White
                        } else {
                            Color.White.copy(alpha = 0.34f)
                        },
                        topLeft = Offset(x, centerY - h / 2f),
                        size = Size(barW, h),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                    )
                }
            }

            BasicText(
                text = durationLabel,
                style = TextStyle(
                    color = Color.White.copy(alpha = 0.85f),
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
        }

        Spacer(modifier = Modifier.height(9.dp))

        // Thin glass transcript divider
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.7.dp)
                .background(Color.White.copy(alpha = 0.18f)),
        )

        Spacer(modifier = Modifier.height(8.dp))

        LyricContentBlock(
            vLine = vLine,
            timedWords = timedWords,
            gloss = gloss,
            emoji = plan.emoji,
            posMs = posMs,
            isLineActive = isLineActive,
            isPast = isPast,
            alignRight = alignRight,
            latinFirst = latinFirst,
        )
    }
}

// ---------- 4. Live Photo / Aesthetic Memory Card Widget ----------

@Composable
private fun MemoryPhotoLyricWidget(
    index: Int,
    vLine: VLine,
    plan: BubblePlan,
    timedWords: List<TimedWord>,
    gloss: String?,
    posMs: Long,
    isLineActive: Boolean,
    isPast: Boolean,
    latinFirst: Boolean,
    borderColor: Color,
    containerModifier: Modifier,
    onTap: () -> Unit,
) {
    val alignRight = plan.alignRight
    val cardShape = RoundedCornerShape(
        topStart = 22.dp,
        topEnd = 22.dp,
        bottomStart = if (alignRight) 22.dp else 6.dp,
        bottomEnd = if (alignRight) 6.dp else 22.dp,
    )

    val skyColors = remember(plan.mood) {
        when (plan.mood) {
            SongMood.ROMANTIC -> listOf(Color(0xFF4C1D95), Color(0xFF9D174D), Color(0xFF1F1235))
            SongMood.HEARTBREAK -> listOf(Color(0xFF1E1B4B), Color(0xFF312E81), Color(0xFF0F172A))
            SongMood.HYPE -> listOf(Color(0xFF581C87), Color(0xFF7C3AED), Color(0xFF18102A))
            SongMood.NIGHT_CHILL -> listOf(Color(0xFF1A103D), Color(0xFF4338CA), Color(0xFF0B1020))
            SongMood.HAPPY_VIBES -> listOf(Color(0xFF6D28D9), Color(0xFFEC4899), Color(0xFF2E1065))
        }
    }

    Column(
        modifier = containerModifier
            .widthIn(min = 248.dp, max = 300.dp)
            .clip(cardShape)
            .background(if (isLineActive) WidgetCardSurface else WidgetCardSurfaceDim)
            .border(
                width = if (isLineActive) 1.3.dp else 0.8.dp,
                color = borderColor,
                shape = cardShape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(104.dp),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(brush = Brush.linearGradient(colors = skyColors))

                // Soft dreamy bokeh orbs
                val orbs = listOf(
                    Triple(0.20f, 0.34f, 34f),
                    Triple(0.76f, 0.28f, 44f),
                    Triple(0.55f, 0.72f, 28f),
                    Triple(0.86f, 0.76f, 22f),
                )
                orbs.forEachIndexed { idx, (xf, yf, rad) ->
                    val drift = ((index * 11 + idx * 7) % 10) / 100f
                    val center = Offset(size.width * (xf + drift * 0.4f).coerceIn(0.1f, 0.9f), size.height * yf)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (isLineActive) 0.28f else 0.14f),
                                OutgoingPurpleBorderActive.copy(alpha = 0.08f),
                                Color.Transparent,
                            ),
                            center = center,
                            radius = rad.dp.toPx(),
                        ),
                        radius = rad.dp.toPx(),
                        center = center,
                    )
                }

                // Subtle horizon glow
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.48f)),
                    ),
                )
            }

            // Frosted LIVE PHOTO pill
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.46f))
                    .border(0.6.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 3.5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .border(1.2.dp, Color.White, CircleShape),
                )
                BasicText(
                    text = "LIVE",
                    style = TextStyle(
                        color = Color.White,
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 10.sp,
                        letterSpacing = 1.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                )
            }

            // Corner vibe emoji badge
            if (plan.emoji.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.36f))
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                ) {
                    BasicText(
                        text = plan.emoji,
                        style = TextStyle(
                            fontFamily = FontFamily.Default,
                            fontStyle = FontStyle.Normal,
                            fontSize = 15.sp,
                        ),
                    )
                }
            }
        }

        // Caption strip with lyric
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (alignRight) {
                        Brush.verticalGradient(
                            colors = listOf(
                                OutgoingPurpleTop.copy(alpha = if (isLineActive) 0.90f else 0.56f),
                                OutgoingPurpleBottom.copy(alpha = if (isLineActive) 0.90f else 0.54f),
                            ),
                        )
                    } else {
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF282636).copy(alpha = 0.96f),
                                Color(0xFF1D1B28).copy(alpha = 0.96f),
                            ),
                        )
                    },
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            LyricContentBlock(
                vLine = vLine,
                timedWords = timedWords,
                gloss = gloss,
                emoji = plan.emoji,
                posMs = posMs,
                isLineActive = isLineActive,
                isPast = isPast,
                alignRight = alignRight,
                latinFirst = latinFirst,
            )
        }
    }
}

// ---------- 5. Mini Spinning Vinyl / Track Vibe Card Widget ----------

@Composable
private fun VinylTrackLyricWidget(
    vLine: VLine,
    plan: BubblePlan,
    timedWords: List<TimedWord>,
    gloss: String?,
    posMs: Long,
    playing: Boolean,
    isLineActive: Boolean,
    isPast: Boolean,
    latinFirst: Boolean,
    borderColor: Color,
    containerModifier: Modifier,
    onTap: () -> Unit,
) {
    val alignRight = plan.alignRight
    val cardShape = RoundedCornerShape(
        topStart = 22.dp,
        topEnd = 22.dp,
        bottomStart = if (alignRight) 22.dp else 6.dp,
        bottomEnd = if (alignRight) 6.dp else 22.dp,
    )

    val infinite = rememberInfiniteTransition(label = "vinylSpin")
    val spinAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "spinAngle",
    )

    val cardFill = remember(isLineActive, alignRight) {
        if (alignRight) {
            Brush.linearGradient(
                colors = listOf(
                    OutgoingPurpleTop.copy(alpha = if (isLineActive) 0.92f else 0.56f),
                    Color(0xFF5B21B6).copy(alpha = if (isLineActive) 0.92f else 0.54f),
                ),
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    Color(0xFF2C263E).copy(alpha = if (isLineActive) 0.94f else 0.54f),
                    Color(0xFF191726).copy(alpha = if (isLineActive) 0.94f else 0.50f),
                ),
            )
        }
    }

    val moodTag = when (plan.mood) {
        SongMood.ROMANTIC -> "SHARED MOMENT · ROMANTIC"
        SongMood.HEARTBREAK -> "LATE NIGHT · FEELS"
        SongMood.HYPE -> "ENERGY PEAK · ON REPEAT"
        SongMood.NIGHT_CHILL -> "MIDNIGHT VIBE · NOW"
        SongMood.HAPPY_VIBES -> "GOOD VIBES · PLAYING"
    }

    Row(
        modifier = containerModifier
            .widthIn(min = 250.dp, max = 312.dp)
            .clip(cardShape)
            .background(cardFill)
            .border(
                width = if (isLineActive) 1.25.dp else 0.8.dp,
                color = borderColor,
                shape = cardShape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Spinning Mini Vinyl Disc
        Canvas(modifier = Modifier.size(44.dp)) {
            val angle = if (isLineActive && playing) spinAngle else 0f
            rotate(degrees = angle) {
                val r = size.minDimension / 2f
                drawCircle(color = Color(0xFF111118), radius = r)
                drawCircle(
                    color = Color.White.copy(alpha = 0.14f),
                    radius = r * 0.82f,
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.10f),
                    radius = r * 0.62f,
                    style = Stroke(width = 0.9.dp.toPx()),
                )
                // Glossy light streak across vinyl
                drawLine(
                    color = Color.White.copy(alpha = 0.30f),
                    start = Offset(center.x - r * 0.65f, center.y - r * 0.45f),
                    end = Offset(center.x + r * 0.65f, center.y + r * 0.45f),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                // Purple center label
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFD8B4FE), OutgoingPurpleBottom),
                    ),
                    radius = r * 0.36f,
                )
                drawCircle(color = Color(0xFF0E0E15), radius = r * 0.11f)
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.Start,
        ) {
            BasicText(
                text = moodTag,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    color = OutgoingPurpleBorderActive.copy(alpha = 0.88f),
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 9.5.sp,
                    letterSpacing = 0.9.sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
            Spacer(modifier = Modifier.height(4.dp))
            LyricContentBlock(
                vLine = vLine,
                timedWords = timedWords,
                gloss = gloss,
                emoji = plan.emoji,
                posMs = posMs,
                isLineActive = isLineActive,
                isPast = isPast,
                alignRight = false,
                latinFirst = latinFirst,
            )
        }
    }
}

// ---------- Shared Lyric Text + Word-by-Word + Emoji Renderer ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LyricContentBlock(
    vLine: VLine,
    timedWords: List<TimedWord>,
    gloss: String?,
    emoji: String,
    posMs: Long,
    isLineActive: Boolean,
    isPast: Boolean,
    alignRight: Boolean,
    latinFirst: Boolean,
) {
    val bgVocal = vLine.background?.text?.takeIf { it.isNotBlank() }

    Column(
        horizontalAlignment = if (alignRight) Alignment.End else Alignment.Start,
    ) {
        if (latinFirst && gloss != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(
                    space = 6.dp,
                    alignment = if (alignRight) Alignment.End else Alignment.Start,
                ),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LyricPlainText(
                    text = gloss,
                    isLineActive = isLineActive,
                    isBackground = false,
                )
                if (emoji.isNotEmpty()) {
                    AnimatedVibeEmoji(
                        emoji = emoji,
                        isLineActive = isLineActive,
                        isBackground = false,
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            SecondaryGlossText(text = vLine.text, isLineActive = isLineActive)
        } else {
            if (timedWords.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(
                        space = 6.5.dp,
                        alignment = if (alignRight) Alignment.End else Alignment.Start,
                    ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    timedWords.forEach { word ->
                        val isWordActive = isLineActive && posMs in word.startMs..word.endMs
                        val isWordSung = isPast || (isLineActive && posMs > word.endMs)

                        AnimatedLyricWord(
                            text = word.text,
                            isLineActive = isLineActive,
                            isWordActive = isWordActive,
                            isWordSung = isWordSung,
                            isBackground = false,
                        )
                    }

                    if (emoji.isNotEmpty()) {
                        AnimatedVibeEmoji(
                            emoji = emoji,
                            isLineActive = isLineActive,
                            isBackground = false,
                        )
                    }
                }
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(
                        space = 6.dp,
                        alignment = if (alignRight) Alignment.End else Alignment.Start,
                    ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    LyricPlainText(
                        text = vLine.text,
                        isLineActive = isLineActive,
                        isBackground = false,
                    )
                    if (emoji.isNotEmpty()) {
                        AnimatedVibeEmoji(
                            emoji = emoji,
                            isLineActive = isLineActive,
                            isBackground = false,
                        )
                    }
                }
            }

            if (bgVocal != null) {
                Spacer(modifier = Modifier.height(4.dp))
                LyricPlainText(
                    text = bgVocal,
                    isLineActive = isLineActive,
                    isBackground = true,
                )
            }

            if (gloss != null) {
                Spacer(modifier = Modifier.height(4.dp))
                SecondaryGlossText(text = gloss, isLineActive = isLineActive)
            }
        }
    }
}

@Composable
private fun AnimatedVibeEmoji(
    emoji: String,
    isLineActive: Boolean,
    isBackground: Boolean,
) {
    val emojiScale = remember { Animatable(1f) }
    val emojiRotate = remember { Animatable(0f) }

    LaunchedEffect(isLineActive) {
        if (isLineActive) {
            emojiScale.snapTo(0.45f)
            emojiRotate.snapTo(-18f)
            launch {
                emojiScale.animateTo(
                    targetValue = 1.08f,
                    animationSpec = spring(
                        dampingRatio = 0.35f,
                        stiffness = 300f,
                    ),
                )
            }
            launch {
                emojiRotate.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.32f,
                        stiffness = 220f,
                    ),
                )
            }
        } else {
            launch { emojiScale.animateTo(0.92f, tween(220)) }
            launch { emojiRotate.animateTo(0f, tween(200)) }
        }
    }

    BasicText(
        text = emoji,
        modifier = Modifier.graphicsLayer {
            scaleX = emojiScale.value
            scaleY = emojiScale.value
            rotationZ = emojiRotate.value
        },
        style = TextStyle(
            fontFamily = FontFamily.Default,
            fontStyle = FontStyle.Normal,
            fontSize = if (isBackground) 16.sp else 20.sp,
            lineHeight = if (isBackground) 22.sp else 26.sp,
        ),
    )
}

// ---------- Handwritten Italic Word & Text Composables ----------

@Composable
private fun AnimatedLyricWord(
    text: String,
    isLineActive: Boolean,
    isWordActive: Boolean,
    isWordSung: Boolean,
    isBackground: Boolean,
) {
    val wordScale by animateFloatAsState(
        targetValue = if (isWordActive) 1.11f else 1f,
        animationSpec = spring(
            dampingRatio = 0.50f,
            stiffness = 420f,
        ),
        label = "wordScale",
    )

    val wordLift by animateFloatAsState(
        targetValue = if (isWordActive) -3.5f else 0f,
        animationSpec = spring(
            dampingRatio = 0.55f,
            stiffness = 380f,
        ),
        label = "wordLift",
    )

    val textColor by animateColorAsState(
        targetValue = when {
            isWordActive -> Color.White
            isWordSung && isLineActive -> Color.White.copy(alpha = 0.94f)
            isLineActive -> Color.White.copy(alpha = 0.42f)
            else -> Color.White.copy(alpha = 0.82f)
        },
        animationSpec = tween(140),
        label = "wordColor",
    )

    val glowShadow = if (isWordActive) {
        Shadow(
            color = Color.White.copy(alpha = 0.80f),
            offset = Offset.Zero,
            blurRadius = 18f,
        )
    } else if (isWordSung && isLineActive) {
        Shadow(
            color = Color.White.copy(alpha = 0.28f),
            offset = Offset.Zero,
            blurRadius = 8f,
        )
    } else {
        null
    }

    BasicText(
        text = text,
        modifier = Modifier.graphicsLayer {
            scaleX = wordScale
            scaleY = wordScale
            translationY = wordLift
        },
        style = TextStyle(
            color = textColor,
            fontFamily = HandwrittenFontFamily,
            fontStyle = FontStyle.Italic,
            fontSize = if (isBackground) 18.sp else 24.sp,
            lineHeight = if (isBackground) 24.sp else 30.sp,
            letterSpacing = 0.4.sp,
            fontWeight = if (isWordActive || isLineActive) FontWeight.Bold else FontWeight.Medium,
            shadow = glowShadow,
        ),
    )
}

@Composable
private fun LyricPlainText(
    text: String,
    isLineActive: Boolean,
    isBackground: Boolean,
) {
    BasicText(
        text = text,
        style = TextStyle(
            color = when {
                isBackground && isLineActive -> Color.White.copy(alpha = 0.78f)
                isBackground -> Color.White.copy(alpha = 0.50f)
                isLineActive -> Color.White
                else -> Color.White.copy(alpha = 0.82f)
            },
            fontFamily = HandwrittenFontFamily,
            fontStyle = FontStyle.Italic,
            fontSize = if (isBackground) 18.sp else 24.sp,
            lineHeight = if (isBackground) 24.sp else 30.sp,
            letterSpacing = 0.4.sp,
            fontWeight = if (isLineActive && !isBackground) FontWeight.Bold else FontWeight.Medium,
            shadow = if (isLineActive && !isBackground) {
                Shadow(
                    color = Color.White.copy(alpha = 0.65f),
                    offset = Offset.Zero,
                    blurRadius = 14f,
                )
            } else {
                null
            },
        ),
    )
}

@Composable
private fun SecondaryGlossText(
    text: String,
    isLineActive: Boolean,
) {
    BasicText(
        text = text,
        style = TextStyle(
            color = if (isLineActive) Color.White.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.48f),
            fontFamily = HandwrittenFontFamily,
            fontStyle = FontStyle.Italic,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.3.sp,
            fontWeight = FontWeight.Normal,
        ),
    )
}
