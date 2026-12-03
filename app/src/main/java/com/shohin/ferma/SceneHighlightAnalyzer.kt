package com.shohin.ferma

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class SceneClip(
    val startMs: Long,
    val endMs: Long,
    val score: Double,
    val narrativeRole: String = "Эвристический фрагмент",
    val narrativeReason: String = "Сюжетные данные отсутствуют",
    val narrativeConfidence: Double = 0.0
)

/**
 * Teaser moment selector. Combines low-resolution visual activity with dialogue
 * signals from local ASR subtitles, then deliberately selects across story phases.
 * This is a transparent heuristic, not a model that understands plot or characters.
 */
object SceneHighlightAnalyzer {
    private const val SAMPLE_STEP_MS = 1_000L
    private const val GRID_WIDTH = 32
    private const val GRID_HEIGHT = 18
    private const val CLIP_LENGTH_MS = 8_000L
    private const val CLIP_STRIDE_MS = 2_000L
    private val intrigueWords = setOf(
        "помоги", "беги", "стой", "опасность", "почему", "кто", "что", "нет", "убегай",
        "секрет", "правда", "убить", "оружие", "спаси", "держись", "осторожно",
        "help", "run", "stop", "danger", "why", "who", "what", "no", "secret",
        "truth", "kill", "weapon", "save", "careful", "wait", "please", "逃げろ"
    )

    suspend fun analyze(
        context: Context,
        source: Uri,
        durationMs: Long,
        maxClips: Int = 5,
        cues: List<SubtitleCue> = emptyList()
    ): List<SceneClip> = withContext(Dispatchers.IO) {
        require(durationMs >= 5_000L) { "Видео должно быть не короче 5 секунд" }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, source)
            val storyMap = NarrativeAnalysisEngine.analyze(cues, durationMs)
            val samples = mutableListOf<Pair<Long, Double>>()
            var previous: IntArray? = null
            var time = 0L
            while (time < durationMs) {
                val bitmap = retriever.getScaledFrameAtTime(
                    time * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST,
                    GRID_WIDTH, GRID_HEIGHT
                )
                if (bitmap != null) {
                    val pixels = IntArray(GRID_WIDTH * GRID_HEIGHT)
                    bitmap.getPixels(pixels, 0, GRID_WIDTH, 0, 0, GRID_WIDTH, GRID_HEIGHT)
                    bitmap.recycle()
                    val luminance = IntArray(pixels.size)
                    var sum = 0.0
                    var detail = 0.0
                    for (i in pixels.indices) {
                        val color = pixels[i]
                        val y = (android.graphics.Color.red(color) * 299 +
                            android.graphics.Color.green(color) * 587 +
                            android.graphics.Color.blue(color) * 114) / 1000
                        luminance[i] = y
                        sum += y
                        if (i % GRID_WIDTH != 0) detail += abs(y - luminance[i - 1])
                        if (i >= GRID_WIDTH) detail += abs(y - luminance[i - GRID_WIDTH])
                    }
                    val average = sum / pixels.size
                    val change = previous?.let { old ->
                        luminance.indices.sumOf { abs(luminance[it] - old[it]).toDouble() } / luminance.size
                    } ?: 0.0
                    val contrast = luminance.sumOf { abs(it - average) } / luminance.size
                    val edgeDetail = detail / (GRID_WIDTH * GRID_HEIGHT * 2.0)
                    val exposurePenalty = if (average < 12.0 || average > 245.0) 0.55 else 1.0
                    samples += time to ((change * 0.58 + contrast * 0.27 + edgeDetail * 0.15) * exposurePenalty)
                    previous = luminance
                }
                time += SAMPLE_STEP_MS
            }
            if (samples.isEmpty()) error("Не удалось прочитать кадры видео")

