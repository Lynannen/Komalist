package com.example.data.remote

import android.util.Log
import com.example.data.model.FeedbackVote
import com.example.data.model.MediaItem
import com.example.data.model.MediaType
import com.example.data.model.SuggestionFeedback
import com.example.data.model.WatchStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class NewsKind(val badgeIt: String, val sortRank: Int) {
    NEW_EPISODE("NUOVO EPISODIO", 0),
    UPCOMING_EPISODE("PROSSIMO EP.", 1),
    NEW_MOVIE("NUOVO FILM", 2),
    NEW_SEASON("NUOVA STAGIONE", 3),
    IN_PRODUCTION("IN ARRIVO", 4)
}

enum class NewsSourceOrigin(val badgeIt: String) {
    WATCHING("STO GUARDANDO"),
    PLAN_TO_WATCH("DA GUARDARE"),
    WATCHED("VISTI"),
    INTERESTED("INTERESSATO")
}

data class SeriesNewsItem(
    val id: String,
    val relatedSeriesTitle: String,
    val headline: String,
    val newReleaseTitle: String,
    val mediaType: MediaType,
    val kind: NewsKind,
    val origin: NewsSourceOrigin,
    val dateLabel: String,
    val summary: String,
    val posterUrl: String?,
    val episodeNumber: Long? = null,
    val totalEpisodes: Long = 0L,
    val isNewSequelOrMovie: Boolean = false,
    val existingMediaItemId: String? = null,
    val releaseTimestampMs: Long? = null
)

private data class NewsQueryTarget(
    val title: String,
    val mediaType: MediaType,
    val origin: NewsSourceOrigin,
    val fallbackPosterUrl: String?,
    val existingMediaItemId: String?,
    val priorityOrder: Int
)

private data class CachedNewsEntry(
    val fetchedAtMs: Long,
    val items: List<SeriesNewsItem>
)

/**
 * Fetches REAL live release news for titles in the user's tracked list (Watching, Plan to Watch,
 * Watched) and positively voted recommendations (Interested):
 * - Anime: AniList GraphQL (live next airing episodes, just-aired episodes, and franchise sequel
 *   seasons & upcoming/recent movies such as Demon Slayer: Infinity Castle)
 * - TV Series: TVMaze API (recently aired episodes, upcoming episode air dates, and renewed seasons)
 * - Movies: iTunes Search API (recent/upcoming franchise installments & sequels)
 */
class SeriesNewsService {

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val cache = ConcurrentHashMap<String, CachedNewsEntry>()
    private val fetchLimiter = Semaphore(4)

    suspend fun fetchNewsForUser(
        trackedItems: List<MediaItem>,
        feedbackHistory: List<SuggestionFeedback>,
        forceRefresh: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): List<SeriesNewsItem> = withContext(Dispatchers.IO) {
        val targets = buildPrioritizedTargets(trackedItems, feedbackHistory)
        if (targets.isEmpty()) return@withContext emptyList()

        val trackedTitlesLower = trackedItems.map { normalizeTitle(it.title) }.toSet()

        val allRaw = coroutineScope {
            targets.map { target ->
                async {
                    fetchLimiter.withPermit {
                        fetchNewsForTarget(
                            target = target,
                            trackedTitlesLower = trackedTitlesLower,
                            forceRefresh = forceRefresh,
                            nowMs = nowMs
                        )
                    }
                }
            }.awaitAll().flatten()
        }

        deduplicateAndSortNews(allRaw)
    }

