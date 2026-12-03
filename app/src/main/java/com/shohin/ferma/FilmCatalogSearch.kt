package com.shohin.ferma

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class FilmCandidate(
    val id: String,
    val title: String,
    val year: Int,
    val description: String
)

/**
 * Film metadata discovery via Wikidata's public SPARQL endpoint.
 * This finds catalog entries only; it does not locate or download movie footage.
 */
object FilmCatalogSearch {
    suspend fun search(query: String, fromYear: Int = 1980, toYear: Int = 2026): List<FilmCandidate> =
        withContext(Dispatchers.IO) {
            require(query.trim().length >= 2) { "Введи хотя бы 2 буквы названия фильма" }
            require(fromYear in 1888..2026 && toYear in fromYear..2026) { "Проверь диапазон годов" }
            val safeQuery = query.trim().replace("\\", "\\\\").replace("\"", "\\\"")
            val sparql = """
                SELECT ?film ?filmLabel ?date WHERE {
                  ?film wdt:P31/wdt:P279* wd:Q11424;
                        wdt:P577 ?date.
                  ?film rdfs:label ?filmLabel.
                  FILTER(LANG(?filmLabel) = "ru" || LANG(?filmLabel) = "en")
                  FILTER(CONTAINS(LCASE(STR(?filmLabel)), LCASE("$safeQuery")))
                  FILTER(YEAR(?date) >= $fromYear && YEAR(?date) <= $toYear)
                }
                ORDER BY DESC(?date)
                LIMIT 30
            """.trimIndent()
            val encoded = URLEncoder.encode(sparql, "UTF-8")
            val connection = (URL("https://query.wikidata.org/sparql?query=$encoded&format=json").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 25_000
                setRequestProperty("Accept", "application/sparql-results+json")
                setRequestProperty("User-Agent", "JARVISContentFarm/0.2 (Android personal app)")
            }
            try {
                if (connection.responseCode !in 200..299) error("Каталог фильмов ответил HTTP ${connection.responseCode}")
                val root = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                val bindings = root.getJSONObject("results").getJSONArray("bindings")
                val results = mutableListOf<FilmCandidate>()
                val seen = mutableSetOf<String>()
                for (i in 0 until bindings.length()) {
                    val row = bindings.getJSONObject(i)
                    val uri = row.getJSONObject("film").getString("value")
                    val id = uri.substringAfterLast('/')
                    if (!seen.add(id)) continue
                    val title = row.getJSONObject("filmLabel").getString("value")
                    val date = row.getJSONObject("date").getString("value")
                    val year = date.take(4).toIntOrNull() ?: continue
                    results += FilmCandidate(id, title, year, "Wikidata: $id")
                }
                results
            } finally {
                connection.disconnect()
            }
        }
}

/**
 * Permanent local ledger. Once a film has produced a clip, its Wikidata ID
 * is stored so future production runs can skip that film after app restarts.
 */
object FilmUsageLedger {
    private const val PREFS = "jarvis_film_usage_v1"
    private const val KEY_USED = "used_film_ids"

    fun isUsed(context: Context, filmId: String): Boolean =
        filmId in prefs(context).getStringSet(KEY_USED, emptySet()).orEmpty()

    fun markUsed(context: Context, filmId: String, title: String, year: Int) {
        val preferences = prefs(context)
        val updated = preferences.getStringSet(KEY_USED, emptySet()).orEmpty().toMutableSet()
        updated += filmId
        preferences.edit()
            .putStringSet(KEY_USED, updated)
            .putString("title_$filmId", title)
            .putInt("year_$filmId", year)
            .apply()
    }

    fun usedCount(context: Context): Int =
        prefs(context).getStringSet(KEY_USED, emptySet()).orEmpty().size

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