            val clipLength = min(CLIP_LENGTH_MS, max(5_000L, durationMs / 8L))
            val safeEnd = (durationMs * 0.92).toLong().coerceAtLeast(clipLength)
            val candidates = mutableListOf<SceneClip>()
            var start = 0L
            while (start + 5_000L <= safeEnd) {
                val end = min(safeEnd, start + clipLength)
                val window = samples.filter { it.first >= start && it.first < end }
                if (window.isNotEmpty()) {
                    val visualMean = window.map { it.second }.average()
                    val visualPeak = window.maxOf { it.second }
                    val relatedCues = cues.filter { it.endMs > start && it.startMs < end }
                    val dialogueText = relatedCues.joinToString(" ") { it.text }.lowercase()
                    val words = dialogueText.replace(Regex("[^\\p{L}\\p{N}?! ]"), " ")
                        .split(Regex("\\s+")).filter { it.isNotBlank() }
                    val intrigueHits = words.count { word -> word in intrigueWords }
                    val punctuation = relatedCues.sumOf { cue -> cue.text.count { it == '?' || it == '!' } }
                    val dialogueDensity = (relatedCues.size.toDouble() / max(1.0, (end - start) / 1_000.0)).coerceAtMost(1.0)
                    val dialogueScore = (intrigueHits * 2.0 + punctuation * 0.7 + dialogueDensity * 3.0).coerceAtMost(10.0)
                    val combined = visualMean * 0.52 + visualPeak * 0.18 + dialogueScore * 2.2
                    val storyEvents = storyMap.events.filter { it.endMs > start && it.startMs < end }
                    val strongestEvent = storyEvents.maxByOrNull {
                        it.conflictScore + it.intrigueScore + it.relationshipScore - it.spoilerRisk * 2.0
                    }
                    val storyBonus = NarrativeAnalysisEngine.scoreWindow(storyMap, start, end) * 2.4
                    val storyRole = strongestEvent?.role?.displayName ?: "Эвристический фрагмент"
                    val storyReason = NarrativeAnalysisEngine.explanation(storyMap, start, end)
                    val storyConfidence = strongestEvent?.confidence ?: 0.0
                    candidates += SceneClip(
                        start, end, combined + storyBonus, storyRole, storyReason, storyConfidence
                    )
                }
                start += CLIP_STRIDE_MS
            }
            if (candidates.isEmpty()) error("Не удалось выделить фрагменты для трейлера")

            // Reserve moments from distinct portions of the movie; the last 8% is
            // excluded to reduce the chance of revealing the ending.
            val phases = listOf(0.0 to 0.25, 0.25 to 0.55, 0.55 to 0.82, 0.82 to 0.92)
            val selected = mutableListOf<SceneClip>()
            for ((from, to) in phases) {
                val phaseStart = (durationMs * from).toLong()
                val phaseEnd = (durationMs * to).toLong()
                val best = candidates.asSequence()
                    .filter { it.startMs >= phaseStart && it.startMs < phaseEnd }
                    .filter { candidate -> selected.none { candidate.startMs < it.endMs && candidate.endMs > it.startMs } }
                    .maxByOrNull { it.score }
                if (best != null) selected += best
            }
            for (candidate in candidates.sortedByDescending { it.score }) {
                if (selected.size >= maxClips) break
                if (selected.none { candidate.startMs < it.endMs && candidate.endMs > it.startMs }) selected += candidate
            }
            selected.sortedBy { it.startMs }.take(maxClips)
        } finally {
            retriever.release()
        }
    }

    fun isAdRelevant(description: String, cues: List<SubtitleCue>, startMs: Long, endMs: Long): Boolean {
        val adTerms = terms(description)
        if (adTerms.isEmpty()) return false
        val sceneText = cues.filter { it.endMs > startMs && it.startMs < endMs }.joinToString(" ") { it.text }
        val sceneTerms = terms(sceneText)
        if (sceneTerms.isEmpty()) return false
        val meaningful = adTerms.filter { it.length >= 3 }.toSet()
        if (meaningful.isEmpty()) return false
        val overlap = meaningful.count { it in sceneTerms }.toDouble() / meaningful.size
        return overlap >= 0.18 || meaningful.any { term -> sceneTerms.any { it.contains(term) || term.contains(it) && it.length >= 4 } }
    }

    private fun terms(value: String): List<String> =
        value.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in setOf("это", "как", "для", "или", "the", "and", "with", "your") }
}
