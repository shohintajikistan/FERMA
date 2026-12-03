package com.shohin.ferma

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

object LocalRussianAsr {
    private const val MODEL_DIR = "sherpa-small-ru"
    private const val WHISPER_MODEL_DIR = "sherpa-whisper-tiny-multilingual"
    private const val WHISPER_BASE_URL = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/resolve/main"
    private const val MODEL_BASE_URL = "https://huggingface.co/alphacep/vosk-model-small-ru/resolve/main"
    private const val TARGET_SAMPLE_RATE = 16_000
    private const val CHUNK_SECONDS = 25

    private data class ModelFile(val name: String, val remotePath: String)

    private val modelFiles = listOf(
        ModelFile("encoder.int8.onnx", "am/encoder.int8.onnx"),
        ModelFile("decoder.onnx", "am/decoder.onnx"),
        ModelFile("joiner.int8.onnx", "am/joiner.int8.onnx"),
        ModelFile("tokens.txt", "lang/tokens.txt")
    )

    private val whisperFiles = listOf(
        ModelFile("tiny-encoder.int8.onnx", "tiny-encoder.int8.onnx"),
        ModelFile("tiny-decoder.int8.onnx", "tiny-decoder.int8.onnx"),
        ModelFile("tiny-tokens.txt", "tiny-tokens.txt")
    )

    fun modelDirectory(context: Context): File =
        File(context.filesDir, "models/$MODEL_DIR")

    fun isModelReady(context: Context): Boolean {
        val directory = modelDirectory(context)
        return modelFiles.all { File(directory, it.name).let { file -> file.exists() && file.length() > 0L } }
    }

    suspend fun downloadModel(context: Context) = withContext(Dispatchers.IO) {
        downloadFiles(modelDirectory(context), MODEL_BASE_URL, modelFiles)
    }

    private fun whisperDirectory(context: Context): File = File(context.filesDir, "models/$WHISPER_MODEL_DIR")

    fun isMultilingualModelReady(context: Context): Boolean {
        val directory = whisperDirectory(context)
        return whisperFiles.all { File(directory, it.name).let { file -> file.exists() && file.length() > 0L } }
    }

    suspend fun downloadMultilingualModel(context: Context) = withContext(Dispatchers.IO) {
        downloadFiles(whisperDirectory(context), WHISPER_BASE_URL, whisperFiles)
    }

    private fun downloadFiles(directory: File, baseUrl: String, files: List<ModelFile>) {
        if (!directory.exists() && !directory.mkdirs()) error("Не удалось создать папку локальной модели")
        for (modelFile in files) {
            val destination = File(directory, modelFile.name)
            if (destination.exists() && destination.length() > 0L) continue
            val temporary = File(directory, modelFile.name + ".download")
            val connection = (URL("$baseUrl/${modelFile.remotePath}").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 180_000
                instanceFollowRedirects = true
            }
            try {
                connection.connect()
                if (connection.responseCode !in 200..299) error("Загрузка ${modelFile.name}: HTTP ${connection.responseCode}")
                connection.inputStream.use { input -> temporary.outputStream().buffered().use { output -> input.copyTo(output) } }
                if (!temporary.exists() || temporary.length() == 0L) error("Файл модели ${modelFile.name} пустой")
                if (destination.exists()) destination.delete()
                if (!temporary.renameTo(destination)) { temporary.copyTo(destination, overwrite = true); temporary.delete() }
            } catch (error: Exception) {
                temporary.delete()
                throw error
            } finally { connection.disconnect() }
        }
    }

