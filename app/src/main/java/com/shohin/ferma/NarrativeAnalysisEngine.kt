package com.shohin.ferma

/**
 * Evidence-based narrative graph builder.
 *
 * It builds a temporal event graph from subtitle/ASR evidence: recurring characters,
 * speaker labels, goals, obstacles, actions, consequences, relationship changes,
 * escalation and unresolved questions. It is deliberately conservative: subtitle-only
 * evidence cannot prove visual identity, actual causality, or a character's intent.
 * A future on-device semantic model can provide richer observations through the same
 * graph contract without changing the scene selector.
 */
enum class NarrativeRole(val displayName: String) {
    HOOK("Интрига / хук"),
    SETUP("Завязка"),
    CONFLICT("Конфликт"),
    ESCALATION("Нарастание напряжения"),
    TURNING_POINT("Поворотный момент"),
    CLIMAX("Кульминация"),
    CLIFFHANGER("Клиффхэнгер"),
    RESOLUTION("Развязка"),
    TRANSITION("Переход")
}

enum class NarrativeEventKind {
    INTRODUCTION, GOAL, THREAT, CONFRONTATION, ALLIANCE, BETRAYAL,
    DISCOVERY, DECISION, ACTION, CONSEQUENCE, QUESTION, RESOLUTION, UNKNOWN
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
    val evidence: List<String>,
    val kind: NarrativeEventKind = NarrativeEventKind.UNKNOWN,
    val goalSignals: List<String> = emptyList(),
    val obstacleSignals: List<String> = emptyList(),
    val consequenceSignals: List<String> = emptyList()
)

data class NarrativeLink(
    val fromEvent: Int,
    val toEvent: Int,
    val sharedEntityCandidates: List<String>,
    val linkType: String,
    val confidence: Double
)

data class CharacterArc(
    val character: String,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val eventIndices: List<Int>,
    val roles: List<String>,
    val confidence: Double
)

data class NarrativeStoryMap(
    val events: List<NarrativeEvent>,
    val links: List<NarrativeLink>,
    val characterCandidates: List<String>,
    val hasEnoughDialogue: Boolean,
    val characterArcs: List<CharacterArc> = emptyList(),
    val storySummary: String = "Недостаточно данных для связного пересказа",
    val plotConfidence: Double = 0.0
)

object NarrativeAnalysisEngine {
    private const val WINDOW_MS = 10_000L

    private val threatTerms = setOf(
        "убей", "убить", "убегай", "беги", "опасность", "оружие", "враг", "ненавижу",
        "предатель", "предал", "бороться", "война", "угроза", "поймал", "помоги",
        "kill", "run", "danger", "weapon", "enemy", "hate", "betray", "betrayed",
        "fight", "war", "threat", "help", "escape", "attack", "destroy", "捕まえた",
        "хатар", "душман", "ҷанг", "куштан", "гурез"
    )
    private val goalTerms = setOf(
        "должен", "должна", "надо", "нужно", "хочу", "ищу", "найти", "спасти",
        "защитить", "вернуть", "добраться", "обещаю", "план", "цель",
        "must", "need", "want", "find", "save", "protect", "bring", "get back",
        "promise", "plan", "mission", "goal", "have to",
        "бояд", "лозим", "мехоҳам", "ёфтан", "наҷот"
    )
    private val actionTerms = setOf(
        "пришёл", "пришла", "ушёл", "ушла", "пошёл", "пошла", "открыл", "открыла",
        "взял", "взяла", "ударил", "ударила", "побежал", "побежала", "нашёл", "нашла",
        "сбежал", "сбежала", "встретил", "встретила", "решил", "решила",
        "came", "left", "opened", "took", "hit", "ran", "found", "escaped",
        "met", "decided", "attacked", "returned", "stole", "revealed",
        "омад", "рафт", "ёфт", "гурехт"
    )
    private val consequenceTerms = setOf(
        "поэтому", "из-за", "теперь", "в результате", "после этого", "значит",
        "потому что", "но теперь", "оказалось", "в итоге",
        "therefore", "because", "as a result", "after that", "so now",
        "turns out", "which means", "consequently",
        "бинобар", "аз ин сабаб", "баъд аз ин"
    )
    private val relationshipTerms = setOf(
        "люблю", "любовь", "мама", "папа", "брат", "сестра", "друг", "семья",
        "доверяю", "прости", "обещаю", "вместе", "предал", "дружба",
        "love", "mother", "father", "brother", "sister", "friend", "family",
        "trust", "sorry", "promise", "together", "betray", "best friend",
        "модар", "падар", "бародар", "хоҳар", "дӯст", "оила"
    )
    private val intrigueTerms = setOf(
        "почему", "кто", "что", "секрет", "правда", "тайна", "никому", "зачем",
        "why", "who", "what", "secret", "truth", "mystery", "never", "where",
        "чаро", "ки", "сир", "ҳақиқат"
    )
    private val resolutionTerms = setOf(
        "всё кончено", "мы победили", "я всё понял", "прощай навсегда",
        "the end", "we won", "it's over", "goodbye forever", "finally free",
        "ҳамааш тамом"
    )
    private val turningTerms = setOf(
        "на самом деле", "это был ты", "я знаю кто", "ты предал", "не тот",
        "всё изменилось", "оказалось", "секрет раскрыт", "правда в том",
        "actually", "it was you", "you betrayed", "everything changed",
        "the truth is", "I know who"
    )
    private val stopEntities = setOf(
        "это", "этот", "эта", "тогда", "потом", "сейчас", "здесь", "почему",
        "если", "когда", "может", "ладно", "хорошо", "нет", "да",
        "the", "this", "that", "then", "there", "what", "when", "where",
        "yes", "okay", "well", "please", "hello", "look"
    )