    private fun buildPrioritizedTargets(
        trackedItems: List<MediaItem>,
        feedbackHistory: List<SuggestionFeedback>
    ): List<NewsQueryTarget> {
        val seenKeys = mutableSetOf<String>()
        val targets = mutableListOf<NewsQueryTarget>()

        fun addTarget(
            title: String,
            type: MediaType,
            origin: NewsSourceOrigin,
            posterUrl: String?,
            itemId: String?,
            priority: Int
        ) {
            val clean = title.trim()
            if (clean.isEmpty()) return
            val key = "${type.name}|${normalizeTitle(clean)}"
            if (!seenKeys.add(key)) return
            targets.add(
                NewsQueryTarget(
                    title = clean,
                    mediaType = type,
                    origin = origin,
                    fallbackPosterUrl = posterUrl,
                    existingMediaItemId = itemId,
                    priorityOrder = priority
                )
            )
        }

        // Priority 1: WATCHING (most likely to have new/upcoming episodes)
        trackedItems.filter { it.resolvedStatus() == WatchStatus.WATCHING }.forEach { item ->
            addTarget(item.title, item.resolvedType(), NewsSourceOrigin.WATCHING, item.posterUrl, item.id, 0)
        }
        // Priority 2: PLAN_TO_WATCH (upcoming releases / new seasons)
        trackedItems.filter { it.resolvedStatus() == WatchStatus.PLAN_TO_WATCH }.forEach { item ->
            addTarget(item.title, item.resolvedType(), NewsSourceOrigin.PLAN_TO_WATCH, item.posterUrl, item.id, 1)
        }
        // Priority 3: WATCHED (sequel movies / new seasons, e.g. Demon Slayer!)
        trackedItems.filter { it.resolvedStatus() == WatchStatus.WATCHED }.forEach { item ->
            addTarget(item.title, item.resolvedType(), NewsSourceOrigin.WATCHED, item.posterUrl, item.id, 2)
        }
        // Priority 4: Positively voted suggestions (Interested!) not yet in library
        feedbackHistory.filter { it.resolvedVote() == FeedbackVote.UP }.forEach { fb ->
            addTarget(fb.title, fb.resolvedType(), NewsSourceOrigin.INTERESTED, fb.posterUrl, null, 3)
        }

        return targets.take(MAX_TARGETS_PER_REFRESH)
    }

    private fun fetchNewsForTarget(
        target: NewsQueryTarget,
        trackedTitlesLower: Set<String>,
        forceRefresh: Boolean,
        nowMs: Long
    ): List<SeriesNewsItem> {
        val cacheKey = "${target.mediaType.name}|${normalizeTitle(target.title)}|${target.origin.name}"
        if (!forceRefresh) {
            val cached = cache[cacheKey]
            if (cached != null && nowMs - cached.fetchedAtMs < CACHE_TTL_MS) {
                return cached.items
            }
        }

        val fetched = try {
            when (target.mediaType) {
                MediaType.ANIME -> fetchAnimeNews(target, trackedTitlesLower, nowMs)
                MediaType.TV_SERIES -> fetchTvSeriesNews(target, nowMs)
                MediaType.MOVIE -> fetchMovieFranchiseNews(target, trackedTitlesLower, nowMs)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "News lookup skipped for '${target.title}': ${e.message}")
            emptyList()
        }

        cache[cacheKey] = CachedNewsEntry(fetchedAtMs = nowMs, items = fetched)
        return fetched
    }

