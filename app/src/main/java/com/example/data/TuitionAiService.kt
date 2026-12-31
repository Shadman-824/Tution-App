package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "TuitionAiService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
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
)

class TuitionAiService {

    private val postAnalysisSchema = Schema.obj(
        properties = mapOf(
            "title" to Schema.string(description = "Concise title summarizing the tuition offer, e.g. 'HSC Physics & Math Tutor'"),
            "subjects" to Schema.array(Schema.string(), description = "Subjects requested"),
            "studentLevel" to Schema.string(description = "Grade, class, or curriculum level"),
            "salaryText" to Schema.string(description = "Salary exactly as mentioned or 'Not specified'"),
            "salaryAmount" to Schema.integer(description = "Numeric salary per month (0 if unspecified)"),
            "currency" to Schema.string(description = "Currency code like BDT, INR, USD, GBP"),
            "phoneNumbers" to Schema.array(Schema.string(), description = "All contact phone/WhatsApp numbers extracted cleanly"),
            "locationText" to Schema.string(description = "Specific neighborhood, road, city, or landmark for Google Maps lookup"),
            "daysPerWeek" to Schema.string(description = "e.g. '3 days/week' or 'Not specified'"),
            "timing" to Schema.string(description = "Preferred time slot or 'Flexible'"),
            "matchScore" to Schema.integer(description = "0 to 100 suitability score against the tutor profile"),
            "suitable" to Schema.boolean(description = "true if matchScore >= profile threshold"),
            "matchReasons" to Schema.array(Schema.string(), description = "1 to 4 concise reasons it fits"),
            "concerns" to Schema.array(Schema.string(), description = "0 to 3 potential concerns or missing info")
        )
    )

    private val trainingTurnSchema = Schema.obj(
        properties = mapOf(
            "reply" to Schema.string(description = "Friendly, concise conversational reply confirming what you learned and asking for any helpful missing preference"),
            "shouldUpdateProfile" to Schema.boolean(description = "true if the user stated or changed any preference, salary, subject, level, timing, gender preference, threshold, or home location"),
            "updatedHomeAddress" to Schema.string(description = "New home address/area if mentioned", nullable = true),
            "updatedSubjects" to Schema.array(Schema.string(), description = "Full updated preferred subjects list if mentioned", nullable = true),
            "updatedLevels" to Schema.array(Schema.string(), description = "Full updated preferred student levels list if mentioned", nullable = true),
            "updatedMinSalary" to Schema.integer(description = "New minimum monthly salary integer if mentioned", nullable = true),
            "updatedCurrency" to Schema.string(description = "Currency code (BDT, INR, USD, GBP, etc.) if mentioned", nullable = true),
            "updatedMaxDistanceKm" to Schema.double(description = "Max commute distance in km if mentioned", nullable = true),
            "updatedDaysPerWeek" to Schema.integer(description = "Preferred days per week (1-7) if mentioned", nullable = true),
            "updatedTiming" to Schema.string(description = "Preferred time window if mentioned", nullable = true),
            "updatedGenderPreference" to Schema.string(description = "Gender preference (Any/Male/Female) if mentioned", nullable = true),
            "updatedMatchThreshold" to Schema.integer(description = "Minimum match score (0-100) to trigger alerts if mentioned", nullable = true),
            "updatedSummary" to Schema.string(description = "Concise 1-2 sentence summary of the tutor's complete trained criteria", nullable = true)
        ),
        optionalProperties = listOf(
            "updatedHomeAddress",
            "updatedSubjects",
            "updatedLevels",
            "updatedMinSalary",
            "updatedCurrency",
            "updatedMaxDistanceKm",
            "updatedDaysPerWeek",
            "updatedTiming",
            "updatedGenderPreference",
            "updatedMatchThreshold",
            "updatedSummary"
        )
    )

