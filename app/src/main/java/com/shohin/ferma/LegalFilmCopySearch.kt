package com.shohin.ferma

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URI
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Searches Internet Archive for feature/short-film video items.
 * Only clearly identified CC0, Public Domain Mark, CC BY and CC BY-SA
 * licenses are eligible for download. All other or missing rights are rejected.
 *
 * Internet Archive metadata is uploader-supplied; the app still displays the
 * source page and license for a human rights check before downloading.
 */
data class LicensedFilmCopy(
    val identifier: String,
    val title: String,
    val year: Int?,
    val licenseUrl: String,
    val rights: String,
    val sourcePage: String
)

object LegalFilmCopySearch {
    private const val USER_AGENT = "JARVISContentFarm/0.3 (personal Android app)"

    suspend fun search(title: String, fromYear: Int = 1980, toYear: Int = 2026): List<LicensedFilmCopy> =
        withContext(Dispatchers.IO) {
            require(title.trim().length >= 2) { "Введи хотя бы 2 буквы названия" }
            val escaped = title.trim().replace("\\", "\\\\").replace("\"", "\\\"")
            val query = "mediatype:movies AND year:[$fromYear TO $toYear] AND title:(\"$escaped\")"
            val url = "https://archive.org/advancedsearch.php?q=${enc(query)}" +
                "&fl[]=identifier&fl[]=title&fl[]=year&fl[]=licenseurl&fl[]=rights&rows=30&page=1&output=json"
            val root = getJson(url)
            val docs = root.getJSONObject("response").getJSONArray("docs")
            buildList {
                for (i in 0 until docs.length()) {
                    val doc = docs.getJSONObject(i)
                    val license = doc.optString("licenseurl").trim()
                    if (!isReusableLicense(license)) continue
                    val id = doc.optString("identifier")
                    if (id.isBlank()) continue
                    val year = doc.optString("year").toIntOrNull()
                    if (year != null && year !in fromYear..toYear) continue
                    add(
                        LicensedFilmCopy(
                            identifier = id,
                            title = doc.optString("title", id),
                            year = year,
                            licenseUrl = license,
                            rights = doc.optString("rights"),
                            sourcePage = "https://archive.org/details/$id"
                        )
                    )
                }
            }
        }

    fun isReusableLicense(value: String): Boolean {
        val parsed = runCatching { URI(value.trim()) }.getOrNull() ?: return false
        if (!parsed.scheme.equals("https", ignoreCase = true)) return false
        if (!parsed.host.equals("creativecommons.org", ignoreCase = true)) return false
        if (parsed.port != -1 && parsed.port != 443) return false
        val path = parsed.path.trimEnd('/').lowercase()
        return path == "/publicdomain/mark/1.0" ||
            path == "/publicdomain/zero/1.0" ||
            Regex("^/licenses/by(/[0-9.]+)?$").matches(path) ||
            Regex("^/licenses/by-sa(/[0-9.]+)?$").matches(path)
    }

    suspend fun download(context: Context, copy: LicensedFilmCopy): Uri =
        withContext(Dispatchers.IO) {
            require(isReusableLicense(copy.licenseUrl)) { "Лицензия не входит в список разрешённых для переработки" }
            val metadata = getJson("https://archive.org/metadata/${encPath(copy.identifier)}")
            val metadataBlock = metadata.optJSONObject("metadata") ?: error("Нет метаданных источника")
            val currentLicense = metadataBlock.optString("licenseurl")
            require(isReusableLicense(currentLicense)) { "В метаданных файла не подтверждена подходящая лицензия" }

            val files = metadata.optJSONArray("files") ?: error("Источник не содержит списка файлов")
            val videoFiles = mutableListOf<Pair<JSONObject, Long>>()
            for (i in 0 until files.length()) {
                val item = files.getJSONObject(i)
                val name = item.optString("name")
                val format = item.optString("format").lowercase()
                val isVideo = name.endsWith(".mp4", true) ||
                    name.endsWith(".webm", true) ||
                    format.contains("mpeg4") || format.contains("matroska")
                val size = item.optString("size").toLongOrNull() ?: 0L
                if (isVideo && size > 0L && !name.endsWith("_thumb.jpg", true)) {
                    videoFiles += item to size
                }
            }
            val chosen = videoFiles
                .filter { it.first.optString("name").endsWith(".mp4", true) }
                .maxByOrNull { it.second }
                ?: videoFiles.maxByOrNull { it.second }
                ?: error("Не найден подходящий MP4/WebM-файл")
            val fileName = chosen.first.getString("name")
            val server = metadata.optString("d1")
            val directory = metadata.optString("dir")
            val downloadUrl = if (server.isNotBlank() && directory.isNotBlank()) {
                "https://$server$directory/${encodePathSegment(fileName)}"
            } else {
                "https://archive.org/download/${encPath(copy.identifier)}/${encodePathSegment(fileName)}"
            }

            val folder = File(context.filesDir, "licensed_films").apply { mkdirs() }
            val safeName = fileName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
            val destination = File(folder, "${copy.identifier}_$safeName")
            val connection = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                if (connection.responseCode !in 200..299) error("Источник вернул HTTP ${connection.responseCode}")
                connection.inputStream.use { input ->
                    destination.outputStream().buffered().use { output -> input.copyTo(output) }
                }
            } catch (error: Exception) {
                destination.delete()
                throw error
            } finally {
                connection.disconnect()
            }
            Uri.fromFile(destination)
        }

    private fun getJson(address: String): JSONObject {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            if (connection.responseCode !in 200..299) error("Архив ответил HTTP ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        } finally {
            connection.disconnect()
        }
    }

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
    private fun encPath(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    private fun encodePathSegment(value: String) = value.split("/").joinToString("/") { encPath(it) }
}