    fun analyze(cues: List<SubtitleCue>, durationMs: Long): NarrativeStoryMap {
        if (cues.isEmpty() || durationMs <= 0L) return NarrativeStoryMap(emptyList(), emptyList(), emptyList(), false)
        val buckets = cues.groupBy { it.startMs.coerceAtLeast(0L) / WINDOW_MS }.toSortedMap()
        val raw = buckets.mapNotNull { (bucket, lines) ->
            val start = bucket * WINDOW_MS
            if (start >= durationMs) return@mapNotNull null
            val end = minOf(durationMs, start + WINDOW_MS)
            val text = lines.joinToString(" ") { it.text }.trim()
            if (text.isBlank()) return@mapNotNull null
            val lower = text.lowercase()
            val words = tokenize(lower)
            val entities = extractEntityCandidates(lines)
            val conflict = hitScore(words, threatTerms)
            val goal = hitScore(words, goalTerms)
            val action = hitScore(words, actionTerms)
            val consequence = hitScore(words, consequenceTerms)
            val relationship = hitScore(words, relationshipTerms)
            val intrigue = hitScore(words, intrigueTerms) +
                lines.sumOf { it.text.count { ch -> ch == '?' || ch == '!' } } * 0.10
            val turning = turningTerms.any { lower.contains(it) }
            val resolution = resolutionTerms.any { lower.contains(it) }
            val speakerLabels = lines.mapNotNull { speakerLabel(it.text) }.distinct()
            val spoiler = (if (resolution) 0.72 else 0.0) +
                if (start.toDouble() / durationMs >= 0.86 && conflict > 0.45 && intrigue < 0.2) 0.18 else 0.0
            val kind = when {
                resolution -> NarrativeEventKind.RESOLUTION
                turning -> NarrativeEventKind.DISCOVERY
                conflict > 0.25 && relationship > 0.2 -> NarrativeEventKind.BETRAYAL
                conflict > 0.25 -> NarrativeEventKind.THREAT
                goal > 0.2 -> NarrativeEventKind.GOAL
                consequence > 0.15 -> NarrativeEventKind.CONSEQUENCE
                action > 0.2 -> NarrativeEventKind.ACTION
                relationship > 0.2 -> NarrativeEventKind.ALLIANCE
                intrigue > 0.2 -> NarrativeEventKind.QUESTION
                else -> NarrativeEventKind.UNKNOWN
            }
            val evidence = buildList {
                if (speakerLabels.isNotEmpty()) add("метки говорящих: ${speakerLabels.take(3).joinToString()}")
                if (entities.isNotEmpty()) add("имена-кандидаты: ${entities.take(3).joinToString()}")
                if (goal > 0.2) add("сигнал цели/намерения")
                if (conflict > 0.2) add("сигнал угрозы/препятствия")
                if (action > 0.2) add("сигнал действия")
                if (consequence > 0.15) add("сигнал причины или последствия")
                if (turning) add("фраза возможного сюжетного поворота")
                if (resolution) add("фраза возможной развязки — риск спойлера")
            }
            RawEvent(start, end, text.take(240), (entities + speakerLabels).distinct().take(8),
                conflict, goal, action, consequence, relationship, intrigue,
                spoiler.coerceAtMost(1.0), turning, resolution, evidence, kind)
        }
        if (raw.isEmpty()) return NarrativeStoryMap(emptyList(), emptyList(), emptyList(), false)

        val events = raw.mapIndexed { index, item ->
            val progress = item.startMs.toDouble() / durationMs
            val previous = raw.getOrNull(index - 1)
            val rising = previous != null && item.conflict > previous.conflict + 0.10
            val role = when {
                item.resolution -> NarrativeRole.RESOLUTION
                item.turning -> NarrativeRole.TURNING_POINT
                progress < 0.16 && (item.intrigue > 0.12 || item.goal > 0.2 || item.conflict > 0.2) -> NarrativeRole.HOOK
                progress < 0.34 -> NarrativeRole.SETUP
                progress > 0.62 && item.conflict > 0.25 -> NarrativeRole.CLIMAX
                item.conflict > 0.24 && rising -> NarrativeRole.ESCALATION
                item.conflict > 0.2 -> NarrativeRole.CONFLICT
                progress > 0.68 && item.intrigue > 0.16 -> NarrativeRole.CLIFFHANGER
                item.relationship > 0.22 -> NarrativeRole.SETUP
                else -> NarrativeRole.TRANSITION
            }
            val signal = maxOf(item.conflict, item.goal, item.action, item.consequence, item.relationship, item.intrigue)
            val confidence = (0.12 + signal * 0.25 +
                (if (item.entities.isNotEmpty()) 0.12 else 0.0) +
                (if (item.evidence.size >= 3) 0.08 else 0.0)).coerceIn(0.12, 0.62)
            NarrativeEvent(item.startMs, item.endMs, item.summary, item.entities,
                item.conflict, item.relationship, item.intrigue, item.spoiler,
                confidence, role, item.evidence, item.kind,
                if (item.goal > 0.2) listOf("намерение/цель") else emptyList(),
                if (item.conflict > 0.2) listOf("угроза/противостояние") else emptyList(),
                if (item.consequence > 0.15 || item.action > 0.2) listOf("действие или возможное последствие") else emptyList())
        }

        val links = mutableListOf<NarrativeLink>()
        for (i in 0 until events.lastIndex) {
            val left = events[i]
            val right = events[i + 1]
            val shared = left.entityCandidates.intersect(right.entityCandidates.toSet())
            val causalCue = raw[i + 1].consequence > 0.12
            val stateProgression = isProgression(left.kind, right.kind)
            val relation = when {
                shared.isNotEmpty() && causalCue -> "общий персонаж + маркер причины/последствия"
                shared.isNotEmpty() -> "повторяющийся персонаж/говорящий"
                causalCue -> "языковой маркер причины/последствия"
                stateProgression -> "возможное развитие события"
                else -> null
            }
            if (relation != null) {
                val confidence = when {
                    shared.isNotEmpty() && causalCue -> 0.68
                    shared.isNotEmpty() -> 0.52
                    causalCue -> 0.43
                    else -> 0.30
                }
                links += NarrativeLink(i, i + 1, shared.toList(), relation, confidence)
            }
        }

        val allNames = events.flatMap { it.entityCandidates }.groupingBy { it }.eachCount()
        val arcs = allNames.filterValues { it >= 2 }.keys.mapNotNull { name ->
            val indices = events.indices.filter { name in events[it].entityCandidates }
            if (indices.isEmpty()) null else CharacterArc(
                name, events[indices.first()].startMs, events[indices.last()].endMs,
                indices, indices.map { events[it].role.displayName }.distinct(),
                (0.25 + indices.size * 0.06).coerceAtMost(0.62)
            )
        }.sortedByDescending { it.eventIndices.size }
        val repeatedEvents = events.count { it.entityCandidates.isNotEmpty() }
        val connectedRatio = if (events.size <= 1) 0.0 else links.size.toDouble() / (events.size - 1)
        val plotConfidence = (events.map { it.confidence }.average() * 0.55 +
            connectedRatio * 0.25 + if (arcs.isNotEmpty()) 0.12 else 0.0 +
            if (repeatedEvents >= 3) 0.08 else 0.0).coerceIn(0.0, 0.68)
        val summary = buildString {
            if (arcs.isNotEmpty()) append("Повторяющиеся персонажи: ${arcs.take(4).joinToString { it.character }}. ")
            val roles = events.map { it.role }.distinct()
            append("Обнаружены этапы: ${roles.joinToString { it.displayName.lowercase() }}.")
            if (links.isEmpty()) append(" Связность событий пока не подтверждена.")
        }
        return NarrativeStoryMap(events, links, arcs.map { it.character }, cues.size >= 4, arcs, summary, plotConfidence)
    }