    private fun analysisConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = postAnalysisSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun trainingConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = trainingTurnSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = analysisConfig(ThinkingLevel.LOW),
            systemInstruction = content {
                text(
                    "You are TutorScout AI, an expert tuition job analyzer. " +
                        "Extract accurate structured fields from raw Facebook group posts, WhatsApp messages, " +
                        "or tuition app screenshots (including Bangla, Hindi, English, or mixed transliterated text). " +
                        "Be precise with phone numbers and salaries. Score suitability honestly (0-100) strictly " +
                        "against the tutor's trained preferences."
                )
            }
        )
    }

    private val fallbackAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = analysisConfig(ThinkingLevel.MINIMAL),
            systemInstruction = content {
                text(
                    "You are TutorScout AI, an expert tuition job analyzer. " +
                        "Extract accurate structured fields from raw Facebook group posts, WhatsApp messages, " +
                        "or tuition app screenshots (including Bangla, Hindi, English, or mixed transliterated text). " +
                        "Be precise with phone numbers and salaries. Score suitability honestly (0-100) strictly " +
                        "against the tutor's trained preferences."
                )
            }
        )
    }

    private val primaryTrainingModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = trainingConfig(ThinkingLevel.LOW),
            systemInstruction = content {
                text(
                    "You are TutorScout's personal AI Trainer. Your job is to interview and learn the tutor's " +
                        "exact preferences: subjects they teach, student classes/levels, minimum monthly salary & currency, " +
                        "preferred days per week, timing, gender preference, home location/neighborhood, max commute distance (km), " +
                        "and minimum match score threshold for notifications. Whenever the user shares any new preference or home location, " +
                        "set shouldUpdateProfile=true and populate the updated fields cleanly while keeping existing preferences intact. " +
                        "Keep replies crisp, warm, and actionable."
                )
            }
        )
    }

    private val fallbackTrainingModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = trainingConfig(ThinkingLevel.MINIMAL),
            systemInstruction = content {
                text(
                    "You are TutorScout's personal AI Trainer. Your job is to interview and learn the tutor's " +
                        "exact preferences: subjects they teach, student classes/levels, minimum monthly salary & currency, " +
                        "preferred days per week, timing, gender preference, home location/neighborhood, max commute distance (km), " +
                        "and minimum match score threshold for notifications. Whenever the user shares any new preference or home location, " +
                        "set shouldUpdateProfile=true and populate the updated fields cleanly while keeping existing preferences intact. " +
                        "Keep replies crisp, warm, and actionable."
                )
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    private fun profileContext(profile: TutorProfile): String = """
        Current Tutor Profile:
        - Home Address: ${profile.homeAddress.ifBlank { "Not set" }}
        - Preferred Subjects: ${profile.preferredSubjects.joinToString(", ").ifBlank { "Not set" }}
        - Preferred Levels: ${profile.preferredLevels.joinToString(", ").ifBlank { "Not set" }}
        - Minimum Salary: ${profile.minSalary} ${profile.currency}
        - Max Distance: ${profile.maxDistanceKm} km
        - Preferred Days/Week: ${profile.preferredDaysPerWeek}
        - Preferred Timing: ${profile.preferredTiming}
        - Gender Preference: ${profile.tutorGenderPreference}
        - Alert Match Threshold: ${profile.matchThreshold}%
        - Training Summary: ${profile.trainingSummary}
    """.trimIndent()

    suspend fun analyzeTuitionPost(
        rawPostText: String,
        profile: TutorProfile
    ): AnalyzedPostResult {
        val prompt = """
            ${profileContext(profile)}

            Analyze this tuition post carefully and return structured JSON:
            \"\"\"
            ${rawPostText.take(3800)}
            \"\"\"
        """.trimIndent()

        val jsonString = runWithFallback(primaryAnalysisModel, fallbackAnalysisModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }
        return parsePostAnalysisJson(jsonString, profile)
    }

    suspend fun analyzeTuitionScreenshot(
        bitmap: Bitmap,
        extraNote: String,
        profile: TutorProfile
    ): AnalyzedPostResult {
        val prompt = content {
            image(bitmap)
            text(
                """
                ${profileContext(profile)}

                Read all text from this tuition post screenshot (from Facebook or a tuition app) and extract the structured tuition offer fields.
                ${if (extraNote.isNotBlank()) "Additional user note: $extraNote" else ""}
                """.trimIndent()
            )
        }

        val jsonString = runWithFallback(primaryAnalysisModel, fallbackAnalysisModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }
        return parsePostAnalysisJson(jsonString, profile)
    }

    suspend fun sendTrainingTurn(
        userMessage: String,
        recentHistory: List<TrainingMessage>,
        currentProfile: TutorProfile
    ): TrainingTurnResult {
        val historyContent: List<Content> = recentHistory.takeLast(12).map { msg ->
            val role = if (msg.roleEnum == ChatRole.USER) "user" else "model"
            content(role) { text(msg.content) }
        }
        val promptText = """
            ${profileContext(currentProfile)}

            User says:
            "$userMessage"

            Respond with structured JSON. Remember: preserve existing subjects/levels unless the user explicitly replaces them, merge new additions cleanly, and set shouldUpdateProfile=true if any preference changed.
        """.trimIndent()

        val jsonString = runWithFallback(primaryTrainingModel, fallbackTrainingModel) { model ->
            val chat = model.startChat(history = historyContent)
            val buffer = StringBuilder()
            chat.sendMessageStream(promptText).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }
        return parseTrainingTurnJson(jsonString)
    }

    private fun parsePostAnalysisJson(jsonString: String, profile: TutorProfile): AnalyzedPostResult {
        if (jsonString.isBlank()) throw IllegalStateException("AI returned an empty analysis response.")
        val obj = JSONObject(jsonString)
        val score = obj.optLong("matchScore", 50L).coerceIn(0L, 100L)
        return AnalyzedPostResult(
            title = obj.optString("title", "Tuition Offer").ifBlank { "Tuition Offer" }.take(160),
            subjects = obj.optJSONArray("subjects").toStringList(15),
            studentLevel = obj.optString("studentLevel", "").take(120),
            salaryText = obj.optString("salaryText", "Not specified").ifBlank { "Not specified" }.take(100),
            salaryAmount = obj.optLong("salaryAmount", 0L).coerceAtLeast(0L),
            currency = obj.optString("currency", profile.currency).ifBlank { profile.currency }.take(12),
            phoneNumbers = obj.optJSONArray("phoneNumbers").toStringList(10),
            locationText = obj.optString("locationText", "").take(240),
            daysPerWeek = obj.optString("daysPerWeek", "Not specified").take(60),
            timing = obj.optString("timing", "Flexible").take(120),
            matchScore = score,
            suitable = obj.optBoolean("suitable", score >= profile.matchThreshold),
            matchReasons = obj.optJSONArray("matchReasons").toStringList(10),
            concerns = obj.optJSONArray("concerns").toStringList(10)
        )
    }

    private fun parseTrainingTurnJson(jsonString: String): TrainingTurnResult {
        if (jsonString.isBlank()) throw IllegalStateException("AI returned an empty training response.")
        val obj = JSONObject(jsonString)
        return TrainingTurnResult(
            reply = obj.optString("reply", "Got it! I noted that for future tuition matches."),
            shouldUpdateProfile = obj.optBoolean("shouldUpdateProfile", false),
            updatedHomeAddress = obj.optNullableString("updatedHomeAddress"),
            updatedSubjects = obj.optNullableStringList("updatedSubjects", 20),
            updatedLevels = obj.optNullableStringList("updatedLevels", 15),
            updatedMinSalary = if (obj.has("updatedMinSalary") && !obj.isNull("updatedMinSalary")) obj.optLong("updatedMinSalary") else null,
            updatedCurrency = obj.optNullableString("updatedCurrency"),
            updatedMaxDistanceKm = if (obj.has("updatedMaxDistanceKm") && !obj.isNull("updatedMaxDistanceKm")) obj.optDouble("updatedMaxDistanceKm") else null,
            updatedDaysPerWeek = if (obj.has("updatedDaysPerWeek") && !obj.isNull("updatedDaysPerWeek")) obj.optLong("updatedDaysPerWeek") else null,
            updatedTiming = obj.optNullableString("updatedTiming"),
            updatedGenderPreference = obj.optNullableString("updatedGenderPreference"),
            updatedMatchThreshold = if (obj.has("updatedMatchThreshold") && !obj.isNull("updatedMatchThreshold")) obj.optLong("updatedMatchThreshold") else null,
            updatedSummary = obj.optNullableString("updatedSummary")
        )
    }

    private fun JSONArray?.toStringList(limit: Int): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length().coerceAtMost(limit)) {
                val item = optString(i).trim()
                if (item.isNotEmpty()) add(item)
            }
        }
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val value = optString(key).trim()
        return value.ifEmpty { null }
    }

    private fun JSONObject.optNullableStringList(key: String, limit: Int): List<String>? {
        if (!has(key) || isNull(key)) return null
        return optJSONArray(key)?.toStringList(limit)
    }
}
