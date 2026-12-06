package com.shohin.ferma

import android.content.ContentValues
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Effects
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

internal fun parseSrt(content: String): List<SubtitleCue> {
    val pattern = Regex("""(?m)(\d{2}:\d{2}:\d{2}[,.]\d{3})[ \t]*-->[ \t]*(\d{2}:\d{2}:\d{2}[,.]\d{3})[^\r\n]*\r?\n([\s\S]*?)(?=\r?\n\s*\r?\n|$)""")
    fun timestamp(value: String): Long {
        val parts = value.replace(',', '.').split(':')
        val seconds = parts[2].toDouble()
        return parts[0].toLong() * 3_600_000L + parts[1].toLong() * 60_000L + (seconds * 1000).toLong()
    }
    return pattern.findAll(content.removePrefix("\uFEFF")).mapNotNull { match ->
        val start = timestamp(match.groupValues[1])
        val end = timestamp(match.groupValues[2])
        val text = match.groupValues[3].replace(Regex("<[^>]+>"), "").trim()
        if (end > start && text.isNotEmpty()) SubtitleCue(start, end, text) else null
    }.sortedBy { it.startMs }.toList()
}

@OptIn(UnstableApi::class)
private class TimedSubtitleOverlay(private val cues: List<SubtitleCue>) : BitmapOverlay() {
    private val blankBitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
    private var cachedIndex = Int.MIN_VALUE
    private var cachedBitmap: Bitmap = blankBitmap

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val timeMs = presentationTimeUs / 1000L
        var low = 0
        var high = cues.lastIndex
        var candidate = -1
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (cues[middle].startMs <= timeMs) {
                candidate = middle
                low = middle + 1
            } else high = middle - 1
        }
        val activeIndex = if (candidate >= 0 && timeMs < cues[candidate].endMs) candidate else -1
        if (activeIndex != cachedIndex) {
            cachedIndex = activeIndex
            cachedBitmap = if (activeIndex < 0) blankBitmap else renderSubtitle(cues[activeIndex].text)
        }
        return cachedBitmap
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = OverlaySettings.Builder().build()

    private fun renderSubtitle(value: String): Bitmap {
        val bitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(205, 0, 0, 0) }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 52f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val strokePaint = Paint(textPaint).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = android.graphics.Color.BLACK
        }
        val words = value.replace(Regex("\\s+"), " ").trim().split(' ')
        val lines = mutableListOf<String>()
        var line = ""
        for (word in words) {
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (textPaint.measureText(candidate) > 930f && line.isNotEmpty()) {
                lines += line
                line = word
            } else line = candidate
        }
        if (line.isNotEmpty()) lines += line
        val lineHeight = 66f
        val boxHeight = lines.size * lineHeight + 42f
        val boxTop = 1600f - boxHeight / 2f
        canvas.drawRoundRect(RectF(48f, boxTop, 1032f, boxTop + boxHeight), 26f, 26f, fill)
        lines.forEachIndexed { index, lineText ->
            val baseline = boxTop + 42f + (index + 1) * lineHeight - 12f
            canvas.drawText(lineText, 540f, baseline, strokePaint)
            canvas.drawText(lineText, 540f, baseline, textPaint)
        }
        return bitmap
    }
}

