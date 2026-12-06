package com.shohin.ferma

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MovieCommand(val raw: String, val title: String?, val contentType: ContentType, val genre: String?, val year: Int?)
enum class ContentType { FILM, SERIES, ANY }

/** Natural-language command parsing for the one-command workflow. */
object MovieCommandParser {
    private val yearPattern = Regex("\\b(18[89]\\d|19\\d{2}|20\\d{2})\\b")
    fun parse(command: String): MovieCommand {
        val raw = command.trim()
        require(raw.isNotBlank()) { "Введи команду: Найди фильм или сериал" }
        val lower = raw.lowercase(Locale.ROOT)
        val film = listOf("фильм", "кино", "movie", "film").any(lower::contains)
        val series = listOf("сериал", "серия", "series", "show", "episode").any(lower::contains)
        val type = when { film && !series -> ContentType.FILM; series && !film -> ContentType.SERIES; else -> ContentType.ANY }
        val year = yearPattern.find(raw)?.value?.toIntOrNull()
        val genre = listOf("драма", "комедия", "боевик", "триллер", "ужасы", "фантастика", "детектив", "приключения").firstOrNull(lower::contains)
        val title = raw.replace(Regex("(?i)найди|ищи|подбери|найти|поиск|фильм|кино|сериал|серию|серия|movie|film|series|show"), " ")
            .replace(yearPattern, " ").replace(Regex("[«»\"']"), " ").replace(Regex("\\s+"), " ").trim()
            .takeIf { it.length >= 2 }
        return MovieCommand(raw, title, type, genre, year)
    }
}

data class SeriesShow(val id: Long, val name: String, val premiered: String?, val summary: String?, val sourceUrl: String, val genres: List<String> = emptyList())
data class SeriesEpisode(val id: Long, val showId: Long, val season: Int, val number: Int, val name: String, val premiered: String?, val summary: String?, val sourceUrl: String)

/** TVMaze metadata catalogue: it does not provide video files or usage rights. */
object SeriesCatalogSearch {
    suspend fun search(query: String): List<SeriesShow> = withContext(Dispatchers.IO) {
        require(query.trim().length >= 2) { "Для поиска сериала введи минимум 2 символа" }
        val root = JSONArray(get("https://api.tvmaze.com/search/shows?q=" + enc(query.trim())))
        buildList {
            for (i in 0 until root.length()) {
                val show = root.optJSONObject(i)?.optJSONObject("show") ?: continue
                val id = show.optLong("id"); val name = show.optString("name").trim()
                if (id > 0 && name.isNotBlank()) add(SeriesShow(id, name, show.optString("premiered").takeIf { it.isNotBlank() },
                    show.optString("summary").replace(Regex("<[^>]*>"), "").takeIf { it.isNotBlank() }, show.optString("url"),
                    show.optJSONArray("genres")?.let { g -> (0 until g.length()).map { g.optString(it) } } ?: emptyList()))
            }
        }
    }
    /** Search series by title, genre and synopsis themes; TVMaze provides metadata only. */
    suspend fun discover(query: String): List<SeriesShow> = withContext(Dispatchers.IO) {
        require(query.trim().length >= 2) { "Опиши тему или жанр минимум двумя символами" }
        val aliases = themeAliases(query)
        val found = linkedMapOf<Long, Pair<SeriesShow, Int>>()
        search(query).forEach { found[it.id] = it to 10 }
        for (page in 0..1) {
            val root = JSONArray(get("https://api.tvmaze.com/shows?page=" + page))
            for (i in 0 until root.length()) {
                val show = root.optJSONObject(i) ?: continue
                val id = show.optLong("id"); val name = show.optString("name").trim()
                if (id <= 0 || name.isBlank()) continue
                val summary = show.optString("summary").replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
                val genres = show.optJSONArray("genres")?.let { g -> (0 until g.length()).map { g.optString(it) } } ?: emptyList()
                val item = SeriesShow(id, name, show.optString("premiered").takeIf { it.isNotBlank() }, summary.takeIf { it.isNotBlank() }, show.optString("url"), genres)
                val haystack = (name + " " + summary + " " + genres.joinToString(" ")).lowercase(Locale.ROOT)
                val score = aliases.count { haystack.contains(it) } * 3 + queryTokens(query).count { haystack.contains(it) }
                if (score > 0) found[id] = item to maxOf(found[id]?.second ?: 0, score)
            }
        }
        found.values.sortedByDescending { it.second }.map { it.first }.take(30)
    }

    fun rankEpisodes(episodes: List<SeriesEpisode>, query: String): List<SeriesEpisode> {
        val terms = themeAliases(query) + queryTokens(query)
        return episodes.sortedByDescending { episode ->
            val haystack = (episode.name + " " + episode.summary.orEmpty()).lowercase(Locale.ROOT)
            terms.distinct().count { haystack.contains(it) }
        }
    }

