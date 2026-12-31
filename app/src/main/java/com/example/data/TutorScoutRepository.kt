package com.example.data

import android.content.Context
import com.example.R
import com.example.core.OperationType
import com.example.core.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class TutorScoutRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("Please sign in with Google before syncing data.")

    private fun userDoc(uid: String) = db.collection("users").document(uid)

    private fun <T> Flow<T>.logFirestoreErrors(uid: String, op: OperationType, path: String): Flow<T> =
        this.catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val toLog = firestoreError ?: (error as? Exception)
            if (toLog != null && auth.currentUser?.uid == uid) {
                handleFirestoreError(toLog, op, path)
            }
            throw error
        }

    fun observeProfile(uid: String): Flow<TutorProfile?> = flow {
        val path = "users/$uid"
        emitAll(
            userDoc(uid)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(TutorProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else {
                        null
                    }
                }
                .logFirestoreErrors(uid, OperationType.GET, path)
        )
    }

    fun observeSources(uid: String): Flow<List<TuitionSource>> = flow {
        val path = "users/$uid/sources"
        emitAll(
            userDoc(uid).collection("sources")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snap ->
                    snap.toObjects(TuitionSource::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .logFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    fun observeMatches(uid: String): Flow<List<TuitionMatch>> = flow {
        val path = "users/$uid/matches"
        emitAll(
            userDoc(uid).collection("matches")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snap ->
                    snap.toObjects(TuitionMatch::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .logFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    fun observeChatMessages(uid: String): Flow<List<TrainingMessage>> = flow {
        val path = "users/$uid/chatMessages"
        emitAll(
            userDoc(uid).collection("chatMessages")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .snapshots()
                .map { snap ->
                    snap.toObjects(TrainingMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .logFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    fun observeAlerts(uid: String): Flow<List<MatchAlert>> = flow {
        val path = "users/$uid/alerts"
        emitAll(
            userDoc(uid).collection("alerts")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snap ->
                    snap.toObjects(MatchAlert::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .logFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    suspend fun ensureProfileExists(displayName: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in."))
        val path = "users/$uid"
        return try {
            val docRef = userDoc(uid)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to displayName.take(120),
                    "homeAddress" to "",
                    "homeLat" to 0.0,
                    "homeLng" to 0.0,
                    "preferredSubjects" to emptyList<String>(),
                    "preferredLevels" to emptyList<String>(),
                    "minSalary" to 0L,
                    "currency" to "BDT",
                    "maxDistanceKm" to 10.0,
                    "preferredDaysPerWeek" to 3L,
                    "preferredTiming" to "Any",
                    "tutorGenderPreference" to "Any",
                    "trainingSummary" to "Tell the AI Trainer your subjects, classes, salary goal, and home address.",
                    "matchThreshold" to 65L,
                    "metaConnected" to false,
                    "notificationsEnabled" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateProfileFields(updates: Map<String, Any>): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in."))
        val path = "users/$uid"
        return try {
            val safeUpdates = updates
                .filterKeys { it != "userId" && it != "createdAt" && it != "id" }
                .toMutableMap()
            safeUpdates["updatedAt"] = FieldValue.serverTimestamp()
            userDoc(uid).update(safeUpdates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun addSource(
        name: String,
        url: String,
        sourceType: SourceType,
        packageName: String = "",
        fbGroupId: String = ""
    ): Result<String> {
        var docPath = "users/unknown/sources"
        return try {
            val uid = requireUserId()
            val cleanName = name.trim().take(120)
            require(cleanName.isNotEmpty()) { "Source name cannot be empty." }
            val docRef = userDoc(uid).collection("sources").document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "name" to cleanName,
                "url" to url.trim().take(500),
                "sourceType" to sourceType.name,
                "packageName" to packageName.trim().take(200),
                "fbGroupId" to fbGroupId.trim().take(120),
                "active" to true,
                "postCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun toggleSourceActive(sourceId: String, active: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in."))
        val path = "users/$uid/sources/$sourceId"
        return try {
            userDoc(uid).collection("sources").document(sourceId)
                .update(mapOf("active" to active, "updatedAt" to FieldValue.serverTimestamp()))
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun markSourceSynced(sourceId: String, newPostsAdded: Long): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in."))
        val path = "users/$uid/sources/$sourceId"
        return try {
            userDoc(uid).collection("sources").document(sourceId)
                .update(
                    mapOf(
                        "postCount" to FieldValue.increment(newPostsAdded),
                        "lastSyncedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteSource(sourceId: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in."))
        val path = "users/$uid/sources/$sourceId"
        return try {
            userDoc(uid).collection("sources").document(sourceId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun addMatch(match: TuitionMatch): Result<String> {
        var docPath = "users/unknown/matches"
        return try {
            val uid = requireUserId()
            val docRef = userDoc(uid).collection("matches").document()
            docPath = docRef.path
            val safeSourceType = when (match.sourceType) {
                "FACEBOOK_GROUP", "TUITION_APP", "SHARED_POST", "TELEGRAM_CHANNEL", "WEB_BOARD" -> match.sourceType
                else -> "SHARED_POST"
            }
            val payload = mapOf(
                "userId" to uid,
                "sourceId" to match.sourceId.take(128),
                "sourceName" to match.sourceName.take(120),
                "sourceType" to safeSourceType,
                "title" to match.title.trim().ifBlank { "Tuition Opportunity" }.take(160),
                "rawPostText" to match.rawPostText.take(4000),
                "subjects" to match.subjects.take(15).map { it.take(60) },
                "studentLevel" to match.studentLevel.take(120),
                "salaryText" to match.salaryText.take(100),
                "salaryAmount" to match.salaryAmount.coerceIn(0L, 10_000_000L),
                "currency" to match.currency.take(12),
                "phoneNumbers" to match.phoneNumbers.take(10).map { it.take(40) },
                "locationText" to match.locationText.take(240),
                "jobLat" to match.jobLat.coerceIn(-90.0, 90.0),
                "jobLng" to match.jobLng.coerceIn(-180.0, 180.0),
                "distanceKm" to match.distanceKm.coerceIn(-1.0, 10_000.0),
                "daysPerWeek" to match.daysPerWeek.take(60),
                "timing" to match.timing.take(120),
                "matchScore" to match.matchScore.coerceIn(0L, 100L),
                "suitable" to match.suitable,
                "matchReasons" to match.matchReasons.take(10).map { it.take(200) },
                "concerns" to match.concerns.take(10).map { it.take(200) },
                "status" to MatchStatus.fromRaw(match.status).name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMatchStatus(matchId: String, status: MatchStatus): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in."))
        val path = "users/$uid/matches/$matchId"
        return try {
            userDoc(uid).collection("matches").document(matchId)
                .update(mapOf("status" to status.name, "updatedAt" to FieldValue.serverTimestamp()))
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateMatchLocation(
        matchId: String,
        locationText: String,
        lat: Double,
        lng: Double,
        distanceKm: Double
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in."))
        val path = "users/$uid/matches/$matchId"
        return try {
            userDoc(uid).collection("matches").document(matchId)
                .update(
                    mapOf(
                        "locationText" to locationText.take(240),
                        "jobLat" to lat.coerceIn(-90.0, 90.0),
                        "jobLng" to lng.coerceIn(-180.0, 180.0),
                        "distanceKm" to distanceKm.coerceIn(-1.0, 10_000.0),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteMatch(matchId: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in."))
        val path = "users/$uid/matches/$matchId"
        return try {
            userDoc(uid).collection("matches").document(matchId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun addChatMessage(role: ChatRole, content: String, profileUpdated: Boolean): Result<Unit> {
        var docPath = "users/unknown/chatMessages"
        return try {
            val uid = requireUserId()
            val clean = content.trim().take(4000)
            require(clean.isNotEmpty()) { "Message cannot be empty." }
            val docRef = userDoc(uid).collection("chatMessages").document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "role" to role.name,
                "content" to clean,
                "profileUpdated" to profileUpdated,
                "createdAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun clearChatHistory(messageIds: List<String>): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in."))
        return try {
            val batch = db.batch()
            messageIds.forEach { id ->
                batch.delete(userDoc(uid).collection("chatMessages").document(id))
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "users/$uid/chatMessages")
            Result.failure(e)
        }
    }

    suspend fun addAlert(matchId: String, title: String, body: String, matchScore: Long): Result<Unit> {
        var docPath = "users/unknown/alerts"
        return try {
            val uid = requireUserId()
            val docRef = userDoc(uid).collection("alerts").document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "matchId" to matchId.take(128),
                "title" to title.take(160),
                "body" to body.take(400),
                "matchScore" to matchScore.coerceIn(0L, 100L),
                "seen" to false,
                "createdAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markAlertSeen(alertId: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in."))
        val path = "users/$uid/alerts/$alertId"
        return try {
            userDoc(uid).collection("alerts").document(alertId)
                .update(mapOf("seen" to true))
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun markAllAlertsSeen(alertIds: List<String>): Result<Unit> {
        if (alertIds.isEmpty()) return Result.success(Unit)
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in."))
        return try {
            val batch = db.batch()
            alertIds.forEach { id ->
                batch.update(userDoc(uid).collection("alerts").document(id), mapOf("seen" to true))
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$uid/alerts")
            Result.failure(e)
        }
    }

    suspend fun deleteAlert(alertId: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not signed in."))
        return try {
            userDoc(uid).collection("alerts").document(alertId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "users/$uid/alerts/$alertId")
            Result.failure(e)
        }
    }

    fun formatTimestamp(ts: Timestamp?): String {
        val millis = (ts ?: return "Just now").toDate().time
        val diff = (System.currentTimeMillis() - millis).coerceAtLeast(0L)
        val mins = diff / 60_000L
        return when {
            mins < 1 -> "Just now"
            mins < 60 -> "${mins}m ago"
            mins < 1440 -> "${mins / 60}h ago"
            else -> "${mins / 1440}d ago"
        }
    }
}
