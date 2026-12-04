package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class MediaType(val labelIt: String, val shortBadge: String) {
    ANIME("Anime", "ANIME"),
    MOVIE("Film", "FILM"),
    TV_SERIES("Serie TV", "SERIE");

    companion object {
        fun fromRaw(raw: String?): MediaType =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: ANIME
    }
}

enum class WatchStatus(val labelIt: String) {
    WATCHING("Sto guardando"),
    WATCHED("Visti"),
    PLAN_TO_WATCH("Da guardare");

    companion object {
        fun fromRaw(raw: String?): WatchStatus =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: PLAN_TO_WATCH
    }
}

enum class FeedbackVote {
    UP,
    DOWN;

    companion object {
        fun fromRaw(raw: String?): FeedbackVote =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UP
    }
}

@Keep
@IgnoreExtraProperties
data class MediaItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val mediaType: String = MediaType.ANIME.name,
    val watchStatus: String = WatchStatus.PLAN_TO_WATCH.name,
    val currentEpisode: Long = 0L,
    val totalEpisodes: Long = 0L,
    val rating: Long = 0L,
    val genres: List<String> = emptyList(),
    val posterUrl: String? = null,
    val notes: String? = null,
    val releaseYear: Long? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedType(): MediaType = MediaType.fromRaw(mediaType)
    fun resolvedStatus(): WatchStatus = WatchStatus.fromRaw(watchStatus)
}

@Keep
@IgnoreExtraProperties
data class SuggestionFeedback(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val mediaType: String = MediaType.ANIME.name,
    val vote: String = FeedbackVote.UP.name,
    val reason: String? = null,
    val posterUrl: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedType(): MediaType = MediaType.fromRaw(mediaType)
    fun resolvedVote(): FeedbackVote = FeedbackVote.fromRaw(vote)
}

@Keep
@IgnoreExtraProperties
data class Recommendation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val slotIndex: Long = 0L,
    val title: String = "",
    val mediaType: String = MediaType.ANIME.name,
    val pitch: String = "",
    val basedOn: String? = null,
    val genres: List<String> = emptyList(),
    val estimatedEpisodes: Long = 0L,
    val posterUrl: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedType(): MediaType = MediaType.fromRaw(mediaType)
}
