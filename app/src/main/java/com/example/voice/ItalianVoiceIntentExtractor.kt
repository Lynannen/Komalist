package com.example.voice

import com.example.data.ai.ParsedVoiceCommand
import com.example.data.ai.VoiceActionType
import com.example.data.model.FeedbackVote
import com.example.data.model.MediaItem
import com.example.data.model.MediaType
import com.example.data.model.Recommendation
import com.example.data.model.WatchStatus

/**
 * Deterministic, low-latency Italian voice intent & entity extractor.
 *
 * Parses structured commands locally in <1ms before falling back to Gemini AI for complex or
 * conversational phrasing. Supports natural Italian commands such as:
 * - "Aggiungi One Piece alla lista da guardare"
 * - "Aggiorna episodio di Naruto all'episodio 50"
 * - "Sono arrivato all'episodio 14 di Attack on Titan"
 * - "Ho visto un altro episodio di Jujutsu Kaisen"
 * - "Ho finito Interstellar voto 10"
 * - "Elimina Bleach dalla lista"
 * - "Consigliami 3 anime simili a Death Note"
 * - "Pollice in su al primo consiglio"
 */
object ItalianVoiceIntentExtractor {

    private val RATING_REGEX = Regex(
        """(?i)(?:\bcon\s+)?(?:voto|valutazione|punteggio)\s*(?:di\s*)?(\d{1,2})(?:\s*(?:/|su)\s*10)?"""
    )

    private val EPISODE_TARGET_REGEX = Regex(
        """(?i)(?:all['’]\s*episodio|alla\s+puntata|episodio|puntata|ep\.?)\s*(?:numero\s*)?(\d{1,4})"""
    )

    private val EPISODE_COMMAND_PATTERNS = listOf(
        // "Aggiorna episodio di Naruto all'episodio 50" / "Imposta episodio di Naruto a 50"
        Regex("""(?i)^(?:aggiorna|modifica|imposta|porta|metti|cambia)\s+(?:il\s+numero\s+di\s+|l['’]\s*)?(?:episodio|episodi|puntata|puntate)\s+(?:di\s+)?(.+?)\s+(?:all['’]\s*episodio|alla\s+puntata|a(?:l|ll['’])?\s*(?:episodio|puntata)?|numero)\s*(\d{1,4})\b.*"""),
        // "Sono arrivato all'episodio 50 di Naruto" / "Arrivato alla puntata 12 di One Piece"
        Regex("""(?i)^(?:sono\s+)?arrivat[oa]\s+(?:all['’]\s*episodio|alla\s+puntata|al\s*numero|a)\s*(\d{1,4})\s+(?:di\s+)(.+)$"""),
        // "Naruto episodio 50" / "One Piece puntata 1050"
        Regex("""(?i)^(.+?)\s+(?:all['’]\s*episodio|alla\s+puntata|episodio|puntata|ep\.?)\s*(\d{1,4})\b.*""")
    )

    private val INCREMENT_EPISODE_REGEX = Regex(
        """(?i)^(?:ho\s+visto\s+(?:un\s+altro|un['’]altra|il\s+prossimo)\s+(?:episodio|puntata)|avanza\s+di\s+(?:un|1)\s+(?:episodio|puntata)|pi[uù]\s*1\s+(?:episodio|puntata))\s+(?:di\s+)?(.+)$"""
    )

    private val ADD_COMMAND_REGEX = Regex(
        """(?i)^(?:aggiungi|inserisci|metti|segna|salva)\s+(.+)$"""
    )

    private val WANT_TO_WATCH_REGEX = Regex(
        """(?i)^(?:voglio\s+guardare|vorrei\s+guardare|vorrei\s+vedere|devo\s+vedere)\s+(.+)$"""
    )

    private val WATCHED_COMMAND_REGEX = Regex(
        """(?i)^(?:ho\s+visto|ho\s+finito(?:\s+di\s+vedere|\s+di\s+guardare)?|ho\s+completato)\s+(.+)$"""
    )

    private val DELETE_COMMAND_REGEX = Regex(
        """(?i)^(?:elimina|rimuovi|cancella|togli)\s+(.+?)(?:\s+dalla\s+lista.*)?$"""
    )

    private val RECOMMEND_SIMILAR_REGEX = Regex(
        """(?i).*(?:consigliami|suggeriscimi|dammi\s+(?:dei\s+|3\s+|tre\s+)?consigli|cosa\s+(?:posso\s+|mi\s+consigli\s+di\s+)?guardare).*?(?:simil[ei]\s+a(?:d|l|llo|lla|gli|lle)?|come|in\s+base\s+a(?:d|l|llo|lla)?|dopo(?:\s+aver\s+visto)?)\s+(.+)$"""
    )

