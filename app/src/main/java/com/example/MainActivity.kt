package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.signOut
import com.example.core.configureAppCheck
import com.example.data.MatchStatus
import com.example.data.NotificationHelper
import com.example.data.TuitionAiService
import com.example.data.TuitionMatch
import com.example.data.TuitionSource
import com.example.data.TutorScoutRepository
import com.example.data.UiState
import com.example.ui.TutorScoutViewModel
import com.example.ui.screens.AlertsScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.MatchDetailSheet
import com.example.ui.screens.QuickScanSheet
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SourcesScreen
import com.example.ui.screens.TrainerChatScreen
import com.example.ui.theme.TutorScoutTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

private data class IncomingShare(
    val text: String = "",
    val imageUri: Uri? = null
)

private enum class MainTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
) {
    DASHBOARD("Matches", Icons.Rounded.Dashboard, Icons.Outlined.Dashboard, "tab_matches"),
    SOURCES("Sources", Icons.Rounded.Groups, Icons.Outlined.Groups, "tab_sources"),
    TRAINER("Train AI", Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome, "tab_trainer"),
    ALERTS("Alerts", Icons.Rounded.Notifications, Icons.Outlined.Notifications, "tab_alerts")
}

class MainActivity : ComponentActivity() {
    private var incomingShareState = mutableStateOf<IncomingShare?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Step 1: Configure App Check with launch intent BEFORE Compose UI, ViewModels, or Firebase ops
        configureAppCheck(this, intent)
        NotificationHelper.ensureChannel(this)
        handleShareIntent(intent)

