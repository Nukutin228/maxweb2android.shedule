package com.example

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ViewTimeline
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.ViewTimeline
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.signOutUser
import com.example.data.firebase.VuzFirestoreRepository
import com.example.data.model.ThemeMode
import com.example.data.model.UiState
import com.example.data.sync.MaxBackgroundWebSyncService
import com.example.data.sync.ScheduleImportEngine
import com.example.notifications.ClassReminderManager
import com.example.ui.MainViewModel
import com.example.ui.auth.AuthScreen
import com.example.ui.max.MaxConnectFullScreenDialog
import com.example.ui.max.MaxImportPreviewDialog
import com.example.ui.max.MaxScheduleWebTabScreen
import com.example.ui.notifications.NotificationsScreen
import com.example.ui.onboarding.OnboardingDialog
import com.example.ui.profile.ProfileScreen
import com.example.ui.schedule.TimelineScreen
import com.example.ui.theme.VuzTimelineTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private enum class AppDestination(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
) {
    SCHEDULE(R.string.nav_schedule, Icons.Filled.ViewTimeline, Icons.Outlined.ViewTimeline, "nav_schedule"),
    MAX(R.string.nav_max, Icons.Filled.Widgets, Icons.Outlined.Widgets, "nav_max"),
    NOTIFICATIONS(R.string.nav_notifications, Icons.Filled.Notifications, Icons.Outlined.Notifications, "nav_notifications"),
    PROFILE(R.string.nav_profile, Icons.Filled.Person, Icons.Outlined.Person, "nav_profile")
}

private class OffscreenWebHostLayout(context: Context) : FrameLayout(context) {
    override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = false
    override fun onTouchEvent(event: MotionEvent?): Boolean = false
}

class MainActivity : ComponentActivity() {
    private val _pendingSharedText = MutableStateFlow<String?>(null)
    private val pendingSharedText: StateFlow<String?> = _pendingSharedText.asStateFlow()
    private var backgroundWebHost: FrameLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ClassReminderManager.ensureNotificationChannel(applicationContext)
        captureSharedIntent(intent)
        setContent {
            AppRoot(
                pendingSharedText = pendingSharedText,
                onConsumeSharedText = { _pendingSharedText.value = null }
            )
        }
        installBackgroundWebHost()
    }

    private fun installBackgroundWebHost() {
        val contentRoot = findViewById<ViewGroup>(android.R.id.content) ?: return
        val host = OffscreenWebHostLayout(this).apply {
            alpha = 0f
            translationX = -10_000f
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            layoutParams = FrameLayout.LayoutParams(1080, 1920)
        }
        contentRoot.addView(host)
        backgroundWebHost = host
        MaxBackgroundWebSyncService.attachHostContainer(host)
    }

    override fun onDestroy() {
        MaxBackgroundWebSyncService.attachHostContainer(null)
        backgroundWebHost?.let { host ->
            (host.parent as? ViewGroup)?.removeView(host)
        }
        backgroundWebHost = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureSharedIntent(intent)
    }

    private fun captureSharedIntent(incoming: Intent?) {
        if (incoming?.action == Intent.ACTION_SEND && incoming.type == "text/plain") {
            val shared = incoming.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!shared.isNullOrBlank()) {
                _pendingSharedText.value = shared
                incoming.removeExtra(Intent.EXTRA_TEXT)
            }
        }
    }
}

@Composable
private fun AppRoot(
    pendingSharedText: StateFlow<String?>,
    onConsumeSharedText: () -> Unit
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
        VuzTimelineTheme(themeMode = ThemeMode.SYSTEM) {
            AuthScreen(
                onAuthSuccess = { currentUser = Firebase.auth.currentUser }
            )
        }
    } else {
        key(user.uid) {
            AuthenticatedAppShell(
                currentUserId = user.uid,
                pendingSharedText = pendingSharedText,
                onConsumeSharedText = onConsumeSharedText,
                onSignedOut = { currentUser = Firebase.auth.currentUser }
            )
        }
    }
}

