package com.example.data.remote

import android.util.Log
import com.example.data.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ResolvedMediaMeta(
    val posterUrl: String? = null,
    val sceneUrl: String? = null,
    val coverUrl: String? = null,
    val totalEpisodes: Long? = null,
    val genres: List<String> = emptyList(),
    val releaseYear: Long? = null
)

/**
 * Fetches authentic, full-color stills, scenes, and official artwork directly from the actual
 * anime, movie, or TV series using free, keyless public media databases:
 * - Anime: AniList GraphQL (real widescreen scene banners & covers), Jikan/MyAnimeList (trailer frames & covers), Kitsu
 * - TV Series: TVMaze (real show backgrounds, episode stills & official posters), iTunes
 * - Movies: iTunes Search API (verified title match), AniList Anime Movies (real film stills), Wikipedia PageImages
 */
class PosterSearchService(
    private val clientProvider: () -> OkHttpClient = {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }
) {
    private val client: OkHttpClient by lazy(clientProvider)
    private val cache = ConcurrentHashMap<String, ResolvedMediaMeta>()
    private val jikanMutex = Mutex()
    private var lastJikanRequestMs = 0L

    suspend fun lookup(
        title: String,
        mediaType: MediaType,
        preferSceneStill: Boolean = false
    ): ResolvedMediaMeta = withContext(Dispatchers.IO) {
        val query = cleanQueryTitle(title)
        if (query.isEmpty()) return@withContext ResolvedMediaMeta()

        val cacheKey = "${mediaType.name}|$preferSceneStill|${query.lowercase()}"
        cache[cacheKey]?.let { return@withContext it }

        val resolved = try {
            when (mediaType) {
                MediaType.ANIME -> resolveAnime(query, preferSceneStill)
                MediaType.TV_SERIES -> resolveTvSeries(query, preferSceneStill)
                MediaType.MOVIE -> resolveMovie(query, preferSceneStill)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Real media lookup failed for '$query' ($mediaType): ${e.message}")
            ResolvedMediaMeta()
        }

        if (!resolved.posterUrl.isNullOrBlank()) {
            cache[cacheKey] = resolved
        }
        resolved
    }

    private suspend fun resolveAnime(query: String, preferSceneStill: Boolean): ResolvedMediaMeta {
        // 1. AniList GraphQL: fast (90 req/min), real widescreen banner scenes + high-res official covers
        val anilist = lookupAniList(query, moviesOnly = false, preferSceneStill = preferSceneStill)
        if (!anilist.posterUrl.isNullOrBlank()) {
            // If we already got a widescreen banner (or don't need one), return immediately!
            if (!preferSceneStill || !anilist.sceneUrl.isNullOrBlank()) {
                return anilist
            }
            // Otherwise give Jikan a short 1.8s budget to upgrade to a trailer scene frame,
            // never stalling if Jikan is slow.
            val jikanQuick = withTimeoutOrNull(1_800L) {
                lookupJikanAnime(query, preferSceneStill = true)
            }
            return if (jikanQuick != null) mergeMeta(anilist, jikanQuick, preferSceneStill = true) else anilist
        }

        // 2. Jikan (MyAnimeList): real anime trailer frames (widescreen) + official covers
        val jikan = lookupJikanAnime(query, preferSceneStill)
        if (!jikan.posterUrl.isNullOrBlank()) {
            return jikan
        }

        // 3. Kitsu: real anime coverImage scenes + posterImage
        val kitsu = lookupKitsuAnime(query, preferSceneStill)
        if (!kitsu.posterUrl.isNullOrBlank()) {
            return kitsu
        }

        // 4. iTunes / Wikipedia fallback
        val itunes = lookupItunes(query, "tvSeason")
        if (!itunes.posterUrl.isNullOrBlank()) return itunes

        return lookupWikipediaImage("$query anime") ?: lookupWikipediaImage(query) ?: ResolvedMediaMeta()
    }

    private suspend fun resolveTvSeries(query: String, preferSceneStill: Boolean): ResolvedMediaMeta {
        // 1. TVMaze: official show backgrounds, real episode stills, and official posters
        val tvMaze = lookupTvMaze(query, preferSceneStill)
        if (!tvMaze.posterUrl.isNullOrBlank()) {
            return tvMaze
        }

        // 2. iTunes TV Season with best title-match scoring
        val itunes = lookupItunes(query, "tvSeason")
        if (!itunes.posterUrl.isNullOrBlank()) {
            return itunes
        }

        // 3. AniList fallback (in case user labeled an anime as TV_SERIES)
        val anilist = lookupAniList(query, moviesOnly = false, preferSceneStill = preferSceneStill)
        if (!anilist.posterUrl.isNullOrBlank()) {
            return anilist
        }

        // 4. Wikipedia official media image
        return lookupWikipediaImage("$query TV series")
            ?: lookupWikipediaImage(query)
            ?: ResolvedMediaMeta()
    }

    private suspend fun resolveMovie(query: String, preferSceneStill: Boolean): ResolvedMediaMeta = coroutineScope {
        // Run AniList (anime movies) and iTunes Movies in parallel to halve latency!
        val anilistDeferred = async {
            lookupAniList(query, moviesOnly = true, preferSceneStill = preferSceneStill)
        }
        val itunesDeferred = async {
            lookupItunes(query, "movie")
        }

        val anilistMovie = anilistDeferred.await()
        if (!anilistMovie.posterUrl.isNullOrBlank() && (!preferSceneStill || !anilistMovie.sceneUrl.isNullOrBlank())) {
            itunesDeferred.cancel()
            return@coroutineScope anilistMovie
        }

        val itunes = itunesDeferred.await()
        val merged = mergeMeta(anilistMovie, itunes, preferSceneStill)
        if (!merged.posterUrl.isNullOrBlank()) {
            return@coroutineScope merged
        }

        // Wikipedia film imagery fallback
        val wiki = lookupWikipediaImage("$query film") ?: lookupWikipediaImage(query)
        if (wiki != null && !wiki.posterUrl.isNullOrBlank()) {
            return@coroutineScope mergeMeta(merged, wiki, preferSceneStill)
        }

        // Jikan fallback for Japanese films
        val jikan = lookupJikanAnime(query, preferSceneStill)
        mergeMeta(merged, jikan, preferSceneStill)
    }

    private fun lookupAniList(
        query: String,
        moviesOnly: Boolean,
        preferSceneStill: Boolean
    ): ResolvedMediaMeta {
        val formatFilter = if (moviesOnly) ", format: MOVIE" else ""
        val graphql = """
            query (${"$"}search: String) {
              Page(page: 1, perPage: 6) {
                media(search: ${"$"}search, type: ANIME, isAdult: false$formatFilter) {
                  title { romaji english native }
                  bannerImage
                  coverImage { extraLarge large }
                  episodes
                  seasonYear
                  genres
                }
              }
            }
        """.trimIndent()

        val payload = JSONObject().apply {
            put("query", graphql)
            put("variables", JSONObject().put("search", query))
        }

        val request = Request.Builder()
            .url("https://graphql.anilist.co")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val body = executeRequest(request) ?: return ResolvedMediaMeta()
        val mediaArr = JSONObject(body)
            .optJSONObject("data")
            ?.optJSONObject("Page")
            ?.optJSONArray("media")
            ?: return ResolvedMediaMeta()

        if (mediaArr.length() == 0) return ResolvedMediaMeta()

        var bestObj: JSONObject? = null
        var bestScore = -1
        for (i in 0 until mediaArr.length()) {
            val item = mediaArr.optJSONObject(i) ?: continue
            val tObj = item.optJSONObject("title")
            val candidates = listOfNotNull(
                tObj?.optString("english")?.takeIf { it.isNotBlank() && it != "null" },
                tObj?.optString("romaji")?.takeIf { it.isNotBlank() && it != "null" },
                tObj?.optString("native")?.takeIf { it.isNotBlank() && it != "null" }
            )
            val score = scoreBestMatch(query, candidates)
            if (score > bestScore) {
                bestScore = score
                bestObj = item
            }
        }

        // If searching strictly for movies, avoid hijacking a live-action Hollywood movie with a loosely matching anime.
        if (moviesOnly && bestScore < 65) return ResolvedMediaMeta()
        val chosen = bestObj ?: return ResolvedMediaMeta()

        val banner = chosen.optString("bannerImage", "")
            .takeIf { it.isNotBlank() && it != "null" }
            ?.normalizeHttps()
        val coverObj = chosen.optJSONObject("coverImage")
        val cover = coverObj?.optString("extraLarge", "")
            ?.takeIf { it.isNotBlank() && it != "null" }
            ?.normalizeHttps()
            ?: coverObj?.optString("large", "")
                ?.takeIf { it.isNotBlank() && it != "null" }
                ?.normalizeHttps()

        val episodes = chosen.optInt("episodes", 0).takeIf { it > 0 }?.toLong()
        val year = chosen.optInt("seasonYear", 0).takeIf { it in 1950..2100 }?.toLong()
        val genres = extractStringList(chosen.optJSONArray("genres"), maxCount = 4)

        val chosenPoster = selectPrimaryUrl(sceneUrl = banner, coverUrl = cover, preferSceneStill = preferSceneStill)
        return ResolvedMediaMeta(
            posterUrl = chosenPoster?.take(990),
            sceneUrl = banner?.take(990),
            coverUrl = cover?.take(990),
            totalEpisodes = episodes,
            genres = genres,
            releaseYear = year
        )
    }

    private suspend fun lookupJikanAnime(query: String, preferSceneStill: Boolean): ResolvedMediaMeta {
        // Respect Jikan's 3 req/sec limit cleanly across concurrent lookups so we never hit HTTP 429.
        val body = jikanMutex.withLock {
            val now = System.currentTimeMillis()
            val waitMs = (380L - (now - lastJikanRequestMs)).coerceAtLeast(0L)
            if (waitMs > 0L) delay(waitMs)
            lastJikanRequestMs = System.currentTimeMillis()

            val url = "https://api.jikan.moe/v4/anime".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("limit", "5")
                .addQueryParameter("sfw", "true")
                .build()
            executeGet(url.toString())
        } ?: return ResolvedMediaMeta()

        val data = JSONObject(body).optJSONArray("data") ?: return ResolvedMediaMeta()
        if (data.length() == 0) return ResolvedMediaMeta()

        var bestObj: JSONObject? = null
        var bestScore = -1
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val candidates = listOfNotNull(
                item.optString("title").takeIf { it.isNotBlank() && it != "null" },
                item.optString("title_english").takeIf { it.isNotBlank() && it != "null" },
                item.optString("title_japanese").takeIf { it.isNotBlank() && it != "null" }
            )
            val score = scoreBestMatch(query, candidates)
            if (score > bestScore) {
                bestScore = score
                bestObj = item
            }
        }
        val chosen = bestObj ?: return ResolvedMediaMeta()

        val images = chosen.optJSONObject("images")
        val jpg = images?.optJSONObject("jpg")
        val webp = images?.optJSONObject("webp")
        val cover = jpg?.optString("large_image_url")?.takeIf { it.isNotBlank() && it != "null" }
            ?: jpg?.optString("image_url")?.takeIf { it.isNotBlank() && it != "null" }
            ?: webp?.optString("large_image_url")?.takeIf { it.isNotBlank() && it != "null" }

        // Trailer preview image is an actual widescreen frame from the real anime's official PV!
        val trailerImgs = chosen.optJSONObject("trailer")?.optJSONObject("images")
        val sceneStill = trailerImgs?.optString("maximum_image_url")?.takeIf { isValidRemoteImageUrl(it) }
            ?: trailerImgs?.optString("large_image_url")?.takeIf { isValidRemoteImageUrl(it) }
            ?: trailerImgs?.optString("medium_image_url")?.takeIf { isValidRemoteImageUrl(it) }

        val episodes = chosen.optInt("episodes", 0).takeIf { it > 0 }?.toLong()
        val year = chosen.optInt("year", 0).takeIf { it in 1950..2100 }?.toLong()
        val genresArr = chosen.optJSONArray("genres")
        val genres = mutableListOf<String>()
        if (genresArr != null) {
            for (i in 0 until minOf(genresArr.length(), 4)) {
                val g = genresArr.optJSONObject(i)?.optString("name")?.trim().orEmpty()
                if (g.isNotBlank()) genres.add(g.take(36))
            }
        }

        val normalizedScene = sceneStill?.normalizeHttps()
        val normalizedCover = cover?.normalizeHttps()
        val chosenPoster = selectPrimaryUrl(normalizedScene, normalizedCover, preferSceneStill)
        return ResolvedMediaMeta(
            posterUrl = chosenPoster?.take(990),
            sceneUrl = normalizedScene?.take(990),
            coverUrl = normalizedCover?.take(990),
            totalEpisodes = episodes,
            genres = genres,
            releaseYear = year
        )
    }

    private fun lookupKitsuAnime(query: String, preferSceneStill: Boolean): ResolvedMediaMeta {
        val url = "https://kitsu.io/api/edge/anime".toHttpUrl().newBuilder()
            .addQueryParameter("filter[text]", query)
            .addQueryParameter("page[limit]", "5")
            .build()
        val body = executeGet(url.toString()) ?: return ResolvedMediaMeta()
        val data = JSONObject(body).optJSONArray("data") ?: return ResolvedMediaMeta()
        if (data.length() == 0) return ResolvedMediaMeta()

        var bestAttrs: JSONObject? = null
        var bestScore = -1
        for (i in 0 until data.length()) {
            val attrs = data.optJSONObject(i)?.optJSONObject("attributes") ?: continue
            val titlesObj = attrs.optJSONObject("titles")
            val candidates = listOfNotNull(
                attrs.optString("canonicalTitle").takeIf { it.isNotBlank() },
                titlesObj?.optString("en")?.takeIf { it.isNotBlank() },
                titlesObj?.optString("en_jp")?.takeIf { it.isNotBlank() }
            )
            val score = scoreBestMatch(query, candidates)
            if (score > bestScore) {
                bestScore = score
                bestAttrs = attrs
            }
        }
        val attrs = bestAttrs ?: return ResolvedMediaMeta()

        val coverImg = attrs.optJSONObject("coverImage")
        val scene = coverImg?.optString("large")?.takeIf { isValidRemoteImageUrl(it) }
            ?: coverImg?.optString("original")?.takeIf { isValidRemoteImageUrl(it) }
        val posterImg = attrs.optJSONObject("posterImage")
        val cover = posterImg?.optString("large")?.takeIf { isValidRemoteImageUrl(it) }
            ?: posterImg?.optString("original")?.takeIf { isValidRemoteImageUrl(it) }
        val episodes = attrs.optInt("episodeCount", 0).takeIf { it > 0 }?.toLong()
        val year = attrs.optString("startDate", "").take(4).toLongOrNull()?.takeIf { it in 1950..2100 }

        val chosenPoster = selectPrimaryUrl(scene?.normalizeHttps(), cover?.normalizeHttps(), preferSceneStill)
        return ResolvedMediaMeta(
            posterUrl = chosenPoster?.take(990),
            sceneUrl = scene?.normalizeHttps()?.take(990),
            coverUrl = cover?.normalizeHttps()?.take(990),
            totalEpisodes = episodes,
            releaseYear = year
        )
    }

    private fun lookupTvMaze(query: String, preferSceneStill: Boolean): ResolvedMediaMeta {
        val url = "https://api.tvmaze.com/search/shows".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .build()
        val body = executeGet(url.toString()) ?: return ResolvedMediaMeta()
        val arr = JSONArray(body)
        if (arr.length() == 0) return ResolvedMediaMeta()

        var bestShow: JSONObject? = null
        var bestScore = -1
        for (i in 0 until minOf(arr.length(), 6)) {
            val show = arr.optJSONObject(i)?.optJSONObject("show") ?: continue
            val name = show.optString("name", "")
            val score = scoreBestMatch(query, listOf(name))
            if (score > bestScore) {
                bestScore = score
                bestShow = show
            }
        }
        val show = bestShow ?: return ResolvedMediaMeta()
        val showId = show.optInt("id", 0)
        val image = show.optJSONObject("image")
        val cover = (image?.optString("original")?.takeIf { isValidRemoteImageUrl(it) }
            ?: image?.optString("medium")?.takeIf { isValidRemoteImageUrl(it) })?.normalizeHttps()

        // Fetch a real widescreen background still or episode still from the actual TV show!
        var sceneStill: String? = null
        if (preferSceneStill && showId > 0) {
            sceneStill = fetchTvMazeShowStill(showId) ?: fetchTvMazeEpisodeStill(showId)
        }

        val premiered = show.optString("premiered", "")
        val year = premiered.take(4).toLongOrNull()?.takeIf { it in 1950..2100 }
        val genres = extractStringList(show.optJSONArray("genres"), maxCount = 4)

        val chosenPoster = selectPrimaryUrl(sceneStill, cover, preferSceneStill)
        return ResolvedMediaMeta(
            posterUrl = chosenPoster?.take(990),
            sceneUrl = sceneStill?.take(990),
            coverUrl = cover?.take(990),
            totalEpisodes = null,
            genres = genres,
            releaseYear = year
        )
    }

    private fun fetchTvMazeShowStill(showId: Int): String? {
        val body = executeGet("https://api.tvmaze.com/shows/$showId/images") ?: return null
        val arr = JSONArray(body)
        var bannerFallback: String? = null
        for (i in 0 until arr.length()) {
            val img = arr.optJSONObject(i) ?: continue
            val type = img.optString("type", "").lowercase()
            val resolutions = img.optJSONObject("resolutions") ?: continue
            val original = resolutions.optJSONObject("original")?.optString("url")
                ?.takeIf { isValidRemoteImageUrl(it) }
                ?.normalizeHttps()
                ?: resolutions.optJSONObject("medium")?.optString("url")
                    ?.takeIf { isValidRemoteImageUrl(it) }
                    ?.normalizeHttps()
                ?: continue
            if (type == "background") return original
            if (type == "banner" && bannerFallback == null) bannerFallback = original
        }
        return bannerFallback
    }

    private fun fetchTvMazeEpisodeStill(showId: Int): String? {
        val body = executeGet("https://api.tvmaze.com/shows/$showId/episodes") ?: return null
        val arr = JSONArray(body)
        // Prefer an iconic early episode (ep 1–3) still frame from the actual series
        for (i in 0 until minOf(arr.length(), 6)) {
            val ep = arr.optJSONObject(i) ?: continue
            val img = ep.optJSONObject("image") ?: continue
            val url = img.optString("original").takeIf { isValidRemoteImageUrl(it) }
                ?: img.optString("medium").takeIf { isValidRemoteImageUrl(it) }
            if (url != null) return url.normalizeHttps()
        }
        return null
    }

    private fun lookupItunes(query: String, entity: String): ResolvedMediaMeta {
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", query)
            .addQueryParameter("entity", entity)
            .addQueryParameter("limit", "6")
            .build()
        val body = executeGet(url.toString()) ?: return ResolvedMediaMeta()
        val results = JSONObject(body).optJSONArray("results") ?: return ResolvedMediaMeta()
        if (results.length() == 0) return ResolvedMediaMeta()

        var bestItem: JSONObject? = null
        var bestScore = -1
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val candidates = listOfNotNull(
                item.optString("trackName").takeIf { it.isNotBlank() },
                item.optString("collectionName").takeIf { it.isNotBlank() }
            )
            val score = scoreBestMatch(query, candidates)
            if (score > bestScore) {
                bestScore = score
                bestItem = item
            }
        }
        if (bestScore < 30) return ResolvedMediaMeta()
        val chosen = bestItem ?: return ResolvedMediaMeta()

        val art100 = chosen.optString("artworkUrl100", "")
        val highRes = art100
            .replace("100x100bb", "800x800bb")
            .replace("100x100", "800x800")
            .takeIf { isValidRemoteImageUrl(it) }
            ?.normalizeHttps()
        val genre = chosen.optString("primaryGenreName", "").trim()
        val releaseDate = chosen.optString("releaseDate", "")
        val year = releaseDate.take(4).toLongOrNull()?.takeIf { it in 1900..2100 }
        return ResolvedMediaMeta(
            posterUrl = highRes?.take(990),
            coverUrl = highRes?.take(990),
            totalEpisodes = if (entity == "movie") 1L else null,
            genres = if (genre.isNotBlank()) listOf(genre.take(36)) else emptyList(),
            releaseYear = year
        )
    }

    private fun lookupWikipediaImage(query: String): ResolvedMediaMeta? {
        for (lang in listOf("en", "it")) {
            val url = "https://$lang.wikipedia.org/w/api.php".toHttpUrl().newBuilder()
                .addQueryParameter("action", "query")
                .addQueryParameter("generator", "search")
                .addQueryParameter("gsrsearch", query)
                .addQueryParameter("gsrlimit", "3")
                .addQueryParameter("prop", "pageimages")
                .addQueryParameter("piprop", "thumbnail")
                .addQueryParameter("pithumbsize", "800")
                .addQueryParameter("format", "json")
                .build()
            val body = executeGet(url.toString()) ?: continue
            val pages = JSONObject(body).optJSONObject("query")?.optJSONObject("pages") ?: continue
            val keys = pages.keys()
            while (keys.hasNext()) {
                val page = pages.optJSONObject(keys.next()) ?: continue
                val source = page.optJSONObject("thumbnail")?.optString("source")
                    ?.takeIf { isValidRemoteImageUrl(it) }
                    ?.normalizeHttps()
                if (source != null) {
                    return ResolvedMediaMeta(
                        posterUrl = source.take(990),
                        coverUrl = source.take(990)
                    )
                }
            }
        }
        return null
    }

    private fun mergeMeta(
        primary: ResolvedMediaMeta,
        secondary: ResolvedMediaMeta,
        preferSceneStill: Boolean
    ): ResolvedMediaMeta {
        val scene = primary.sceneUrl ?: secondary.sceneUrl
        val cover = primary.coverUrl ?: secondary.coverUrl
        val poster = selectPrimaryUrl(scene, cover, preferSceneStill)
            ?: primary.posterUrl
            ?: secondary.posterUrl
        return ResolvedMediaMeta(
            posterUrl = poster,
            sceneUrl = scene,
            coverUrl = cover,
            totalEpisodes = primary.totalEpisodes ?: secondary.totalEpisodes,
            genres = primary.genres.ifEmpty { secondary.genres },
            releaseYear = primary.releaseYear ?: secondary.releaseYear
        )
    }

    private fun selectPrimaryUrl(
        sceneUrl: String?,
        coverUrl: String?,
        preferSceneStill: Boolean
    ): String? = if (preferSceneStill) {
        sceneUrl?.takeIf { it.isNotBlank() } ?: coverUrl?.takeIf { it.isNotBlank() }
    } else {
        coverUrl?.takeIf { it.isNotBlank() } ?: sceneUrl?.takeIf { it.isNotBlank() }
    }

    private fun executeGet(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .build()
        return executeRequest(request)
    }

    private fun executeRequest(request: Request): String? {
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string()
            }
        } catch (e: Exception) {
            Log.d(TAG, "HTTP request failed (${request.url.host}): ${e.message}")
            null
        }
    }

    private fun extractStringList(arr: JSONArray?, maxCount: Int): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until minOf(arr.length(), maxCount)) {
            val s = arr.optString(i).trim()
            if (s.isNotBlank() && s != "null") out.add(s.take(36))
        }
        return out
    }

    private fun isValidRemoteImageUrl(url: String?): Boolean {
        if (url.isNullOrBlank() || url == "null") return false
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        // Skip generic placeholder icons / SVG flags
        if (lower.endsWith(".svg") || "questionmark" in lower || "no_image" in lower) return false
        return true
    }

    private fun String.normalizeHttps(): String = replace("http://", "https://").trim()

    companion object {
        private const val TAG = "PosterSearchService"
        private const val USER_AGENT = "KomaListAndroid/1.0 (https://komalist.app)"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        internal fun cleanQueryTitle(raw: String): String = raw
            .replace(Regex("""\s*\(\d{4}\)\s*$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

        internal fun scoreBestMatch(query: String, candidates: List<String>): Int {
            val normQ = normalizeForMatch(query)
            if (normQ.isEmpty()) return 0
            val qWords = normQ.split(" ").filter { it.isNotBlank() }.toSet()
            var best = 0
            for (raw in candidates) {
                val normC = normalizeForMatch(raw)
                if (normC.isEmpty()) continue
                val score = when {
                    normC == normQ -> 100
                    normC.startsWith(normQ) || normQ.startsWith(normC) -> 85
                    normC.contains(normQ) || normQ.contains(normC) -> 70
                    else -> {
                        val cWords = normC.split(" ").filter { it.isNotBlank() }.toSet()
                        val overlap = qWords.intersect(cWords).size
                        val union = qWords.union(cWords).size.coerceAtLeast(1)
                        ((overlap.toFloat() / union.toFloat()) * 65f).toInt()
                    }
                }
                if (score > best) best = score
            }
            return best
        }

        private fun normalizeForMatch(text: String): String = text
            .lowercase()
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}
