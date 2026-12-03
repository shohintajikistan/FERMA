package com.shohin.ferma

/**
 * Lightweight, fully on-device narrative-map foundation.
 *
 * This version extracts dialogue events and weak links from ASR text. It is NOT
 * a neural understanding model, speaker diarization, or reliable named-entity
 * recognition. The confidence values intentionally stay conservative.
 */
enum class NarrativeRole(val displayName: String) {
    HOOK("Интрига / хук"),
    SETUP("Завязка"),
    CONFLICT("Конфликт"),
    ESCALATION("Нарастание напряжения"),
    CLIFFHANGER("Клиффхэнгер"),
    TRANSITION("Переход")
}

data class NarrativeEvent(
    val startMs: Long,
    val endMs: Long,
    val summary: String,
    val entityCandidates: List<String>,
    val conflictScore: Double,
    val relationshipScore: Double,
    val intrigueScore: Double,
    val spoilerRisk: Double,
    val confidence: Double,
    val role: NarrativeRole,
    val evidence: List<String>
)

data class NarrativeLink(
    val fromEvent: Int,
    val toEvent: Int,
    val sharedEntityCandidates: List<String>,
    val linkType: String,
    val confidence: Double
)

data class NarrativeStoryMap(
    val events: List<NarrativeEvent>,
    val links: List<NarrativeLink>,
    val characterCandidates: List<String>,
    val hasEnoughDialogue: Boolean
)

object NarrativeAnalysisEngine {
    private const val WINDOW_MS = 12_000L

    private val conflictTerms = setOf(
        "убей", "убить", "убегай", "беги", "опасность", "оружие", "враг", "ненавижу",
        "предатель", "предал", "бороться", "война", "угроза", "поймал", "помоги",
        "kill", "run", "danger", "weapon", "enemy", "hate", "betray", "betrayed",
        "fight", "war", "threat", "help", "escape", "attack",
        "хатар", "душман", "ҷанг", "куштан", "гурез"
    )
    private val intrigueTerms = setOf(
        "почему", "кто", "что", "секрет", "правда", "тайна", "никому", "зачем",
        "why", "who", "what", "secret", "truth", "mystery", "never", "where",
        "чаро", "ки", "сир", "ҳақиқат"
    )
    private val relationshipTerms = setOf(
        "люблю", "любовь", "мама", "папа", "брат", "сестра", "друг", "семья",
        "доверяю", "прости", "обещаю", "вместе", "один", "одна",
        "love", "mother", "father", "brother", "sister", "friend", "family",
        "trust", "sorry", "promise", "together",
        "модар", "падар", "бародар", "хоҳар", "дӯст", "оила"
    )
    private val resolutionTerms = setOf(
        "всё кончено", "мы победили", "я всё понял", "прощай навсегда",
        "the end", "we won", "it's over", "goodbye forever", "finally free",
        "ҳамааш тамом"
    )
    private val stopEntities = setOf(
        "это", "этот", "эта", "тогда", "потом", "сейчас", "здесь", "почему",
        "если", "когда", "может", "ладно", "хорошо", "нет", "да",
        "the", "this", "that", "then", "there", "what", "when", "where",
        "yes", "okay", "well", "please", "hello", "look"
    )