    private val RECOMMEND_GENERIC_REGEX = Regex(
        """(?i)^(?:consigliami|suggeriscimi|dammi\s+(?:dei\s+|3\s+|tre\s+)?consigli|aggiorna\s+i\s+consigli|nuovi\s+consigli|cosa\s+guardo)\b.*$"""
    )

    private val VOTE_SUGGESTION_REGEX = Regex(
        """(?i).*(pollice\s+in\s+(?:su|gi[uù])|mi\s+piace|non\s+mi\s+piace|scarta|approva).*?(primo|secondo|terzo|1|2|3|consiglio|suggerimento).*"""
    )

    private val ADD_SUGGESTION_REGEX = Regex(
        """(?i)^(?:aggiungi|salva|metti)\s+(?:il\s+)?(primo|secondo|terzo|1|2|3)[°º]?\s+(?:consiglio|suggerimento).*$"""
    )

    /**
     * Attempts deterministic local intent and entity extraction.
     * Returns null when the utterance is ambiguous or complex so Gemini AI can handle it.
     */
    fun extract(
        rawTranscript: String,
        trackedItems: List<MediaItem>,
        currentRecommendations: List<Recommendation>
    ): ParsedVoiceCommand? {
        val text = rawTranscript.trim().replace(Regex("\\s+"), " ")
        if (text.isEmpty()) return null

        // 1. Vote on Top-3 suggestion ("Pollice in su al primo consiglio")
        VOTE_SUGGESTION_REGEX.matchEntire(text)?.let { match ->
            val sentiment = match.groupValues[1].lowercase()
            val vote = if ("giù" in sentiment || "giu" in sentiment || "non mi piace" in sentiment || "scarta" in sentiment) {
                FeedbackVote.DOWN
            } else {
                FeedbackVote.UP
            }
            val slotIndex = parseSlotIndex(text) ?: matchRecommendationSlotByTitle(text, currentRecommendations)
            if (slotIndex != null) {
                val targetTitle = currentRecommendations.firstOrNull { it.slotIndex.toInt() == slotIndex }?.title
                return ParsedVoiceCommand(
                    action = VoiceActionType.VOTE_SUGGESTION,
                    title = targetTitle,
                    suggestionSlotIndex = slotIndex,
                    vote = vote,
                    assistantReply = if (vote == FeedbackVote.UP) {
                        "Pollice in su per il consiglio #${slotIndex + 1}!"
                    } else {
                        "Consiglio #${slotIndex + 1} scartato, cerco un sostituto!"
                    }
                )
            }
        }

        // 2. Add Top-3 suggestion directly ("Aggiungi il primo consiglio")
        ADD_SUGGESTION_REGEX.matchEntire(text)?.let {
            val slotIndex = parseSlotIndex(text)
            if (slotIndex != null) {
                val targetTitle = currentRecommendations.firstOrNull { it.slotIndex.toInt() == slotIndex }?.title
                return ParsedVoiceCommand(
                    action = VoiceActionType.ADD_SUGGESTION,
                    title = targetTitle,
                    suggestionSlotIndex = slotIndex,
                    assistantReply = "Aggiungo il consiglio #${slotIndex + 1} alla lista Da guardare!"
                )
            }
        }

        // 3. Recommendations based on an anime/movie/series ("Consigliami qualcosa simile a Death Note")
        RECOMMEND_SIMILAR_REGEX.matchEntire(text)?.let { match ->
            val anchor = cleanTitleFragment(match.groupValues[1])
            if (anchor.isNotEmpty()) {
                val preferredType = detectExplicitMediaType(text)
                return ParsedVoiceCommand(
                    action = VoiceActionType.RECOMMEND,
                    basedOnTitle = anchor,
                    mediaType = preferredType,
                    assistantReply = "Cerco 3 nuovi consigli simili a $anchor!"
                )
            }
        }
        if (RECOMMEND_GENERIC_REGEX.matches(text)) {
            return ParsedVoiceCommand(
                action = VoiceActionType.RECOMMEND,
                mediaType = detectExplicitMediaType(text),
                assistantReply = "Aggiorno i 3 consigli in base ai tuoi gusti!"
            )
        }

        // 4. Delete command ("Elimina Bleach dalla lista")
        DELETE_COMMAND_REGEX.matchEntire(text)?.let { match ->
            val rawTitle = cleanTitleFragment(match.groupValues[1])
            if (rawTitle.isNotEmpty()) {
                val existing = findBestTrackedMatch(rawTitle, trackedItems)
                return ParsedVoiceCommand(
                    action = VoiceActionType.DELETE_ITEM,
                    title = existing?.title ?: rawTitle,
                    existingItemId = existing?.id,
                    assistantReply = "Rimuovo ${existing?.title ?: rawTitle} dalla lista."
                )
            }
        }

        // 5. Increment +1 episode ("Ho visto un altro episodio di One Piece")
        INCREMENT_EPISODE_REGEX.matchEntire(text)?.let { match ->
            val rawTitle = cleanTitleFragment(match.groupValues[1])
            if (rawTitle.isNotEmpty()) {
                val existing = findBestTrackedMatch(rawTitle, trackedItems)
                return ParsedVoiceCommand(
                    action = VoiceActionType.UPDATE_EPISODE,
                    title = existing?.title ?: rawTitle,
                    existingItemId = existing?.id,
                    episodeDelta = 1L,
                    assistantReply = "Avanzo di 1 episodio su ${existing?.title ?: rawTitle}!"
                )
            }
        }

        // 6. Explicit episode update ("Aggiorna episodio di Naruto all'episodio 50")
        for ((index, pattern) in EPISODE_COMMAND_PATTERNS.withIndex()) {
            val match = pattern.matchEntire(text) ?: continue
            val (rawTitlePart, epStr) = if (index == 1) {
                match.groupValues[2] to match.groupValues[1]
            } else {
                match.groupValues[1] to match.groupValues[2]
            }
            val episodeNum = epStr.toLongOrNull() ?: continue
            val title = cleanTitleFragment(rawTitlePart)
            if (title.isEmpty()) continue
            val existing = findBestTrackedMatch(title, trackedItems)
            return ParsedVoiceCommand(
                action = VoiceActionType.UPDATE_EPISODE,
                title = existing?.title ?: title,
                existingItemId = existing?.id,
                mediaType = existing?.resolvedType() ?: detectExplicitMediaType(text) ?: MediaType.ANIME,
                episodeNumber = episodeNum,
                assistantReply = "${existing?.title ?: title} aggiornato all'episodio $episodeNum!"
            )
        }

        // 7. Add command ("Aggiungi One Piece alla lista da guardare")
        ADD_COMMAND_REGEX.matchEntire(text)?.let { match ->
            return parseAddOrUpdatePayload(
                payload = match.groupValues[1],
                defaultStatus = WatchStatus.PLAN_TO_WATCH,
                trackedItems = trackedItems
            )
        }

        // 8. "Voglio guardare One Piece"
        WANT_TO_WATCH_REGEX.matchEntire(text)?.let { match ->
            return parseAddOrUpdatePayload(
                payload = match.groupValues[1],
                defaultStatus = WatchStatus.PLAN_TO_WATCH,
                trackedItems = trackedItems
            )
        }

        // 9. "Ho visto Interstellar voto 10" / "Ho finito Attack on Titan"
        WATCHED_COMMAND_REGEX.matchEntire(text)?.let { match ->
            return parseAddOrUpdatePayload(
                payload = match.groupValues[1],
                defaultStatus = WatchStatus.WATCHED,
                trackedItems = trackedItems
            )
        }

        return null
    }

