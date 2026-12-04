package com.example.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class TrailerSearchServiceTest {

    @Test
    fun extractsDistinctItalianAndJapaneseSubItaTrailersFromYouTubeHtml() {
        val sampleHtml = """
            {"videoRenderer":{"videoId":"abc12345678","title":{"runs":[{"text":"Attack on Titan - Reaction Episodio 1"}]}}}
            {"videoRenderer":{"videoId":"ita98765432","title":{"runs":[{"text":"Attack on Titan | Trailer Ufficiale Italiano"}]}}}
            {"videoRenderer":{"videoId":"jap11223344","title":{"runs":[{"text":"Attack on Titan Official PV Trailer Giapponese Sub ITA"}]}}}
        """.trimIndent()

        val candidates = TrailerSearchService.parseYouTubeCandidatesFromHtml(sampleHtml)
        assertEquals(3, candidates.size)

        val italian = TrailerSearchService.pickBestCandidate(
            queryTitle = "Attack on Titan",
            candidates = candidates,
            preferItalian = true,
            excludeVideoId = null
        )
        assertNotNull(italian)
        assertEquals("ita98765432", italian!!.videoId)

        val japSubIta = TrailerSearchService.pickBestCandidate(
            queryTitle = "Attack on Titan",
            candidates = candidates,
            preferItalian = false,
            excludeVideoId = italian.videoId
        )
        assertNotNull(japSubIta)
        assertEquals("jap11223344", japSubIta!!.videoId)
    }

    @Test
    fun scoresExactMediaTitlesAbovePartialMatches() {
        val exact = PosterSearchService.scoreBestMatch(
            query = "Vinland Saga",
            candidates = listOf("Vinland Saga")
        )
        val unrelated = PosterSearchService.scoreBestMatch(
            query = "Vinland Saga",
            candidates = listOf("Random Documentary")
        )
        assertEquals(100, exact)
        assertEquals(0, unrelated)
    }
}