    private fun themeAliases(query: String): List<String> {
        val q = query.lowercase(Locale.ROOT)
        val terms = mutableListOf<String>()
        if (listOf("друж", "друг", "товарищ", "friend", "buddy").any(q::contains)) terms += listOf("friend", "friendship", "buddy", "together", "team")
        if (listOf("молод", "подрост", "школ", "студент", "youth", "teen").any(q::contains)) terms += listOf("teen", "young", "youth", "school", "student", "college")
        if (listOf("приключ", "путешеств", "поход", "adventure", "journey").any(q::contains)) terms += listOf("adventure", "journey", "quest", "expedition", "travel")
        if (listOf("фантаст", "космос", "иноплан", "будущ", "fantasy", "sci-fi").any(q::contains)) terms += listOf("science fiction", "sci-fi", "fantasy", "space", "alien", "future", "supernatural")
        if (listOf("любов", "роман", "love", "romance").any(q::contains)) terms += listOf("love", "romance", "romantic")
        if (listOf("детектив", "расслед", "detective", "mystery").any(q::contains)) terms += listOf("mystery", "detective", "crime", "investigation")
        if (listOf("комед", "смешн", "comedy").any(q::contains)) terms += listOf("comedy", "humor", "funny")
        return terms.distinct()
    }

    private fun queryTokens(query: String): List<String> = query.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ").split(Regex("\\s+"))
        .filter { it.length >= 4 && it !in setOf("найди", "ищи", "подбери", "фильм", "сериал", "серия", "эпизод", "про", "для", "что", "нибудь", "мне", "хочу", "какой", "какое", "интересное", "интересный") }
    suspend fun episodes(showId: Long): List<SeriesEpisode> = withContext(Dispatchers.IO) {
        require(showId > 0)
        val root = JSONArray(get("https://api.tvmaze.com/shows/" + showId + "/episodes"))
        buildList {
            for (i in 0 until root.length()) {
                val e = root.optJSONObject(i) ?: continue
                val id = e.optLong("id"); val season = e.optInt("season", -1); val number = e.optInt("number", -1)
                if (id > 0 && season >= 0 && number >= 0) add(SeriesEpisode(id, showId, season, number, e.optString("name"),
                    e.optString("airdate").takeIf { it.isNotBlank() }, e.optString("summary").replace(Regex("<[^>]*>"), "").takeIf { it.isNotBlank() }, e.optString("url")))
            }
        }
    }
    private fun get(address: String): String {
        val c = URL(address).openConnection() as HttpURLConnection
        c.connectTimeout = 12000; c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "FERMA-JARVIS-MovieFactory/1.0")
        try { if (c.responseCode !in 200..299) error("Каталог сериалов вернул HTTP " + c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
}

/** Persistent episode-level no-repeat ledger; failed jobs must not call markUsed(). */
object SeriesEpisodeLedger {
    private const val PREFS = "movie_factory_episode_ledger_v1"
    private const val KEY = "used_episode_ids"
    fun isUsed(context: Context, episodeId: Long) = episodeId.toString() in prefs(context).getStringSet(KEY, emptySet()).orEmpty()
    fun markUsed(context: Context, episode: SeriesEpisode) {
        val p = prefs(context); val ids = p.getStringSet(KEY, emptySet()).orEmpty().toMutableSet()
        ids += episode.id.toString()
        p.edit().putStringSet(KEY, ids).putString("episode_" + episode.id,
            episode.showId.toString() + "|" + episode.season + "|" + episode.number + "|" + episode.name).apply()
    }
    fun filterUnused(context: Context, episodes: List<SeriesEpisode>) = episodes.filterNot { isUsed(context, it.id) }
    fun usedCount(context: Context) = prefs(context).getStringSet(KEY, emptySet()).orEmpty().size
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** Persistent owner advertisement. Persist URI permission in the document-picker callback before saving. */
object OwnerAdLibrary {
    private const val PREFS = "movie_factory_owner_ad_v1"
    fun save(context: Context, uri: Uri, description: String = "") {
        prefs(context).edit().putString("uri", uri.toString()).putString("description", description).apply()
    }
    fun uri(context: Context): Uri? = prefs(context).getString("uri", null)?.let(Uri::parse)
    fun description(context: Context) = prefs(context).getString("description", "").orEmpty()
    fun clear(context: Context) { prefs(context).edit().clear().apply() }
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

data class ExportCheck(val valid: Boolean, val durationMs: Long, val width: Int, val height: Int, val errors: List<String>)

/** Decode-based MP4 check. Only QC-passing jobs should be added to the no-repeat ledger. */
object ExportQualityControl {
    suspend fun inspect(context: Context, uri: Uri, minDurationMs: Long = 5000L, maxDurationMs: Long? = null): ExportCheck = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>(); val r = MediaMetadataRetriever()
        var duration = 0L; var width = 0; var height = 0
        try {
            r.setDataSource(context, uri)
            duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            width = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            height = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            if (duration < minDurationMs) errors += "MP4 пустой или слишком короткий"
            if (maxDurationMs != null && duration > maxDurationMs) errors += "MP4 длиннее допустимых ${maxDurationMs / 1000} секунд"
            if (width <= 0 || height <= 0) errors += "Не определены размеры видео"
            if (width > 0 && height > 0 && width.toFloat() / height >= 1f) errors += "Видео не вертикальное"
            val frame = r.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST)
            if (frame == null) errors += "Не читается первый кадр" else frame.recycle()
        } catch (e: Exception) { errors += "MP4 не читается: " + (e.message ?: "ошибка декодирования") }
        finally { r.release() }
        ExportCheck(errors.isEmpty(), duration, width, height, errors)
    }
}

/** Creates a separate vertical cover JPEG from an authorized source frame, without app branding. */
object MovieCoverGenerator {
    suspend fun create(context: Context, source: Uri, frameTimeMs: Long, title: String): Uri = withContext(Dispatchers.IO) {
        require(title.isNotBlank())
        val retriever = MediaMetadataRetriever()
        val frame = try {
            retriever.setDataSource(context, source)
            retriever.getFrameAtTime(frameTimeMs.coerceAtLeast(0L) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: error("Не удалось получить кадр обложки")
        } finally { retriever.release() }
        val w = 1080; val h = 1920
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val ratio = w.toFloat() / h
            val rect = if (frame.width.toFloat() / frame.height > ratio) {
                val cw = (frame.height * ratio).toInt(); val left = (frame.width - cw) / 2
                Rect(left, 0, left + cw, frame.height)
            } else {
                val ch = (frame.width / ratio).toInt(); val top = (frame.height - ch) / 2
                Rect(0, top, frame.width, top + ch)
            }
            canvas.drawBitmap(frame, rect, Rect(0, 0, w, h), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            frame.recycle()
            canvas.drawRect(RectF(0f, 1180f, w.toFloat(), h.toFloat()), Paint().apply { color = Color.argb(155, 0, 0, 0) })
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 90f; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); setShadowLayer(7f, 0f, 3f, Color.BLACK) }
            val lines = mutableListOf<String>(); var line = ""
            title.trim().split(Regex("\\s+")).forEach { word ->
                val next = if (line.isEmpty()) word else line + " " + word
                if (p.measureText(next) > 940f && line.isNotEmpty()) { lines += line; line = word } else line = next
            }
            if (line.isNotBlank()) lines += line
            lines.take(3).forEachIndexed { i, text -> canvas.drawText(text, 540f, 1530f + i * 105f, p) }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "JARVIS_COVER_" + System.currentTimeMillis() + ".jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/JARVIS Movie Factory")
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("Не удалось создать файл обложки")
            try {
                context.contentResolver.openOutputStream(uri)?.use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
                    ?: error("Не удалось записать обложку")
                uri
            } catch (e: Exception) { context.contentResolver.delete(uri, null, null); throw e }
        } finally { bitmap.recycle() }
    }
}

