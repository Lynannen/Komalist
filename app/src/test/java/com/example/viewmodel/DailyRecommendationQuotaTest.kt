package com.example.viewmodel

import com.example.data.model.FeedbackVote
import com.example.data.model.MediaType
import com.example.data.model.SuggestionFeedback
import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class DailyRecommendationQuotaTest {

    private val baseTimeMs = 1_750_000_000_000L
    private val oneHourMs = 60L * 60L * 1000L

    @Test
    fun `canonical top 3 slots map strictly to ANIME, TV_SERIES, MOVIE`() {
        assertEquals(MediaType.ANIME, DailyRecommendationQuota.mediaTypeForSlot(0))
        assertEquals(MediaType.TV_SERIES, DailyRecommendationQuota.mediaTypeForSlot(1))
        assertEquals(MediaType.MOVIE, DailyRecommendationQuota.mediaTypeForSlot(2))
        assertEquals(0, DailyRecommendationQuota.slotIndexForMediaType(MediaType.ANIME))
        assertEquals(1, DailyRecommendationQuota.slotIndexForMediaType(MediaType.TV_SERIES))
        assertEquals(2, DailyRecommendationQuota.slotIndexForMediaType(MediaType.MOVIE))
    }

    @Test
    fun `category tracks 0 to 3 actions and locks for 24 hours after 3rd action`() {
        val t1 = baseTimeMs
        val t2 = baseTimeMs + 5 * 60_000L
        val t3 = baseTimeMs + 10 * 60_000L

        val after0 = DailyRecommendationQuota.computeCategoryQuota(MediaType.ANIME, emptyList(), t1)
        assertEquals(3, after0.remaining)
        assertFalse(after0.isLocked)

        val after1 = DailyRecommendationQuota.computeCategoryQuota(MediaType.ANIME, listOf(t1), t1 + 1000L)
        assertEquals(2, after1.remaining)
        assertFalse(after1.isLocked)

        val after2 = DailyRecommendationQuota.computeCategoryQuota(MediaType.ANIME, listOf(t1, t2), t2 + 1000L)
        assertEquals(1, after2.remaining)
        assertFalse(after2.isLocked)

        val after3 = DailyRecommendationQuota.computeCategoryQuota(MediaType.ANIME, listOf(t1, t2, t3), t3 + oneHourMs)
        assertEquals(0, after3.remaining)
        assertTrue(after3.isLocked)
        assertEquals(t3 + DailyRecommendationQuota.COOLDOWN_MILLIS, after3.lockedUntilMs)
        assertEquals(23 * oneHourMs, after3.remainingCooldownMs(t3 + oneHourMs))
    }

    @Test
    fun `category resets all 3 actions after 24 hour cooldown elapses`() {
        val t1 = baseTimeMs
        val t2 = baseTimeMs + 1_000L
        val t3 = baseTimeMs + 2_000L
        val after24h = t3 + DailyRecommendationQuota.COOLDOWN_MILLIS + 1L

        val reset = DailyRecommendationQuota.computeCategoryQuota(
            mediaType = MediaType.MOVIE,
            eventTimestampsMs = listOf(t1, t2, t3),
            nowMs = after24h
        )
        assertEquals(0, reset.usedCount)
        assertEquals(3, reset.remaining)
        assertFalse(reset.isLocked)
        assertNull(reset.lockedUntilMs)

        // New cycle after reset counts independently
        val nextCycle1 = DailyRecommendationQuota.computeCategoryQuota(
            mediaType = MediaType.MOVIE,
            eventTimestampsMs = listOf(t1, t2, t3, after24h + 10_000L),
            nowMs = after24h + 20_000L
        )
        assertEquals(1, nextCycle1.usedCount)
        assertEquals(2, nextCycle1.remaining)
        assertFalse(nextCycle1.isLocked)
    }

    @Test
    fun `locking ANIME does not lock MOVIE or TV_SERIES and ignores library feedback`() {
        val t1 = baseTimeMs
        val t2 = baseTimeMs + 20_000L
        val t3 = baseTimeMs + 40_000L

        val feedback = listOf(
            fb("Anime 1", MediaType.ANIME, t1, "Non mi interessa"),
            fb("Anime 2", MediaType.ANIME, t2, "Lo vorrei vedere"),
            fb("Anime 3", MediaType.ANIME, t3, "Non mi piace"),
            // Library-only item feedback must NOT burn recommendation quota
            fb("Film in lista", MediaType.MOVIE, t1, "${DailyRecommendationQuota.LIBRARY_FEEDBACK_PREFIX}Non mi piace"),
            fb("Film in lista 2", MediaType.MOVIE, t2, "${DailyRecommendationQuota.LIBRARY_FEEDBACK_PREFIX}Visto"),
            fb("Film in lista 3", MediaType.MOVIE, t3, "${DailyRecommendationQuota.LIBRARY_FEEDBACK_PREFIX}Non mi interessa"),
            // 1 real recommendation feedback on TV_SERIES
            fb("Serie 1", MediaType.TV_SERIES, t1, "Lo vorrei vedere")
        )

        val quotas = DailyRecommendationQuota.computeAll(
            feedbackHistory = feedback,
            optimisticActionTimestamps = emptyMap(),
            nowMs = t3 + 5_000L
        )

        assertTrue(quotas.getValue(MediaType.ANIME).isLocked)
        assertEquals(0, quotas.getValue(MediaType.ANIME).remaining)

        assertFalse(quotas.getValue(MediaType.MOVIE).isLocked)
        assertEquals(3, quotas.getValue(MediaType.MOVIE).remaining)

        assertFalse(quotas.getValue(MediaType.TV_SERIES).isLocked)
        assertEquals(2, quotas.getValue(MediaType.TV_SERIES).remaining)
    }

    @Test
    fun `formatCooldownItalian formats hours and minutes cleanly`() {
        assertEquals("24h", DailyRecommendationQuota.formatCooldownItalian(24 * oneHourMs))
        assertEquals("23h 30m", DailyRecommendationQuota.formatCooldownItalian(23 * oneHourMs + 30 * 60_000L))
        assertEquals("45m", DailyRecommendationQuota.formatCooldownItalian(45 * 60_000L))
        assertEquals("1m", DailyRecommendationQuota.formatCooldownItalian(1_000L))
    }

    private fun fb(title: String, type: MediaType, timeMs: Long, reason: String) = SuggestionFeedback(
        id = "$title-$timeMs",
        title = title,
        mediaType = type.name,
        vote = FeedbackVote.DOWN.name,
        reason = reason,
        createdAt = Timestamp(Date(timeMs))
    )
}
