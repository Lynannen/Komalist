package com.example.data.ai

import android.util.Log
import com.example.data.model.FeedbackVote
import com.example.data.model.MediaItem
import com.example.data.model.MediaType
import com.example.data.model.Recommendation
import com.example.data.model.SuggestionFeedback
import com.example.data.model.WatchStatus
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.SerializationException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.UnknownException
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONException
import org.json.JSONObject

data class AiRecommendationDraft(
    val title: String,
    val mediaType: MediaType,
    val pitch: String,
    val basedOn: String,
    val genres: List<String>,
    val estimatedEpisodes: Long
)

data class ConversationalChoice(
    val title: String,
    val mediaType: MediaType,
    val reason: String,
    val estimatedEpisodes: Long = 12L
)

data class VoiceChatTurn(
    val id: Long = System.nanoTime(),
    val isUser: Boolean,
    val text: String,
    val commandLabel: String? = null,
    val entityTags: List<String> = emptyList(),
    val choices: List<ConversationalChoice> = emptyList()
)

data class RecommendationDeepDetails(
    val synopsis: String,
    val toneAndMood: String,
    val genreTags: List<String>,
    val whyWatchIt: String,
    val contentWarnings: String,
    val suggestedQuestions: List<String>
)

data class TitleQaTurn(
    val id: Long = System.nanoTime(),
    val isUser: Boolean,
    val text: String
)

sealed interface PlotNarrationResult {
    data class NeuralAudio(
        val audioBytes: ByteArray,
        val mimeType: String,
        val spokenScript: String
    ) : PlotNarrationResult

    data class ExpressiveScript(
        val spokenScript: String
    ) : PlotNarrationResult
}

enum class VoiceActionType {
    ADD_ITEM,
    UPDATE_EPISODE,
    EDIT_ITEM,
    DELETE_ITEM,
    RECOMMEND,
    VOTE_SUGGESTION,
    ADD_SUGGESTION,
    CHAT_RESPONSE,
    UNKNOWN;

    companion object {
        fun fromRaw(raw: String?): VoiceActionType =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: CHAT_RESPONSE
    }
}

data class ParsedVoiceCommand(
    val action: VoiceActionType,
    val title: String? = null,
    val existingItemId: String? = null,
    val mediaType: MediaType? = null,
    val watchStatus: WatchStatus? = null,
    val episodeNumber: Long? = null,
    val episodeDelta: Long? = null,
    val totalEpisodes: Long? = null,
    val rating: Long? = null,
    val notes: String? = null,
    val basedOnTitle: String? = null,
    val suggestionSlotIndex: Int? = null,
    val vote: FeedbackVote? = null,
    val assistantReply: String = "",
    val suggestedChoices: List<ConversationalChoice> = emptyList(),
    val updateTopSuggestions: Boolean = false,
    val heardTranscript: String? = null
)

class MangaAiService {