    private fun parseAddOrUpdatePayload(
        payload: String,
        defaultStatus: WatchStatus,
        trackedItems: List<MediaItem>
    ): ParsedVoiceCommand? {
        var working = payload.trim()

        val rating = RATING_REGEX.find(working)?.let { m ->
            working = working.removeRange(m.range).trim()
            m.groupValues[1].toLongOrNull()?.coerceIn(1L, 10L)
        }

        val episode = EPISODE_TARGET_REGEX.find(working)?.let { m ->
            working = working.removeRange(m.range).trim()
            m.groupValues[1].toLongOrNull()?.coerceIn(0L, 10_000L)
        }

        val status = detectWatchStatus(working) ?: if (episode != null && episode > 0L) {
            WatchStatus.WATCHING
        } else {
            defaultStatus
        }

        val mediaType = detectExplicitMediaType(working)

        // Strip trailing status / list clauses from the entity title
        working = working
            .replace(Regex("""(?i)\b(?:alla|nella|tra\s+la|in)\s+(?:mia\s+)?lista(?:\s+dei|\s+degli|\s+delle)?\b.*$"""), "")
            .replace(Regex("""(?i)\b(?:agli|ai|alle|nei|negli|nelle|tra\s+i|tra\s+gli|tra\s+le|come)\s+(?:anime|film|serie(?:\s+tv)?|titoli)\b.*$"""), "")
            .replace(Regex("""(?i)\b(?:da\s+guardare|da\s+vedere|che\s+voglio\s+guardare|che\s+sto\s+guardando|in\s+corso|che\s+ho\s+visto|visti|vist[oa]|completat[oi])\b.*$"""), "")
            .replace(Regex("""(?i)\b(?:sono\s+arrivat[oa]|sono|con)\s*$"""), "")
            .trim()

        val title = cleanTitleFragment(working)
        if (title.isEmpty()) return null

        val existing = findBestTrackedMatch(title, trackedItems)
        val action = if (existing != null) VoiceActionType.EDIT_ITEM else VoiceActionType.ADD_ITEM
        val resolvedTitle = existing?.title ?: title

        val reply = when (action) {
            VoiceActionType.EDIT_ITEM -> "\"$resolvedTitle\" aggiornato in ${status.labelIt}!"
            else -> "\"$resolvedTitle\" aggiunto in ${status.labelIt}!"
        }

        return ParsedVoiceCommand(
            action = action,
            title = resolvedTitle,
            existingItemId = existing?.id,
            mediaType = mediaType ?: existing?.resolvedType() ?: MediaType.ANIME,
            watchStatus = status,
            episodeNumber = episode,
            rating = rating,
            assistantReply = reply
        )
    }

