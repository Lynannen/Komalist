package com.example.voice

import com.example.data.ai.VoiceActionType
import com.example.data.model.FeedbackVote
import com.example.data.model.MediaItem
import com.example.data.model.MediaType
import com.example.data.model.Recommendation
import com.example.data.model.WatchStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ItalianVoiceIntentExtractorTest {

    private val sampleLibrary = listOf(
        MediaItem(
            id = "naruto_1",
            title = "Naruto",
            mediaType = MediaType.ANIME.name,
            watchStatus = WatchStatus.WATCHING.name,
            currentEpisode = 42,
            totalEpisodes = 220
        ),
        MediaItem(
            id = "aot_2",
            title = "Attack on Titan",
            mediaType = MediaType.ANIME.name,
            watchStatus = WatchStatus.WATCHING.name,
            currentEpisode = 10,
            totalEpisodes = 89
        )
    )

    private val sampleRecs = listOf(
        Recommendation(id = "slot_0", slotIndex = 0, title = "Vinland Saga", mediaType = MediaType.ANIME.name),
        Recommendation(id = "slot_1", slotIndex = 1, title = "Severance", mediaType = MediaType.TV_SERIES.name)
    )

    @Test
    fun extractsAddToPlanToWatchCommand() {
        val result = ItalianVoiceIntentExtractor.extract(
            rawTranscript = "Aggiungi One Piece alla lista da guardare",
            trackedItems = sampleLibrary,
            currentRecommendations = sampleRecs
        )
        assertNotNull(result)
        assertEquals(VoiceActionType.ADD_ITEM, result!!.action)
        assertEquals("One Piece", result.title)
        assertEquals(WatchStatus.PLAN_TO_WATCH, result.watchStatus)
    }

    @Test
    fun extractsEpisodeUpdateForTrackedTitle() {
        val result = ItalianVoiceIntentExtractor.extract(
            rawTranscript = "Aggiorna episodio di Naruto all'episodio 50",
            trackedItems = sampleLibrary,
            currentRecommendations = sampleRecs
        )
        assertNotNull(result)
        assertEquals(VoiceActionType.UPDATE_EPISODE, result!!.action)
        assertEquals("naruto_1", result.existingItemId)
        assertEquals("Naruto", result.title)
        assertEquals(50L, result.episodeNumber)
    }

    @Test
    fun extractsNaturalArrivedAtEpisodePhrase() {
        val result = ItalianVoiceIntentExtractor.extract(
            rawTranscript = "Sono arrivato all'episodio 22 di Attack on Titan",
            trackedItems = sampleLibrary,
            currentRecommendations = sampleRecs
        )
        assertNotNull(result)
        assertEquals(VoiceActionType.UPDATE_EPISODE, result!!.action)
        assertEquals("aot_2", result.existingItemId)
        assertEquals(22L, result.episodeNumber)
    }

    @Test
    fun extractsWatchedMovieWithRating() {
        val result = ItalianVoiceIntentExtractor.extract(
            rawTranscript = "Ho visto il film Interstellar voto 10",
            trackedItems = sampleLibrary,
            currentRecommendations = sampleRecs
        )
        assertNotNull(result)
        assertEquals(VoiceActionType.ADD_ITEM, result!!.action)
        assertEquals("Interstellar", result.title)
        assertEquals(MediaType.MOVIE, result.mediaType)
        assertEquals(WatchStatus.WATCHED, result.watchStatus)
        assertEquals(10L, result.rating)
    }

    @Test
    fun extractsRecommendationRequestBasedOnAnime() {
        val result = ItalianVoiceIntentExtractor.extract(
            rawTranscript = "Consigliami anime simili a Death Note",
            trackedItems = sampleLibrary,
            currentRecommendations = sampleRecs
        )
        assertNotNull(result)
        assertEquals(VoiceActionType.RECOMMEND, result!!.action)
        assertEquals("Death Note", result.basedOnTitle)
        assertEquals(MediaType.ANIME, result.mediaType)
    }

    @Test
    fun extractsThumbsUpVoteOnSuggestionSlot() {
        val result = ItalianVoiceIntentExtractor.extract(
            rawTranscript = "Metti pollice in su al primo consiglio",
            trackedItems = sampleLibrary,
            currentRecommendations = sampleRecs
        )
        assertNotNull(result)
        assertEquals(VoiceActionType.VOTE_SUGGESTION, result!!.action)
        assertEquals(0, result.suggestionSlotIndex)
        assertEquals(FeedbackVote.UP, result.vote)
    }

    @Test
    fun delegatesConversationalDiscoveryToGemini() {
        val result = ItalianVoiceIntentExtractor.extract(
            rawTranscript = "Guarda, sto cercando un anime con dei robottoni, però con grafica moderna e che parli del Giappone moderno",
            trackedItems = sampleLibrary,
            currentRecommendations = sampleRecs
        )
        org.junit.Assert.assertNull(result)
    }

    @Test
    fun extractsEpisodeNumberFromItalianAlreadyWatchedSpeech() {
        assertEquals(
            24L,
            com.example.ui.components.extractEpisodeNumberFromItalianSpeech("Sono arrivato all'episodio 24")
        )
        assertEquals(
            12L,
            com.example.ui.components.extractEpisodeNumberFromItalianSpeech("Episodio dodici")
        )
        assertEquals(
            7L,
            com.example.ui.components.extractEpisodeNumberFromItalianSpeech("Alla puntata 7")
        )
    }
}
