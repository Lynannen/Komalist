package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.model.FeedbackVote
import com.example.data.model.MediaItem
import com.example.data.model.MediaType
import com.example.data.model.Recommendation
import com.example.data.model.SuggestionFeedback
import com.example.data.model.WatchStatus
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class KomaListRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("Devi accedere con Google per salvare i dati.")
        if (expectedUserId != null) {
            check(uid == expectedUserId) { "Sessione utente cambiata; operazione annullata." }
        }
        return uid
    }

    private fun sanitizeGenres(genres: List<String>, maxCount: Int): List<String> =
        genres.map { it.trim().take(40) }.filter { it.isNotEmpty() }.distinct().take(maxCount)

    private fun sanitizeOptionalString(value: String?, maxLen: Int): String? =
        value?.trim()?.takeIf { it.isNotEmpty() }?.take(maxLen)

    // --- REALTIME OBSERVERS ---

    fun observeMediaItems(userId: String): Flow<List<MediaItem>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/media_items"
        emitAll(
            db.collection("users").document(uid).collection("media_items")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        MediaItem::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeRecommendations(userId: String): Flow<List<Recommendation>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/recommendations"
        emitAll(
            db.collection("users").document(uid).collection("recommendations")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Recommendation::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.slotIndex }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeSuggestionFeedback(userId: String): Flow<List<SuggestionFeedback>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/suggestion_feedback"
        emitAll(
            db.collection("users").document(uid).collection("suggestion_feedback")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SuggestionFeedback::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    // --- MEDIA ITEMS MUTATIONS ---

    suspend fun addMediaItem(
        userId: String,
        title: String,
        mediaType: MediaType,
        watchStatus: WatchStatus,
        currentEpisode: Long,
        totalEpisodes: Long,
        rating: Long,
        genres: List<String>,
        posterUrl: String? = null,
        notes: String? = null,
        releaseYear: Long? = null
    ): Result<String> {
        var docPath = "users/$userId/media_items"
        return try {
            val uid = requireUserId(userId)
            val cleanTitle = title.trim().take(160)
            require(cleanTitle.isNotEmpty()) { "Il titolo non può essere vuoto." }
            val safeTotal = totalEpisodes.coerceIn(0L, 10_000L)
            val safeCurrent = currentEpisode.coerceIn(0L, 10_000L)
            val safeRating = rating.coerceIn(0L, 10L)
            val safeYear = releaseYear?.takeIf { it in 0L..2100L }

            val docRef = db.collection("users").document(uid).collection("media_items").document()
            docPath = docRef.path

            val rawMap = mapOf<String, Any?>(
                "userId" to uid,
                "title" to cleanTitle,
                "mediaType" to mediaType.name,
                "watchStatus" to watchStatus.name,
                "currentEpisode" to safeCurrent,
                "totalEpisodes" to safeTotal,
                "rating" to safeRating,
                "genres" to sanitizeGenres(genres, 10),
                "posterUrl" to sanitizeOptionalString(posterUrl, 1000),
                "notes" to sanitizeOptionalString(notes, 500),
                "releaseYear" to safeYear,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            @Suppress("UNCHECKED_CAST")
            val payload = rawMap.filterValues { it != null } as Map<String, Any>
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMediaItem(
        userId: String,
        itemId: String,
        title: String,
        mediaType: MediaType,
        watchStatus: WatchStatus,
        currentEpisode: Long,
        totalEpisodes: Long,
        rating: Long,
        genres: List<String>,
        posterUrl: String? = null,
        notes: String? = null,
        releaseYear: Long? = null
    ): Result<Unit> {
        val docPath = "users/$userId/media_items/$itemId"
        return try {
            val uid = requireUserId(userId)
            require(itemId.isNotBlank()) { "ID elemento mancante." }
            val cleanTitle = title.trim().take(160)
            require(cleanTitle.isNotEmpty()) { "Il titolo non può essere vuoto." }
            val safeTotal = totalEpisodes.coerceIn(0L, 10_000L)
            val safeCurrent = currentEpisode.coerceIn(0L, 10_000L)
            val safeRating = rating.coerceIn(0L, 10L)
            val safeYear = releaseYear?.takeIf { it in 0L..2100L }

            val updates = mutableMapOf<String, Any>(
                "title" to cleanTitle,
                "mediaType" to mediaType.name,
                "watchStatus" to watchStatus.name,
                "currentEpisode" to safeCurrent,
                "totalEpisodes" to safeTotal,
                "rating" to safeRating,
                "genres" to sanitizeGenres(genres, 10),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            sanitizeOptionalString(posterUrl, 1000)?.let { updates["posterUrl"] = it }
            updates["notes"] = sanitizeOptionalString(notes, 500) ?: ""
            safeYear?.let { updates["releaseYear"] = it }

            db.collection("users").document(uid)
                .collection("media_items").document(itemId)
                .update(updates)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateEpisodeProgress(
        userId: String,
        itemId: String,
        currentEpisode: Long,
        totalEpisodes: Long? = null,
        newStatus: WatchStatus? = null
    ): Result<Unit> {
        val docPath = "users/$userId/media_items/$itemId"
        return try {
            val uid = requireUserId(userId)
            require(itemId.isNotBlank()) { "ID elemento mancante." }
            val updates = mutableMapOf<String, Any>(
                "currentEpisode" to currentEpisode.coerceIn(0L, 10_000L),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            totalEpisodes?.let { updates["totalEpisodes"] = it.coerceIn(0L, 10_000L) }
            newStatus?.let { updates["watchStatus"] = it.name }

            db.collection("users").document(uid)
                .collection("media_items").document(itemId)
                .update(updates)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updatePosterMetadata(
        userId: String,
        itemId: String,
        posterUrl: String?,
        totalEpisodes: Long? = null,
        genres: List<String>? = null,
        releaseYear: Long? = null
    ): Result<Unit> {
        val docPath = "users/$userId/media_items/$itemId"
        return try {
            val uid = requireUserId(userId)
            val updates = mutableMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp()
            )
            sanitizeOptionalString(posterUrl, 1000)?.let { updates["posterUrl"] = it }
            totalEpisodes?.takeIf { it > 0L }?.let { updates["totalEpisodes"] = it.coerceIn(0L, 10_000L) }
            genres?.takeIf { it.isNotEmpty() }?.let { updates["genres"] = sanitizeGenres(it, 10) }
            releaseYear?.takeIf { it in 1900L..2100L }?.let { updates["releaseYear"] = it }
            if (updates.size <= 1) return Result.success(Unit)

            db.collection("users").document(uid)
                .collection("media_items").document(itemId)
                .update(updates)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMediaItem(userId: String, itemId: String): Result<Unit> {
        val docPath = "users/$userId/media_items/$itemId"
        return try {
            val uid = requireUserId(userId)
            require(itemId.isNotBlank()) { "ID elemento mancante." }
            db.collection("users").document(uid)
                .collection("media_items").document(itemId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- FEEDBACK & RECOMMENDATIONS ---

    suspend fun recordSuggestionFeedback(
        userId: String,
        title: String,
        mediaType: MediaType,
        vote: FeedbackVote,
        reason: String? = null,
        posterUrl: String? = null
    ): Result<Unit> {
        var docPath = "users/$userId/suggestion_feedback"
        return try {
            val uid = requireUserId(userId)
            val cleanTitle = title.trim().take(160)
            require(cleanTitle.isNotEmpty()) { "Titolo feedback vuoto." }
            val docRef = db.collection("users").document(uid)
                .collection("suggestion_feedback").document()
            docPath = docRef.path

            val rawMap = mapOf<String, Any?>(
                "userId" to uid,
                "title" to cleanTitle,
                "mediaType" to mediaType.name,
                "vote" to vote.name,
                "reason" to sanitizeOptionalString(reason, 300),
                "posterUrl" to sanitizeOptionalString(posterUrl, 1000),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            @Suppress("UNCHECKED_CAST")
            val payload = rawMap.filterValues { it != null } as Map<String, Any>
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveRecommendationSlot(
        userId: String,
        slotIndex: Int,
        title: String,
        mediaType: MediaType,
        pitch: String,
        basedOn: String?,
        genres: List<String>,
        estimatedEpisodes: Long,
        posterUrl: String?,
        alreadyExists: Boolean? = null
    ): Result<Unit> {
        val safeSlot = slotIndex.coerceIn(0, 2)
        val docId = "slot_$safeSlot"
        val docPath = "users/$userId/recommendations/$docId"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("users").document(uid)
                .collection("recommendations").document(docId)

            val cleanTitle = title.trim().take(160).ifEmpty { "Titolo consigliato" }
            val cleanPitch = pitch.trim().take(320).ifEmpty { "Consigliato in base ai tuoi gusti." }
            val cleanGenres = sanitizeGenres(genres, 6)
            val safeEpisodes = estimatedEpisodes.coerceIn(0L, 10_000L)

            suspend fun writeCreate() {
                val rawMap = mapOf<String, Any?>(
                    "userId" to uid,
                    "slotIndex" to safeSlot.toLong(),
                    "title" to cleanTitle,
                    "mediaType" to mediaType.name,
                    "pitch" to cleanPitch,
                    "basedOn" to sanitizeOptionalString(basedOn, 160),
                    "genres" to cleanGenres,
                    "estimatedEpisodes" to safeEpisodes,
                    "posterUrl" to sanitizeOptionalString(posterUrl, 1000),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                @Suppress("UNCHECKED_CAST")
                val payload = rawMap.filterValues { it != null } as Map<String, Any>
                docRef.set(payload).await()
            }

            suspend fun writeUpdate() {
                val updates = mutableMapOf<String, Any>(
                    "slotIndex" to safeSlot.toLong(),
                    "title" to cleanTitle,
                    "mediaType" to mediaType.name,
                    "pitch" to cleanPitch,
                    "genres" to cleanGenres,
                    "estimatedEpisodes" to safeEpisodes,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                updates["basedOn"] = sanitizeOptionalString(basedOn, 160) ?: ""
                updates["posterUrl"] = sanitizeOptionalString(posterUrl, 1000) ?: ""
                docRef.update(updates).await()
            }

            when (alreadyExists) {
                true -> {
                    try {
                        writeUpdate()
                    } catch (e: FirebaseFirestoreException) {
                        if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                            writeCreate()
                        } else {
                            throw e
                        }
                    }
                }
                false -> writeCreate()
                null -> {
                    if (docRef.get().await().exists()) writeUpdate() else writeCreate()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }
}
