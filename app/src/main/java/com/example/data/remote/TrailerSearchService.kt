package com.example.data.remote

import android.util.Log
import com.example.data.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class TrailerVariant(val badgeLabel: String, val headingIt: String) {
    ITALIAN("ITA", "TRAILER ITALIANO"),
    JAPANESE_SUB_ITA("JAP • SUB ITA", "GIAPPONESE SUB ITA")
}

data class SeriesTrailer(
    val variant: TrailerVariant,
    val videoTitle: String,
    val watchUrl: String,
    val videoId: String?,
    val thumbnailUrl: String?,
    val isDirectVideo: Boolean,
    val note: String
)

data class SeriesTrailerPair(
    val italianTrailer: SeriesTrailer,
    val japaneseSubItaTrailer: SeriesTrailer
)

internal data class YouTubeCandidate(
    val videoId: String,
    val title: String
)

/**
 * Finds two real trailers for any anime, movie, or TV series using keyless public sources:
 * 1) Italian trailer (dubbed / official Italian trailer when available)
 * 2) Japanese trailer with Italian subtitles (Sub ITA upload or official Japanese YouTube PV)
 */
class TrailerSearchService(
    private val clientProvider: () -> OkHttpClient = {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
) {
    private val client: OkHttpClient by lazy(clientProvider)
    private val cache = ConcurrentHashMap<String, SeriesTrailerPair>()

    suspend fun fetchTrailers(
        title: String,
        mediaType: MediaType,
        fallbackThumbnailUrl: String? = null
    ): SeriesTrailerPair = withContext(Dispatchers.IO) {
        val cleanTitle = PosterSearchService.cleanQueryTitle(title)
        if (cleanTitle.isEmpty()) {
            return@withContext buildFallbackPair(title.trim().ifEmpty { "Trailer" }, mediaType, fallbackThumbnailUrl)
        }

        val cacheKey = "${mediaType.name}|${cleanTitle.lowercase()}"
        cache[cacheKey]?.let { return@withContext it }

        val typeWord = when (mediaType) {
            MediaType.ANIME -> "anime"
            MediaType.MOVIE -> "film"
            MediaType.TV_SERIES -> "serie tv"
        }

        val pair = try {
            coroutineScope {
                val itaDeferred = async {
                    searchYouTubeCandidates("$cleanTitle $typeWord trailer italiano ufficiale")
                }
                val japSubDeferred = async {
                    val primary = searchYouTubeCandidates("$cleanTitle trailer sub ita giapponese")
                    if (primary.isNotEmpty()) primary
                    else searchYouTubeCandidates("$cleanTitle trailer sub ita")
                }
                val officialJapIdDeferred = async {
                    fetchOfficialJapaneseTrailerId(cleanTitle, mediaType)
                }

                val itaCandidates = itaDeferred.await()
                val japSubCandidates = japSubDeferred.await()
                val officialJapId = officialJapIdDeferred.await()

                val bestIta = pickBestCandidate(
                    queryTitle = cleanTitle,
                    candidates = itaCandidates,
                    preferItalian = true,
                    excludeVideoId = null
                )

                val bestJapSub = pickBestCandidate(
                    queryTitle = cleanTitle,
                    candidates = japSubCandidates,
                    preferItalian = false,
                    excludeVideoId = bestIta?.videoId
                )

                val italianTrailer = if (bestIta != null) {
                    SeriesTrailer(
                        variant = TrailerVariant.ITALIAN,
                        videoTitle = bestIta.title,
                        watchUrl = youtubeWatchUrl(bestIta.videoId),
                        videoId = bestIta.videoId,
                        thumbnailUrl = youtubeThumbUrl(bestIta.videoId),
                        isDirectVideo = true,
                        note = "Trailer italiano"
                    )
                } else {
                    val q = "$cleanTitle trailer italiano ufficiale"
                    SeriesTrailer(
                        variant = TrailerVariant.ITALIAN,
                        videoTitle = "$cleanTitle — Trailer Italiano",
                        watchUrl = youtubeSearchUrl(q),
                        videoId = null,
                        thumbnailUrl = fallbackThumbnailUrl,
                        isDirectVideo = false,
                        note = "Cerca trailer ITA su YouTube"
                    )
                }

                val japaneseSubItaTrailer = when {
                    bestJapSub != null -> SeriesTrailer(
                        variant = TrailerVariant.JAPANESE_SUB_ITA,
                        videoTitle = bestJapSub.title,
                        watchUrl = youtubeWatchUrl(bestJapSub.videoId),
                        videoId = bestJapSub.videoId,
                        thumbnailUrl = youtubeThumbUrl(bestJapSub.videoId),
                        isDirectVideo = true,
                        note = "Audio giapponese • Sub ITA"
                    )
                    !officialJapId.isNullOrBlank() && officialJapId != bestIta?.videoId -> SeriesTrailer(
                        variant = TrailerVariant.JAPANESE_SUB_ITA,
                        videoTitle = "$cleanTitle — Official Japanese PV",
                        watchUrl = youtubeWatchUrl(officialJapId),
                        videoId = officialJapId,
                        thumbnailUrl = youtubeThumbUrl(officialJapId),
                        isDirectVideo = true,
                        note = "PV giapponese ufficiale (attiva CC ITA)"
                    )
                    else -> {
                        val q = "$cleanTitle trailer giapponese sub ita"
                        SeriesTrailer(
                            variant = TrailerVariant.JAPANESE_SUB_ITA,
                            videoTitle = "$cleanTitle — Trailer Giapponese Sub ITA",
                            watchUrl = youtubeSearchUrl(q),
                            videoId = null,
                            thumbnailUrl = fallbackThumbnailUrl,
                            isDirectVideo = false,
                            note = "Cerca JAP Sub ITA su YouTube"
                        )
                    }
                }

                SeriesTrailerPair(
                    italianTrailer = italianTrailer,
                    japaneseSubItaTrailer = japaneseSubItaTrailer
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Trailer lookup failed for '$cleanTitle': ${e.message}")
            buildFallbackPair(cleanTitle, mediaType, fallbackThumbnailUrl)
        }

        cache[cacheKey] = pair
        pair
    }

    private fun buildFallbackPair(
        title: String,
        mediaType: MediaType,
        fallbackThumb: String?
    ): SeriesTrailerPair {
        val typeHint = if (mediaType == MediaType.ANIME) "anime" else ""
        return SeriesTrailerPair(
            italianTrailer = SeriesTrailer(
                variant = TrailerVariant.ITALIAN,
                videoTitle = "$title — Trailer Italiano",
                watchUrl = youtubeSearchUrl("$title $typeHint trailer italiano".trim()),
                videoId = null,
                thumbnailUrl = fallbackThumb,
                isDirectVideo = false,
                note = "Apri trailer ITA su YouTube"
            ),
            japaneseSubItaTrailer = SeriesTrailer(
                variant = TrailerVariant.JAPANESE_SUB_ITA,
                videoTitle = "$title — Trailer Giapponese Sub ITA",
                watchUrl = youtubeSearchUrl("$title $typeHint trailer sub ita giapponese".trim()),
                videoId = null,
                thumbnailUrl = fallbackThumb,
                isDirectVideo = false,
                note = "Apri JAP Sub ITA su YouTube"
            )
        )
    }

    private fun searchYouTubeCandidates(query: String): List<YouTubeCandidate> {
        val url = "https://www.youtube.com/results".toHttpUrl().newBuilder()
            .addQueryParameter("search_query", query)
            .addQueryParameter("hl", "it")
            .addQueryParameter("gl", "IT")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Accept-Language", "it-IT,it;q=0.9,en;q=0.8")
            .build()

        val html = executeRequest(request) ?: return emptyList()
        return parseYouTubeCandidatesFromHtml(html)
    }

    private fun fetchOfficialJapaneseTrailerId(title: String, mediaType: MediaType): String? {
        if (mediaType == MediaType.TV_SERIES) return null
        val formatFilter = if (mediaType == MediaType.MOVIE) ", format: MOVIE" else ""
        val graphql = """
            query (${"$"}search: String) {
              Page(page: 1, perPage: 4) {
                media(search: ${"$"}search, type: ANIME, isAdult: false$formatFilter) {
                  title { romaji english }
                  trailer { id site }
                }
              }
            }
        """.trimIndent()

        val payload = JSONObject().apply {
            put("query", graphql)
            put("variables", JSONObject().put("search", title))
        }
        val request = Request.Builder()
            .url("https://graphql.anilist.co")
            .header("User-Agent", APP_USER_AGENT)
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val body = executeRequest(request) ?: return null
        val arr = JSONObject(body)
            .optJSONObject("data")
            ?.optJSONObject("Page")
            ?.optJSONArray("media")
            ?: return null

        var bestId: String? = null
        var bestScore = 50
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val trailer = item.optJSONObject("trailer") ?: continue
            val site = trailer.optString("site", "")
            val id = trailer.optString("id", "").trim()
            if (!site.equals("youtube", ignoreCase = true) || id.length != 11) continue
            val tObj = item.optJSONObject("title")
            val candidates = listOfNotNull(
                tObj?.optString("english")?.takeIf { it.isNotBlank() && it != "null" },
                tObj?.optString("romaji")?.takeIf { it.isNotBlank() && it != "null" }
            )
            val score = PosterSearchService.scoreBestMatch(title, candidates)
            if (score > bestScore) {
                bestScore = score
                bestId = id
            }
        }
        return bestId
    }

    private fun executeRequest(request: Request): String? {
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string()
            }
        } catch (e: Exception) {
            Log.d(TAG, "Trailer HTTP request failed (${request.url.host}): ${e.message}")
            null
        }
    }

    companion object {
        private const val TAG = "TrailerSearchService"
        private const val APP_USER_AGENT = "KomaListAndroid/1.0 (https://komalist.app)"
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        // Extracts videoRenderer entries from YouTube's embedded ytInitialData JSON without external parsers.
        private val VIDEO_RENDERER_REGEX = Regex(
            """"videoRenderer":\{"videoId":"([A-Za-z0-9_-]{11})".*?"title":\{"runs":\[\{"text":"((?:\\.|[^"\\]){1,180})""""
        )

        private val NEGATIVE_KEYWORDS = listOf(
            "reaction", "reazione", "recensione", "review", "spiegazione",
            "explained", "ending", "opening", "amv", "ost", "soundtrack",
            "full episode", "episodio completo", "top 10", "gameplay"
        )

        internal fun parseYouTubeCandidatesFromHtml(html: String): List<YouTubeCandidate> {
            val seen = LinkedHashSet<String>()
            val out = mutableListOf<YouTubeCandidate>()
            for (match in VIDEO_RENDERER_REGEX.findAll(html)) {
                val id = match.groupValues[1]
                if (!seen.add(id)) continue
                val rawTitle = unescapeJsonString(match.groupValues[2]).trim()
                if (rawTitle.isNotEmpty()) {
                    out.add(YouTubeCandidate(videoId = id, title = rawTitle))
                }
                if (out.size >= 14) break
            }
            return out
        }

        internal fun pickBestCandidate(
            queryTitle: String,
            candidates: List<YouTubeCandidate>,
            preferItalian: Boolean,
            excludeVideoId: String?
        ): YouTubeCandidate? {
            var best: YouTubeCandidate? = null
            var bestScore = 25 // Minimum threshold so completely unrelated videos are never picked

            for (cand in candidates) {
                if (cand.videoId == excludeVideoId) continue
                val lower = cand.title.lowercase()

                var score = PosterSearchService.scoreBestMatch(queryTitle, listOf(cand.title))
                if ("trailer" in lower || "teaser" in lower || "pv" in lower) score += 25
                if ("ufficiale" in lower || "official" in lower) score += 10

                if (preferItalian) {
                    if ("italiano" in lower || " ita" in lower || "[ita]" in lower || "(ita)" in lower) score += 28
                    if ("doppiato" in lower || "audio ita" in lower) score += 12
                    if ("sub ita" in lower || "sottotitol" in lower) score -= 22
                } else {
                    if ("sub ita" in lower || "sub. ita" in lower || "sottotitol" in lower) score += 35
                    if ("jap" in lower || "giappones" in lower || "pv" in lower || "jp" in lower) score += 14
                    if ("doppiato" in lower) score -= 20
                }

                if (NEGATIVE_KEYWORDS.any { it in lower }) score -= 45

                if (score > bestScore) {
                    bestScore = score
                    best = cand
                }
            }
            return best
        }

        private fun unescapeJsonString(raw: String): String {
            return try {
                JSONObject("{\"t\":\"$raw\"}").getString("t")
            } catch (_: Exception) {
                raw.replace("\\\"", "\"").replace("\\u0026", "&")
            }
        }

        private fun youtubeWatchUrl(videoId: String): String =
            "https://www.youtube.com/watch?v=$videoId"

        private fun youtubeThumbUrl(videoId: String): String =
            "https://img.youtube.com/vi/$videoId/hqdefault.jpg"

        private fun youtubeSearchUrl(query: String): String {
            val encoded = URLEncoder.encode(query, "UTF-8")
            return "https://www.youtube.com/results?search_query=$encoded"
        }
    }
}
