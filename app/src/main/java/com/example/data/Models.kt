package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class SourceType(val label: String) {
    FACEBOOK_GROUP("Facebook Group"),
    TUITION_APP("Tuition App"),
    TELEGRAM_CHANNEL("Telegram Channel"),
    WEB_BOARD("Web Board");

    companion object {
        fun fromRaw(raw: String?): SourceType =
            entries.firstOrNull { it.name == raw } ?: FACEBOOK_GROUP
    }
}

enum class MatchStatus(val label: String) {
    NEW("New"),
    SAVED("Saved"),
    CONTACTED("Contacted"),
    DISMISSED("Dismissed");

    companion object {
        fun fromRaw(raw: String?): MatchStatus =
            entries.firstOrNull { it.name == raw } ?: NEW
    }
}

enum class ChatRole {
    USER,
    ASSISTANT;

    companion object {
        fun fromRaw(raw: String?): ChatRole =
            entries.firstOrNull { it.name == raw } ?: USER
    }
}

@Keep
@IgnoreExtraProperties
data class TutorProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val homeAddress: String = "",
    val homeLat: Double = 0.0,
    val homeLng: Double = 0.0,
    val preferredSubjects: List<String> = emptyList(),
    val preferredLevels: List<String> = emptyList(),
    val minSalary: Long = 0L,
    val currency: String = "BDT",
    val maxDistanceKm: Double = 10.0,
    val preferredDaysPerWeek: Long = 3L,
    val preferredTiming: String = "Any",
    val tutorGenderPreference: String = "Any",
    val trainingSummary: String = "Not trained yet — chat with the AI Trainer to set subjects, salary, and your home location.",
    val matchThreshold: Long = 65L,
    val metaConnected: Boolean = false,
    val notificationsEnabled: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val hasHomeCoordinates: Boolean
        get() = homeLat != 0.0 || homeLng != 0.0
}

@Keep
@IgnoreExtraProperties
data class TuitionSource(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val url: String = "",
    val sourceType: String = SourceType.FACEBOOK_GROUP.name,
    val packageName: String = "",
    val fbGroupId: String = "",
    val active: Boolean = true,
    val postCount: Long = 0L,
    val lastSyncedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val typeEnum: SourceType
        get() = SourceType.fromRaw(sourceType)
}

@Keep
@IgnoreExtraProperties
data class TuitionMatch(
    @DocumentId val id: String = "",
    val userId: String = "",
    val sourceId: String = "",
    val sourceName: String = "Direct Post",
    val sourceType: String = "SHARED_POST",
    val title: String = "",
    val rawPostText: String = "",
    val subjects: List<String> = emptyList(),
    val studentLevel: String = "",
    val salaryText: String = "Not specified",
    val salaryAmount: Long = 0L,
    val currency: String = "BDT",
    val phoneNumbers: List<String> = emptyList(),
    val locationText: String = "",
    val jobLat: Double = 0.0,
    val jobLng: Double = 0.0,
    val distanceKm: Double = -1.0,
    val daysPerWeek: String = "",
    val timing: String = "",
    val matchScore: Long = 0L,
    val suitable: Boolean = false,
    val matchReasons: List<String> = emptyList(),
    val concerns: List<String> = emptyList(),
    val status: String = MatchStatus.NEW.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val statusEnum: MatchStatus
        get() = MatchStatus.fromRaw(status)
    val hasDistance: Boolean
        get() = distanceKm >= 0.0
    val hasJobCoordinates: Boolean
        get() = jobLat != 0.0 || jobLng != 0.0
}

@Keep
@IgnoreExtraProperties
data class TrainingMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = ChatRole.USER.name,
    val content: String = "",
    val profileUpdated: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    val roleEnum: ChatRole
        get() = ChatRole.fromRaw(role)
}

@Keep
@IgnoreExtraProperties
data class MatchAlert(
    @DocumentId val id: String = "",
    val userId: String = "",
    val matchId: String = "",
    val title: String = "",
    val body: String = "",
    val matchScore: Long = 0L,
    val seen: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class AnalyzedPostResult(
    val title: String,
    val subjects: List<String>,
    val studentLevel: String,
    val salaryText: String,
    val salaryAmount: Long,
    val currency: String,
    val phoneNumbers: List<String>,
    val locationText: String,
    val daysPerWeek: String,
    val timing: String,
    val matchScore: Long,
    val suitable: Boolean,
    val matchReasons: List<String>,
    val concerns: List<String>
)

data class TrainingTurnResult(
    val reply: String,
    val shouldUpdateProfile: Boolean,
    val updatedHomeAddress: String?,
    val updatedSubjects: List<String>?,
    val updatedLevels: List<String>?,
    val updatedMinSalary: Long?,
    val updatedCurrency: String?,
    val updatedMaxDistanceKm: Double?,
    val updatedDaysPerWeek: Long?,
    val updatedTiming: String?,
    val updatedGenderPreference: String?,
    val updatedMatchThreshold: Long?,
    val updatedSummary: String?
)