    fun scoreWindow(map: NarrativeStoryMap, startMs: Long, endMs: Long): Double {
        val indices = map.events.indices.filter { map.events[it].endMs > startMs && map.events[it].startMs < endMs }
        if (indices.isEmpty()) return 0.0
        val relevant = indices.map { map.events[it] }
        val localValue = relevant.maxOf {
            it.conflictScore * 1.25 + it.intrigueScore * 1.4 +
                it.relationshipScore * 0.9 + it.confidence + it.goalSignals.size * 0.25
        }
        val connected = map.links.count { it.fromEvent in indices || it.toEvent in indices }
        val characterContinuity = relevant.flatMap { it.entityCandidates }.count { it in map.characterCandidates }
        val graphBonus = connected * 0.35 + characterContinuity * 0.12
        val spoilerPenalty = relevant.maxOf { it.spoilerRisk } * 4.0
        return (localValue + graphBonus - spoilerPenalty).coerceAtLeast(-2.0)
    }

    fun explanation(map: NarrativeStoryMap, startMs: Long, endMs: Long): String {
        val indices = map.events.indices.filter { map.events[it].endMs > startMs && map.events[it].startMs < endMs }
        val event = indices.map { map.events[it] }.maxByOrNull {
            it.conflictScore + it.intrigueScore + it.relationshipScore + it.goalSignals.size * 0.2
        } ?: return "Сюжетные данные не найдены"
        val connected = map.links.any { it.fromEvent in indices || it.toEvent in indices }
        val character = event.entityCandidates.firstOrNull { it in map.characterCandidates }
        return buildList {
            if (character != null) add("сцена связана с повторяющимся персонажем: $character")
            addAll(event.evidence)
            if (connected) add("есть связь с соседним сюжетным событием")
        }.joinToString("; ").ifBlank { "Слабые признаки; требуется проверка" }
    }