@Composable
private fun AuthenticatedAppShell(
    currentUserId: String,
    pendingSharedText: StateFlow<String?>,
    onConsumeSharedText: () -> Unit,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: MainViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                MainViewModel(
                    repository = VuzFirestoreRepository(db),
                    importEngine = ScheduleImportEngine(),
                    appContext = app.applicationContext,
                    currentUserId = currentUserId
                )
            }
        }
    )

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val lessonsState by viewModel.lessonsState.collectAsStateWithLifecycle()
    val selectedDateMillis by viewModel.selectedDateMillis.collectAsStateWithLifecycle()
    val parityOverride by viewModel.parityOverride.collectAsStateWithLifecycle()
    val nowTickMillis by viewModel.nowTickMillis.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val syncStatusText by viewModel.syncStatusText.collectAsStateWithLifecycle()
    val upcomingReminders by viewModel.upcomingReminders.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val pendingMaxImport by viewModel.pendingMaxImport.collectAsStateWithLifecycle()
    val autoSyncMaxEnabled by viewModel.autoSyncMaxEnabled.collectAsStateWithLifecycle()
    val sharedText by pendingSharedText.collectAsStateWithLifecycle()

    val profile = (profileState as? UiState.Success)?.data
    val themeMode = profile?.resolvedThemeMode() ?: ThemeMode.SYSTEM
    val allLessons = (lessonsState as? UiState.Success)?.data.orEmpty()

    var currentDestination by remember { mutableStateOf(AppDestination.SCHEDULE) }
    var showMaxConnectDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(sharedText) {
        val text = sharedText ?: return@LaunchedEffect
        currentDestination = AppDestination.SCHEDULE
        viewModel.parseMaxTextForPreview(text)
        onConsumeSharedText()
    }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearSnackbar()
    }

    BackHandler(enabled = currentDestination != AppDestination.SCHEDULE) {
        currentDestination = AppDestination.SCHEDULE
    }

    VuzTimelineTheme(themeMode = themeMode) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 600.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (!useNavigationRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp
                        ) {
                            AppDestination.entries.forEach { dest ->
                                val selected = currentDestination == dest
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentDestination = dest },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = stringResource(dest.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(dest.labelRes), maxLines = 1) },
                                    modifier = Modifier.testTag(dest.tag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useNavigationRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxHeight()
                        ) {
                            AppDestination.entries.forEach { dest ->
                                val selected = currentDestination == dest
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { currentDestination = dest },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = stringResource(dest.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(dest.labelRes), maxLines = 1) },
                                    modifier = Modifier.testTag(dest.tag)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 720.dp)
                                .fillMaxSize()
                        ) {
                            when (currentDestination) {
                                AppDestination.SCHEDULE -> TimelineScreen(
                                    profile = profile,
                                    lessonsState = lessonsState,
                                    deadlines = emptyList(),
                                    selectedDateMillis = selectedDateMillis,
                                    nowTickMillis = nowTickMillis,
                                    isSyncing = isSyncing,
                                    syncStatusText = syncStatusText,
                                    onSelectDate = viewModel::selectDate,
                                    onSelectWeekOffset = viewModel::selectWeekOffset,
                                    onJumpToToday = viewModel::jumpToToday,
                                    onSyncNow = viewModel::syncCurrentSource,
                                    onOpenMaxConnect = { showMaxConnectDialog = true },
                                    onSaveLesson = viewModel::saveLesson,
                                    onDeleteLesson = viewModel::deleteLesson
                                )

                                AppDestination.MAX -> MaxScheduleWebTabScreen(
                                    onOpenFullWeekImport = { showMaxConnectDialog = true },
                                    onShowMessage = viewModel::showMessage
                                )

                                AppDestination.NOTIFICATIONS -> NotificationsScreen(
                                    profile = profile,
                                    upcomingReminders = upcomingReminders,
                                    onUpdateSettings = viewModel::updateNotificationSettings,
                                    onSendTestNotification = viewModel::sendTestNotification
                                )

                                AppDestination.PROFILE -> ProfileScreen(
                                    profile = profile,
                                    isSyncing = isSyncing,
                                    autoSyncMaxEnabled = autoSyncMaxEnabled,
                                    lessonsCount = allLessons.size,
                                    onSaveAcademicProfile = viewModel::updateAcademicProfile,
                                    onUpdateSubgroup = viewModel::updateSubgroup,
                                    onOpenMaxConnect = { showMaxConnectDialog = true },
                                    onToggleAutoSyncMax = viewModel::setAutoSyncMaxEnabled,
                                    onBackgroundSyncMax = { viewModel.syncFromSavedMaxSession(autoInsert = true) },
                                    onClearSchedule = viewModel::clearAllSchedule,
                                    onUpdateThemeMode = viewModel::updateThemeMode,
                                    onSignOut = {
                                        signOutUser(
                                            credentialManager = credentialManager,
                                            scope = scope,
                                            onSignOutComplete = onSignedOut
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (showMaxConnectDialog) {
                MaxConnectFullScreenDialog(
                    onDismiss = { showMaxConnectDialog = false },
                    onCapturedPayload = { text, html, jsons, svgCardsJson, accumulatedLessons, accumulatedGroup ->
                        if (viewModel.parseMaxCapturedData(
                                rawText = text,
                                rawHtml = html,
                                interceptedJsons = jsons,
                                svgCardsJson = svgCardsJson,
                                accumulatedLessons = accumulatedLessons,
                                accumulatedGroup = accumulatedGroup
                            )
                        ) {
                            showMaxConnectDialog = false
                        }
                    },
                    onExtractViaSavedSession = { onDone ->
                        viewModel.syncFromSavedMaxSession(autoInsert = true) {
                            onDone()
                            showMaxConnectDialog = false
                        }
                    },
                    onShowMessage = viewModel::showMessage
                )
            }

            val previewResult = pendingMaxImport
            if (previewResult != null) {
                MaxImportPreviewDialog(
                    parseResult = previewResult,
                    onDismiss = viewModel::dismissMaxImportPreview,
                    onConfirm = viewModel::confirmMaxImport
                )
            }

            if (profile != null && !profile.onboardingCompleted) {
                OnboardingDialog(
                    onComplete = viewModel::completeOnboarding,
                    onSkip = viewModel::skipOnboarding
                )
            }
        }
    }
}