    private fun detectWatchStatus(text: String): WatchStatus? {
        val lower = text.lowercase()
        return when {
            Regex("""\b(?:da\s+guardare|da\s+vedere|voglio\s+guardare|vorrei\s+guardare|watchlist)\b""").containsMatchIn(lower) ->
                WatchStatus.PLAN_TO_WATCH
            Regex("""\b(?:sto\s+guardando|stiamo\s+guardando|in\s+corso|watching)\b""").containsMatchIn(lower) ->
                WatchStatus.WATCHING
            Regex("""\b(?:ho\s+visto|visti|visto|vista|finito|finita|completati|completato|completata)\b""").containsMatchIn(lower) ->
                WatchStatus.WATCHED
            else -> null
        }
    }

    private fun detectExplicitMediaType(text: String): MediaType? {
        val lower = text.lowercase()
        return when {
            Regex("""\b(?:serie\s+tv|serie\s+televisiv[ae]|telefilm|serie)\b""").containsMatchIn(lower) ->
                MediaType.TV_SERIES
            Regex("""\b(?:film|pellicola|lungometraggio)\b""").containsMatchIn(lower) ->
                MediaType.MOVIE
            Regex("""\b(?:anime|cartone|manga)\b""").containsMatchIn(lower) ->
                MediaType.ANIME
            else -> null
        }
    }

    private fun parseSlotIndex(text: String): Int? {
        val lower = text.lowercase()
        return when {
            Regex("""\b(?:primo|prima|1[°º]?)\b""").containsMatchIn(lower) -> 0
            Regex("""\b(?:secondo|seconda|2[°º]?)\b""").containsMatchIn(lower) -> 1
            Regex("""\b(?:terzo|terza|3[°º]?)\b""").containsMatchIn(lower) -> 2
            else -> null
        }
    }

    private fun matchRecommendationSlotByTitle(
        text: String,
        recommendations: List<Recommendation>
    ): Int? {
        val lower = text.lowercase()
        return recommendations.firstOrNull { rec ->
            rec.title.isNotBlank() && lower.contains(rec.title.lowercase())
        }?.slotIndex?.toInt()
    }

    private fun cleanTitleFragment(raw: String): String {
        val stripped = raw
            .trim()
            .trim(',', '.', ';', ':', '!', '?', '"', '«', '»', '\'', '’')
            .replace(Regex("""(?i)^(?:l['’]\s*anime|il\s+film|la\s+serie(?:\s+tv)?|il\s+titolo)\s+"""), "")
            .trim()
        if (stripped.isEmpty()) return ""
        // Preserve capitalization if user/STT already capitalized, otherwise title-case words
        return if (stripped.any { it.isUpperCase() }) {
            stripped.take(160)
        } else {
            stripped.split(" ").joinToString(" ") { word ->
                word.replaceFirstChar { ch -> ch.titlecase() }
            }.take(160)
        }
    }

    internal fun findBestTrackedMatch(queryTitle: String, items: List<MediaItem>): MediaItem? {
        val normalizedQuery = normalizeForMatch(queryTitle)
        if (normalizedQuery.isEmpty()) return null

        // 1. Exact normalized match
        items.firstOrNull { normalizeForMatch(it.title) == normalizedQuery }?.let { return it }

        // 2. Prefix or substring match (prefer closest length)
        val containsMatches = items.filter { item ->
            val normItem = normalizeForMatch(item.title)
            normItem.contains(normalizedQuery) || normalizedQuery.contains(normItem)
        }
        if (containsMatches.isNotEmpty()) {
            return containsMatches.minByOrNull { kotlin.math.abs(it.title.length - queryTitle.length) }
        }

        // 3. Tight Levenshtein match for minor Italian STT typos (distance <= 2)
        return items
            .map { it to levenshtein(normalizedQuery, normalizeForMatch(it.title)) }
            .filter { (item, dist) -> dist <= 2 && item.title.length >= 4 }
            .minByOrNull { it.second }
            ?.first
    }

    private fun normalizeForMatch(value: String): String =
        value.lowercase()
            .replace(Regex("""[^a-z0-9\s]"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    curr[j - 1] + 1,
                    prev[j] + 1,
                    prev[j - 1] + cost
                )
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }
}