    private fun fetchAnimeNews(
        target: NewsQueryTarget,
        trackedTitlesLower: Set<String>,
        nowMs: Long
    ): List<SeriesNewsItem> {
        val query = """
            query (${'$'}search: String) {
              Page(page: 1, perPage: 8) {
                media(search: ${'$'}search, type: ANIME, sort: [SEARCH_MATCH, POPULARITY_DESC]) {
                  id
                  title { romaji english }
                  format
                  status
                  episodes
                  startDate { year month day }
                  bannerImage
                  coverImage { extraLarge large }
                  nextAiringEpisode { episode airingAt timeUntilAiring }
                  relations {
                    edges {
                      relationType
                      node {
                        id
                        type
                        title { romaji english }
                        format
                        status
                        episodes
                        startDate { year month day }
                        bannerImage
                        coverImage { extraLarge large }
                        nextAiringEpisode { episode airingAt timeUntilAiring }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val payload = JSONObject()
            .put("query", query)
            .put("variables", JSONObject().put("search", target.title))

        val request = Request.Builder()
            .url("https://graphql.anilist.co")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .build()

        val body = client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string() ?: return emptyList()
        }

        return parseAniListNewsResponse(
            rawJson = body,
            relatedSeriesTitle = target.title,
            origin = target.origin,
            fallbackPosterUrl = target.fallbackPosterUrl,
            existingMediaItemId = target.existingMediaItemId,
            trackedTitlesLower = trackedTitlesLower,
            nowMs = nowMs
        )
    }

    private fun fetchTvSeriesNews(
        target: NewsQueryTarget,
        nowMs: Long
    ): List<SeriesNewsItem> {
        val encoded = URLEncoder.encode(target.title, "UTF-8")
        val url = "https://api.tvmaze.com/singlesearch/shows?q=$encoded&embed[]=nextepisode&embed[]=previousepisode"
        val request = Request.Builder().url(url).get().build()

        val body = client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string() ?: return emptyList()
        }

        return parseTvMazeNewsResponse(
            rawJson = body,
            relatedSeriesTitle = target.title,
            origin = target.origin,
            fallbackPosterUrl = target.fallbackPosterUrl,
            existingMediaItemId = target.existingMediaItemId,
            nowMs = nowMs
        )
    }

    private fun fetchMovieFranchiseNews(
        target: NewsQueryTarget,
        trackedTitlesLower: Set<String>,
        nowMs: Long
    ): List<SeriesNewsItem> {
        val encoded = URLEncoder.encode(target.title, "UTF-8")
        val url = "https://itunes.apple.com/search?term=$encoded&media=movie&entity=movie&limit=8"
        val request = Request.Builder().url(url).get().build()

        val body = client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string() ?: return emptyList()
        }

        val results = JSONObject(body).optJSONArray("results") ?: return emptyList()
        val baseNorm = normalizeTitle(target.title)
        val baseTokens = baseNorm.split(" ").filter { it.length >= 3 }
        if (baseTokens.isEmpty()) return emptyList()

        val cutoffMs = nowMs - RECENT_MOVIE_WINDOW_MS
        val items = mutableListOf<SeriesNewsItem>()

        for (i in 0 until results.length()) {
            val obj = results.optJSONObject(i) ?: continue
            val trackName = obj.optString("trackName", "").trim()
            if (trackName.isEmpty()) continue
            val normTrack = normalizeTitle(trackName)
            if (normTrack == baseNorm) continue
            // Ensure franchise relevance (every key token from the tracked title appears in the candidate)
            val matchesFranchise = baseTokens.all { token -> token in normTrack }
            if (!matchesFranchise) continue

            val releaseStr = obj.optString("releaseDate", "").trim()
            val releaseMs = parseIsoTimestampMs(releaseStr) ?: continue
            if (releaseMs < cutoffMs) continue

            val artwork = obj.optString("artworkUrl100", "")
                .takeIf { it.isNotBlank() }
                ?.replace("100x100bb", "600x600bb")
                ?: target.fallbackPosterUrl

            val isFuture = releaseMs > nowMs
            val dateLabel = formatEpochDateItalian(releaseMs)
            val alreadyTracked = normTrack in trackedTitlesLower

            items.add(
                SeriesNewsItem(
                    id = "movie_${normTrack.hashCode()}",
                    relatedSeriesTitle = target.title,
                    headline = if (isFuture) "Nuovo film in uscita: $trackName" else "Nuovo capitolo uscito: $trackName",
                    newReleaseTitle = trackName,
                    mediaType = MediaType.MOVIE,
                    kind = NewsKind.NEW_MOVIE,
                    origin = target.origin,
                    dateLabel = if (isFuture) "Uscita: $dateLabel" else "Uscito: $dateLabel",
                    summary = if (isFuture) {
                        "Nuovo film legato a ${target.title} in arrivo il $dateLabel."
                    } else {
                        "Nuovo film recente della saga ${target.title} ($dateLabel)."
                    },
                    posterUrl = artwork,
                    totalEpisodes = 1L,
                    isNewSequelOrMovie = !alreadyTracked,
                    existingMediaItemId = target.existingMediaItemId,
                    releaseTimestampMs = releaseMs
                )
            )
            if (items.size >= 2) break
        }
        return items
    }

    companion object {
        private const val TAG = "SeriesNewsService"
        private const val MAX_TARGETS_PER_REFRESH = 14
        private const val CACHE_TTL_MS = 10L * 60L * 1000L
        private const val DAY_MS = 24L * 60L * 60L * 1000L
        private const val RECENT_EPISODE_WINDOW_MS = 14L * DAY_MS
        private const val RECENT_SEQUEL_WINDOW_MS = 365L * DAY_MS
        private const val RECENT_MOVIE_WINDOW_MS = 420L * DAY_MS
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val MONTHS_IT = arrayOf(
            "Gen", "Feb", "Mar", "Apr", "Mag", "Giu",
            "Lug", "Ago", "Set", "Ott", "Nov", "Dic"
        )

        internal fun parseAniListNewsResponse(
            rawJson: String,
            relatedSeriesTitle: String,
            origin: NewsSourceOrigin,
            fallbackPosterUrl: String?,
            existingMediaItemId: String?,
            trackedTitlesLower: Set<String>,
            nowMs: Long
        ): List<SeriesNewsItem> {
            val root = JSONObject(rawJson)
            val mediaArray = root.optJSONObject("data")
                ?.optJSONObject("Page")
                ?.optJSONArray("media")
                ?: return emptyList()
            if (mediaArray.length() == 0) return emptyList()

            val primaryNode = mediaArray.optJSONObject(0) ?: return emptyList()
            val primaryTokens = extractCoreTokens(relatedSeriesTitle)
            val primaryRomajiTokens = extractCoreTokens(
                primaryNode.optJSONObject("title")?.optString("romaji").orEmpty()
            )
            val primaryEnglishTokens = extractCoreTokens(
                primaryNode.optJSONObject("title")?.optString("english").orEmpty()
            )

            // Collect candidate nodes: primary match + its direct SEQUEL/SIDE_STORY/SPIN_OFF relations
            // + any other search results clearly belonging to the same franchise!
            val candidatesById = LinkedHashMap<Int, Pair<JSONObject, Boolean>>() // id -> (node, isDirectRelation)

            fun registerCandidate(node: JSONObject, isDirectRelation: Boolean) {
                val id = node.optInt("id", -1)
                if (id <= 0) return
                val type = node.optString("type", "ANIME")
                if (type.isNotEmpty() && !type.equals("ANIME", ignoreCase = true)) return
                val existing = candidatesById[id]
                if (existing == null || (isDirectRelation && !existing.second)) {
                    candidatesById[id] = node to isDirectRelation
                }
            }

            registerCandidate(primaryNode, isDirectRelation = true)

            fun collectRelations(node: JSONObject) {
                val edges = node.optJSONObject("relations")?.optJSONArray("edges") ?: return
                for (i in 0 until edges.length()) {
                    val edge = edges.optJSONObject(i) ?: continue
                    val relType = edge.optString("relationType", "")
                    if (relType == "SEQUEL" || relType == "SIDE_STORY" || relType == "SPIN_OFF" || relType == "ALTERNATIVE") {
                        val relNode = edge.optJSONObject("node") ?: continue
                        registerCandidate(relNode, isDirectRelation = true)
                    }
                }
            }

            collectRelations(primaryNode)

            for (i in 1 until mediaArray.length()) {
                val node = mediaArray.optJSONObject(i) ?: continue
                val tObj = node.optJSONObject("title")
                val combinedTitles = "${tObj?.optString("english").orEmpty()} ${tObj?.optString("romaji").orEmpty()}"
                val belongsToFranchise = matchesFranchiseTokens(
                    candidateText = combinedTitles,
                    primaryTokens = primaryTokens,
                    altTokens1 = primaryRomajiTokens,
                    altTokens2 = primaryEnglishTokens
                )
                if (belongsToFranchise) {
                    registerCandidate(node, isDirectRelation = false)
                    collectRelations(node)
                }
            }

            val newsOut = mutableListOf<SeriesNewsItem>()
            val baseNorm = normalizeTitle(relatedSeriesTitle)

            for ((nodeId, pair) in candidatesById) {
                val node = pair.first
                val titleObj = node.optJSONObject("title")
                val english = titleObj?.optString("english", "")?.takeIf { it.isNotBlank() && it != "null" }
                val romaji = titleObj?.optString("romaji", "")?.takeIf { it.isNotBlank() && it != "null" }
                val displayTitle = english ?: romaji ?: continue
                val format = node.optString("format", "TV").uppercase(Locale.US)
                val status = node.optString("status", "").uppercase(Locale.US)
                val episodes = node.optLong("episodes", 0L).coerceAtLeast(0L)
                val isMovie = format == "MOVIE"
                val nodeMediaType = if (isMovie) MediaType.MOVIE else MediaType.ANIME

                val coverObj = node.optJSONObject("coverImage")
                val coverUrl = coverObj?.optString("extraLarge", "")?.takeIf { it.isNotBlank() && it != "null" }
                    ?: coverObj?.optString("large", "")?.takeIf { it.isNotBlank() && it != "null" }
                    ?: node.optString("bannerImage", "").takeIf { it.isNotBlank() && it != "null" }
                    ?: fallbackPosterUrl

                val startDate = node.optJSONObject("startDate")
                val fuzzyDateLabel = formatAniListFuzzyDate(startDate)
                val startMs = aniListFuzzyDateToEpochMs(startDate)

                val nextEpObj = node.optJSONObject("nextAiringEpisode")
                val normDisplay = normalizeTitle(displayTitle)
                val isSameTitle = normDisplay == baseNorm ||
                    (romaji != null && normalizeTitle(romaji) == baseNorm)
                val isNewInstallment = !isSameTitle && normDisplay !in trackedTitlesLower

                // Case 1: Live upcoming / today's airing episode!
                if (nextEpObj != null) {
                    val epNum = nextEpObj.optLong("episode", 0L)
                    val airingAtSec = nextEpObj.optLong("airingAt", 0L)
                    val timeUntilSec = nextEpObj.optLong("timeUntilAiring", 0L)
                    val airingMs = if (airingAtSec > 0L) airingAtSec * 1000L else nowMs + timeUntilSec * 1000L
                    val secUntil = ((airingMs - nowMs) / 1000L).coerceAtLeast(0L)

                    val isToday = secUntil <= 24L * 3600L
                    val recentlyDroppedPrev = epNum > 1L && secUntil >= 5L * 24L * 3600L
                    val kind = if (isToday || recentlyDroppedPrev) NewsKind.NEW_EPISODE else NewsKind.UPCOMING_EPISODE

                    val headline = when {
                        isToday -> "Episodio $epNum in uscita oggi!"
                        recentlyDroppedPrev -> "Episodio ${epNum - 1} appena uscito!"
                        else -> "Episodio $epNum in uscita ${formatCountdownItalian(secUntil)}"
                    }
                    val dateLabel = if (isToday) {
                        "Oggi • Ep. $epNum"
                    } else {
                        "Ep. $epNum • ${formatEpochDateItalian(airingMs)}"
                    }
                    val summary = when {
                        isToday -> "$displayTitle: l'episodio $epNum è in pubblicazione oggi!"
                        recentlyDroppedPrev -> "$displayTitle: episodio ${epNum - 1} disponibile ora; il prossimo (Ep. $epNum) esce ${formatCountdownItalian(secUntil)}."
                        else -> "$displayTitle: prossimo episodio ($epNum) previsto ${formatCountdownItalian(secUntil)} (${formatEpochDateItalian(airingMs)})."
                    }

                    newsOut.add(
                        SeriesNewsItem(
                            id = "anilist_ep_${nodeId}_$epNum",
                            relatedSeriesTitle = relatedSeriesTitle,
                            headline = headline,
                            newReleaseTitle = displayTitle,
                            mediaType = nodeMediaType,
                            kind = kind,
                            origin = origin,
                            dateLabel = dateLabel,
                            summary = summary,
                            posterUrl = coverUrl,
                            episodeNumber = if (recentlyDroppedPrev) epNum - 1L else epNum,
                            totalEpisodes = episodes,
                            isNewSequelOrMovie = isNewInstallment,
                            existingMediaItemId = existingMediaItemId,
                            releaseTimestampMs = airingMs
                        )
                    )
                    continue
                }

                // Case 2: Announced / NOT_YET_RELEASED movie or new season!
                if (status == "NOT_YET_RELEASED") {
                    val kind = if (isMovie) NewsKind.NEW_MOVIE else NewsKind.NEW_SEASON
                    val dateLabel = fuzzyDateLabel?.let { "Uscita: $it" } ?: "Data in arrivo"
                    val headline = if (isMovie) {
                        "Nuovo film annunciato: $displayTitle"
                    } else {
                        "Nuova stagione in arrivo: $displayTitle"
                    }
                    val summary = if (isMovie) {
                        "Nuovo film legato a $relatedSeriesTitle in uscita${fuzzyDateLabel?.let { " ($it)" } ?: " prossimamente"}."
                    } else {
                        "Nuova stagione/serie collegata a $relatedSeriesTitle confermata${fuzzyDateLabel?.let { " per $it" } ?: " prossimamente"}."
                    }

                    newsOut.add(
                        SeriesNewsItem(
                            id = "anilist_upcoming_$nodeId",
                            relatedSeriesTitle = relatedSeriesTitle,
                            headline = headline,
                            newReleaseTitle = displayTitle,
                            mediaType = nodeMediaType,
                            kind = kind,
                            origin = origin,
                            dateLabel = dateLabel,
                            summary = summary,
                            posterUrl = coverUrl,
                            totalEpisodes = if (isMovie) 1L else episodes,
                            isNewSequelOrMovie = isNewInstallment,
                            existingMediaItemId = existingMediaItemId,
                            releaseTimestampMs = startMs
                        )
                    )
                    continue
                }

                // Case 3: Currently RELEASING sequel/movie (without nextAiringEpisode field)
                if (status == "RELEASING") {
                    val kind = if (isMovie) NewsKind.NEW_MOVIE else NewsKind.NEW_SEASON
                    val headline = if (isMovie) {
                        "Nuovo film in uscita: $displayTitle"
                    } else {
                        "In onda ora: $displayTitle"
                    }
                    newsOut.add(
                        SeriesNewsItem(
                            id = "anilist_releasing_$nodeId",
                            relatedSeriesTitle = relatedSeriesTitle,
                            headline = headline,
                            newReleaseTitle = displayTitle,
                            mediaType = nodeMediaType,
                            kind = kind,
                            origin = origin,
                            dateLabel = fuzzyDateLabel ?: "In corso",
                            summary = if (isMovie) {
                                "Nuovo film di $relatedSeriesTitle attualmente in uscita."
                            } else {
                                "Nuovi episodi di $displayTitle in pubblicazione in questa stagione."
                            },
                            posterUrl = coverUrl,
                            totalEpisodes = if (isMovie) 1L else episodes,
                            isNewSequelOrMovie = isNewInstallment,
                            existingMediaItemId = existingMediaItemId,
                            releaseTimestampMs = startMs ?: nowMs
                        )
                    )
                    continue
                }

                // Case 4: Recently released sequel movie or new season (within last 12 months)
                // that the user hasn't added yet (e.g. Demon Slayer sequel movie for someone with Demon Slayer in Visti!)
                if (status == "FINISHED" && !isSameTitle && startMs != null && startMs >= nowMs - RECENT_SEQUEL_WINDOW_MS) {
                    val kind = if (isMovie) NewsKind.NEW_MOVIE else NewsKind.NEW_SEASON
                    val dateLabel = fuzzyDateLabel?.let { "Uscito: $it" } ?: "Recente"
                    newsOut.add(
                        SeriesNewsItem(
                            id = "anilist_recent_$nodeId",
                            relatedSeriesTitle = relatedSeriesTitle,
                            headline = if (isMovie) "Nuovo film: $displayTitle" else "Nuova stagione uscita: $displayTitle",
                            newReleaseTitle = displayTitle,
                            mediaType = nodeMediaType,
                            kind = kind,
                            origin = origin,
                            dateLabel = dateLabel,
                            summary = if (isMovie) {
                                "Nuovo film recente collegato a $relatedSeriesTitle ($dateLabel)."
                            } else {
                                "Nuova stagione uscita di recente per $relatedSeriesTitle ($dateLabel)."
                            },
                            posterUrl = coverUrl,
                            totalEpisodes = if (isMovie) 1L else episodes,
                            isNewSequelOrMovie = isNewInstallment,
                            existingMediaItemId = existingMediaItemId,
                            releaseTimestampMs = startMs
                        )
                    )
                }
            }

            // Cap to top 2 sharpest updates per tracked anime so one franchise doesn't flood the strip
            return deduplicateAndSortNews(newsOut).take(2)
        }

        internal fun parseTvMazeNewsResponse(
            rawJson: String,
            relatedSeriesTitle: String,
            origin: NewsSourceOrigin,
            fallbackPosterUrl: String?,
            existingMediaItemId: String?,
            nowMs: Long
        ): List<SeriesNewsItem> {
            val show = JSONObject(rawJson)
            val showId = show.optInt("id", relatedSeriesTitle.hashCode())
            val showName = show.optString("name", relatedSeriesTitle).trim().ifBlank { relatedSeriesTitle }
            val status = show.optString("status", "").trim()
            val imageObj = show.optJSONObject("image")
            val posterUrl = imageObj?.optString("original", "")?.takeIf { it.isNotBlank() && it != "null" }
                ?: imageObj?.optString("medium", "")?.takeIf { it.isNotBlank() && it != "null" }
                ?: fallbackPosterUrl

            val embedded = show.optJSONObject("_embedded")
            val prevEp = embedded?.optJSONObject("previousepisode")
            val nextEp = embedded?.optJSONObject("nextepisode")
            val results = mutableListOf<SeriesNewsItem>()

            // 1. Recently aired episode (within last 14 days)
            if (prevEp != null) {
                val airMs = parseIsoTimestampMs(prevEp.optString("airstamp", ""))
                    ?: parseIsoDateMs(prevEp.optString("airdate", ""))
                if (airMs != null && airMs <= nowMs && nowMs - airMs <= RECENT_EPISODE_WINDOW_MS) {
                    val season = prevEp.optInt("season", 1)
                    val ep = prevEp.optInt("number", 0)
                    val epTitle = prevEp.optString("name", "").trim()
                    val code = if (ep > 0) "S%02dE%02d".format(season, ep) else "Nuovo episodio"
                    val daysAgo = ((nowMs - airMs) / DAY_MS).toInt()
                    val whenLabel = when (daysAgo) {
                        0 -> "Uscito oggi"
                        1 -> "Uscito ieri"
                        else -> "Uscito $daysAgo giorni fa"
                    }
                    results.add(
                        SeriesNewsItem(
                            id = "tvmaze_prev_${showId}_${season}_$ep",
                            relatedSeriesTitle = relatedSeriesTitle,
                            headline = "Nuovo episodio: $code${epTitle.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""}",
                            newReleaseTitle = showName,
                            mediaType = MediaType.TV_SERIES,
                            kind = NewsKind.NEW_EPISODE,
                            origin = origin,
                            dateLabel = whenLabel,
                            summary = "$showName: l'episodio $code è appena uscito (${formatEpochDateItalian(airMs)}).",
                            posterUrl = posterUrl,
                            episodeNumber = ep.takeIf { it > 0 }?.toLong(),
                            isNewSequelOrMovie = false,
                            existingMediaItemId = existingMediaItemId,
                            releaseTimestampMs = airMs
                        )
                    )
                }
            }

            // 2. Upcoming scheduled episode
            if (nextEp != null) {
                val airMs = parseIsoTimestampMs(nextEp.optString("airstamp", ""))
                    ?: parseIsoDateMs(nextEp.optString("airdate", ""))
                if (airMs != null && airMs >= nowMs - DAY_MS) {
                    val season = nextEp.optInt("season", 1)
                    val ep = nextEp.optInt("number", 0)
                    val epTitle = nextEp.optString("name", "").trim()
                    val code = if (ep > 0) "S%02dE%02d".format(season, ep) else "Prossimo episodio"
                    val secUntil = ((airMs - nowMs) / 1000L).coerceAtLeast(0L)
                    results.add(
                        SeriesNewsItem(
                            id = "tvmaze_next_${showId}_${season}_$ep",
                            relatedSeriesTitle = relatedSeriesTitle,
                            headline = "$code in uscita ${formatCountdownItalian(secUntil)}",
                            newReleaseTitle = showName,
                            mediaType = MediaType.TV_SERIES,
                            kind = if (secUntil <= 24L * 3600L) NewsKind.NEW_EPISODE else NewsKind.UPCOMING_EPISODE,
                            origin = origin,
                            dateLabel = "$code • ${formatEpochDateItalian(airMs)}",
                            summary = "$showName: prossimo episodio $code${epTitle.takeIf { it.isNotBlank() }?.let { " («$it»)" } ?: ""} previsto il ${formatEpochDateItalian(airMs)}.",
                            posterUrl = posterUrl,
                            episodeNumber = ep.takeIf { it > 0 }?.toLong(),
                            isNewSequelOrMovie = false,
                            existingMediaItemId = existingMediaItemId,
                            releaseTimestampMs = airMs
                        )
                    )
                }
            }

            // 3. Active series without an exact next airdate yet -> Renewed / New season in production
            if (results.isEmpty() && (
                    status.equals("Running", ignoreCase = true) ||
                        status.equals("In Development", ignoreCase = true) ||
                        status.equals("To Be Determined", ignoreCase = true)
                    )
            ) {
                val isDev = status.equals("In Development", ignoreCase = true)
                results.add(
                    SeriesNewsItem(
                        id = "tvmaze_status_$showId",
                        relatedSeriesTitle = relatedSeriesTitle,
                        headline = if (isDev) "Serie in sviluppo: $showName" else "Nuova stagione in arrivo",
                        newReleaseTitle = showName,
                        mediaType = MediaType.TV_SERIES,
                        kind = NewsKind.IN_PRODUCTION,
                        origin = origin,
                        dateLabel = if (isDev) "In sviluppo" else "Serie rinnovata",
                        summary = if (isDev) {
                            "$showName è attualmente in produzione. Ti avviseremo appena esce la data del primo episodio."
                        } else {
                            "$showName è ancora in corso/rinnovata: nuovi episodi in arrivo prossimamente."
                        },
                        posterUrl = posterUrl,
                        isNewSequelOrMovie = false,
                        existingMediaItemId = existingMediaItemId,
                        releaseTimestampMs = null
                    )
                )
            }

            return results.take(2)
        }

        internal fun deduplicateAndSortNews(items: List<SeriesNewsItem>): List<SeriesNewsItem> {
            val seen = mutableSetOf<String>()
            return items
                .sortedWith(
                    compareBy<SeriesNewsItem> { it.kind.sortRank }
                        .thenBy { it.origin.ordinal }
                        .thenBy { it.releaseTimestampMs ?: Long.MAX_VALUE }
                )
                .filter { item ->
                    val dedupKey = "${item.kind.name}|${normalizeTitle(item.newReleaseTitle)}|${item.episodeNumber ?: 0L}"
                    seen.add(dedupKey)
                }
        }

        internal fun formatCountdownItalian(secondsUntil: Long): String {
            if (secondsUntil <= 0L) return "oggi"
            val hours = secondsUntil / 3600L
            val days = hours / 24L
            return when {
                hours < 24L -> "oggi"
                days == 1L -> "domani"
                days < 14L -> "tra $days giorni"
                days < 60L -> "tra ${days / 7L} settimane"
                else -> "tra ${days / 30L} mesi"
            }
        }

        internal fun formatAniListFuzzyDate(dateObj: JSONObject?): String? {
            if (dateObj == null) return null
            val year = dateObj.optInt("year", 0)
            if (year <= 0) return null
            val month = dateObj.optInt("month", 0)
            val day = dateObj.optInt("day", 0)
            return when {
                month in 1..12 && day in 1..31 -> "$day ${MONTHS_IT[month - 1]} $year"
                month in 1..12 -> "${MONTHS_IT[month - 1]} $year"
                else -> "$year"
            }
        }

        private fun aniListFuzzyDateToEpochMs(dateObj: JSONObject?): Long? {
            if (dateObj == null) return null
            val year = dateObj.optInt("year", 0)
            if (year <= 0) return null
            val month = dateObj.optInt("month", 6).coerceIn(1, 12)
            val day = dateObj.optInt("day", 15).coerceIn(1, 28)
            val cal = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
                set(year, month - 1, day, 12, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }
            return cal.timeInMillis
        }

        internal fun formatEpochDateItalian(epochMs: Long): String {
            val cal = Calendar.getInstance().apply { timeInMillis = epochMs }
            val day = cal.get(Calendar.DAY_OF_MONTH)
            val month = cal.get(Calendar.MONTH).coerceIn(0, 11)
            val year = cal.get(Calendar.YEAR)
            return "$day ${MONTHS_IT[month]} $year"
        }

        private fun parseIsoTimestampMs(iso: String?): Long? {
            val clean = iso?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
            return runCatching { Instant.parse(clean).toEpochMilli() }.getOrNull()
        }

        private fun parseIsoDateMs(dateStr: String?): Long? {
            val clean = dateStr?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
            return runCatching {
                LocalDate.parse(clean).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            }.getOrNull()
        }

        internal fun normalizeTitle(value: String): String =
            value.lowercase(Locale.ROOT)
                .replace(Regex("""[^a-z0-9\s]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()

        private fun extractCoreTokens(value: String): List<String> =
            normalizeTitle(value)
                .split(" ")
                .filter { it.length >= 3 && it !in STOP_WORDS }

        private fun matchesFranchiseTokens(
            candidateText: String,
            primaryTokens: List<String>,
            altTokens1: List<String>,
            altTokens2: List<String>
        ): Boolean {
            val normCand = normalizeTitle(candidateText)
            if (normCand.isEmpty()) return false
            val tokenSets = listOf(primaryTokens, altTokens1, altTokens2).filter { it.isNotEmpty() }
            return tokenSets.any { tokens ->
                val required = tokens.take(3)
                required.isNotEmpty() && required.all { tok -> tok in normCand }
            }
        }

        private val STOP_WORDS = setOf(
            "the", "and", "for", "with", "season", "part", "movie", "film", "anime", "series",
            "del", "della", "delle", "degli", "con", "per", "una", "uno"
        )
    }
}