data class MovieJobSummary(
    val title: String,
    val videoUri: String,
    val coverUri: String,
    val durationMs: Long,
    val createdAt: Long
)

/** Bounded local history with output/source metadata. */
object MovieFactoryJobHistory {
    private const val PREFS = "movie_factory_job_history_v1"
    fun record(context: Context, title: String, sourceId: String, videoUri: String, coverUri: String, check: ExportCheck) {
        require(check.valid) { "Нельзя записать задачу до прохождения проверки MP4" }
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = JSONArray(p.getString("jobs", "[]")); val all = JSONArray()
        for (i in (old.length() - 99).coerceAtLeast(0) until old.length()) all.put(old.getJSONObject(i))
        all.put(JSONObject().put("title", title).put("sourceId", sourceId).put("videoUri", videoUri).put("coverUri", coverUri)
            .put("durationMs", check.durationMs).put("width", check.width).put("height", check.height).put("createdAt", System.currentTimeMillis()))
        p.edit().putString("jobs", all.toString()).apply()
    }
    fun list(context: Context) = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("jobs", "[]"))

    fun recent(context: Context, limit: Int = 10): List<MovieJobSummary> {
        val all = list(context)
        return (all.length() - 1 downTo 0).mapNotNull { index ->
            val item = all.optJSONObject(index) ?: return@mapNotNull null
            MovieJobSummary(
                title = item.optString("title", "Без названия"),
                videoUri = item.optString("videoUri"),
                coverUri = item.optString("coverUri"),
                durationMs = item.optLong("durationMs"),
                createdAt = item.optLong("createdAt")
            )
        }.take(limit.coerceIn(1, 50))
    }
}

/** Content hash catches identical downloads renamed to different filenames. */
object MediaSourceFingerprint {
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(65536)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
