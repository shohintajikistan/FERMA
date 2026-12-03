package com.shohin.ferma

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class SceneClip(val startMs: Long, val endMs: Long, val score: Double)

/**
 * Lightweight on-device highlight proposal engine.
 *
 * It samples low-resolution frames, measures visual change and image detail,
 * then selects non-overlapping windows around the strongest moments. This is
 * a visual heuristic, not a semantic neural video model.
 */
object SceneHighlightAnalyzer {
    private const val SAMPLE_STEP_MS = 1_000L
    private const val GRID_WIDTH = 32
    private const val GRID_HEIGHT = 18

    suspend fun analyze(context: Context, source: Uri, durationMs: Long, maxClips: Int = 5): List<SceneClip> = withContext(Dispatchers.IO) {
        require(durationMs >= 5_000L) { "Видео должно быть не короче 5 секунд" }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, source)
            val samples = mutableListOf<Pair<Long, Double>>()
            var previous: IntArray? = null
            var time = 0L
            while (time < durationMs) {
                val bitmap = retriever.getScaledFrameAtTime(
                    time * 1_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    GRID_WIDTH,
                    GRID_HEIGHT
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
                        val y = ((android.graphics.Color.red(color) * 299 +
                            android.graphics.Color.green(color) * 587 +
                            android.graphics.Color.blue(color) * 114) / 1000)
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
                    // Reward meaningful visual change and detail, but suppress near-black/white frames.
                    val exposurePenalty = if (average < 12.0 || average > 245.0) 0.55 else 1.0
                    val score = (change * 0.58 + contrast * 0.27 + edgeDetail * 0.15) * exposurePenalty
                    samples += time to score
                    previous = luminance
                }
                time += SAMPLE_STEP_MS
            }
            if (samples.isEmpty()) error("Не удалось прочитать кадры видео")
            val clipLength = min(30_000L, max(5_000L, durationMs / maxClips))
            val candidates = mutableListOf<SceneClip>()
            var start = 0L
            while (start < durationMs) {
                val end = min(durationMs, start + clipLength)
                val window = samples.filter { it.first >= start && it.first < end }
                if (window.isNotEmpty()) {
                    val mean = window.map { it.second }.average()
                    val peak = window.maxOf { it.second }
                    val score = mean * 0.65 + peak * 0.35
                    candidates += SceneClip(start, end, score)
                }
                start += max(2_000L, clipLength / 3)
            }
            val selected = mutableListOf<SceneClip>()
            for (candidate in candidates.sortedByDescending { it.score }) {
                if (selected.none { candidate.startMs < it.endMs && candidate.endMs > it.startMs }) {
                    selected += candidate
                    if (selected.size == maxClips) break
                }
            }
            return selected.sortedBy { it.startMs }
        } finally {
            retriever.release()
        }
    }

    /**
     * Matches an ad description against recognized words inside a proposed clip.
     * Empty/weak matches deliberately return false to avoid irrelevant ads.
     */
    fun isAdRelevant(description: String, cues: List<SubtitleCue>, startMs: Long, endMs: Long): Boolean {
        val adTerms = terms(description)
        if (adTerms.isEmpty()) return false
        val sceneText = cues.filter { it.endMs > startMs && it.startMs < endMs }
            .joinToString(" ") { it.text }
        val sceneTerms = terms(sceneText)
        if (sceneTerms.isEmpty()) return false
        val meaningful = adTerms.filter { it.length >= 3 }.toSet()
        if (meaningful.isEmpty()) return false
        val overlap = meaningful.count { it in sceneTerms }.toDouble() / meaningful.size
        return overlap >= 0.18 || meaningful.any { term -> sceneTerms.any { it.contains(term) || term.contains(it) && it.length >= 4 } }
    }

    private fun terms(value: String): List<String> =
        value.lowercase()
            .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in setOf("это", "как", "для", "или", "the", "and", "with", "your") }
}