    private val recommendationListSchema = Schema.obj(
        properties = mapOf(
            "recommendations" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "title" to Schema.string(description = "Official well-known title (English or Japanese romaji/international title so posters can be fetched easily)"),
                        "mediaType" to Schema.enumeration(
                            values = listOf("ANIME", "MOVIE", "TV_SERIES"),
                            description = "Category of the recommended title"
                        ),
                        "pitch" to Schema.string(description = "Punchy, specific Italian explanation (max 180 chars) of why the user will love this"),
                        "basedOn" to Schema.string(description = "Short Italian anchor phrase, e.g. 'Simile a Attack on Titan' or 'In base ai tuoi gusti'"),
                        "genres" to Schema.array(
                            items = Schema.string(),
                            description = "2 to 3 concise Italian or standard genre tags"
                        ),
                        "estimatedEpisodes" to Schema.integer(description = "Approximate total episodes (1 for MOVIE)")
                    )
                ),
                description = "Exact list of recommendations requested"
            )
        )
    )

    private val voiceCommandSchema = Schema.obj(
        properties = mapOf(
            "action" to Schema.enumeration(
                values = listOf(
                    "ADD_ITEM",
                    "UPDATE_EPISODE",
                    "EDIT_ITEM",
                    "DELETE_ITEM",
                    "RECOMMEND",
                    "VOTE_SUGGESTION",
                    "ADD_SUGGESTION",
                    "CHAT_RESPONSE",
                    "UNKNOWN"
                ),
                description = "Detected user intent. Use CHAT_RESPONSE or RECOMMEND for conversational anime/movie/TV discovery or discussion."
            ),
            "title" to Schema.string(description = "Official title of the anime, movie, or TV series", nullable = true),
            "existingItemId" to Schema.string(description = "Exact ID from the user's tracked list if matching an existing item", nullable = true),
            "mediaType" to Schema.enumeration(
                values = listOf("ANIME", "MOVIE", "TV_SERIES"),
                description = "Category if mentioned or strongly implied"
            ),
            "watchStatus" to Schema.enumeration(
                values = listOf("WATCHING", "WATCHED", "PLAN_TO_WATCH"),
                description = "Viewing status if mentioned or implied"
            ),
            "episodeNumber" to Schema.integer(description = "Absolute episode number the user reached, if stated", nullable = true),
            "episodeDelta" to Schema.integer(description = "Relative episode increment/decrement (e.g. +1 or -1)", nullable = true),
            "totalEpisodes" to Schema.integer(description = "Total episodes if known or stated", nullable = true),
            "rating" to Schema.integer(description = "Rating 1..10 if user stated a score", nullable = true),
            "notes" to Schema.string(description = "Short personal note if user dictated one", nullable = true),
            "basedOnTitle" to Schema.string(description = "Title, theme, or brief description the user wants recommendations for", nullable = true),
            "suggestionSlotIndex" to Schema.integer(description = "0, 1, or 2 when referring to the 1st, 2nd, or 3rd top suggestion", nullable = true),
            "vote" to Schema.enumeration(
                values = listOf("UP", "DOWN"),
                description = "Thumbs up or down when voting on a suggestion"
            ),
            "updateTopSuggestions" to Schema.boolean(description = "Set true if suggestedChoices should also refresh the Top 3 bar on the home screen", nullable = true),
            "suggestedChoices" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "title" to Schema.string(description = "Official recognizable title"),
                        "mediaType" to Schema.enumeration(values = listOf("ANIME", "MOVIE", "TV_SERIES")),
                        "reason" to Schema.string(description = "Short Italian reason why this choice matches the user's prompt"),
                        "estimatedEpisodes" to Schema.integer(description = "Approx episodes (1 for MOVIE)")
                    )
                ),
                description = "2 or 3 concrete choices when the user asks for recommendations or describes what they are looking for",
                nullable = true
            ),
            "assistantReply" to Schema.string(
                description = "Natural, warm, conversational Italian response (like talking to Gemini). When giving choices, explain briefly why each fits and ask a friendly follow-up question."
            ),
            "heardTranscript" to Schema.string(
                description = "Exact Italian transcription of what the user said in the audio clip (if audio was provided), keeping anime/movie/TV titles accurately spelled.",
                nullable = true
            )
        ),
        optionalProperties = listOf(
            "title",
            "existingItemId",
            "mediaType",
            "watchStatus",
            "episodeNumber",
            "episodeDelta",
            "totalEpisodes",
            "rating",
            "notes",
            "basedOnTitle",
            "suggestionSlotIndex",
            "vote",
            "updateTopSuggestions",
            "suggestedChoices",
            "heardTranscript"
        )
    )

    private val recommendationDetailSchema = Schema.obj(
        properties = mapOf(
            "synopsis" to Schema.string(
                description = "Detailed, engaging, SPOILER-FREE Italian plot synopsis (4 to 6 sentences) explaining the premise, setting, main character, and central hook"
            ),
            "toneAndMood" to Schema.string(
                description = "Concise Italian description of the vibe and sub-genres (e.g. thriller psicologico, isekai d'azione, mistero, romantico, commedia)"
            ),
            "genreTags" to Schema.array(
                items = Schema.string(),
                description = "3 to 5 accurate Italian genre/trope tags (e.g. Isekai, Thriller, Romantico, Mecha, Mistero)"
            ),
            "whyWatchIt" to Schema.string(
                description = "2 sentences in Italian explaining why this title stands out and matches the user's taste"
            ),
            "contentWarnings" to Schema.string(
                description = "Short Italian note on emotional intensity, suspense, or age suitability (e.g. 'Suspense moderata, ritmo incalzante' or 'Tono maturo e intenso')"
            ),
            "suggestedQuestions" to Schema.array(
                items = Schema.string(),
                description = "3 short Italian curiosity questions the user might want to ask (e.g. 'Fa paura o è solo tensione?', 'È un isekai?', 'C'è una storia romantica?')"
            )
        ),
        optionalProperties = listOf(
            "toneAndMood",
            "genreTags",
            "whyWatchIt",
            "contentWarnings",
            "suggestedQuestions"
        )
    )

    private fun buildStructuredModel(
        modelName: String,
        level: ThinkingLevel,
        schema: Schema,
        instruction: String
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = schema
            maxOutputTokens = 4096
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content { text(instruction) }
    )

    private fun buildTextModel(
        modelName: String,
        level: ThinkingLevel,
        instruction: String
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            maxOutputTokens = 1024
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content { text(instruction) }
    )

    private val recSystemInstruction = """
        Sei l'editor manga personale dell'app KomaList.
        Generi consigli personalizzati di anime, film e serie TV in italiano.
        Regole ferree:
        - NON suggerire MAI un titolo già presente nella lista dell'utente, nei suggerimenti attuali o nei titoli bocciati con pollice in giù.
        - Usa il titolo ufficiale più riconoscibile (es. "Attack on Titan", "Vinland Saga", "Severance", "Interstellar", "SSSS.Gridman", "86") così le locandine a colori si caricano perfettamente.
        - Scrivi 'pitch' e 'basedOn' sempre in italiano naturale, incisivo e specifico.
        - Rispetta sempre il numero esatto di consigli richiesto.
    """.trimIndent()

    private val voiceSystemInstruction = """
        Sei l'assistente vocale conversazionale di KomaList, esperto appassionato di anime, film e serie TV, con uno stile naturale, brillante e diretto.
        Parla SEMPRE in italiano colloquiale e coinvolgente in 'assistantReply' (come un amico esperto a cui chiedi consiglio a voce).

        Due modalità integrate:
        1) CONVERSAZIONE & SCOPERTA (es. "Guarda, sto cercando un anime con dei robottoni, però con grafica moderna e che parli del Giappone moderno" oppure domande di approfondimento su scelte precedenti):
           - Usa action = "RECOMMEND" (o "CHAT_RESPONSE" per una chiacchierata o domanda di chiarimento).
           - Proponi SEMPRE 3 scelte concrete e azzeccatissime dentro 'suggestedChoices' (evitando titoli già visti o bocciati dall'utente), con titoli ufficiali riconoscibili.
           - In 'assistantReply', presenta le scelte in modo discorsivo e naturale (3-5 frasi sciolte, facili da leggere e ascoltare a voce) e chiudi con una domanda veloce (es. "Quale ti ispira di più? Se vuoi te lo aggiungo subito in Da guardare!").
           - Imposta SEMPRE updateTopSuggestions = false: le scelte della chat restano libere e senza limiti direttamente nella conversazione, senza sovrascrivere i 3 consigli giornalieri in home.

        2) COMANDI SULLA LISTA (aggiungere, modificare, aggiornare episodio, votare consigli, eliminare):
           - Se l'utente cita un titolo già in lista (o dice "aggiungi il secondo" riferendosi a una scelta proposta nel turno precedente della conversazione), risolvi il titolo esatto e imposta 'existingItemId' se già tracciato.
           - Azioni: ADD_ITEM, UPDATE_EPISODE, EDIT_ITEM, DELETE_ITEM, VOTE_SUGGESTION, ADD_SUGGESTION.
           - Rispondi comunque in modo caldo e naturale in 'assistantReply'.
    """.trimIndent()

    private val detailSystemInstruction = """
        Sei l'esperto editoriale di KomaList per anime, film e serie TV.
        Scrivi schede di approfondimento in italiano naturale, appassionato e SEMPRE PRIVO DI SPOILER sul finale o sui colpi di scena principali.
        Aiuta l'utente a capire subito trama, atmosfera, generi (es. isekai, thriller romantico, horror/paura, mecha, slice of life) e intensità emotiva.
    """.trimIndent()

    private val titleQaSystemInstruction = """
        Sei l'assistente conversazionale di KomaList dedicato a rispondere alle domande dell'utente su uno specifico anime, film o serie TV consigliato.
        Regole:
        - Rispondi SEMPRE in italiano naturale, amichevole e diretto (3-5 frasi chiare, facili anche da ascoltare a voce, niente markdown pesante né elenchi puntati con asterischi).
        - Rispondi con precisione a domande su genere e atmosfera (es. se fa paura o ha jumpscare, se è un thriller romantico, se è un isekai, quanto è pesante, com'è lo stile grafico, se ha un finale completo).
        - NON fare mai spoiler importanti sulla trama, a meno che l'utente non li chieda esplicitamente.
    """.trimIndent()

    private val debateSystemInstruction = """
        Sei l'amico esperto di anime, film e serie TV dell'app KomaList.
        L'utente ha appena premuto Pollice in giù su un titolo e ti sta spiegando il suo dubbio o motivo di scarto (es. "Non mi interessa perché non mi ispira l'ambientazione" oppure "Sembra troppo lento").
        Il tuo obiettivo è aiutarlo a capire ONESTAMENTE se vale la pena dargli una chance oppure se fa bene a scartarlo:
        - Parla SEMPRE in italiano colloquiale, caldo e diretto (es. "Guarda, capisco bene il dubbio sull'ambientazione..."), in 3-5 frasi scorrevoli, senza markdown pesante.
        - Spiega com'è davvero l'aspetto che lo frena (ambientazione, ritmo, tono, stile grafico) SENZA fare spoiler importanti.
        - Sii sincero: se quel difetto è davvero centrale nella serie e non fa per i suoi gusti, digli tranquillamente di scartarla; se invece l'apparenza inganna o la serie evolve in qualcosa che potrebbe adorare, spiegagli perché dargli una chance (es. i primi 1-2 episodi).
    """.trimIndent()

    // Ultra-fast gemini-3.5-flash-lite (ThinkingLevel.MINIMAL) for snappy interactive responses,
    // with automatic failover to gemini-4-hydrogen (ThinkingLevel.LOW) on transient errors/timeouts.
    private val primaryRecModel by lazy {
        buildStructuredModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, recommendationListSchema, recSystemInstruction)
    }

    private val fallbackRecModel by lazy {
        buildStructuredModel("gemini-4-hydrogen", ThinkingLevel.LOW, recommendationListSchema, recSystemInstruction)
    }

    private val primaryVoiceModel by lazy {
        buildStructuredModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, voiceCommandSchema, voiceSystemInstruction)
    }

    private val fallbackVoiceModel by lazy {
        buildStructuredModel("gemini-4-hydrogen", ThinkingLevel.LOW, voiceCommandSchema, voiceSystemInstruction)
    }

    private val primaryDetailModel by lazy {
        buildStructuredModel("gemini-4-hydrogen", ThinkingLevel.LOW, recommendationDetailSchema, detailSystemInstruction)
    }

    private val fallbackDetailModel by lazy {
        buildStructuredModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, recommendationDetailSchema, detailSystemInstruction)
    }

    private val fallbackDetailTextModel by lazy {
        buildTextModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, detailSystemInstruction)
    }

    private val primaryTitleQaModel by lazy {
        buildTextModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, titleQaSystemInstruction)
    }

    private val fallbackTitleQaModel by lazy {
        buildTextModel("gemini-4-hydrogen", ThinkingLevel.LOW, titleQaSystemInstruction)
    }

    private val primaryDebateModel by lazy {
        buildTextModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, debateSystemInstruction)
    }

    private val fallbackDebateModel by lazy {
        buildTextModel("gemini-4-hydrogen", ThinkingLevel.LOW, debateSystemInstruction)
    }

    private val plotNarrationScriptModel by lazy {
        buildTextModel(
            modelName = "gemini-3.5-flash-lite",
            level = ThinkingLevel.MINIMAL,
            instruction = """
                Sei un amico super appassionato di anime, film e serie TV che racconta una trama SENZA SPOILER ad alta voce per far venire subito voglia di guardarla.
                Scrivi in italiano parlato, caloroso, energico e coinvolgente (4-6 frasi brevi e ritmate, senza markdown, senza asterischi, senza elenchi né virgolette strane).
                Usa esclamazioni naturali, enfasi sulle emozioni e chiudi con una frase che invogli davvero a far partire il primo episodio!
            """.trimIndent()
        )
    }

    private val plotTtsAudioModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.1-flash-tts-preview",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.AUDIO)
            }
        )
    }

    private val primaryAudioTranscribeModel by lazy {
        buildTextModel(
            modelName = "gemini-3.5-flash-lite",
            level = ThinkingLevel.MINIMAL,
            instruction = """
                Trascrivi FEDELMENTE l'audio dell'utente in italiano naturale.
                Mantieni corretti i titoli ufficiali di anime, manga, film e serie TV (es. Jujutsu Kaisen, Demon Slayer, Attack on Titan, Frieren, Severance, Interstellar, One Piece).
                Restituisci SOLO il testo trascritto, senza virgolette, senza prefissi e senza commenti.
                Se l'audio è silenzioso o completamente incomprensibile, restituisci stringa vuota.
            """.trimIndent()
        )
    }

    private val fallbackAudioTranscribeModel by lazy {
        buildTextModel(
            modelName = "gemini-4-hydrogen",
            level = ThinkingLevel.LOW,
            instruction = """
                Trascrivi FEDELMENTE l'audio dell'utente in italiano naturale mantenendo corretti i titoli di anime, film e serie TV.
                Restituisci SOLO la trascrizione senza virgolette né commenti.
            """.trimIndent()
        )
    }

    private fun isNonTransientAuthOrConfigError(e: Exception): Boolean {
        val message = e.message.orEmpty().lowercase()
        return "app check" in message ||
            "api key" in message ||
            "permission denied" in message ||
            NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (isNonTransientAuthOrConfigError(e)) return false
        if (e is RequestTimeoutException ||
            e is QuotaExceededException ||
            e is UnknownException ||
            e is SerializationException ||
            e is ResponseStoppedException ||
            e is JSONException
        ) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun streamStructuredJson(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        prompt: String,
        onPartialText: ((String) -> Unit)? = null
    ): String = streamStructuredJsonContent(
        primary = primary,
        fallback = fallback,
        promptContent = content { text(prompt) },
        onPartialText = onPartialText
    )

    private suspend fun streamStructuredJsonContent(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        promptContent: Content,
        onPartialText: ((String) -> Unit)? = null
    ): String {
        val runStream: suspend (GenerativeModel) -> String = { model ->
            val buffer = StringBuilder()
            model.generateContentStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onPartialText?.invoke(buffer.toString())
                }
            }
            buffer.toString()
        }

        try {
            val primaryOut = withTimeout(PRIMARY_TIMEOUT_MS) { runStream(primary) }
            if (primaryOut.isNotBlank()) return primaryOut
            Log.w(TAG, "Primary AI model returned blank stream; failing over to fallback model")
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary AI model timed out; failing over to fallback model", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary AI model recoverable error (${e.javaClass.simpleName}); failing over to fallback model", e)
        }

        return try {
            withTimeout(FALLBACK_TIMEOUT_MS) { runStream(fallback) }
        } catch (e: TimeoutCancellationException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (onPartialText != null || !isTransientAiFailure(e)) throw e
            Log.w(TAG, "Fallback stream hit ${e.javaClass.simpleName}; retrying with unary generateContent", e)
            withTimeout(FALLBACK_TIMEOUT_MS) {
                fallback.generateContent(promptContent).text.orEmpty()
            }
        }
    }

    suspend fun generateRecommendations(
        count: Int,
        trackedItems: List<MediaItem>,
        feedbackHistory: List<SuggestionFeedback>,
        currentRecommendations: List<Recommendation>,
        basedOnTitle: String? = null,
        preferredType: MediaType? = null
    ): List<AiRecommendationDraft> {
        val watchedSummary = trackedItems
            .filter { it.resolvedStatus() == WatchStatus.WATCHED }
            .take(20)
            .joinToString("; ") { "${it.title} (${it.mediaType}, voto ${it.rating}/10)" }
            .ifBlank { "Nessuno ancora" }

        val watchingSummary = trackedItems
            .filter { it.resolvedStatus() == WatchStatus.WATCHING }
            .take(15)
            .joinToString("; ") { "${it.title} (${it.mediaType}, ep ${it.currentEpisode})" }
            .ifBlank { "Nessuno" }

        val planSummary = trackedItems
            .filter { it.resolvedStatus() == WatchStatus.PLAN_TO_WATCH }
            .take(15)
            .joinToString(", ") { it.title }
            .ifBlank { "Nessuno" }

        val likedSuggestions = feedbackHistory
            .filter { it.resolvedVote() == FeedbackVote.UP }
            .take(15)
            .joinToString(", ") { "${it.title} (${it.mediaType})" }
            .ifBlank { "Nessuno" }

        val dislikedSuggestions = feedbackHistory
            .filter { it.resolvedVote() == FeedbackVote.DOWN }
            .take(30)
            .joinToString("; ") { fb ->
                val why = fb.reason?.trim()?.takeIf { it.isNotEmpty() }
                if (why != null) "${fb.title} (motivo: $why)" else fb.title
            }
            .ifBlank { "Nessuno" }

        val excludeAll = (
            trackedItems.map { it.title } +
                feedbackHistory.map { it.title } +
                currentRecommendations.map { it.title }
            ).distinct().take(60).joinToString(", ").ifBlank { "Nessuno" }

        val focusInstruction = buildString {
            if (!basedOnTitle.isNullOrBlank()) {
                append("RICHIESTA SPECIFICA DELL'UTENTE: consiglia esattamente $count titoli affini a \"$basedOnTitle\". ")
                append("Imposta 'basedOn' come 'Simile a $basedOnTitle'. ")
            } else if (preferredType == null && count == 3) {
                append("Genera esattamente 3 consigli in questo ORDINE OBBLIGATORIO: ")
                append("1° elemento = ANIME (serie animata giapponese), ")
                append("2° elemento = TV_SERIES (serie TV live-action), ")
                append("3° elemento = MOVIE (film). ")
            } else {
                append("Genera esattamente $count consigli personalizzati di altissima qualità in base ai suoi gusti. ")
            }
            if (preferredType != null) {
                val categoryRule = when (preferredType) {
                    MediaType.ANIME -> "ANIME (esclusivamente serie anime giapponesi, MAI film live-action o serie TV occidentali)"
                    MediaType.MOVIE -> "MOVIE (esclusivamente film, MAI serie a episodi)"
                    MediaType.TV_SERIES -> "TV_SERIES (esclusivamente serie TV live-action, MAI anime o film)"
                }
                append("VINCOLO ASSOLUTO DI CATEGORIA: TUTTI i $count consigli DEVONO essere di tipo $categoryRule con mediaType = \"${preferredType.name}\". ")
            }
        }

        val prompt = """
            $focusInstruction
            Profilo gusti dell'utente:
            - Visti: $watchedSummary
            - Sta guardando: $watchingSummary
            - Da guardare: $planSummary
            - Suggerimenti apprezzati (Pollice in su): $likedSuggestions
            - Suggerimenti scartati (Pollice in giù): $dislikedSuggestions

            LISTA ESCLUSIONE ASSOLUTA (NON proporre nessuno di questi titoli): $excludeAll
        """.trimIndent()

        val rawJson = streamStructuredJson(primaryRecModel, fallbackRecModel, prompt)
        if (rawJson.isBlank()) throw IllegalStateException("L'AI ha restituito una risposta vuota.")

        val root = extractJsonObject(rawJson)
        val arr = root.getJSONArray("recommendations")
        val result = mutableListOf<AiRecommendationDraft>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val genresArr = obj.optJSONArray("genres")
            val genres = mutableListOf<String>()
            if (genresArr != null) {
                for (g in 0 until genresArr.length()) {
                    val tag = genresArr.optString(g).trim()
                    if (tag.isNotEmpty()) genres.add(tag.take(36))
                }
            }
            val parsedType = preferredType ?: MediaType.fromRaw(obj.optString("mediaType"))
            result.add(
                AiRecommendationDraft(
                    title = obj.getString("title").trim().take(160),
                    mediaType = parsedType,
                    pitch = obj.optString("pitch", "Consigliato per i tuoi gusti.").trim().take(300),
                    basedOn = obj.optString("basedOn", "In base ai tuoi gusti").trim().take(150),
                    genres = genres.take(4),
                    estimatedEpisodes = if (parsedType == MediaType.MOVIE) {
                        1L
                    } else {
                        obj.optLong("estimatedEpisodes", 12L).coerceIn(0L, 10_000L)
                    }
                )
            )
        }
        return result.take(count)
    }

    suspend fun converseWithVoice(
        spokenText: String,
        chatHistory: List<VoiceChatTurn>,
        trackedItems: List<MediaItem>,
        feedbackHistory: List<SuggestionFeedback>,
        currentRecommendations: List<Recommendation>
    ): ParsedVoiceCommand {
        val libraryContext = trackedItems.take(40).joinToString("\n") { item ->
            "- id=${item.id} | title=${item.title} | type=${item.mediaType} | status=${item.watchStatus} | ep=${item.currentEpisode}/${item.totalEpisodes} | rating=${item.rating}"
        }.ifBlank { "(Lista vuota)" }

        val dislikedList = feedbackHistory
            .filter { it.resolvedVote() == FeedbackVote.DOWN }
            .take(25)
            .joinToString(", ") { it.title }
            .ifBlank { "Nessuno" }

        val suggestionsContext = currentRecommendations.sortedBy { it.slotIndex }.joinToString("\n") { rec ->
            "- slot=${rec.slotIndex} (consiglio #${rec.slotIndex + 1}) | title=${rec.title} | type=${rec.mediaType}"
        }.ifBlank { "(Nessun consiglio attuale)" }

        val historyText = chatHistory.takeLast(8).joinToString("\n") { turn ->
            val speaker = if (turn.isUser) "UTENTE" else "ASSISTENTE"
            val choiceSummary = if (turn.choices.isNotEmpty()) {
                " [Scelte proposte: ${turn.choices.joinToString(", ") { it.title }}]"
            } else ""
            "$speaker: ${turn.text}$choiceSummary"
        }.ifBlank { "(Nuova conversazione)" }

        val prompt = """
            Cronologia recente della conversazione:
            $historyText

            Nuovo messaggio vocale dell'utente:
            "$spokenText"

            Elementi nella lista dell'utente (da NON riproporre come nuovi):
            $libraryContext

            Titoli scartati dall'utente (pollice in giù, NON proporli):
            $dislikedList

            3 consigli attualmente mostrati in cima:
            $suggestionsContext
        """.trimIndent()

        val rawJson = streamStructuredJson(primaryVoiceModel, fallbackVoiceModel, prompt)
        if (rawJson.isBlank()) throw IllegalStateException("Risposta vocale AI vuota.")
        return parseVoiceCommandJson(rawJson)
    }

    /**
     * Direct multimodal Gemini audio understanding: receives the complete operator-stopped M4A audio
     * recording, transcribes Italian + anime/movie/TV titles accurately into [ParsedVoiceCommand.heardTranscript],
     * and resolves the user's intent (add series, update episode, search, recommend) in a single turn.
     */
    suspend fun converseWithAudio(
        audioBytes: ByteArray,
        mimeType: String,
        chatHistory: List<VoiceChatTurn>,
        trackedItems: List<MediaItem>,
        feedbackHistory: List<SuggestionFeedback>,
        currentRecommendations: List<Recommendation>
    ): ParsedVoiceCommand {
        val libraryContext = trackedItems.take(40).joinToString("\n") { item ->
            "- id=${item.id} | title=${item.title} | type=${item.mediaType} | status=${item.watchStatus} | ep=${item.currentEpisode}/${item.totalEpisodes} | rating=${item.rating}"
        }.ifBlank { "(Lista vuota)" }

        val dislikedList = feedbackHistory
            .filter { it.resolvedVote() == FeedbackVote.DOWN }
            .take(25)
            .joinToString(", ") { it.title }
            .ifBlank { "Nessuno" }

        val suggestionsContext = currentRecommendations.sortedBy { it.slotIndex }.joinToString("\n") { rec ->
            "- slot=${rec.slotIndex} (consiglio #${rec.slotIndex + 1}) | title=${rec.title} | type=${rec.mediaType}"
        }.ifBlank { "(Nessun consiglio attuale)" }

        val historyText = chatHistory.takeLast(8).joinToString("\n") { turn ->
            val speaker = if (turn.isUser) "UTENTE" else "ASSISTENTE"
            val choiceSummary = if (turn.choices.isNotEmpty()) {
                " [Scelte proposte: ${turn.choices.joinToString(", ") { it.title }}]"
            } else ""
            "$speaker: ${turn.text}$choiceSummary"
        }.ifBlank { "(Nuova conversazione)" }

        val contextPrompt = """
            Ascolta attentamente l'audio allegato registrato dall'utente in italiano (potrebbe fare pause mentre pensa, quindi ascolta tutta la traccia fino in fondo).
            1) Compila 'heardTranscript' con la trascrizione fedele di ciò che ha detto l'utente (scrivendo correttamente i titoli di anime, film e serie TV).
            2) Se l'utente vuole aggiungere una nuova serie/anime/film, imposta action = "ADD_ITEM" con il titolo ufficiale corretto, mediaType e watchStatus (default PLAN_TO_WATCH se dice "da guardare", WATCHING se dice "sto guardando" o un episodio, WATCHED se dice "ho visto" / "finito").
            3) Se l'utente descrive cosa cerca o chiede consigli a Gemini, usa action = "RECOMMEND" e proponi 3 scelte mirate in 'suggestedChoices'.

            Cronologia recente della conversazione:
            $historyText

            Elementi nella lista dell'utente (da NON riproporre come nuovi):
            $libraryContext

            Titoli scartati dall'utente (pollice in giù, NON proporli):
            $dislikedList

            3 consigli attualmente mostrati in home:
            $suggestionsContext
        """.trimIndent()

        val multimodalContent = content {
            inlineData(audioBytes, mimeType)
            text(contextPrompt)
        }

        val rawJson = streamStructuredJsonContent(
            primary = primaryVoiceModel,
            fallback = fallbackVoiceModel,
            promptContent = multimodalContent
        )
        if (rawJson.isBlank()) throw IllegalStateException("Risposta vocale AI vuota.")
        return parseVoiceCommandJson(rawJson)
    }

    /**
     * Fast Gemini multimodal audio-to-text transcription for secondary voice controls
     * (Detail Q&A, Thumbs-Down Debate, AlreadyWatched Episode Dialog) so every mic in the app
     * supports unlimited silence pauses and accurate anime/series title recognition.
     */
    suspend fun transcribeVoiceAudio(
        audioBytes: ByteArray,
        mimeType: String,
        contextHint: String = ""
    ): String {
        val hintLine = if (contextHint.isNotBlank()) {
            "Contesto: $contextHint\n"
        } else ""
        val promptContent = content {
            inlineData(audioBytes, mimeType)
            text("${hintLine}Trascrivi esattamente ciò che dice l'utente in italiano (restituisci solo la frase detta).")
        }
        val raw = streamStructuredJsonContent(
            primary = primaryAudioTranscribeModel,
            fallback = fallbackAudioTranscribeModel,
            promptContent = promptContent
        )
        return raw.trim().trim('"', '«', '»', '“', '”')
    }

    private fun parseVoiceCommandJson(rawJson: String): ParsedVoiceCommand {
        val obj = extractJsonObject(rawJson)
        val action = VoiceActionType.fromRaw(obj.optString("action"))
        val title = obj.optString("title", "").trim().takeIf { it.isNotEmpty() && it != "null" }
        val existingId = obj.optString("existingItemId", "").trim().takeIf { it.isNotEmpty() && it != "null" }
        val mediaType = if (obj.has("mediaType") && !obj.isNull("mediaType")) {
            MediaType.fromRaw(obj.optString("mediaType"))
        } else null
        val watchStatus = if (obj.has("watchStatus") && !obj.isNull("watchStatus")) {
            WatchStatus.fromRaw(obj.optString("watchStatus"))
        } else null
        val episodeNumber = if (obj.has("episodeNumber") && !obj.isNull("episodeNumber")) {
            obj.optLong("episodeNumber")
        } else null
        val episodeDelta = if (obj.has("episodeDelta") && !obj.isNull("episodeDelta")) {
            obj.optLong("episodeDelta")
        } else null
        val totalEpisodes = if (obj.has("totalEpisodes") && !obj.isNull("totalEpisodes")) {
            obj.optLong("totalEpisodes")
        } else null
        val rating = if (obj.has("rating") && !obj.isNull("rating")) {
            obj.optLong("rating")
        } else null
        val notes = obj.optString("notes", "").trim().takeIf { it.isNotEmpty() && it != "null" }
        val basedOnTitle = obj.optString("basedOnTitle", "").trim().takeIf { it.isNotEmpty() && it != "null" }
        val slotIdx = if (obj.has("suggestionSlotIndex") && !obj.isNull("suggestionSlotIndex")) {
            obj.optInt("suggestionSlotIndex")
        } else null
        val vote = if (obj.has("vote") && !obj.isNull("vote")) {
            FeedbackVote.fromRaw(obj.optString("vote"))
        } else null
        val updateTop = obj.optBoolean("updateTopSuggestions", false)
        val reply = obj.optString("assistantReply", "Dimmi pure, ci penso io!").trim()
        val heardTranscript = obj.optString("heardTranscript", "").trim().takeIf { it.isNotEmpty() && it != "null" }

        val choices = mutableListOf<ConversationalChoice>()
        val choicesArr = obj.optJSONArray("suggestedChoices")
        if (choicesArr != null) {
            for (i in 0 until minOf(choicesArr.length(), 3)) {
                val c = choicesArr.optJSONObject(i) ?: continue
                val cTitle = c.optString("title", "").trim()
                if (cTitle.isNotEmpty()) {
                    choices.add(
                        ConversationalChoice(
                            title = cTitle.take(160),
                            mediaType = MediaType.fromRaw(c.optString("mediaType")),
                            reason = c.optString("reason", "Perfetto per quello che cerchi.").trim().take(240),
                            estimatedEpisodes = c.optLong("estimatedEpisodes", 12L).coerceIn(0L, 10_000L)
                        )
                    )
                }
            }
        }

        return ParsedVoiceCommand(
            action = action,
            title = title,
            existingItemId = existingId,
            mediaType = mediaType,
            watchStatus = watchStatus,
            episodeNumber = episodeNumber,
            episodeDelta = episodeDelta,
            totalEpisodes = totalEpisodes,
            rating = rating,
            notes = notes,
            basedOnTitle = basedOnTitle,
            suggestionSlotIndex = slotIdx,
            vote = vote,
            assistantReply = reply,
            suggestedChoices = choices,
            updateTopSuggestions = updateTop,
            heardTranscript = heardTranscript
        )
    }

    suspend fun generateRecommendationDetails(
        recommendation: Recommendation,
        trackedItems: List<MediaItem>
    ): RecommendationDeepDetails {
        val favoritesSummary = trackedItems
            .filter { it.resolvedStatus() == WatchStatus.WATCHED || it.rating >= 8L }
            .take(12)
            .joinToString(", ") { it.title }
            .ifBlank { "Nessuno specificato" }

        val prompt = """
            Genera una scheda dettagliata SENZA SPOILER in italiano per questo titolo consigliato:
            - Titolo: "${recommendation.title}"
            - Categoria: ${recommendation.resolvedType().labelIt} (${recommendation.mediaType})
            - Motivo iniziale del consiglio: "${recommendation.pitch}"
            - Ispirazione: "${recommendation.basedOn.orEmpty()}"
            - Episodi stimati: ${recommendation.estimatedEpisodes}
            - Titoli già visti/apprezzati dall'utente: $favoritesSummary

            Racconta in modo avvincente e chiaro una buona parte della premessa/trama senza rovinare sorprese o finale, chiarisci bene l'atmosfera (se c'è tensione, se è romantico, se è un isekai, azione, thriller, ecc.) e proponi 3 domande rapide curiose che l'utente potrebbe voler chiedere.
        """.trimIndent()

        // Stage 1 + 2: Structured JSON with automatic primary -> fallback -> unary failover
        var structuredFailure: Exception? = null
        try {
            val rawJson = streamStructuredJson(primaryDetailModel, fallbackDetailModel, prompt)
            if (rawJson.isNotBlank()) {
                return parseDetailsFromJson(rawJson, recommendation)
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            structuredFailure = e
            Log.w(TAG, "Structured details timed out; falling back to plain-text Gemini", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isNonTransientAuthOrConfigError(e)) throw e
            structuredFailure = e
            Log.w(TAG, "Structured details failed (${e.javaClass.simpleName}: ${e.message}); falling back to plain-text Gemini", e)
        }

        // Stage 3: Plain-text Gemini fallback (no responseSchema) so SDK/schema quirks never block the spoiler-free plot!
        val plainPrompt = """
            Scrivi una scheda SENZA SPOILER in italiano per "${recommendation.title}" (${recommendation.resolvedType().labelIt}).
            Rispondi usando esattamente queste etichette su righe separate (senza markdown né asterischi):
            TRAMA: <4-5 frasi avvincenti sulla premessa, i personaggi e il mondo, senza spoiler sul finale>
            ATMOSFERA: <1 frase su stile, tono e sottogeneri>
            GENERI: <3-4 tag separati da virgola>
            PERCHE: <1-2 frasi sul perché vale la pena guardarlo>
            TENSIONE: <1 frase breve su livello di suspense/intensità>
            DOMANDE: <3 brevi domande curiose separate da |>
        """.trimIndent()

        return try {
            val plainText = withTimeout(FALLBACK_TIMEOUT_MS) {
                fallbackDetailTextModel.generateContent(plainPrompt).text.orEmpty().trim()
            }
            if (plainText.isBlank()) {
                throw structuredFailure ?: IllegalStateException("Impossibile caricare la trama estesa.")
            }
            parseDetailsFromLabeledText(plainText, recommendation)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Plain-text detail fallback also failed", e)
            throw e
        }
    }

    suspend fun askAboutRecommendation(
        recommendation: Recommendation,
        question: String,
        qaHistory: List<TitleQaTurn>,
        details: RecommendationDeepDetails?,
        trackedItems: List<MediaItem>,
        onPartialText: ((String) -> Unit)? = null
    ): String {
        val historyContext = qaHistory.takeLast(8).joinToString("\n") { turn ->
            val speaker = if (turn.isUser) "UTENTE" else "ASSISTENTE"
            "$speaker: ${turn.text}"
        }.ifBlank { "(Prima domanda su questo titolo)" }

        val userTaste = trackedItems.take(15).joinToString(", ") { it.title }.ifBlank { "Nessuno" }
        val synopsisNote = details?.synopsis?.take(500).orEmpty().ifBlank { recommendation.pitch }

        val prompt = """
            Titolo in discussione: "${recommendation.title}" (${recommendation.resolvedType().labelIt}, ~${recommendation.estimatedEpisodes} ep.)
            Premessa nota: $synopsisNote
            Generi noti: ${(details?.genreTags ?: recommendation.genres).joinToString(", ")}
            Titoli che l'utente segue/ha visto: $userTaste

            Cronologia Q&A su "${recommendation.title}":
            $historyContext

            Nuova domanda dell'utente:
            "$question"

            Rispondi in italiano naturale, chiaro e senza spoiler (max 4-5 frasi), chiarendo subito la risposta alla domanda (es. se fa paura, se è un thriller romantico, se è un isekai, com'è il ritmo, ecc.).
        """.trimIndent()

        val answer = streamStructuredJson(
            primary = primaryTitleQaModel,
            fallback = fallbackTitleQaModel,
            prompt = prompt,
            onPartialText = onPartialText
        ).trim()
        if (answer.isBlank()) {
            throw IllegalStateException("L'AI non ha restituito una risposta. Riprova!")
        }
        return answer
    }

    suspend fun discussThumbsDownObjection(
        title: String,
        mediaType: MediaType,
        pitchOrNotes: String?,
        userObjection: String,
        history: List<TitleQaTurn>,
        trackedItems: List<MediaItem>,
        onPartialText: ((String) -> Unit)? = null
    ): String {
        val historyContext = history.takeLast(8).joinToString("\n") { turn ->
            val speaker = if (turn.isUser) "UTENTE" else "ASSISTENTE"
            "$speaker: ${turn.text}"
        }.ifBlank { "(Prima obiezione dell'utente)" }

        val userTaste = trackedItems
            .filter { it.resolvedStatus() == WatchStatus.WATCHED || it.rating >= 7L }
            .take(15)
            .joinToString(", ") { "${it.title} (${it.mediaType})" }
            .ifBlank { "Nessuno ancora" }

        val prompt = """
            Titolo su cui l'utente ha premuto Pollice in giù: "$title" (${mediaType.labelIt})
            Descrizione/note note: ${pitchOrNotes.orEmpty().ifBlank { "Non disponibile" }}
            Titoli che l'utente apprezza/ha visto: $userTaste

            Dialogo finora:
            $historyContext

            Nuova argomentazione dell'utente:
            "$userObjection"

            Rispondi in italiano naturale e sincero (3-5 frasi, senza spoiler) rispondendo direttamente al dubbio espresso dall'utente per aiutarlo a capire se dargli una chance o confermare lo scarto.
        """.trimIndent()

        val reply = streamStructuredJson(
            primary = primaryDebateModel,
            fallback = fallbackDebateModel,
            prompt = prompt,
            onPartialText = onPartialText
        ).trim()
        if (reply.isBlank()) {
            throw IllegalStateException("L'AI non ha restituito una risposta. Riprova!")
        }
        return reply
    }

    /**
     * Generates an enthusiastic, persuasive, spoiler-free Italian voice narration for the plot:
     * 1) Crafts a natural spoken Italian script designed to hype the user to watch the series.
     * 2) Synthesizes expressive neural speech via `gemini-3.1-flash-tts-preview` (`ResponseModality.AUDIO`).
     * 3) If neural audio isn't available on the backend/network, gracefully falls back to the
     *    enthusiastic spoken script so on-device expressive Italian TTS plays immediately.
     */
    suspend fun generateExpressivePlotNarration(
        recommendation: Recommendation,
        details: RecommendationDeepDetails?
    ): PlotNarrationResult {
        val baseSynopsis = details?.synopsis?.takeIf { it.isNotBlank() } ?: recommendation.pitch
        val whyNote = details?.whyWatchIt?.takeIf { it.isNotBlank() }.orEmpty()
        val toneNote = details?.toneAndMood?.takeIf { it.isNotBlank() }.orEmpty()

        // Step 1: Craft a lively, natural, hype-filled Italian spoken script (no spoiler)
        val scriptPrompt = """
            Trasforma questa trama SENZA SPOILER di "${recommendation.title}" (${recommendation.resolvedType().labelIt}) in un racconto parlato in italiano che faccia davvero venire voglia di guardarlo subito, come un amico entusiasta che te lo consiglia con trasporto!
            Trama di partenza: $baseSynopsis
            ${if (toneNote.isNotBlank()) "Atmosfera: $toneNote" else ""}
            ${if (whyNote.isNotBlank()) "Punto forte: $whyNote" else ""}
            Scrivi SOLO il testo da leggere ad alta voce (massimo 95 parole, italiano spontaneo ed espressivo, zero spoiler, niente asterischi o parentesi).
        """.trimIndent()

        val spokenScript = try {
            withTimeout(10_000L) {
                plotNarrationScriptModel.generateContent(scriptPrompt).text.orEmpty()
                    .replace("*", "")
                    .replace("#", "")
                    .trim()
            }.ifBlank { baseSynopsis }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Narration script generation skipped, using synopsis directly", e)
            baseSynopsis
        }

        // Step 2: Try expressive neural audio synthesis with gemini-3.1-flash-tts-preview
        val ttsPrompt = """
            Read the following Italian recommendation aloud in an enthusiastic, warm, energetic, and persuasive tone — like an excited friend hyping you up to watch this series tonight. Speak naturally in Italian with lively pacing and expressive emphasis:

            $spokenScript
        """.trimIndent()

        try {
            val response = withTimeout(18_000L) {
                plotTtsAudioModel.generateContent(ttsPrompt)
            }
            val audioPart = response.candidates
                .firstOrNull()
                ?.content
                ?.parts
                ?.filterIsInstance<InlineDataPart>()
                ?.firstOrNull { it.inlineData.isNotEmpty() }

            if (audioPart != null) {
                return PlotNarrationResult.NeuralAudio(
                    audioBytes = audioPart.inlineData,
                    mimeType = audioPart.mimeType,
                    spokenScript = spokenScript
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Gemini neural TTS unavailable, falling back to expressive Italian TTS script: ${e.message}")
        }

        return PlotNarrationResult.ExpressiveScript(spokenScript = spokenScript)
    }

    companion object {
        private const val TAG = "MangaAiService"
        private const val PRIMARY_TIMEOUT_MS = 16_000L
        private const val FALLBACK_TIMEOUT_MS = 25_000L

        private val DEFAULT_SUGGESTED_QUESTIONS = listOf(
            "È una serie di paura o solo suspense?",
            "È un thriller romantico?",
            "È un isekai?"
        )

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|500|502|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded",
            "internal error",
            "unexpected"
        )

        internal fun extractJsonObject(raw: String): JSONObject {
            val trimmed = raw.trim()
            val cleaned = if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                trimmed
            } else {
                val start = trimmed.indexOf('{')
                val end = trimmed.lastIndexOf('}')
                if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
            }
            return JSONObject(cleaned)
        }

        internal fun parseDetailsFromJson(
            rawJson: String,
            recommendation: Recommendation
        ): RecommendationDeepDetails {
            val obj = extractJsonObject(rawJson)
            val genreTags = mutableListOf<String>()
            obj.optJSONArray("genreTags")?.let { arr ->
                for (i in 0 until minOf(arr.length(), 6)) {
                    val tag = arr.optString(i).trim()
                    if (tag.isNotEmpty()) genreTags.add(tag.take(36))
                }
            }
            val questions = mutableListOf<String>()
            obj.optJSONArray("suggestedQuestions")?.let { arr ->
                for (i in 0 until minOf(arr.length(), 4)) {
                    val q = arr.optString(i).trim()
                    if (q.isNotEmpty()) questions.add(q.take(120))
                }
            }
            val synopsis = obj.optString("synopsis", "").trim().ifBlank { recommendation.pitch }
            val tone = obj.optString("toneAndMood", "").trim().ifBlank { "Atmosfera coinvolgente" }
            val why = obj.optString("whyWatchIt", "").trim().ifBlank { recommendation.pitch }
            val warnings = obj.optString("contentWarnings", "").trim()
                .ifBlank { "Tensione moderata, ideale per una visione scorrevole." }

            return RecommendationDeepDetails(
                synopsis = synopsis,
                toneAndMood = tone,
                genreTags = genreTags.ifEmpty { recommendation.genres },
                whyWatchIt = why,
                contentWarnings = warnings,
                suggestedQuestions = questions.ifEmpty { DEFAULT_SUGGESTED_QUESTIONS }
            )
        }

        internal fun parseDetailsFromLabeledText(
            rawText: String,
            recommendation: Recommendation
        ): RecommendationDeepDetails {
            val sections = mutableMapOf<String, StringBuilder>()
            var activeKey: String? = null
            val knownKeys = setOf("TRAMA", "ATMOSFERA", "GENERI", "PERCHE", "PERCHÉ", "TENSIONE", "DOMANDE")

            rawText.lines().forEach { rawLine ->
                val line = rawLine.trim().removePrefix("*").removePrefix("-").trim()
                if (line.isEmpty()) return@forEach
                val colonIdx = line.indexOf(':')
                val maybeKey = if (colonIdx in 1..16) {
                    line.substring(0, colonIdx).trim().uppercase()
                } else null

                if (maybeKey != null && maybeKey in knownKeys) {
                    val normalizedKey = if (maybeKey == "PERCHÉ") "PERCHE" else maybeKey
                    activeKey = normalizedKey
                    val value = line.substring(colonIdx + 1).trim()
                    val sb = sections.getOrPut(normalizedKey) { StringBuilder() }
                    if (value.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append(value)
                    }
                } else if (activeKey != null) {
                    val sb = sections.getOrPut(activeKey!!) { StringBuilder() }
                    if (sb.isNotEmpty()) sb.append(' ')
                    sb.append(line)
                }
            }

            val synopsis = sections["TRAMA"]?.toString()?.trim().orEmpty()
                .ifBlank { rawText.trim().take(900) }
                .ifBlank { recommendation.pitch }
            val tone = sections["ATMOSFERA"]?.toString()?.trim().orEmpty()
                .ifBlank { "Atmosfera coinvolgente" }
            val genres = sections["GENERI"]?.toString()
                ?.split(',', ';', '|')
                ?.map { it.trim().take(36) }
                ?.filter { it.isNotEmpty() }
                ?.take(5)
                .orEmpty()
                .ifEmpty { recommendation.genres }
            val why = sections["PERCHE"]?.toString()?.trim().orEmpty()
                .ifBlank { recommendation.pitch }
            val warnings = sections["TENSIONE"]?.toString()?.trim().orEmpty()
                .ifBlank { "Tensione moderata, nessun contenuto estremo." }
            val questions = sections["DOMANDE"]?.toString()
                ?.split('|', ';')
                ?.map { it.trim().take(120) }
                ?.filter { it.isNotEmpty() }
                ?.take(4)
                .orEmpty()
                .ifEmpty { DEFAULT_SUGGESTED_QUESTIONS }

            return RecommendationDeepDetails(
                synopsis = synopsis,
                toneAndMood = tone,
                genreTags = genres,
                whyWatchIt = why,
                contentWarnings = warnings,
                suggestedQuestions = questions
            )
        }
    }
}