    fun analyze(cues: List<SubtitleCue>, durationMs: Long): NarrativeStoryMap {
        if (cues.isEmpty() || durationMs <= 0L) {
            return NarrativeStoryMap(emptyList(), emptyList(), emptyList(), false)
        }
        val buckets = cues.groupBy { (it.startMs.coerceAtLeast(0L) / WINDOW_MS) }
            .toSortedMap()
        val raw = buckets.mapNotNull { (bucket, lines) ->
            val start = bucket * WINDOW_MS
            if (start >= durationMs) return@mapNotNull null
            val end = minOf(durationMs, start + WINDOW_MS)
            val text = lines.joinToString(" ") { it.text }.trim()
            if (text.isBlank()) return@mapNotNull null
            val words = tokenize(text)
            val conflict = hitScore(words, conflictTerms)
            val intrigue = hitScore(words, intrigueTerms) +
                (lines.sumOf { cue -> cue.text.count { it == '?' || it == '!' } } * 0.12)
            val relationship = hitScore(words, relationshipTerms)
            val spoiler = resolutionTerms.sumOf { phrase ->
                if (text.lowercase().contains(phrase)) 0.42 else 0.0
            } + if (start.toDouble() / durationMs >= 0.86 && conflict > 0.5 && intrigue < 0.2) 0.18 else 0.0
            val entities = extractEntityCandidates(lines)
            val evidence = buildList {
                if (conflict > 0.15) add("реплики с угрозой или противостоянием")
                if (intrigue > 0.15) add("вопросы и загадочные реплики")
                if (relationship > 0.15) add("реплики об отношениях")
                if (entities.isNotEmpty()) add("повторяющиеся имена-кандидаты: ${entities.take(3).joinToString()}")
            }
            RawEvent(start, end, text.take(180), entities, conflict, relationship, intrigue,
                spoiler.coerceAtMost(1.0), evidence)
        }
        if (raw.isEmpty()) return NarrativeStoryMap(emptyList(), emptyList(), emptyList(), false)

        val events = raw.mapIndexed { index, item ->
            val progress = item.startMs.toDouble() / durationMs
            val previousConflict = raw.getOrNull(index - 1)?.conflict ?: 0.0
            val rising = item.conflict > previousConflict + 0.12
            val role = when {
                item.spoilerRisk >= 0.48 -> NarrativeRole.TRANSITION
                progress < 0.18 && (item.intrigue > 0.15 || item.conflict > 0.2) -> NarrativeRole.HOOK
                progress < 0.38 -> NarrativeRole.SETUP
                item.conflict > 0.28 && rising -> NarrativeRole.ESCALATION
                item.conflict > 0.18 -> NarrativeRole.CONFLICT
                progress > 0.72 && item.intrigue > 0.15 -> NarrativeRole.CLIFFHANGER
                item.relationship > 0.25 -> NarrativeRole.SETUP
                else -> NarrativeRole.TRANSITION
            }
            val signalStrength = maxOf(item.conflict, item.relationship, item.intrigue)
            val confidence = (0.18 + signalStrength * 0.22 +
                if (item.entityCandidates.isNotEmpty()) 0.08 else 0.0).coerceIn(0.18, 0.58)
            NarrativeEvent(
                item.startMs, item.endMs, item.summary, item.entityCandidates,
                item.conflict, item.relationship, item.intrigue, item.spoilerRisk,
                confidence, role, item.evidence
            )
        }

        val links = mutableListOf<NarrativeLink>()
        for (index in 0 until events.lastIndex) {
            val left = events[index]
            val right = events[index + 1]
            val shared = left.entityCandidates.intersect(right.entityCandidates.toSet()).toList()
            val semanticOverlap = left.conflictScore > 0.2 && right.conflictScore > 0.2
            if (shared.isNotEmpty() || semanticOverlap) {
                links += NarrativeLink(
                    index, index + 1, shared,
                    if (shared.isNotEmpty()) "повтор имени-кандидата" else "продолжающийся конфликт",
                    if (shared.isNotEmpty()) 0.48 else 0.28
                )
            }
        }
        val candidates = events.flatMap { it.entityCandidates }
            .groupingBy { it }.eachCount()
            .filterValues { it >= 2 }.keys.sorted()
        return NarrativeStoryMap(events, links, candidates, cues.size >= 4)
    }

    fun scoreWindow(map: NarrativeStoryMap, startMs: Long, endMs: Long): Double {
        val relevant = map.events.filter { it.endMs > startMs && it.startMs < endMs }
        if (relevant.isEmpty()) return 0.0
        val storyValue = relevant.maxOf {
            it.conflictScore * 1.5 + it.intrigueScore * 1.8 +
                it.relationshipScore * 0.8 + it.confidence
        }
        val spoilerPenalty = relevant.maxOf { it.spoilerRisk } * 4.0
        return (storyValue - spoilerPenalty).coerceAtLeast(-2.0)
    }

    fun explanation(map: NarrativeStoryMap, startMs: Long, endMs: Long): String {
        val event = map.events.filter { it.endMs > startMs && it.startMs < endMs }
            .maxByOrNull { it.conflictScore + it.intrigueScore + it.relationshipScore }
            ?: return "Сюжетные данные не найдены"
        return event.evidence.firstOrNull() ?: "Слабые диалоговые признаки; требуется проверка"
    }

    private data class RawEvent(
        val startMs: Long, val endMs: Long, val summary: String,
        val entityCandidates: List<String>, val conflict: Double,
        val relationship: Double, val intrigue: Double, val spoiler: Double,
        val evidence: List<String>
    )

    private fun tokenize(text: String): List<String> =
        text.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .split(Regex("\\s+")).filter { it.isNotBlank() }

    private fun hitScore(words: List<String>, dictionary: Set<String>): Double {
        if (words.isEmpty()) return 0.0
        val hits = words.count { it in dictionary }
        return (hits.toDouble() / words.size * 5.0).coerceAtMost(1.0)
    }

    private fun extractEntityCandidates(lines: List<SubtitleCue>): List<String> {
        val found = mutableListOf<String>()
        val pattern = Regex("(?<![.!?] )\\b[А-ЯЁA-Z][а-яёa-z]{2,}\\b")
        for (line in lines) {
            pattern.findAll(line.text).forEach { match ->
                val candidate = match.value
                if (candidate.lowercase() !in stopEntities) found += candidate
            }
        }
        return found.groupingBy { it }.eachCount()
            .filterValues { it >= 1 }.keys.take(5)
    }
}
