package com.example.data.remote

import com.example.data.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeriesNewsServiceTest {

    private val nowMs = 1_796_370_000_000L // ~Dec 2026

    @Test
    fun `AniList parser detects upcoming sequel movie for watched Demon Slayer`() {
        val sampleJson = """
            {
              "data": {
                "Page": {
                  "media": [
                    {
                      "id": 101922,
                      "title": { "romaji": "Kimetsu no Yaiba", "english": "Demon Slayer: Kimetsu no Yaiba" },
                      "format": "TV",
                      "status": "FINISHED",
                      "episodes": 26,
                      "startDate": { "year": 2019, "month": 4, "day": 6 },
                      "coverImage": { "large": "https://img.anilist.co/s1.jpg" },
                      "relations": {
                        "edges": [
                          {
                            "relationType": "SEQUEL",
                            "node": {
                              "id": 178788,
                              "type": "ANIME",
                              "title": {
                                "romaji": "Kimetsu no Yaiba: Mugenjou-hen",
                                "english": "Demon Slayer: Kimetsu no Yaiba Infinity Castle"
                              },
                              "format": "MOVIE",
                              "status": "NOT_YET_RELEASED",
                              "episodes": 1,
                              "startDate": { "year": 2027, "month": 3, "day": 14 },
                              "coverImage": { "extraLarge": "https://img.anilist.co/movie.jpg" }
                            }
                          }
                        ]
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val items = SeriesNewsService.parseAniListNewsResponse(
            rawJson = sampleJson,
            relatedSeriesTitle = "Demon Slayer",
            origin = NewsSourceOrigin.WATCHED,
            fallbackPosterUrl = null,
            existingMediaItemId = "media_1",
            trackedTitlesLower = setOf("demon slayer"),
            nowMs = nowMs
        )

        assertEquals(1, items.size)
        val movieNews = items.first()
        assertEquals(NewsKind.NEW_MOVIE, movieNews.kind)
        assertEquals(MediaType.MOVIE, movieNews.mediaType)
        assertEquals(NewsSourceOrigin.WATCHED, movieNews.origin)
        assertTrue(movieNews.newReleaseTitle.contains("Infinity Castle"))
        assertTrue(movieNews.isNewSequelOrMovie)
        assertEquals("Uscita: 14 Mar 2027", movieNews.dateLabel)
        assertEquals("https://img.anilist.co/movie.jpg", movieNews.posterUrl)
    }

    @Test
    fun `AniList parser detects live upcoming airing episode`() {
        val inThreeDaysSec = (nowMs / 1000L) + 3L * 24L * 3600L
        val sampleJson = """
            {
              "data": {
                "Page": {
                  "media": [
                    {
                      "id": 21,
                      "title": { "romaji": "ONE PIECE", "english": "One Piece" },
                      "format": "TV",
                      "status": "RELEASING",
                      "episodes": null,
                      "coverImage": { "large": "https://img.anilist.co/op.jpg" },
                      "nextAiringEpisode": {
                        "episode": 1150,
                        "airingAt": $inThreeDaysSec,
                        "timeUntilAiring": ${3L * 24L * 3600L}
                      },
                      "relations": { "edges": [] }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val items = SeriesNewsService.parseAniListNewsResponse(
            rawJson = sampleJson,
            relatedSeriesTitle = "One Piece",
            origin = NewsSourceOrigin.WATCHING,
            fallbackPosterUrl = null,
            existingMediaItemId = "media_op",
            trackedTitlesLower = setOf("one piece"),
            nowMs = nowMs
        )

        assertEquals(1, items.size)
        val epNews = items.first()
        assertEquals(NewsKind.UPCOMING_EPISODE, epNews.kind)
        assertEquals(1150L, epNews.episodeNumber)
        assertTrue(epNews.headline.contains("1150"))
    }

    @Test
    fun `TVMaze parser detects renewed series in production when no next episode date yet`() {
        val sampleJson = """
            {
              "id": 44933,
              "name": "Severance",
              "status": "Running",
              "image": { "original": "https://static.tvmaze.com/severance.jpg" },
              "_embedded": {
                "previousepisode": {
                  "season": 2,
                  "number": 10,
                  "name": "Cold Harbor",
                  "airdate": "2025-03-21"
                }
              }
            }
        """.trimIndent()

        val items = SeriesNewsService.parseTvMazeNewsResponse(
            rawJson = sampleJson,
            relatedSeriesTitle = "Severance",
            origin = NewsSourceOrigin.WATCHED,
            fallbackPosterUrl = null,
            existingMediaItemId = "media_sev",
            nowMs = nowMs
        )

        assertEquals(1, items.size)
        assertEquals(NewsKind.IN_PRODUCTION, items.first().kind)
        assertEquals("https://static.tvmaze.com/severance.jpg", items.first().posterUrl)
    }

    @Test
    fun `deduplicateAndSortNews orders episodes before movies and seasons`() {
        val season = SeriesNewsItem(
            id = "1",
            relatedSeriesTitle = "Frieren",
            headline = "Stagione 2",
            newReleaseTitle = "Frieren S2",
            mediaType = MediaType.ANIME,
            kind = NewsKind.NEW_SEASON,
            origin = NewsSourceOrigin.WATCHED,
            dateLabel = "2027",
            summary = "Nuova stagione",
            posterUrl = null
        )
        val movie = season.copy(
            id = "2",
            newReleaseTitle = "Demon Slayer Movie",
            kind = NewsKind.NEW_MOVIE
        )
        val episode = season.copy(
            id = "3",
            newReleaseTitle = "One Piece",
            kind = NewsKind.NEW_EPISODE,
            episodeNumber = 1150L
        )
        val duplicateEpisode = episode.copy(id = "4")

        val sorted = SeriesNewsService.deduplicateAndSortNews(
            listOf(season, movie, episode, duplicateEpisode)
        )
        assertEquals(3, sorted.size)
        assertEquals(NewsKind.NEW_EPISODE, sorted[0].kind)
        assertEquals(NewsKind.NEW_MOVIE, sorted[1].kind)
        assertEquals(NewsKind.NEW_SEASON, sorted[2].kind)
    }
}