private data class VideoInfo(
    val duration: String,
    val resolution: String,
    val details: String,
    val durationMs: Long
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF59B7FF),
                secondary = Color(0xFF8C9EFF),
                background = Color(0xFF080D18),
                surface = Color(0xFF111A2B)
            )) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF080D18)) {
                    ContentFarmScreen(
                        onRenderVideo = { uri, startMs, endMs, adUri, subtitles -> transcodeAndSave(uri, startMs, endMs, adUri, subtitles) },
                        onRenderTeaserVideo = { uri, clips, adUri, subtitles, title -> transcodeTeaserAndSave(uri, clips, adUri, subtitles, title) },
                        onFinalizeExport = { source, title, videoName, frameMs, maxDurationMs ->
                            finalizeMovieExport(source, title, videoName, frameMs, maxDurationMs)
                        },
                        onRecentJobs = { MovieFactoryJobHistory.recent(this@MainActivity) },
                        onReadVideoInfo = { uri -> readVideoInfo(uri) },
                        onReadSubtitleFile = { uri -> readSubtitleFile(uri) },
                        onIsRussianModelReady = { LocalRussianAsr.isModelReady(this@MainActivity) },
                        onDownloadRussianModel = { LocalRussianAsr.downloadModel(this@MainActivity) },
                        onIsMultilingualModelReady = { LocalRussianAsr.isMultilingualModelReady(this@MainActivity) },
                        onDownloadMultilingualModel = { LocalRussianAsr.downloadMultilingualModel(this@MainActivity) },
                        onGenerateSubtitles = { uri, language -> LocalRussianAsr.transcribeVideo(this@MainActivity, uri, language) },
                        onAnalyzeScenes = { uri, duration, cues -> SceneHighlightAnalyzer.analyze(this@MainActivity, uri, duration, cues = cues) },
                        onSearchFilms = { query -> FilmCatalogSearch.search(query) },
                        onSearchSeries = { query -> SeriesCatalogSearch.discover(query) },
                        onSearchSeriesEpisodes = { showId, query -> SeriesCatalogSearch.rankEpisodes(SeriesEpisodeLedger.filterUnused(this@MainActivity, SeriesCatalogSearch.episodes(showId)), query) },
                        onUsedEpisodeCount = { SeriesEpisodeLedger.usedCount(this@MainActivity) },
                        onMarkEpisodeUsed = { episode -> SeriesEpisodeLedger.markUsed(this@MainActivity, episode) },
                        onSearchFilmCopies = { film -> LegalFilmCopySearch.search(film.title) },
        onSearchEpisodeCopies = { episode -> LegalFilmCopySearch.search(episode.name) },
                        onDownloadFilmCopy = { copy -> LegalFilmCopySearch.download(this@MainActivity, copy) },
                        onOpenFilmSourcePage = { address -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address))) },
                        onIsFilmUsed = { id -> FilmUsageLedger.isUsed(this@MainActivity, id) },
                        onMarkFilmUsed = { film -> FilmUsageLedger.markUsed(this@MainActivity, film.id, film.title, film.year) },
                        onUsedFilmCount = { FilmUsageLedger.usedCount(this@MainActivity) },
                        onKeepPermission = { uri -> keepReadPermission(uri) }
                    )
                }
            }
        }
    }

    private fun keepReadPermission(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Some document providers do not offer persistable grants.
            // The current selection remains usable for this app session.
        } catch (_: IllegalArgumentException) {
            // The provider did not return a persistable document grant.
        }
    }

    private suspend fun readSubtitleFile(uri: Uri): String = withContext(Dispatchers.IO) {
        contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: error("Не удалось открыть файл субтитров")
    }

    private suspend fun readVideoInfo(uri: Uri): VideoInfo = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this@MainActivity, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val durationSeconds = durationMs / 1000
            val durationText = "%d:%02d".format(durationSeconds / 60, durationSeconds % 60)
            val resolutionText = if (width > 0 && height > 0) "${width}×${height}" else "не определено"
            VideoInfo(durationText, resolutionText, "Длительность: $durationText  •  Размер: $resolutionText", durationMs)
        } finally {
            retriever.release()
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun transcodeAndSave(source: Uri, startMs: Long, endMs: Long?, adUri: Uri?, subtitles: List<SubtitleCue>?): String {
        val output = File(cacheDir, "jarvis_export_${System.currentTimeMillis()}.mp4")
        try {
            suspendCancellableCoroutine<File> { continuation ->
                val transformer = Transformer.Builder(this)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (continuation.isActive) continuation.resume(output)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            if (continuation.isActive) continuation.resumeWithException(exportException)
                        }
                    })
                    .build()

                continuation.invokeOnCancellation { transformer.cancel() }
                val inputItem = if (startMs > 0L || endMs != null) {
                    val clipping = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(startMs)
                    if (endMs != null) clipping.setEndPositionMs(endMs)
                    MediaItem.Builder()
                        .setUri(source)
                        .setClippingConfiguration(clipping.build())
                        .build()
                } else {
                    MediaItem.fromUri(source)
                }
                val portraitEffect = Presentation.createForWidthAndHeight(
                    1080, 1920, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                )
                val clippedSubtitles = subtitles.orEmpty().mapNotNull { cue ->
                    val clipEnd = endMs ?: cue.endMs
                    val overlapStart = maxOf(cue.startMs, startMs)
                    val overlapEnd = minOf(cue.endMs, clipEnd)
                    if (overlapEnd <= overlapStart) null else SubtitleCue(
                        overlapStart - startMs,
                        overlapEnd - startMs,
                        cue.text
                    )
                }
                val mainEffects = mutableListOf<androidx.media3.common.Effect>(portraitEffect)
                if (clippedSubtitles.isNotEmpty()) {
                    mainEffects += OverlayEffect(listOf(TimedSubtitleOverlay(clippedSubtitles)))
                }
                val editedItem = EditedMediaItem.Builder(inputItem)
                    .setEffects(Effects(emptyList(), mainEffects))
                    .build()
                if (adUri == null) {
                    transformer.start(editedItem, output.absolutePath)
                } else {
                    val isImageAd = contentResolver.getType(adUri)?.startsWith("image/") == true
                    val adMediaItem = if (isImageAd) {
                        MediaItem.Builder().setUri(adUri).setImageDurationMs(5_000).build()
                    } else {
                        MediaItem.fromUri(adUri)
                    }
                    val editedAd = EditedMediaItem.Builder(adMediaItem)
                        .setRemoveAudio(true)
                        .setEffects(Effects(emptyList(), listOf(portraitEffect)))
                        .build()
                    val sequence = EditedMediaItemSequence.Builder()
                        .addItems(listOf(editedItem, editedAd))
                        .build()
                    val composition = Composition.Builder(sequence).build()
                    transformer.start(composition, output.absolutePath)
                }
            }
            return saveRenderedFileToGallery(output)
        } finally {
            output.delete()
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun transcodeTeaserAndSave(
        source: Uri, clips: List<SceneClip>, adUri: Uri?, subtitles: List<SubtitleCue>?, filmTitle: String
    ): String {
        require(clips.size >= 2) { "Для трейлера нужно минимум два разных фрагмента" }
        val output = File(cacheDir, "jarvis_teaser_" + System.currentTimeMillis() + ".mp4")
        try {
            suspendCancellableCoroutine<File> { continuation ->
                val transformer = Transformer.Builder(this)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (continuation.isActive) continuation.resume(output)
                        }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (continuation.isActive) continuation.resumeWithException(exportException)
                        }
                    }).build()
                continuation.invokeOnCancellation { transformer.cancel() }
                val portrait = Presentation.createForWidthAndHeight(1080, 1920, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
                val items = clips.mapIndexed { index, clip ->
                    val clipping = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.startMs).setEndPositionMs(clip.endMs).build()
                    val media = MediaItem.Builder().setUri(source).setClippingConfiguration(clipping).build()
                    val local = subtitles.orEmpty().mapNotNull { cue ->
                        val start = maxOf(cue.startMs, clip.startMs)
                        val end = minOf(cue.endMs, clip.endMs)
                        if (end <= start) null else SubtitleCue(start - clip.startMs, end - clip.startMs, cue.text)
                    }.toMutableList()
                    if (index == clips.lastIndex) {
                        val duration = clip.endMs - clip.startMs
                        local += SubtitleCue((duration - 3_000L).coerceAtLeast(0L), duration, "СМОТРИ ФИЛЬМ «$filmTitle» ПОЛНОСТЬЮ")
                    }
                    val effects = mutableListOf<androidx.media3.common.Effect>(portrait)
                    if (local.isNotEmpty()) effects += OverlayEffect(listOf(TimedSubtitleOverlay(local.sortedBy { it.startMs })))
                    EditedMediaItem.Builder(media).setEffects(Effects(emptyList(), effects)).build()
                }.toMutableList()
                if (adUri != null) {
                    val image = contentResolver.getType(adUri)?.startsWith("image/") == true
                    val ad = if (image) MediaItem.Builder().setUri(adUri).setImageDurationMs(5_000).build() else MediaItem.fromUri(adUri)
                    items += EditedMediaItem.Builder(ad).setRemoveAudio(true)
                        .setEffects(Effects(emptyList(), listOf(portrait))).build()
                }
                val sequence = EditedMediaItemSequence.Builder().addItems(items).build()
                transformer.start(Composition.Builder(sequence).build(), output.absolutePath)
            }
            return saveRenderedFileToGallery(output)
        } finally {
            output.delete()
        }
    }

    private suspend fun finalizeMovieExport(source: Uri, title: String, videoName: String, frameMs: Long, maxDurationMs: Long?): String {
        val videoUri = withContext(Dispatchers.IO) {
            val projection = arrayOf(MediaStore.Video.Media._ID)
            contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Video.Media.DISPLAY_NAME} = ?",
                arrayOf(videoName),
                "${MediaStore.Video.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID))
                    Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id.toString())
                } else null
            }
        } ?: error("Экспорт создан, но файл не найден в галерее для проверки")
        val check = ExportQualityControl.inspect(this, videoUri, minDurationMs = if (maxDurationMs != null) 30_000L else 5_000L, maxDurationMs = maxDurationMs)
        if (!check.valid) error("Проверка MP4 не пройдена: ${check.errors.joinToString("; ")}")
        val coverUri = MovieCoverGenerator.create(this, source, frameMs, title)
        MovieFactoryJobHistory.record(this, title, source.toString(), videoUri.toString(), coverUri.toString(), check)
        return "MP4 проверен (${check.width}×${check.height}, ${check.durationMs / 1000} сек.); обложка: ${coverUri.lastPathSegment}"
    }

    private suspend fun saveRenderedFileToGallery(file: File): String = withContext(Dispatchers.IO) {
        val resolver = contentResolver
        val name = "JARVIS_${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/JARVIS Content Farm")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val destination = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Android не смог создать файл в галерее")
        try {
            FileInputStream(file).use { input ->
                resolver.openOutputStream(destination).use { output ->
                    requireNotNull(output) { "Не удалось открыть файл галереи для записи" }
                    input.copyTo(output)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ready = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                resolver.update(destination, ready, null, null)
            }
            name
        } catch (error: Exception) {
            resolver.delete(destination, null, null)
            throw error
        }
    }
}