        enableEdgeToEdge()
        setContent {
            TutorScoutTheme {
                val pendingShare by incomingShareState
                AppContent(
                    incomingShare = pendingShare,
                    onConsumeShare = { incomingShareState.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val type = intent.type.orEmpty()
        when {
            type.startsWith("text/") -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
                if (sharedText.isNotEmpty()) {
                    incomingShareState.value = IncomingShare(text = sharedText)
                }
            }
            type.startsWith("image/") -> {
                val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    incomingShareState.value = IncomingShare(imageUri = uri)
                }
            }
        }
    }
}

@Composable
private fun AppContent(
    incomingShare: IncomingShare?,
    onConsumeShare: () -> Unit
) {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        key(user.uid) {
            TutorScoutMainShell(
                currentUserId = user.uid,
                userEmail = user.email.orEmpty(),
                displayName = user.displayName.orEmpty(),
                incomingShare = incomingShare,
                onConsumeShare = onConsumeShare
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TutorScoutMainShell(
    currentUserId: String,
    userEmail: String,
    displayName: String,
    incomingShare: IncomingShare?,
    onConsumeShare: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: TutorScoutViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                TutorScoutViewModel(
                    repository = TutorScoutRepository(db),
                    aiService = TuitionAiService(),
                    currentUserId = currentUserId,
                    displayName = displayName
                )
            }
        }
    )

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val sourcesState by viewModel.sourcesState.collectAsStateWithLifecycle()
    val matchesState by viewModel.matchesState.collectAsStateWithLifecycle()
    val chatState by viewModel.chatState.collectAsStateWithLifecycle()
    val alertsState by viewModel.alertsState.collectAsStateWithLifecycle()
    val isAnalyzing by viewModel.isAnalyzing.collectAsStateWithLifecycle()
    val isTrainingSending by viewModel.isTrainingSending.collectAsStateWithLifecycle()
    val syncingSourceId by viewModel.syncingSourceId.collectAsStateWithLifecycle()
    val banner by viewModel.banner.collectAsStateWithLifecycle()
    val lastCreatedMatchId by viewModel.lastCreatedMatchId.collectAsStateWithLifecycle()

    val profile = (profileState as? UiState.Success)?.data
    val sources = (sourcesState as? UiState.Success)?.data.orEmpty()
    val matches = (matchesState as? UiState.Success)?.data.orEmpty()
    val alerts = (alertsState as? UiState.Success)?.data.orEmpty()
    val unseenAlertCount = remember(alerts) { alerts.count { !it.seen } }

    var activeTab by remember { mutableStateOf(MainTab.DASHBOARD) }
    var showSettings by remember { mutableStateOf(false) }
    var showScanSheet by remember { mutableStateOf(false) }
    var scanInitialText by remember { mutableStateOf("") }
    var scanInitialImageUri by remember { mutableStateOf<Uri?>(null) }
    var scanInitialSource by remember { mutableStateOf<TuitionSource?>(null) }
    var selectedMatch by remember { mutableStateOf<TuitionMatch?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    val repositoryForFormat = remember(context) { TutorScoutRepository(context) }

    LaunchedEffect(banner) {
        val current = banner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(current.message)
        viewModel.clearBanner()
    }

    LaunchedEffect(incomingShare) {
        if (incomingShare != null) {
            scanInitialText = incomingShare.text
            scanInitialImageUri = incomingShare.imageUri
            scanInitialSource = null
            showScanSheet = true
            onConsumeShare()
        }
    }

    LaunchedEffect(lastCreatedMatchId, matches) {
        val createdId = lastCreatedMatchId ?: return@LaunchedEffect
        val found = matches.firstOrNull { it.id == createdId }
        if (found != null) {
            selectedMatch = found
            activeTab = MainTab.DASHBOARD
            viewModel.consumeLastCreatedMatch()
        }
    }

    // Keep detail sheet fresh when Firestore updates the selected match
    val activeDetailMatch = remember(selectedMatch?.id, matches) {
        val targetId = selectedMatch?.id ?: return@remember null
        matches.firstOrNull { it.id == targetId } ?: selectedMatch
    }

    if (showSettings) {
        SettingsScreen(
            userEmail = userEmail,
            profile = profile,
            onBack = { showSettings = false },
            onSaveHomeAddress = { viewModel.setHomeFromManualAddress(context, it) },
            onUseGpsLocation = { viewModel.setHomeFromDeviceGps(context) },
            onUpdateThreshold = { viewModel.updateMatchThreshold(it) },
            onToggleNotifications = { viewModel.updateNotificationsEnabled(it) },
            onSaveMetaToken = { viewModel.saveMetaToken(context, it) },
            onSignOut = {
                showSettings = false
                signOut(credentialManager, scope)
            }
        )
        return
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            }
        },
        topBar = {
            TopAppBar(
                modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Text(
                        text = "TutorScout",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                },
                actions = {
                    IconButton(
                        onClick = { showSettings = true },
                        modifier = Modifier.testTag("open_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Settings and integrations"
                        )
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                MainTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { activeTab = tab },
                        icon = {
                            if (tab == MainTab.ALERTS && unseenAlertCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge {
                                            Text(unseenAlertCount.coerceAtMost(99).toString())
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = tab.label,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        },
                        label = { Text(tab.label, maxLines = 1) },
                        modifier = Modifier.testTag(tab.tag)
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (activeTab) {
                MainTab.DASHBOARD -> DashboardScreen(
                    profileState = profileState,
                    matchesState = matchesState,
                    sourcesState = sourcesState,
                    isAnalyzing = isAnalyzing,
                    onOpenQuickScan = {
                        scanInitialText = ""
                        scanInitialImageUri = null
                        scanInitialSource = null
                        showScanSheet = true
                    },
                    onOpenScreenshotScan = {
                        scanInitialText = ""
                        scanInitialImageUri = null
                        scanInitialSource = null
                        showScanSheet = true
                    },
                    onOpenTrainer = { activeTab = MainTab.TRAINER },
                    onSelectMatch = { selectedMatch = it },
                    onToggleSave = { match ->
                        val next = if (match.statusEnum == MatchStatus.SAVED) {
                            MatchStatus.NEW
                        } else {
                            MatchStatus.SAVED
                        }
                        viewModel.updateMatchStatus(match.id, next)
                    }
                )

                MainTab.SOURCES -> SourcesScreen(
                    sourcesState = sourcesState,
                    metaConnected = profile?.metaConnected == true,
                    syncingSourceId = syncingSourceId,
                    onAddSource = { name, url, type, pkg ->
                        viewModel.addSource(name, url, type, pkg)
                    },
                    onToggleActive = { id, active -> viewModel.toggleSourceActive(id, active) },
                    onDeleteSource = { viewModel.deleteSource(it) },
                    onScanFromSource = { source ->
                        scanInitialText = ""
                        scanInitialImageUri = null
                        scanInitialSource = source
                        showScanSheet = true
                    },
                    onSyncFacebookGroup = { source -> viewModel.syncFacebookGroup(context, source) },
                    onOpenSettings = { showSettings = true }
                )

                MainTab.TRAINER -> TrainerChatScreen(
                    profileState = profileState,
                    chatState = chatState,
                    isSending = isTrainingSending,
                    onSendMessage = { viewModel.sendTrainingMessage(context, it) },
                    onShareGpsLocation = { viewModel.setHomeFromDeviceGps(context) },
                    onClearChat = { viewModel.clearChatHistory(it) }
                )

                MainTab.ALERTS -> AlertsScreen(
                    alertsState = alertsState,
                    onOpenAlertMatch = { alert ->
                        viewModel.markAlertSeen(alert.id)
                        val match = matches.firstOrNull { it.id == alert.matchId }
                        if (match != null) {
                            selectedMatch = match
                        }
                    },
                    onMarkAllSeen = { viewModel.markAllAlertsSeen(it) },
                    onDeleteAlert = { viewModel.deleteAlert(it) },
                    formatTime = { repositoryForFormat.formatTimestamp(it) }
                )
            }
        }
    }

    if (showScanSheet) {
        QuickScanSheet(
            sources = sources,
            initialText = scanInitialText,
            initialImageUri = scanInitialImageUri,
            initialSource = scanInitialSource,
            onDismiss = { showScanSheet = false },
            onAnalyzeText = { text, srcId, srcName, srcType ->
                viewModel.scanTuitionPost(context, text, srcId, srcName, srcType)
            },
            onAnalyzeScreenshot = { bitmap, note, srcName ->
                viewModel.scanTuitionScreenshot(context, bitmap, note, srcName)
            }
        )
    }

    if (activeDetailMatch != null) {
        MatchDetailSheet(
            match = activeDetailMatch,
            profile = profile,
            onDismiss = { selectedMatch = null },
            onUpdateStatus = { viewModel.updateMatchStatus(activeDetailMatch.id, it) },
            onRecalculateDistance = {
                viewModel.recalculateSingleMatchDistance(context, activeDetailMatch)
            },
            onDelete = { viewModel.deleteMatch(activeDetailMatch.id) }
        )
    }
}
