package com.example.viewmodel

import com.example.data.model.MediaType
import com.example.data.model.SuggestionFeedback

data class CategoryDailyQuota(
    val mediaType: MediaType,
    val usedCount: Int,
    val maxPerDay: Int = DailyRecommendationQuota.MAX_ACTIONS_PER_CATEGORY,
    val lockedUntilMs: Long? = null
) {
    val remaining: Int
        get() = (maxPerDay - usedCount).coerceAtLeast(0)

    val isLocked: Boolean
        get() = lockedUntilMs != null && remaining <= 0

    fun remainingCooldownMs(nowMs: Long): Long =
        lockedUntilMs?.let { (it - nowMs).coerceAtLeast(0L) } ?: 0L
}

/**
 * Pure, deterministic daily quota calculator enforcing:
 * - Fixed category slots: Slot 0 = ANIME, Slot 1 = MOVIE, Slot 2 = TV_SERIES
 * - Max 3 accept/discard recommendation actions per category per 24h cycle
 * - After the 3rd action in a category, that category locks for 24h; once 24h elapses, all 3 reset.
 */
object DailyRecommendationQuota {
    const val MAX_ACTIONS_PER_CATEGORY = 3
    const val COOLDOWN_MILLIS = 24L * 60L * 60L * 1000L
    const val LIBRARY_FEEDBACK_PREFIX = "[LISTA] "

    /**
     * Canonical Top-3 category assignment:
     * 0 -> ANIME, 1 -> TV_SERIES, 2 -> MOVIE ("Anime, Serie TV, Film").
     */
    val canonicalSlots: List<Pair<Int, MediaType>> = listOf(
        0 to MediaType.ANIME,
        1 to MediaType.TV_SERIES,
        2 to MediaType.MOVIE
    )

    fun mediaTypeForSlot(slotIndex: Int): MediaType = when (slotIndex.coerceIn(0, 2)) {
        0 -> MediaType.ANIME
        1 -> MediaType.TV_SERIES
        else -> MediaType.MOVIE
    }

    fun slotIndexForMediaType(mediaType: MediaType): Int = when (mediaType) {
        MediaType.ANIME -> 0
        MediaType.TV_SERIES -> 1
        MediaType.MOVIE -> 2
    }

    fun isRecommendationQuotaFeedback(fb: SuggestionFeedback): Boolean {
        val reason = fb.reason.orEmpty()
        return !reason.startsWith(LIBRARY_FEEDBACK_PREFIX)
    }

    fun computeAll(
        feedbackHistory: List<SuggestionFeedback>,
        optimisticActionTimestamps: Map<MediaType, List<Long>> = emptyMap(),
        nowMs: Long = System.currentTimeMillis()
    ): Map<MediaType, CategoryDailyQuota> = MediaType.entries.associateWith { type ->
        val firestoreTimestamps = feedbackHistory
            .asSequence()
            .filter { it.resolvedType() == type && isRecommendationQuotaFeedback(it) }
            .mapNotNull { fb ->
                val ts = fb.createdAt ?: fb.updatedAt
                ts?.toDate()?.time
            }
            .toList()

        // Merge local optimistic timestamps that have not yet landed in Firestore (dedup within 8s).
        val merged = firestoreTimestamps.toMutableList()
        optimisticActionTimestamps[type].orEmpty().forEach { localTs ->
            val alreadySynced = firestoreTimestamps.any { kotlin.math.abs(it - localTs) < 8_000L }
            if (!alreadySynced) {
                merged.add(localTs)
            }
        }

        computeCategoryQuota(
            mediaType = type,
            eventTimestampsMs = merged,
            nowMs = nowMs
        )
    }

    fun computeCategoryQuota(
        mediaType: MediaType,
        eventTimestampsMs: List<Long>,
        nowMs: Long
    ): CategoryDailyQuota {
        if (eventTimestampsMs.isEmpty()) {
            return CategoryDailyQuota(mediaType = mediaType, usedCount = 0, lockedUntilMs = null)
        }

        val sorted = eventTimestampsMs.sorted()
        var usedInCycle = 0
        var lockUntilMs: Long? = null

        for (ts in sorted) {
            if (lockUntilMs != null && ts >= lockUntilMs) {
                usedInCycle = 0
                lockUntilMs = null
            }
            usedInCycle++
            if (usedInCycle >= MAX_ACTIONS_PER_CATEGORY) {
                lockUntilMs = ts + COOLDOWN_MILLIS
            }
        }

        if (lockUntilMs != null && nowMs >= lockUntilMs) {
            return CategoryDailyQuota(mediaType = mediaType, usedCount = 0, lockedUntilMs = null)
        }

        return CategoryDailyQuota(
            mediaType = mediaType,
            usedCount = usedInCycle.coerceAtMost(MAX_ACTIONS_PER_CATEGORY),
            lockedUntilMs = if (usedInCycle >= MAX_ACTIONS_PER_CATEGORY) lockUntilMs else null
        )
    }

    fun formatCooldownItalian(remainingMs: Long): String {
        val totalMinutes = ((remainingMs + 59_999L) / 60_000L).coerceAtLeast(1L)
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
            hours > 0L -> "${hours}h"
            else -> "${minutes}m"
        }
    }
}