@Composable
private fun ContentFarmScreen(
    onRenderVideo: suspend (Uri, Long, Long?, Uri?, List<SubtitleCue>?) -> String,
    onRenderTeaserVideo: suspend (Uri, List<SceneClip>, Uri?, List<SubtitleCue>?, String) -> String,
    onFinalizeExport: suspend (Uri, String, String, Long, Long?) -> String,
    onRecentJobs: () -> List<MovieJobSummary>,
    onReadVideoInfo: suspend (Uri) -> VideoInfo,
    onReadSubtitleFile: suspend (Uri) -> String,
    onIsRussianModelReady: () -> Boolean,
    onDownloadRussianModel: suspend () -> Unit,
    onIsMultilingualModelReady: () -> Boolean,
    onDownloadMultilingualModel: suspend () -> Unit,
    onGenerateSubtitles: suspend (Uri, String) -> List<SubtitleCue>,
    onAnalyzeScenes: suspend (Uri, Long, List<SubtitleCue>) -> List<SceneClip>,
    onSearchFilms: suspend (String) -> List<FilmCandidate>,
    onSearchSeries: suspend (String) -> List<SeriesShow>,
    onSearchSeriesEpisodes: suspend (Long, String) -> List<SeriesEpisode>,
    onUsedEpisodeCount: () -> Int,
    onMarkEpisodeUsed: (SeriesEpisode) -> Unit,
    onSearchFilmCopies: suspend (FilmCandidate) -> List<LicensedFilmCopy>,
    onSearchEpisodeCopies: suspend (SeriesEpisode) -> List<LicensedFilmCopy>,
    onDownloadFilmCopy: suspend (LicensedFilmCopy) -> Uri,
    onOpenFilmSourcePage: (String) -> Unit,
    onIsFilmUsed: (String) -> Boolean,
    onMarkFilmUsed: (FilmCandidate) -> Unit,
    onUsedFilmCount: () -> Int,
    onKeepPermission: (Uri) -> Unit
) {
    var sourceUriText by rememberSaveable { mutableStateOf<String?>(null) }
    val appContext = LocalContext.current
    var adUriText by rememberSaveable { mutableStateOf(OwnerAdLibrary.uri(appContext)?.toString()) }
    var subtitleUriText by rememberSaveable { mutableStateOf<String?>(null) }
    var subtitleCues by remember { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var adDescription by rememberSaveable { mutableStateOf(OwnerAdLibrary.description(appContext)) }
    var filmQuery by rememberSaveable { mutableStateOf("") }
    var filmResults by remember { mutableStateOf<List<FilmCandidate>>(emptyList()) }
    var seriesResults by remember { mutableStateOf<List<SeriesShow>>(emptyList()) }
    var selectedSeries by remember { mutableStateOf<SeriesShow?>(null) }
    var seriesEpisodes by remember { mutableStateOf<List<SeriesEpisode>>(emptyList()) }
    var selectedEpisode by remember { mutableStateOf<SeriesEpisode?>(null) }
    var episodeCopies by remember { mutableStateOf<List<LicensedFilmCopy>>(emptyList()) }
    var episodeRightsConfirmed by rememberSaveable { mutableStateOf(false) }
    var usedEpisodeCount by remember { mutableIntStateOf(onUsedEpisodeCount()) }
    var selectedFilm by remember { mutableStateOf<FilmCandidate?>(null) }
    var filmCopies by remember { mutableStateOf<List<LicensedFilmCopy>>(emptyList()) }
    var rightsConfirmed by rememberSaveable { mutableStateOf(false) }
    var usedFilmCount by remember { mutableIntStateOf(onUsedFilmCount()) }
    var russianModelReady by remember { mutableStateOf(onIsRussianModelReady()) }
    var multilingualModelReady by remember { mutableStateOf(onIsMultilingualModelReady()) }
    var selectedLanguage by rememberSaveable { mutableStateOf("ru") }
    var languageMenuExpanded by remember { mutableStateOf(false) }
    val selectedModelReady = if (selectedLanguage == "ru") russianModelReady else multilingualModelReady
    val languageOptions = listOf("Русский" to "ru", "Тоҷикӣ" to "tg", "English" to "en", "Українська" to "uk", "Автоопределение (RU/EN/TG/UK)" to "auto")
    val selectedLanguageLabel = languageOptions.first { it.second == selectedLanguage }.first
    val sourceVideo = sourceUriText?.let { Uri.parse(it) }
    val adAsset = adUriText?.let { Uri.parse(it) }
    val subtitleAsset = subtitleUriText?.let { Uri.parse(it) }
    var sourceInfo by remember { mutableStateOf<VideoInfo?>(null) }
    var trimStartSeconds by rememberSaveable { mutableStateOf("0") }
    var trimEndSeconds by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("Добавь исходное видео и рекламный материал") }
    var busy by remember { mutableStateOf(false) }
    var recentJobs by remember { mutableStateOf(onRecentJobs()) }
    val scope = rememberCoroutineScope()

    val sourcePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onKeepPermission(uri)
            sourceUriText = uri.toString()
            sourceInfo = null
            scope.launch {
                sourceInfo = try {
                    onReadVideoInfo(uri)
                } catch (error: Exception) {
                    status = "Видео выбрано, но метаданные прочитать не удалось: ${error.message ?: "ошибка"}"
                    null
                }
            }
            status = "Исходное видео выбрано. Доступ сохранён, если его поддерживает источник."
        }
    }
    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onKeepPermission(uri)
            subtitleUriText = uri.toString()
            scope.launch {
                try {
                    subtitleCues = parseSrt(onReadSubtitleFile(uri))
                    status = if (subtitleCues.isEmpty()) "Файл выбран, но SRT-субтитры не найдены или формат неверный" else "Загружено субтитров: ${subtitleCues.size}"
                } catch (error: Exception) {
                    subtitleCues = emptyList()
                    status = "Не удалось прочитать субтитры: ${error.message ?: "ошибка"}"
                }
            }
        }
    }
    val adPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onKeepPermission(uri)
            adUriText = uri.toString()
            OwnerAdLibrary.save(appContext, uri, adDescription)
            status = "Рекламный материал выбран и сохранён как реклама по умолчанию."
        }
    }

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .background(Brush.verticalGradient(listOf(Color(0xFF101D35), Color(0xFF080D18))))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(Color(0xFF153A60), RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.AutoAwesome, null, tint = Color(0xFF66C4FF))
            }
            Column(Modifier.padding(start = 12.dp)) {
                Text("JARVIS", fontSize = 25.sp, fontWeight = FontWeight.Black, color = Color.White)
                Text("CONTENT FARM  •  PERSONAL STUDIO", fontSize = 10.sp, color = Color(0xFF8DA9C9))
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF14243B)), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp)) {
                Text("ПРОИЗВОДСТВО ВИДЕО", color = Color(0xFF83CFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("Твоя личная AI-ферма", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text("Цель: 10 готовых роликов в день", color = Color(0xFFA9BCD4), fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.VideoLibrary, null, tint = Color(0xFF70C6FF))
                    Text("  0 / 10 готовых сегодня", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF14243B)), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("КИНОПОИСК 1980–2026", color = Color(0xFF83CFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text("Опиши своими словами тему, жанр или сюжет. JARVIS ищет фильмы и сериалы, показывает сезоны и эпизоды и пропускает уже использованные материалы.", color = Color(0xFFA9BCD4), fontSize = 11.sp)
                OutlinedTextField(value = filmQuery, onValueChange = { filmQuery = it }, label = { Text("Тема, жанр или название") }, placeholder = { Text("Например: дружба молодёжи, приключения, фантастика") }, modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 3)
                Button(onClick = {
                    if (filmQuery.trim().length < 2) status = "Введи название фильма для поиска"
                    else if (!busy) {
                        busy = true
                        status = "Ищу фильмы и сериалы по теме, жанру и названию…"
                        scope.launch {
                            var filmError: String? = null
                            var seriesError: String? = null
                            filmResults = try { onSearchFilms(filmQuery) } catch (error: Exception) {
                                filmError = error.message ?: "ошибка каталога фильмов"
                                emptyList()
                            }
                            seriesResults = try { onSearchSeries(filmQuery) } catch (error: Exception) {
                                seriesError = error.message ?: "ошибка каталога сериалов"
                                emptyList()
                            }
                            selectedSeries = null
                            seriesEpisodes = emptyList()
                            selectedEpisode = null
                            status = "Фильмов: ${filmResults.size}; сериалов: ${seriesResults.size}." +
                                listOfNotNull(filmError?.let { "Фильмы: $it" }, seriesError?.let { "Сериалы: $it" }).joinToString(" ")
                        }
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("ИСКАТЬ ФИЛЬМЫ И СЕРИАЛЫ") }
                Text("Уже использовано фильмов: $usedFilmCount", color = Color(0xFF9DB8D4), fontSize = 11.sp)
                Text("Использовано эпизодов: $usedEpisodeCount", color = Color(0xFF9DB8D4), fontSize = 11.sp)
                selectedFilm?.let { film ->
                    Text("Выбран: ${film.title} (${film.year})", color = Color(0xFF72D6A0), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    OutlinedButton(
                        onClick = {
                            if (!busy) {
                                busy = true
                                rightsConfirmed = false
                                filmCopies = emptyList()
                                status = "Ищу видеокопии с подходящими лицензиями в Internet Archive…"
                                scope.launch {
                                    try {
                                        filmCopies = onSearchFilmCopies(film)
                                        status = "Найдено подходящих по метаданным копий: ${filmCopies.size}"
                                    } catch (error: Exception) {
                                        status = "Поиск видеокопий не удался: ${error.message ?: "ошибка сети"}"
                                    }
                                    busy = false
                                }
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("НАЙТИ РАЗРЕШЁННЫЕ ВИДЕОКОПИИ") }
                    filmCopies.forEach { copy ->
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(copy.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text("Год: ${copy.year ?: "не указан"} • Лицензия: ${copy.licenseUrl.substringAfterLast('/')}", color = Color(0xFF8EB5D9), fontSize = 10.sp)
                            Text("Источник: Internet Archive. Лицензия заявлена загрузившим пользователем и не является независимой проверкой прав.", color = Color(0xFFFFC27A), fontSize = 10.sp)
                            TextButton(onClick = { onOpenFilmSourcePage(copy.sourcePage) }) {
                                Text("ПРОВЕРИТЬ СТРАНИЦУ И ЛИЦЕНЗИЮ")
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = rightsConfirmed,
                                    onCheckedChange = { rightsConfirmed = it },
                                    enabled = !busy
                                )
                                Text(
                                    "Я проверил страницу источника и имею право скачивать, изменять и использовать это видео.",
                                    color = Color(0xFFA9BCD4),
                                    fontSize = 10.sp
                                )
                            }
                            TextButton(
                                enabled = !busy && rightsConfirmed,
                                onClick = {
                                    if (!rightsConfirmed) {
                                        status = "Сначала подтверди проверку прав на странице источника"
                                    } else {
                                        busy = true
                                        status = "Загружаю видео. Затем JARVIS выберет моменты из разных частей фильма и соберёт трейлер…"
                                        scope.launch {
                                            try {
                                                val downloaded = onDownloadFilmCopy(copy)
                                                sourceUriText = downloaded.toString()
                                                val info = onReadVideoInfo(downloaded)
                                                sourceInfo = info
                                                require(info.durationMs >= 5_000L) { "Видео слишком короткое для создания ролика" }

                                                val cues = if (selectedModelReady) {
                                                    status = "Распознаю речь локально для субтитров…"
                                                    try {
                                                        onGenerateSubtitles(downloaded, selectedLanguage).also {
                                                            subtitleCues = it
                                                            subtitleUriText = null
                                                        }
                                                    } catch (_: Exception) {
                                                        emptyList()
                                                    }
                                                } else {
                                                    emptyList()
                                                }

                                                status = "Анализирую видео и выбираю самый выразительный фрагмент…"
                                                val teaserScenes = onAnalyzeScenes(downloaded, info.durationMs, cues)
                                                require(teaserScenes.size >= 2) { "Не удалось найти минимум два разных интересных момента для трейлера" }
                                                val matchedAd = adAsset?.takeIf {
                                                    teaserScenes.any { scene -> SceneHighlightAnalyzer.isAdRelevant(adDescription, cues, scene.startMs, scene.endMs) }
                                                }
                                                status = "Собираю трейлер из " + teaserScenes.size + " моментов разных частей фильма…"
                                                val saved = onRenderTeaserVideo(downloaded, teaserScenes, matchedAd, cues.takeIf { it.isNotEmpty() }, film.title)
                                                val qc = onFinalizeExport(downloaded, film.title, saved, teaserScenes.first().startMs, 60_000L)
                                                recentJobs = onRecentJobs()
                                                onMarkFilmUsed(film)
                                                usedFilmCount = onUsedFilmCount()
                                                selectedFilm = null
                                                filmCopies = emptyList()
                                                rightsConfirmed = false
                                                status = "ГОТОВО! Трейлер из " + teaserScenes.size + " разных фрагментов фильма «" + film.title + "» сохранён. " + qc
                                            } catch (error: Exception) {
                                                status = "Не удалось создать ролик: ${error.message ?: "ошибка"}. Фильм не отмечен использованным."
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                }
                            ) { Text("СКАЧАТЬ И АВТОМАТИЧЕСКИ СОЗДАТЬ РОЛИК") }
                        }
                        HorizontalDivider(color = Color(0xFF263A55))
                    }
                }
                filmResults.forEach { film ->
                    val used = onIsFilmUsed(film.id)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(film.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text("${film.year} • ${if (used) "УЖЕ ИСПОЛЬЗОВАН" else "ЕЩЁ НЕ ИСПОЛЬЗОВАН"}", color = if (used) Color(0xFFE6A06D) else Color(0xFF8EB5D9), fontSize = 10.sp)
                        }
                        TextButton(onClick = { if (!used) selectedFilm = film }, enabled = !used) { Text(if (used) "ПРОПУСК" else "ВЫБРАТЬ") }
                    }
                    HorizontalDivider(color = Color(0xFF263A55))
                }
                if (seriesResults.isNotEmpty()) {
                    HorizontalDivider(color = Color(0xFF263A55))
                    Text("СЕРИАЛЫ ПО ТЕМЕ И ЖАНРУ", color = Color(0xFF83CFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    seriesResults.forEach { show ->
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(show.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(listOfNotNull(show.premiered?.take(4), show.genres.takeIf { it.isNotEmpty() }?.joinToString()).joinToString(" • "), color = Color(0xFF8EB5D9), fontSize = 10.sp)
                            show.summary?.takeIf { it.isNotBlank() }?.let { Text(it.take(260), color = Color(0xFFA9BCD4), fontSize = 10.sp) }
                            OutlinedButton(enabled = !busy, onClick = {
                                selectedSeries = show
                                selectedEpisode = null
                                busy = true
                                status = "Загружаю эпизоды сериала «${show.name}»…"
                                scope.launch {
                                    try {
                                        seriesEpisodes = onSearchSeriesEpisodes(show.id, filmQuery)
                                        usedEpisodeCount = onUsedEpisodeCount()
                                        status = "Найдено неиспользованных эпизодов: ${seriesEpisodes.size}. Повторно использованные скрыты."
                                    } catch (error: Exception) {
                                        status = "Не удалось загрузить эпизоды: ${error.message ?: "ошибка"}"
                                    } finally { busy = false }
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("ПОКАЗАТЬ СЕЗОНЫ И ЭПИЗОДЫ") }
                        }
                        HorizontalDivider(color = Color(0xFF263A55))
                    }
                }
                selectedSeries?.let { show ->
                    Text("ЭПИЗОДЫ: ${show.name}", color = Color(0xFF83CFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    if (seriesEpisodes.isEmpty()) Text("Подходящие неиспользованные эпизоды не найдены. Попробуй другую тему или сериал.", color = Color(0xFFA9BCD4), fontSize = 11.sp)
                    seriesEpisodes.take(30).forEach { episode ->
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("С${episode.season} • Э${episode.number}: ${episode.name}", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text("Дата: ${episode.premiered ?: "не указана"} • ID эпизода: ${episode.id}", color = Color(0xFF8EB5D9), fontSize = 10.sp)
                            episode.summary?.takeIf { it.isNotBlank() }?.let { Text(it.take(240), color = Color(0xFFA9BCD4), fontSize = 10.sp) }
                            OutlinedButton(onClick = {
                                selectedEpisode = episode
                                episodeCopies = emptyList()
                                episodeRightsConfirmed = false
                                status = "Выбран эпизод С${episode.season} Э${episode.number}. Найди разрешённую видеокопию, проверь лицензию и создай ролик."
                            }, modifier = Modifier.fillMaxWidth()) { Text(if (selectedEpisode?.id == episode.id) "ЭПИЗОД ВЫБРАН" else "ВЫБРАТЬ ЭПИЗОД") }
                        }
                        HorizontalDivider(color = Color(0xFF263A55))
                    }
                    selectedEpisode?.let { episode ->
                        Text("ВЫБРАНО: С${episode.season} Э${episode.number} — ${episode.name}", color = Color(0xFF72D6A0), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                busy = true
                                episodeCopies = emptyList()
                                episodeRightsConfirmed = false
                                status = "Ищу видеокопии эпизода с разрешающими лицензиями…"
                                scope.launch {
                                    try {
                                        episodeCopies = onSearchEpisodeCopies(episode)
                                        status = "Найдено копий эпизода по метаданным: ${episodeCopies.size}. Проверь каждую страницу источника."
                                    } catch (error: Exception) {
                                        status = "Поиск копий эпизода не удался: ${error.message ?: "ошибка"}"
                                    } finally { busy = false }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("НАЙТИ РАЗРЕШЁННЫЕ ВИДЕОКОПИИ ЭПИЗОДА") }
                        episodeCopies.forEach { copy ->
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(copy.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text("Лицензия: ${copy.licenseUrl.substringAfterLast('/')}", color = Color(0xFF8EB5D9), fontSize = 10.sp)
                                Text("Источник: Internet Archive. Метаданные и лицензия указаны загрузившим пользователем и требуют ручной проверки.", color = Color(0xFFFFC27A), fontSize = 10.sp)
                                TextButton(onClick = { onOpenFilmSourcePage(copy.sourcePage) }) { Text("ПРОВЕРИТЬ СТРАНИЦУ И ЛИЦЕНЗИЮ") }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = episodeRightsConfirmed, onCheckedChange = { episodeRightsConfirmed = it }, enabled = !busy)
                                    Text("Я проверил права на скачивание, изменение и использование этого эпизода.", color = Color(0xFFA9BCD4), fontSize = 10.sp)
                                }
                                TextButton(
                                    enabled = !busy && episodeRightsConfirmed,
                                    onClick = {
                                        busy = true
                                        status = "Загружаю разрешённую копию эпизода и подготавливаю ролик…"
                                        scope.launch {
                                            try {
                                                val downloaded = onDownloadFilmCopy(copy)
                                                sourceUriText = downloaded.toString()
                                                val info = onReadVideoInfo(downloaded)
                                                sourceInfo = info
                                                require(info.durationMs >= 5_000L) { "Видео эпизода слишком короткое" }
                                                val cues = if (selectedModelReady) {
                                                    status = "Распознаю речь в эпизоде локально…"
                                                    try {
                                                        onGenerateSubtitles(downloaded, selectedLanguage).also {
                                                            subtitleCues = it
                                                            subtitleUriText = null
                                                        }
                                                    } catch (_: Exception) { emptyList() }
                                                } else emptyList()
                                                status = "Выбираю выразительные сцены эпизода…"
                                                val scenes = onAnalyzeScenes(downloaded, info.durationMs, cues)
                                                require(scenes.size >= 2) { "Не удалось найти минимум два подходящих фрагмента эпизода" }
                                                val matchedAd = adAsset?.takeIf {
                                                    scenes.any { scene -> SceneHighlightAnalyzer.isAdRelevant(adDescription, cues, scene.startMs, scene.endMs) }
                                                }
                                                val title = "${show.name} — ${episode.name}"
                                                status = "Монтирую ролик из ${scenes.size} сцен эпизода…"
                                                val saved = onRenderTeaserVideo(downloaded, scenes, matchedAd, cues.takeIf { it.isNotEmpty() }, title)
                                                val qc = onFinalizeExport(downloaded, title, saved, scenes.first().startMs, 60_000L)
                                                recentJobs = onRecentJobs()
                                                onMarkEpisodeUsed(episode)
                                                usedEpisodeCount = onUsedEpisodeCount()
                                                selectedEpisode = null
                                                episodeCopies = emptyList()
                                                episodeRightsConfirmed = false
                                                status = "ГОТОВО! Ролик по эпизоду «${episode.name}» сохранён. $qc"
                                            } catch (error: Exception) {
                                                status = "Не удалось создать ролик по эпизоду: ${error.message ?: "ошибка"}. Эпизод не отмечен использованным."
                                            } finally { busy = false }
                                        }
                                    }
                                ) { Text("СКАЧАТЬ И СОЗДАТЬ РОЛИК ИЗ ЭПИЗОДА") }
                            }
                            HorizontalDivider(color = Color(0xFF263A55))
                        }
                    }
                    Text("Каталог показывает описания эпизодов, но не сами видеофайлы и не разрешение на их использование. Совпадение названия в архиве не доказывает, что найден именно этот эпизод.", color = Color(0xFFFFC27A), fontSize = 10.sp)
                }
                Text("Поиск видеокопий пока работает через Internet Archive. Автозагрузка допускается только для CC0, Public Domain Mark, CC BY и CC BY-SA; лицензия в архиве указана загрузившим пользователем и требует проверки на странице источника. NC/ND и неизвестные лицензии не загружаются.", color = Color(0xFF7F94AE), fontSize = 10.sp)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF14243B)), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("ИСТОРИЯ ПРОИЗВОДСТВА", color = Color(0xFF83CFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { recentJobs = onRecentJobs() }) { Text("ОБНОВИТЬ") }
                }
                if (recentJobs.isEmpty()) {
                    Text("Готовые ролики и обложки появятся здесь после успешного экспорта и проверки MP4.", color = Color(0xFF91A7C2), fontSize = 11.sp)
                } else {
                    recentJobs.take(5).forEach { job ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(job.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text("Длительность: ${job.durationMs / 1000} сек. • ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(job.createdAt))}", color = Color(0xFF91A7C2), fontSize = 10.sp)
                            Text("Видео и обложка сохранены в галерее телефона.", color = Color(0xFF72D6A0), fontSize = 10.sp)
                        }
                        HorizontalDivider(color = Color(0xFF263A55))
                    }
                }
            }
        }
        Text("МАТЕРИАЛЫ", color = Color(0xFF83CFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        SelectionCard("Исходное видео", if (sourceVideo == null) "Выбрать видео из телефона" else "Видео выбрано", sourceVideo != null) {
            sourcePicker.launch(arrayOf("video/*"))
        }
        if (sourceVideo != null) {
            Text(
                sourceInfo?.details ?: "Читаю характеристики видео…",
                color = Color(0xFF9DB8D4),
                fontSize = 11.sp
            )
            Text("ОТРЕЗОК ДЛЯ ЭКСПОРТА (СЕКУНДЫ)", color = Color(0xFF83CFFF), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = trimStartSeconds,
                    onValueChange = { value -> if (value.all { it.isDigit() }) trimStartSeconds = value },
                    label = { Text("Начало") }, modifier = Modifier.weight(1f), singleLine = true
                )
                OutlinedTextField(
                    value = trimEndSeconds,
                    onValueChange = { value -> if (value.all { it.isDigit() }) trimEndSeconds = value },
                    label = { Text("Конец (пусто = до конца)") }, modifier = Modifier.weight(1f), singleLine = true
                )
            }
        }
        SelectionCard("Моя реклама", if (adAsset == null) "Выбрать рекламное видео или изображение" else "Реклама сохранена по умолчанию", adAsset != null) {
            adPicker.launch(arrayOf("video/*", "image/*"))
        }
        if (adAsset != null) {
            OutlinedTextField(
                value = adDescription,
                onValueChange = { adDescription = it; OwnerAdLibrary.save(appContext, adAsset, it) },
                label = { Text("Что рекламирует этот материал?") },
                placeholder = { Text("Например: кофе, доставка еды, автосервис") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2
            )
            Text("JARVIS сравнит описание рекламы с распознанной речью в каждом фрагменте и вставит рекламу только при смысловом совпадении.", color = Color(0xFF849BB7), fontSize = 10.sp)
        }
        SelectionCard("Субтитры SRT", if (subtitleCues.isEmpty()) "Выбрать файл .srt для встраивания" else "Загружено строк: ${subtitleCues.size}", subtitleCues.isNotEmpty()) {
            subtitlePicker.launch(arrayOf("text/*", "application/x-subrip", "application/octet-stream"))
        }
        Text("ЯЗЫК РАСПОЗНАВАНИЯ", color = Color(0xFF83CFFF), fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Box {
            OutlinedButton(onClick = { languageMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                Text(selectedLanguageLabel, modifier = Modifier.weight(1f))
                Text("⌄")
            }
            DropdownMenu(expanded = languageMenuExpanded, onDismissRequest = { languageMenuExpanded = false }) {
                languageOptions.forEach { option ->
                    DropdownMenuItem(text = { Text(option.first) }, onClick = {
                        selectedLanguage = option.second
                        languageMenuExpanded = false
                    })
                }
            }
        }
        Button(
            onClick = {
                if (!selectedModelReady) {
                    busy = true
                    status = if (selectedLanguage == "ru") "Скачиваю русскую модель (~26 МБ)…" else "Скачиваю мультиязычную Whisper Tiny (~100 МБ)…"
                    scope.launch {
                        status = try {
                            if (selectedLanguage == "ru") {
                                onDownloadRussianModel()
                                russianModelReady = onIsRussianModelReady()
                            } else {
                                onDownloadMultilingualModel()
                                multilingualModelReady = onIsMultilingualModelReady()
                            }
                            "AI-модель установлена. Распознавание выбранного языка теперь работает офлайн."
                        } catch (error: Exception) {
                            "Не удалось загрузить AI-модель: ${error.message ?: "ошибка"}"
                        }
                        busy = false
                    }
                } else {
                    val selected = sourceVideo
                    if (selected == null) status = "Сначала выбери исходное видео"
                    else if (!busy) {
                        busy = true
                        status = "Распознаю речь (${selectedLanguageLabel}) локально на телефоне…"
                        scope.launch {
                            status = try {
                                subtitleCues = onGenerateSubtitles(selected, selectedLanguage)
                                subtitleUriText = null
                                "Готово: создано ${subtitleCues.size} фрагментов субтитров (${selectedLanguageLabel})."
                            } catch (error: Exception) {
                                "Ошибка локального распознавания: ${error.message ?: "ошибка"}"
                            }
                            busy = false
                        }
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF245B82))
        ) {
            Text(if (!selectedModelReady) {
                if (selectedLanguage == "ru") "СКАЧАТЬ РУССКУЮ AI-МОДЕЛЬ (~26 МБ)" else "СКАЧАТЬ WHISPER MULTI (~100 МБ)"
            } else "СОЗДАТЬ СУБТИТРЫ ЛОКАЛЬНО")
        }
        Text("ПРОИЗВОДСТВЕННЫЙ КОНВЕЙЕР", color = Color(0xFF83CFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        WorkflowRow("1", "Анализ и поиск интересных сцен", "Локальная оценка изменений и детализации кадров")
        WorkflowRow("2", "Нарезка и субтитры", "SRT + локальное распознавание нескольких языков")
        WorkflowRow("3", "Рекламная вставка и монтаж", "Подбор по описанию рекламы и тексту сцены")
        WorkflowRow("4", "Экспорт в галерею", "Обрезка по времени + вертикальный формат 9:16")
        Button(
            onClick = {
                val selected = sourceVideo
                val startSeconds = trimStartSeconds.toLongOrNull()
                val endSeconds = trimEndSeconds.takeIf { it.isNotBlank() }?.toLongOrNull()
                val startMs = (startSeconds ?: -1L) * 1000L
                val endMs = endSeconds?.times(1000L)
                val knownDuration = sourceInfo?.durationMs ?: 0L
                if (selected == null) status = "Сначала выбери исходное видео"
                else if (startSeconds == null || startSeconds < 0L) status = "Укажи корректное время начала"
                else if (endSeconds != null && endSeconds <= startSeconds) status = "Время конца должно быть больше времени начала"
                else if (knownDuration > 0L && (startMs >= knownDuration || (endMs != null && endMs > knownDuration))) status = "Отрезок выходит за длительность исходного видео"
                else if (!busy) {
                    busy = true
                    status = "Создаю вертикальный MP4 9:16 на телефоне… Не закрывай приложение."
                    scope.launch {
                        status = try {
                            val saved = onRenderVideo(selected, startMs, endMs, adAsset, subtitleCues.takeIf { it.isNotEmpty() })
                            val title = selectedEpisode?.name ?: selectedFilm?.title ?: "Мой ролик"
                            val qc = onFinalizeExport(selected, title, saved, startMs, null)
                            recentJobs = onRecentJobs()
                            "Готово: $saved сохранён в Movies/JARVIS Content Farm. $qc".also {
                                if (selectedFilm != null) { onMarkFilmUsed(selectedFilm!!); usedFilmCount = onUsedFilmCount(); selectedFilm = null }
                                if (selectedEpisode != null) { onMarkEpisodeUsed(selectedEpisode!!); usedEpisodeCount = onUsedEpisodeCount(); selectedEpisode = null }
                            }
                        } catch (error: Exception) {
                            "Ошибка обработки: ${error.message ?: "неизвестная ошибка"}"
                        }
                        busy = false
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.PhotoLibrary, null)
            Text(if (busy) "ОБРАБОТКА ВИДЕО…" else "СОЗДАТЬ ТЕСТОВЫЙ MP4", Modifier.padding(start = 8.dp))
        }
        Button(
            onClick = {
                val selected = sourceVideo
                val durationMs = sourceInfo?.durationMs ?: 0L
                if (selected == null) status = "Сначала выбери исходное видео"
                else if (durationMs < 5_000L) status = "Для автоматической нарезки нужно видео минимум 5 секунд"
                else if (!busy) {
                    busy = true
                    scope.launch {
                        val results = mutableListOf<String>()
                        try {
                            status = "Анализирую кадры и ищу самые выразительные моменты…"
                            val highlights = onAnalyzeScenes(selected, durationMs, subtitleCues)
                            if (highlights.isEmpty()) error("Не удалось найти подходящие сцены")
                            // Manual processing exports candidate highlight windows individually.
                            val productionScenes = highlights
                            for ((index, scene) in productionScenes.withIndex()) {
                                val matchedAd = adAsset?.takeIf {
                                    SceneHighlightAnalyzer.isAdRelevant(adDescription, subtitleCues, scene.startMs, scene.endMs)
                                }
                                status = "Создаю лучший фрагмент ${index + 1}/${productionScenes.size}…"
                                val rendered = onRenderVideo(selected, scene.startMs, scene.endMs, matchedAd, subtitleCues.takeIf { it.isNotEmpty() })
                                val title = selectedEpisode?.name ?: selectedFilm?.title ?: "Автоматический ролик ${index + 1}"
                                onFinalizeExport(selected, title, rendered, scene.startMs, null)
                                recentJobs = onRecentJobs()
                                results += rendered
                            }
                            val adCount = productionScenes.count { scene -> adAsset != null && SceneHighlightAnalyzer.isAdRelevant(adDescription, subtitleCues, scene.startMs, scene.endMs) }
                            if (results.isNotEmpty() && selectedFilm != null) { onMarkFilmUsed(selectedFilm!!); usedFilmCount = onUsedFilmCount(); selectedFilm = null }
                            status = "Готово! Создано ${results.size} автоматически отобранных роликов. Реклама совпала с ${adCount} сценами из ${productionScenes.size}. Сохранено в Movies/JARVIS Content Farm."
                        } catch (error: Exception) {
                            status = "Пакетная нарезка остановлена после ${results.size} роликов: ${error.message ?: "ошибка"}"
                        } finally {
                            busy = false
                        }
                    }
                }
            },
            enabled = !busy && sourceVideo != null,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF246A55))
        ) {
            Text(if (busy) "СОЗДАНИЕ ПАКЕТА…" else if (selectedFilm != null) "СОЗДАТЬ 1 РОЛИК ИЗ ВЫБРАННОГО ФИЛЬМА" else "АВТОМАТИЧЕСКИ СОЗДАТЬ 5 РОЛИКОВ")
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(status, color = Color(0xFFB8CBE2), fontSize = 12.sp)
        Text(
            "Сцены отбираются локальным анализом изменений и детализации кадров; это первый визуальный алгоритм, не полноценная нейросеть понимания сюжета. Реклама добавляется в конец только при совпадении описания с текстом субтитров. Русская модель ~26 МБ; мультиязычная Whisper Tiny ~100 МБ поддерживает русский, таджикский, английский, украинский и многие другие языки. После загрузки модели распознавание работает офлайн.",
            color = Color(0xFF7F94AE), fontSize = 11.sp
        )
    }
}

@Composable
private fun SelectionCard(title: String, description: String, selected: Boolean, onClick: () -> Unit) {
    ElevatedCard(onClick = onClick, colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C2E)), shape = RoundedCornerShape(17.dp)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (selected) Icons.Default.CheckCircle else Icons.Default.Add, null,
                tint = if (selected) Color(0xFF6DDBA5) else Color(0xFF70C6FF), modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(description, color = Color(0xFF91A7C2), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun WorkflowRow(number: String, title: String, detail: String) {
    Row(Modifier.fillMaxWidth().background(Color(0xFF111C2E), RoundedCornerShape(14.dp)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).background(Color(0xFF18395A), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Text(number, color = Color(0xFF8BD0FF), fontWeight = FontWeight.Bold)
        }
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = Color(0xFF849BB7), fontSize = 10.sp)
        }
    }
}