    suspend fun transcribeVideo(context: Context, source: Uri, language: String = "ru"): List<SubtitleCue> = withContext(Dispatchers.IO) {
        val useWhisper = language != "ru"
        val directory = if (useWhisper) whisperDirectory(context) else modelDirectory(context)
        check(if (useWhisper) isMultilingualModelReady(context) else isModelReady(context)) {
            if (useWhisper) "Сначала скачай мультиязычную AI-модель" else "Сначала скачай локальную русскую AI-модель"
        }
        val modelConfig = if (useWhisper) {
            OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = File(directory, "tiny-encoder.int8.onnx").absolutePath,
                    decoder = File(directory, "tiny-decoder.int8.onnx").absolutePath,
                    language = if (language == "auto") "" else language,
                    task = "transcribe",
                    enableTokenTimestamps = true
                ),
                tokens = File(directory, "tiny-tokens.txt").absolutePath,
                numThreads = 2,
                debug = false,
                modelType = "whisper"
            )
        } else {
            OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = File(directory, "encoder.int8.onnx").absolutePath,
                    decoder = File(directory, "decoder.onnx").absolutePath,
                    joiner = File(directory, "joiner.int8.onnx").absolutePath
                ),
                tokens = File(directory, "tokens.txt").absolutePath,
                numThreads = 2,
                debug = false,
                modelType = "transducer"
            )
        }
        val recognizer = OfflineRecognizer(
            config = OfflineRecognizerConfig(modelConfig = modelConfig)
        )
        val cues = mutableListOf<SubtitleCue>()
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var decoderStarted = false
        try {
            extractor.setDataSource(context, source, null)
            val audioTrack = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("В исходном видео не найдена звуковая дорожка")
            extractor.selectTrack(audioTrack)
            val inputFormat = extractor.getTrackFormat(audioTrack)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: error("Не удалось определить формат аудио")
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()
            decoderStarted = true

            var sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) else TARGET_SAMPLE_RATE
            var channelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var resampleAccumulator = 0
            val chunkBuffer = FloatArray(TARGET_SAMPLE_RATE * CHUNK_SECONDS)
            var chunkSize = 0
            var processedSamples = 0L
            val bufferInfo = MediaCodec.BufferInfo()
            var inputFinished = false
            var outputFinished = false

            fun decodeChunk() {
                if (chunkSize == 0) return
                val samples = chunkBuffer.copyOf(chunkSize)
                val stream = recognizer.createStream()
                try {
                    if (useWhisper && language == "auto") stream.setOption("language_candidates", "ru,en,tg,uk")
                    stream.acceptWaveform(samples, TARGET_SAMPLE_RATE)
                    recognizer.decode(stream)
                    val result = recognizer.getResult(stream)
                    cues += resultToCues(
                        result.tokens,
                        result.timestamps,
                        result.text,
                        processedSamples.toDouble() / TARGET_SAMPLE_RATE,
                        chunkSize.toDouble() / TARGET_SAMPLE_RATE
                    )
                } finally {
                    stream.release()
                }
                processedSamples += chunkSize
                chunkSize = 0
            }

            while (!outputFinished) {
                if (!inputFinished) {
                    val inputIndex = decoder.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex)
                            ?: error("Не удалось получить аудиобуфер")
                        inputBuffer.clear()
                        val size = extractor.readSampleData(inputBuffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(
                                inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputFinished = true
                        } else {
                            decoder.queueInputBuffer(
                                inputIndex, 0, size, extractor.sampleTime, 0
                            )
                            extractor.advance()
                        }
                    }
                }

                val outputIndex = decoder.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outputIndex >= 0 -> {
                        val outputBuffer = decoder.getOutputBuffer(outputIndex)
                        if (outputBuffer != null && bufferInfo.size > 0) {
                            val pcm = outputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).apply {
                                position(bufferInfo.offset)
                                limit(bufferInfo.offset + bufferInfo.size)
                            }.slice().order(ByteOrder.LITTLE_ENDIAN)
                            val bytesPerSample = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                            val frameCount = pcm.remaining() / (bytesPerSample * channelCount)
                            if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                val values = pcm.asFloatBuffer()
                                for (frame in 0 until frameCount) {
                                    var sum = 0f
                                    repeat(channelCount) { channel -> sum += values.get(frame * channelCount + channel) }
                                    resampleAccumulator += TARGET_SAMPLE_RATE
                                    while (resampleAccumulator >= sampleRate) {
                                        resampleAccumulator -= sampleRate
                                        chunkBuffer[chunkSize++] = (sum / channelCount).coerceIn(-1f, 1f)
                                        if (chunkSize == chunkBuffer.size) decodeChunk()
                                    }
                                }
                            } else {
                                val values = pcm.asShortBuffer()
                                for (frame in 0 until frameCount) {
                                    var sum = 0
                                    repeat(channelCount) { channel -> sum += values.get(frame * channelCount + channel).toInt() }
                                    val mono = (sum.toFloat() / channelCount / 32768f).coerceIn(-1f, 1f)
                                    resampleAccumulator += TARGET_SAMPLE_RATE
                                    while (resampleAccumulator >= sampleRate) {
                                        resampleAccumulator -= sampleRate
                                        chunkBuffer[chunkSize++] = mono
                                        if (chunkSize == chunkBuffer.size) decodeChunk()
                                    }
                                }
                            }
                        }
                        decoder.releaseOutputBuffer(outputIndex, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputFinished = true
                        }
                    }
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = decoder.outputFormat
                        if (outputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                }
            }
            decodeChunk()
            check(cues.isNotEmpty()) { "Речь не распознана. Попробуй другое видео или проверь громкость звука." }
            cues
        } finally {
            try {
                if (decoderStarted) decoder?.stop()
            } catch (_: Exception) {
            }
            decoder?.release()
            extractor.release()
            recognizer.release()
        }
    }

    private data class TimedWord(val timeSeconds: Double, val text: String)

    private fun resultToCues(
        tokens: Array<String>,
        timestamps: FloatArray,
        fullText: String,
        offsetSeconds: Double,
        chunkDurationSeconds: Double
    ): List<SubtitleCue> {
        val words = mutableListOf<TimedWord>()
        var currentWord = StringBuilder()
        var currentWordTime = 0.0
        if (tokens.isNotEmpty() && timestamps.isNotEmpty()) {
            for (index in tokens.indices) {
                val token = tokens[index]
                val tokenTime = timestamps.getOrNull(index)?.toDouble()?.coerceAtLeast(0.0) ?: 0.0
                val beginsWord = token.startsWith("▁") || token.startsWith(" ")
                if (beginsWord && currentWord.isNotEmpty()) {
                    words += TimedWord(currentWordTime, currentWord.toString())
                    currentWord = StringBuilder()
                }
                val piece = token.removePrefix("▁").trimStart()
                if (piece.isNotEmpty()) {
                    if (currentWord.isEmpty()) currentWordTime = tokenTime
                    currentWord.append(piece)
                }
            }
            if (currentWord.isNotEmpty()) words += TimedWord(currentWordTime, currentWord.toString())
        }

        if (words.isEmpty()) {
            val plainWords = fullText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            if (plainWords.isEmpty()) return emptyList()
            val groups = plainWords.chunked(7)
            return groups.mapIndexed { index, group ->
                val start = chunkDurationSeconds * index / groups.size
                val end = min(chunkDurationSeconds, chunkDurationSeconds * (index + 1) / groups.size)
                SubtitleCue(
                    ((offsetSeconds + start) * 1000).toLong(),
                    ((offsetSeconds + max(start + 0.35, end)) * 1000).toLong(),
                    group.joinToString(" ")
                )
            }
        }

        val result = mutableListOf<SubtitleCue>()
        var group = mutableListOf<TimedWord>()
        fun flushGroup() {
            if (group.isEmpty()) return
            val start = group.first().timeSeconds.coerceIn(0.0, chunkDurationSeconds)
            val last = group.last().timeSeconds.coerceIn(start, chunkDurationSeconds)
            val end = min(chunkDurationSeconds, max(start + 0.35, last + 0.55))
            result += SubtitleCue(
                ((offsetSeconds + start) * 1000).toLong(),
                ((offsetSeconds + end) * 1000).toLong(),
                group.joinToString(" ") { it.text }
            )
            group = mutableListOf()
        }
        for (word in words) {
            if (group.isNotEmpty() &&
                (group.size >= 7 || word.timeSeconds - group.first().timeSeconds >= 3.2)
            ) flushGroup()
            group += word
        }
        flushGroup()
        return result
    }
}