    private data class RawEvent(
        val startMs: Long, val endMs: Long, val summary: String, val entities: List<String>,
        val conflict: Double, val goal: Double, val action: Double, val consequence: Double,
        val relationship: Double, val intrigue: Double, val spoiler: Double,
        val turning: Boolean, val resolution: Boolean, val evidence: List<String>,
        val kind: NarrativeEventKind = NarrativeEventKind.UNKNOWN
    )

    private fun isProgression(a: NarrativeEventKind, b: NarrativeEventKind): Boolean =
        (a == NarrativeEventKind.GOAL && b in setOf(NarrativeEventKind.ACTION, NarrativeEventKind.THREAT)) ||
        (a == NarrativeEventKind.THREAT && b in setOf(NarrativeEventKind.ACTION, NarrativeEventKind.CONSEQUENCE)) ||
        (a == NarrativeEventKind.ACTION && b in setOf(NarrativeEventKind.CONSEQUENCE, NarrativeEventKind.DISCOVERY)) ||
        (a == NarrativeEventKind.DISCOVERY && b in setOf(NarrativeEventKind.DECISION, NarrativeEventKind.CONFRONTATION))

    private fun speakerLabel(text: String): String? {
        val match = Regex("^\\s*([A-ZА-ЯЁ][A-ZА-ЯЁ0-9 _-]{1,24}):").find(text) ?: return null
        return match.groupValues[1].trim().replace(Regex("\\s+"), " ")
    }

    private fun tokenize(text: String): List<String> =
        text.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .split(Regex("\\s+")).filter { it.isNotBlank() }

    private fun hitScore(words: List<String>, dictionary: Set<String>): Double {
        if (words.isEmpty()) return 0.0
        val hits = words.count { word -> dictionary.any { term ->
            if (term.contains(' ')) false else word == term || (term.length >= 5 && word.startsWith(term) && word.length <= term.length + 3)
        } }
        return (hits.toDouble() / words.size * 5.0).coerceAtMost(1.0)
    }

    private fun extractEntityCandidates(lines: List<SubtitleCue>): List<String> {
        val found = mutableListOf<String>()
        val pattern = Regex("\\b[А-ЯЁA-Z][а-яёa-z]{2,}\\b")
        for (line in lines) {
            speakerLabel(line.text)?.let { found += it }
            pattern.findAll(line.text).forEach { match ->
                val candidate = match.value
                if (candidate.lowercase() !in stopEntities) found += candidate
            }
        }
        return found.groupingBy { it }.eachCount().entries
            .sortedByDescending { it.value }.map { it.key }.take(8)
    }
}
