package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AnalyzedPostResult
import com.example.data.ChatRole
import com.example.data.FacebookGraphClient
import com.example.data.LocationHelper
import com.example.data.MatchAlert
import com.example.data.MatchStatus
import com.example.data.NotificationHelper
import com.example.data.SourceType
import com.example.data.TrainingMessage
import com.example.data.TuitionAiService
import com.example.data.TuitionMatch
import com.example.data.TuitionSource
import com.example.data.TutorProfile
import com.example.data.TutorScoutRepository
import com.example.data.UiState
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "TutorScoutVM"
private const val STOP_TIMEOUT_MS = 5_000L

data class ActionBanner(
    val message: String,
    val isError: Boolean = false
)

class TutorScoutViewModel(
    private val repository: TutorScoutRepository,
    private val aiService: TuitionAiService,
    private val currentUserId: String,
    displayName: String
) : ViewModel() {

    private fun <T> Flow<T>.toUiState(): StateFlow<UiState<T>> =
        this.map<T, UiState<T>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Stream error", rootError)
                emit(UiState.Error(rootError.message ?: "Failed to sync data"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading
            )

    val profileState: StateFlow<UiState<TutorProfile?>> =
        repository.observeProfile(currentUserId).toUiState()

    val sourcesState: StateFlow<UiState<List<TuitionSource>>> =
        repository.observeSources(currentUserId).toUiState()

    val matchesState: StateFlow<UiState<List<TuitionMatch>>> =
        repository.observeMatches(currentUserId).toUiState()

    val chatState: StateFlow<UiState<List<TrainingMessage>>> =
        repository.observeChatMessages(currentUserId).toUiState()

    val alertsState: StateFlow<UiState<List<MatchAlert>>> =
        repository.observeAlerts(currentUserId).toUiState()

    private val _isAnalyzing = MutableStateFlow(false)
    val isAnalyzing: StateFlow<Boolean> = _isAnalyzing.asStateFlow()

    private val _isTrainingSending = MutableStateFlow(false)
    val isTrainingSending: StateFlow<Boolean> = _isTrainingSending.asStateFlow()

    private val _syncingSourceId = MutableStateFlow<String?>(null)
    val syncingSourceId: StateFlow<String?> = _syncingSourceId.asStateFlow()

    private val _banner = MutableStateFlow<ActionBanner?>(null)
    val banner: StateFlow<ActionBanner?> = _banner.asStateFlow()

    private val _lastCreatedMatchId = MutableStateFlow<String?>(null)
    val lastCreatedMatchId: StateFlow<String?> = _lastCreatedMatchId.asStateFlow()

    init {
        viewModelScope.launch {
            repository.ensureProfileExists(displayName).onFailure { e ->
                _banner.value = ActionBanner(
                    e.localizedMessage ?: "Could not initialize profile.",
                    isError = true
                )
            }
        }
    }

    fun clearBanner() {
        _banner.value = null
    }

    fun consumeLastCreatedMatch() {
        _lastCreatedMatchId.value = null
    }

    private fun currentProfileOrDefault(): TutorProfile =
        (profileState.value as? UiState.Success)?.data ?: TutorProfile(userId = currentUserId)

    private fun currentMessages(): List<TrainingMessage> =
        (chatState.value as? UiState.Success)?.data.orEmpty()

    private fun currentMatches(): List<TuitionMatch> =
        (matchesState.value as? UiState.Success)?.data.orEmpty()

    fun sendTrainingMessage(context: Context, rawMessage: String) {
        val text = rawMessage.trim()
        if (text.isEmpty() || _isTrainingSending.value) return
        val appContext = context.applicationContext
        val profileSnapshot = currentProfileOrDefault()
        val historySnapshot = currentMessages()

        viewModelScope.launch {
            _isTrainingSending.value = true
            try {
                repository.addChatMessage(ChatRole.USER, text, profileUpdated = false)
                    .onFailure { throw it }

                val result = aiService.sendTrainingTurn(text, historySnapshot, profileSnapshot)
                var updatedAny = false

                if (result.shouldUpdateProfile) {
                    val updates = mutableMapOf<String, Any>()
                    result.updatedSubjects?.let { updates["preferredSubjects"] = it.take(20) }
                    result.updatedLevels?.let { updates["preferredLevels"] = it.take(15) }
                    result.updatedMinSalary?.let { updates["minSalary"] = it.coerceIn(0L, 10_000_000L) }
                    result.updatedCurrency?.let { updates["currency"] = it.take(12) }
                    result.updatedMaxDistanceKm?.let { updates["maxDistanceKm"] = it.coerceIn(0.5, 500.0) }
                    result.updatedDaysPerWeek?.let { updates["preferredDaysPerWeek"] = it.coerceIn(1L, 7L) }
                    result.updatedTiming?.let { updates["preferredTiming"] = it.take(120) }
                    result.updatedGenderPreference?.let { updates["tutorGenderPreference"] = it.take(60) }
                    result.updatedMatchThreshold?.let { updates["matchThreshold"] = it.coerceIn(0L, 100L) }
                    result.updatedSummary?.let { updates["trainingSummary"] = it.take(1500) }

                    var newHomeLat = profileSnapshot.homeLat
                    var newHomeLng = profileSnapshot.homeLng
                    val newAddress = result.updatedHomeAddress
                    if (!newAddress.isNullOrBlank()) {
                        updates["homeAddress"] = newAddress.take(300)
                        val geo = LocationHelper.geocodeAddress(appContext, newAddress)
                        if (geo != null) {
                            newHomeLat = geo.lat
                            newHomeLng = geo.lng
                            updates["homeLat"] = geo.lat
                            updates["homeLng"] = geo.lng
                        }
                    }

                    if (updates.isNotEmpty()) {
                        repository.updateProfileFields(updates).onSuccess {
                            updatedAny = true
                            if (!newAddress.isNullOrBlank() && (newHomeLat != 0.0 || newHomeLng != 0.0)) {
                                recalculateMatchDistances(appContext, newHomeLat, newHomeLng)
                            }
                        }
                    }
                }

                repository.addChatMessage(
                    ChatRole.ASSISTANT,
                    result.reply,
                    profileUpdated = updatedAny
                )

                if (updatedAny) {
                    _banner.value = ActionBanner("AI Trainer updated your match preferences.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI training chat timed out", e)
                _banner.value = ActionBanner("AI Trainer timed out. Please try again.", isError = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI training chat failed", e)
                _banner.value = ActionBanner(e.localizedMessage ?: "AI Trainer error.", isError = true)
            } finally {
                _isTrainingSending.value = false
            }
        }
    }

    fun setHomeFromDeviceGps(context: Context) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val loc = LocationHelper.getLastKnownDeviceLocation(appContext)
            if (loc == null) {
                _banner.value = ActionBanner(
                    "No recent GPS fix yet. Type your home area in the chat or open Maps once.",
                    isError = true
                )
                return@launch
            }
            val resolved = LocationHelper.reverseGeocode(appContext, loc.lat, loc.lng)
                ?: "Pinned location (${String.format("%.4f", loc.lat)}, ${String.format("%.4f", loc.lng)})"
            repository.updateProfileFields(
                mapOf(
                    "homeAddress" to resolved.take(300),
                    "homeLat" to loc.lat,
                    "homeLng" to loc.lng
                )
            ).onSuccess {
                recalculateMatchDistances(appContext, loc.lat, loc.lng)
                repository.addChatMessage(
                    ChatRole.USER,
                    "My home location is: $resolved",
                    profileUpdated = true
                )
                repository.addChatMessage(
                    ChatRole.ASSISTANT,
                    "Saved your home GPS coordinates ($resolved). Every tuition post will now calculate its distance from here.",
                    profileUpdated = true
                )
                _banner.value = ActionBanner("Home location saved from GPS.")
            }.onFailure { e ->
                _banner.value = ActionBanner(e.localizedMessage ?: "Could not save location.", isError = true)
            }
        }
    }

    fun setHomeFromManualAddress(context: Context, address: String) {
        val clean = address.trim()
        if (clean.isEmpty()) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            val geo = LocationHelper.geocodeAddress(appContext, clean)
            val updates = mutableMapOf<String, Any>("homeAddress" to (geo?.resolvedAddress ?: clean).take(300))
            if (geo != null) {
                updates["homeLat"] = geo.lat
                updates["homeLng"] = geo.lng
            }
            repository.updateProfileFields(updates).onSuccess {
                if (geo != null) {
                    recalculateMatchDistances(appContext, geo.lat, geo.lng)
                    _banner.value = ActionBanner("Home location pinned & match distances updated.")
                } else {
                    _banner.value = ActionBanner("Address saved (geocoder could not pin exact coordinates).")
                }
            }.onFailure { e ->
                _banner.value = ActionBanner(e.localizedMessage ?: "Failed to update home address.", isError = true)
            }
        }
    }

    private suspend fun recalculateMatchDistances(context: Context, homeLat: Double, homeLng: Double) {
        val matches = currentMatches()
        for (match in matches) {
            if (match.id.isBlank()) continue
            var jobLat = match.jobLat
            var jobLng = match.jobLng
            if (jobLat == 0.0 && jobLng == 0.0 && match.locationText.isNotBlank()) {
                val geo = LocationHelper.geocodeAddress(context, match.locationText)
                if (geo != null) {
                    jobLat = geo.lat
                    jobLng = geo.lng
                }
            }
            val dist = LocationHelper.distanceKm(homeLat, homeLng, jobLat, jobLng)
            if (dist >= 0.0) {
                repository.updateMatchLocation(match.id, match.locationText, jobLat, jobLng, dist)
            }
        }
    }

    fun scanTuitionPost(
        context: Context,
        rawText: String,
        sourceId: String = "",
        sourceName: String = "Direct Post",
        sourceType: String = "SHARED_POST"
    ) {
        val text = rawText.trim()
        if (text.length < 10) {
            _banner.value = ActionBanner("Paste a complete tuition post to analyze.", isError = true)
            return
        }
        val appContext = context.applicationContext
        val profile = currentProfileOrDefault()
        viewModelScope.launch {
            _isAnalyzing.value = true
            try {
                val analysis = aiService.analyzeTuitionPost(text, profile)
                val matchId = persistAnalyzedMatch(
                    appContext, analysis, text, profile, sourceId, sourceName, sourceType
                )
                if (sourceId.isNotBlank()) {
                    repository.markSourceSynced(sourceId, 1L)
                }
                _lastCreatedMatchId.value = matchId
                _banner.value = ActionBanner(
                    "Scored ${analysis.matchScore}% — ${if (analysis.suitable) "Suitable match!" else "Saved for review."}"
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Post analysis timed out", e)
                _banner.value = ActionBanner("Analysis timed out. Please try again.", isError = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Post analysis failed", e)
                _banner.value = ActionBanner(e.localizedMessage ?: "Failed to analyze post.", isError = true)
            } finally {
                _isAnalyzing.value = false
            }
        }
    }

    fun scanTuitionScreenshot(
        context: Context,
        bitmap: Bitmap,
        extraNote: String,
        sourceName: String = "Screenshot Scan"
    ) {
        val appContext = context.applicationContext
        val profile = currentProfileOrDefault()
        viewModelScope.launch {
            _isAnalyzing.value = true
            try {
                val analysis = aiService.analyzeTuitionScreenshot(bitmap, extraNote, profile)
                val rawSummary = extraNote.ifBlank { "Analyzed from shared screenshot image." }
                val matchId = persistAnalyzedMatch(
                    appContext, analysis, rawSummary, profile, "", sourceName, "SHARED_POST"
                )
                _lastCreatedMatchId.value = matchId
                _banner.value = ActionBanner(
                    "Screenshot analyzed: ${analysis.matchScore}% match!"
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Screenshot analysis timed out", e)
                _banner.value = ActionBanner("Screenshot analysis timed out. Please try again.", isError = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Screenshot analysis failed", e)
                _banner.value = ActionBanner(e.localizedMessage ?: "Failed to analyze screenshot.", isError = true)
            } finally {
                _isAnalyzing.value = false
            }
        }
    }

    private suspend fun persistAnalyzedMatch(
        appContext: Context,
        analysis: AnalyzedPostResult,
        rawText: String,
        profile: TutorProfile,
        sourceId: String,
        sourceName: String,
        sourceType: String
    ): String? {
        var jobLat = 0.0
        var jobLng = 0.0
        var distanceKm = -1.0
        if (analysis.locationText.isNotBlank()) {
            val jobGeo = LocationHelper.geocodeAddress(appContext, analysis.locationText)
            if (jobGeo != null) {
                jobLat = jobGeo.lat
                jobLng = jobGeo.lng
                if (profile.hasHomeCoordinates) {
                    distanceKm = LocationHelper.distanceKm(profile.homeLat, profile.homeLng, jobLat, jobLng)
                }
            }
        }

        val match = TuitionMatch(
            userId = currentUserId,
            sourceId = sourceId,
            sourceName = sourceName.ifBlank { "Direct Post" },
            sourceType = sourceType,
            title = analysis.title,
            rawPostText = rawText,
            subjects = analysis.subjects,
            studentLevel = analysis.studentLevel,
            salaryText = analysis.salaryText,
            salaryAmount = analysis.salaryAmount,
            currency = analysis.currency,
            phoneNumbers = analysis.phoneNumbers,
            locationText = analysis.locationText,
            jobLat = jobLat,
            jobLng = jobLng,
            distanceKm = distanceKm,
            daysPerWeek = analysis.daysPerWeek,
            timing = analysis.timing,
            matchScore = analysis.matchScore,
            suitable = analysis.suitable,
            matchReasons = analysis.matchReasons,
            concerns = analysis.concerns,
            status = MatchStatus.NEW.name
        )

        val matchId = repository.addMatch(match).getOrThrow()

        if (analysis.suitable || analysis.matchScore >= profile.matchThreshold) {
            val distSuffix = if (distanceKm >= 0.0) " • ${distanceKm} km away" else ""
            val alertBody = "${analysis.salaryText}$distSuffix" +
                (if (analysis.locationText.isNotBlank()) " • ${analysis.locationText}" else "")
            val alertTitle = "${analysis.matchScore}% Match: ${analysis.title}"

            repository.addAlert(matchId, alertTitle, alertBody, analysis.matchScore)
            if (profile.notificationsEnabled) {
                NotificationHelper.showMatchNotification(
                    appContext,
                    matchId.hashCode(),
                    alertTitle,
                    alertBody
                )
            }
        }
        return matchId
    }

    fun addSource(
        name: String,
        url: String,
        sourceType: SourceType,
        packageName: String = ""
    ) {
        val groupId = if (sourceType == SourceType.FACEBOOK_GROUP) {
            FacebookGraphClient.extractGroupId(url)
        } else {
            ""
        }
        viewModelScope.launch {
            repository.addSource(name, url, sourceType, packageName, groupId)
                .onSuccess {
                    _banner.value = ActionBanner("Added \"${name.trim()}\" to your sources.")
                }
                .onFailure { e ->
                    _banner.value = ActionBanner(e.localizedMessage ?: "Failed to add source.", isError = true)
                }
        }
    }

    fun toggleSourceActive(sourceId: String, active: Boolean) {
        viewModelScope.launch {
            repository.toggleSourceActive(sourceId, active)
                .onFailure { e ->
                    _banner.value = ActionBanner(e.localizedMessage ?: "Could not update source.", isError = true)
                }
        }
    }

    fun deleteSource(sourceId: String) {
        viewModelScope.launch {
            repository.deleteSource(sourceId)
                .onSuccess { _banner.value = ActionBanner("Source removed.") }
                .onFailure { e ->
                    _banner.value = ActionBanner(e.localizedMessage ?: "Could not delete source.", isError = true)
                }
        }
    }

    fun syncFacebookGroup(context: Context, source: TuitionSource) {
        val appContext = context.applicationContext
        val token = FacebookGraphClient.getToken(appContext)
        if (token.isBlank()) {
            _banner.value = ActionBanner(
                "Add a Meta Graph API token in Settings, or tap Open Group and share/paste a post directly.",
                isError = true
            )
            return
        }
        val groupId = source.fbGroupId.ifBlank { FacebookGraphClient.extractGroupId(source.url) }
        val profile = currentProfileOrDefault()
        viewModelScope.launch {
            _syncingSourceId.value = source.id
            try {
                when (val result = FacebookGraphClient.fetchGroupFeed(groupId, token)) {
                    is FacebookGraphClient.FetchResult.Error -> {
                        _banner.value = ActionBanner(result.message, isError = true)
                    }
                    is FacebookGraphClient.FetchResult.Success -> {
                        var added = 0L
                        for (postText in result.posts.take(5)) {
                            val analysis = aiService.analyzeTuitionPost(postText, profile)
                            persistAnalyzedMatch(
                                appContext,
                                analysis,
                                postText,
                                profile,
                                source.id,
                                source.name,
                                "FACEBOOK_GROUP"
                            )
                            added++
                        }
                        repository.markSourceSynced(source.id, added)
                        _banner.value = ActionBanner("Synced $added recent post(s) from ${source.name}.")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Facebook group sync failed", e)
                _banner.value = ActionBanner(e.localizedMessage ?: "Sync failed.", isError = true)
            } finally {
                _syncingSourceId.value = null
            }
        }
    }

    fun saveMetaToken(context: Context, token: String) {
        FacebookGraphClient.saveToken(context, token)
        val connected = token.trim().isNotEmpty()
        viewModelScope.launch {
            repository.updateProfileFields(mapOf("metaConnected" to connected))
                .onSuccess {
                    _banner.value = ActionBanner(
                        if (connected) "Meta Graph API token saved locally on this device."
                        else "Meta Graph API token removed."
                    )
                }
                .onFailure { e ->
                    _banner.value = ActionBanner(e.localizedMessage ?: "Failed to update connection state.", isError = true)
                }
        }
    }

    fun updateNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateProfileFields(mapOf("notificationsEnabled" to enabled))
        }
    }

    fun updateMatchThreshold(threshold: Long) {
        viewModelScope.launch {
            repository.updateProfileFields(mapOf("matchThreshold" to threshold.coerceIn(0L, 100L)))
        }
    }

    fun updateMatchStatus(matchId: String, status: MatchStatus) {
        viewModelScope.launch {
            repository.updateMatchStatus(matchId, status)
                .onFailure { e ->
                    _banner.value = ActionBanner(e.localizedMessage ?: "Could not update match.", isError = true)
                }
        }
    }

    fun deleteMatch(matchId: String) {
        viewModelScope.launch {
            repository.deleteMatch(matchId)
                .onSuccess { _banner.value = ActionBanner("Match removed.") }
                .onFailure { e ->
                    _banner.value = ActionBanner(e.localizedMessage ?: "Could not delete match.", isError = true)
                }
        }
    }

    fun recalculateSingleMatchDistance(context: Context, match: TuitionMatch) {
        val profile = currentProfileOrDefault()
        if (match.locationText.isBlank()) {
            _banner.value = ActionBanner("This post has no location to geocode.", isError = true)
            return
        }
        val appContext = context.applicationContext
        viewModelScope.launch {
            val geo = LocationHelper.geocodeAddress(appContext, match.locationText)
            if (geo == null) {
                _banner.value = ActionBanner("Could not pinpoint \"${match.locationText}\" on the map.", isError = true)
                return@launch
            }
            val dist = if (profile.hasHomeCoordinates) {
                LocationHelper.distanceKm(profile.homeLat, profile.homeLng, geo.lat, geo.lng)
            } else {
                -1.0
            }
            repository.updateMatchLocation(match.id, match.locationText, geo.lat, geo.lng, dist)
                .onSuccess {
                    val msg = if (dist >= 0.0) "Distance updated: $dist km from home."
                    else "Pinned job on map. Set your home address to measure distance."
                    _banner.value = ActionBanner(msg)
                }
        }
    }

    fun markAlertSeen(alertId: String) {
        viewModelScope.launch { repository.markAlertSeen(alertId) }
    }

    fun markAllAlertsSeen(alerts: List<MatchAlert>) {
        val unseenIds = alerts.filter { !it.seen && it.id.isNotBlank() }.map { it.id }
        if (unseenIds.isEmpty()) return
        viewModelScope.launch { repository.markAllAlertsSeen(unseenIds) }
    }

    fun deleteAlert(alertId: String) {
        viewModelScope.launch { repository.deleteAlert(alertId) }
    }

    fun clearChatHistory(messages: List<TrainingMessage>) {
        val ids = messages.mapNotNull { it.id.takeIf(String::isNotBlank) }
        if (ids.isEmpty()) return
        viewModelScope.launch {
            repository.clearChatHistory(ids)
                .onSuccess { _banner.value = ActionBanner("Training chat cleared (your saved preferences remain).") }
        }
    }
}
