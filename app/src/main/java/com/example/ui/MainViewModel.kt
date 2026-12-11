package com.example.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.VuzFirestoreRepository
import com.example.data.model.GradeRecord
import com.example.data.model.ScheduleLesson
import com.example.data.model.ScheduleShareHostMeta
import com.example.data.model.ScheduleSourceType
import com.example.data.model.ShareClientStatus
import com.example.data.model.SharedClientRecord
import com.example.data.model.StudentDeadline
import com.example.data.model.StudentProfile
import com.example.data.model.ThemeMode
import com.example.data.model.UiState
import com.example.data.model.WeekParity
import com.example.data.sync.MaxBackgroundWebSyncService
import com.example.data.sync.MaxHtmlScheduleService
import com.example.data.sync.ScheduleImportEngine
import com.example.notifications.ClassReminderManager
import com.example.notifications.ScheduledReminder
import com.example.R
import com.example.util.DateTimeUtils
import com.example.util.IphoneExportHelper
import com.example.widget.WidgetScheduleStore
import com.google.firebase.Firebase
import com.google.firebase.app
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
class MainViewModel(
    private val repository: VuzFirestoreRepository,
    private val importEngine: ScheduleImportEngine,
    private val appContext: Context,
    val currentUserId: String,
    private val htmlScheduleService: MaxHtmlScheduleService = MaxHtmlScheduleService(importEngine),
    private val backgroundWebSyncService: MaxBackgroundWebSyncService = MaxBackgroundWebSyncService(
        importEngine = importEngine,
        htmlScheduleService = htmlScheduleService
    )
) : ViewModel() {

    val profileState: StateFlow<UiState<StudentProfile?>> = repository.observeProfile(currentUserId)
        .map<StudentProfile?, UiState<StudentProfile?>> { UiState.Success(it) }
        .catch { error -> emit(unwrapFlowError(error, "Не удалось загрузить профиль")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    private val ownLessonsState: StateFlow<UiState<List<ScheduleLesson>>> = repository.observeLessons(currentUserId)
        .map<List<ScheduleLesson>, UiState<List<ScheduleLesson>>> { UiState.Success(it) }
        .catch { error -> emit(unwrapFlowError(error, "Не удалось загрузить расписание")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val shareHostMeta: StateFlow<ScheduleShareHostMeta?> = profileState
        .map { (it as? UiState.Success)?.data?.shareKey.orEmpty() }
        .distinctUntilChanged()
        .flatMapLatest { shareKey ->
            if (shareKey.isBlank()) flowOf(null)
            else repository.observeShareHostMeta(currentUserId).catch { emit(null) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    val shareClients: StateFlow<List<SharedClientRecord>> = profileState
        .map { (it as? UiState.Success)?.data?.shareKey.orEmpty() }
        .distinctUntilChanged()
        .flatMapLatest { shareKey ->
            if (shareKey.isBlank()) flowOf(emptyList())
            else repository.observeShareClients(currentUserId).catch { emit(emptyList()) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val clientMembershipState: StateFlow<UiState<SharedClientRecord?>> = profileState
        .map { (it as? UiState.Success)?.data?.linkedHostUserId.orEmpty() }
        .distinctUntilChanged()
        .flatMapLatest { hostUid ->
            if (hostUid.isBlank()) {
                flowOf<UiState<SharedClientRecord?>>(UiState.Success(null))
            } else {
                repository.observeClientMembership(hostUid, currentUserId)
                    .map<SharedClientRecord?, UiState<SharedClientRecord?>> { UiState.Success(it) }
                    .catch { emit(UiState.Success(null)) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val clientMembership: StateFlow<SharedClientRecord?> = clientMembershipState
        .map { (it as? UiState.Success)?.data }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    private val sharedSnapshotState: StateFlow<VuzFirestoreRepository.SharedSnapshotPayload?> = combine(
        profileState.map { (it as? UiState.Success)?.data?.linkedHostUserId.orEmpty() }.distinctUntilChanged(),
        clientMembershipState
    ) { hostUid, memState ->
        val mem = (memState as? UiState.Success)?.data
        if (hostUid.isNotBlank() && mem?.resolvedStatus() == ShareClientStatus.APPROVED) hostUid else ""
    }
        .distinctUntilChanged()
        .flatMapLatest { approvedHostUid ->
            if (approvedHostUid.isBlank()) {
                flowOf(null)
            } else {
                repository.observeSharedScheduleSnapshot(approvedHostUid, currentUserId)
                    .catch { emit(null) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    val isViewingSharedSchedule: StateFlow<Boolean> = combine(
        clientMembership,
        sharedSnapshotState
    ) { membership, snapshot ->
        membership?.resolvedStatus() == ShareClientStatus.APPROVED && snapshot != null
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    val sharedHostMetaSummary: StateFlow<Pair<String, String>?> = sharedSnapshotState
        .map { snap -> snap?.let { it.groupName to it.universityName } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    val sharedHostParityOffset: StateFlow<Int?> = sharedSnapshotState
        .map { snap -> snap?.weekParityOffset?.toInt() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    val lessonsState: StateFlow<UiState<List<ScheduleLesson>>> = combine(
        ownLessonsState,
        clientMembership,
        sharedSnapshotState
    ) { ownState, membership, sharedPayload ->
        if (membership?.resolvedStatus() == ShareClientStatus.APPROVED && sharedPayload != null) {
            UiState.Success(sharedPayload.lessons)
        } else {
            ownState
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val gradesState: StateFlow<UiState<List<GradeRecord>>> = repository.observeGrades(currentUserId)
        .map<List<GradeRecord>, UiState<List<GradeRecord>>> { UiState.Success(it) }
        .catch { error -> emit(unwrapFlowError(error, "Не удалось загрузить оценки")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val deadlinesState: StateFlow<UiState<List<StudentDeadline>>> = repository.observeDeadlines(currentUserId)
        .map<List<StudentDeadline>, UiState<List<StudentDeadline>>> { UiState.Success(it) }
        .catch { error -> emit(unwrapFlowError(error, "Не удалось загрузить дедлайны")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    private val _selectedDateMillis = MutableStateFlow(DateTimeUtils.startOfDayMillis())
    val selectedDateMillis: StateFlow<Long> = _selectedDateMillis.asStateFlow()

    private val _parityOverride = MutableStateFlow<WeekParity?>(null)
    val parityOverride: StateFlow<WeekParity?> = _parityOverride.asStateFlow()

    private val _nowTickMillis = MutableStateFlow(System.currentTimeMillis())
    val nowTickMillis: StateFlow<Long> = _nowTickMillis.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _isShareBusy = MutableStateFlow(false)
    val isShareBusy: StateFlow<Boolean> = _isShareBusy.asStateFlow()

    private val _syncStatusText = MutableStateFlow<String?>(null)
    val syncStatusText: StateFlow<String?> = _syncStatusText.asStateFlow()

    private val _upcomingReminders = MutableStateFlow<List<ScheduledReminder>>(emptyList())
    val upcomingReminders: StateFlow<List<ScheduledReminder>> = _upcomingReminders.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _pendingMaxImport = MutableStateFlow<ScheduleImportEngine.MaxParseResult?>(null)
    val pendingMaxImport: StateFlow<ScheduleImportEngine.MaxParseResult?> = _pendingMaxImport.asStateFlow()

    private val _autoSyncMaxEnabled = MutableStateFlow(htmlScheduleService.isAutoSyncEnabled(appContext))
    val autoSyncMaxEnabled: StateFlow<Boolean> = _autoSyncMaxEnabled.asStateFlow()

    init {
        initializeUserProfile()
        startClockTicker()
        observeRemindersReschedule()
        observeSharedHostSnapshotMirror()
        observeClientRevocationGuard()
        autoSyncMaxOnLaunch()
    }

    private fun initializeUserProfile() {
        viewModelScope.launch {
            val user = Firebase.auth.currentUser
            val result = repository.ensureProfileInitialized(
                userId = currentUserId,
                displayName = user?.displayName.orEmpty(),
                email = user?.email.orEmpty()
            )
            result.onFailure { e ->
                Log.w(TAG, "Profile initialization warning: ${e.message}")
            }
        }
    }

    private fun startClockTicker() {
        viewModelScope.launch {
            while (isActive) {
                _nowTickMillis.value = System.currentTimeMillis()
                delay(30_000L)
            }
        }
    }

    private fun observeRemindersReschedule() {
        viewModelScope.launch {
            combine(profileState, lessonsState, sharedSnapshotState) { pState, lState, sharedSnap ->
                val profile = (pState as? UiState.Success)?.data
                val lessons = (lState as? UiState.Success)?.data
                Triple(profile, lessons, sharedSnap)
            }.collect { (profile, lessons, sharedSnap) ->
                if (profile != null && lessons != null) {
                    val effectiveParity = (sharedSnap?.weekParityOffset ?: profile.weekParityOffset).toInt()
                    val effectiveGroup = sharedSnap?.groupName?.takeIf { it.isNotBlank() } ?: profile.groupName
                    val myLessons = lessons.filterNot { it.isOtherSubgroupFor(profile.subgroup) }
                    val scheduled = ClassReminderManager.rescheduleAll(
                        context = appContext,
                        lessons = myLessons,
                        enabled = profile.notificationsEnabled,
                        parityOffset = effectiveParity,
                        minutesBefore = profile.reminderMinutesBefore.toInt(),
                        muteWeekends = profile.muteWeekends
                    )
                    _upcomingReminders.value = scheduled
                    WidgetScheduleStore.saveAndRefresh(
                        context = appContext,
                        lessons = lessons,
                        groupName = effectiveGroup,
                        parityOffset = effectiveParity,
                        selectedSubgroup = profile.subgroup
                    )
                }
            }
        }
    }

    /**
     * Automatically mirrors host's own schedule updates to `scheduleShares/{uid}/snapshots/current`
     * whenever the user has active key-based sharing enabled.
     */
    private fun observeSharedHostSnapshotMirror() {
        viewModelScope.launch {
            combine(profileState, ownLessonsState) { pState, lState ->
                val profile = (pState as? UiState.Success)?.data
                val lessons = (lState as? UiState.Success)?.data
                profile to lessons
            }
                .debounce(450L)
                .collect { (profile, lessons) ->
                    if (profile != null && profile.shareKey.isNotBlank() && lessons != null) {
                        repository.publishSharedSnapshotIfActive(
                            userId = currentUserId,
                            profile = profile,
                            lessonsOverride = lessons
                        )
                    }
                }
        }
    }

    /**
     * Detects if a host removed this client, verifying against the server before detaching
     * so transient local cache misses or join-batch updates never disconnect the client.
     */
    private fun observeClientRevocationGuard() {
        viewModelScope.launch {
            profileState
                .map { (it as? UiState.Success)?.data?.linkedHostUserId.orEmpty() }
                .distinctUntilChanged()
                .flatMapLatest { hostUid ->
                    if (hostUid.isBlank()) {
                        flowOf(false)
                    } else {
                        repository.observeClientMembership(hostUid, currentUserId)
                            .map { record -> record == null }
                            .catch { emit(false) }
                    }
                }
                .collect { maybeMissing ->
                    if (!maybeMissing) return@collect
                    delay(1_200L)
                    if (_isShareBusy.value) return@collect
                    val currentHostUid = (profileState.value as? UiState.Success)?.data?.linkedHostUserId.orEmpty()
                    if (currentHostUid.isBlank()) return@collect
                    val confirmedMissing = repository.confirmClientMembershipMissingOnServer(
                        hostUserId = currentHostUid,
                        clientUserId = currentUserId
                    )
                    val stillSameHost = (profileState.value as? UiState.Success)?.data?.linkedHostUserId == currentHostUid
                    if (confirmedMissing && stillSameHost && !_isShareBusy.value) {
                        repository.disconnectFromSharedSchedule(currentUserId, "")
                        _snackbarMessage.value = "Доступ к общему расписанию отключён владельцем"
                    }
                }
        }
    }

    private fun autoSyncMaxOnLaunch() {
        if (!htmlScheduleService.isAutoSyncEnabled(appContext)) return
        if (!htmlScheduleService.hasAnyMaxAuthSession(appContext)) return
        viewModelScope.launch {
            // Briefly wait for cached/network Firestore profile & lessons so we don't launch MAX needlessly
            val profile = withTimeoutOrNull(900L) {
                profileState.filterIsInstance<UiState.Success<StudentProfile?>>().first().data
            }
            if (!profile?.linkedHostUserId.isNullOrBlank()) {
                // Linked clients receive updates purely from server without touching MAX
                return@launch
            }
            val currentLessons = (ownLessonsState.value as? UiState.Success)?.data.orEmpty()
            val lastSyncMs = htmlScheduleService.getLastSuccessfulSyncMillis(appContext)
            val recentlySynced = lastSyncMs > 0L && (System.currentTimeMillis() - lastSyncMs) < AUTO_SYNC_FRESHNESS_MS
            if (recentlySynced && currentLessons.isNotEmpty()) {
                return@launch
            }
            delay(200L)
            syncFromSavedMaxSession(autoInsert = true, silentOnFailure = true)
        }
    }

    fun setAutoSyncMaxEnabled(enabled: Boolean) {
        htmlScheduleService.setAutoSyncEnabled(appContext, enabled)
        _autoSyncMaxEnabled.value = enabled
        _snackbarMessage.value = if (enabled) {
            "Авто-синхронизация MAX в фоне включена"
        } else {
            "Авто-синхронизация MAX в фоне отключена"
        }
    }

    private fun unwrapFlowError(error: Throwable, fallback: String): UiState.Error {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val root = firestoreError ?: error
        Log.w(TAG, fallback, root)
        return UiState.Error(root.message ?: fallback)
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    // --- Date & Parity Navigation ---

    fun selectDate(dateMillis: Long) {
        val target = DateTimeUtils.startOfDayMillis(dateMillis)
        val offset = DateTimeUtils.weekOffsetFromCurrent(target)
        if (offset in -1..1) {
            _selectedDateMillis.value = target
        }
    }

    fun selectWeekOffset(offset: Int) {
        val clamped = offset.coerceIn(-1, 1)
        val currentOffset = DateTimeUtils.weekOffsetFromCurrent(_selectedDateMillis.value)
        if (clamped == currentOffset) return
        _selectedDateMillis.value = if (clamped == 0) {
            DateTimeUtils.startOfDayMillis()
        } else {
            val todayDow = DateTimeUtils.isoDayOfWeek(_selectedDateMillis.value)
            val targetMonday = DateTimeUtils.shiftDays(DateTimeUtils.startOfWeekMillis(), clamped * 7)
            DateTimeUtils.shiftDays(targetMonday, todayDow - 1)
        }
    }

    fun shiftWeek(weeks: Int) {
        val currentOffset = DateTimeUtils.weekOffsetFromCurrent(_selectedDateMillis.value)
        selectWeekOffset((currentOffset + weeks).coerceIn(-1, 1))
    }

    fun jumpToToday() {
        _selectedDateMillis.value = DateTimeUtils.startOfDayMillis()
        _parityOverride.value = null
    }

    // --- Profile & Onboarding ---

    fun completeOnboarding(
        universityName: String,
        groupName: String,
        maxUsername: String,
        portalUrl: String
    ) {
        viewModelScope.launch {
            val res = repository.updateProfileFields(
                userId = currentUserId,
                universityName = universityName,
                groupName = groupName,
                maxUsername = normalizeMaxHandle(maxUsername),
                scheduleSourceUrl = "",
                scheduleSourceType = ScheduleSourceType.MANUAL,
                portalUrl = normalizeUrl(portalUrl),
                onboardingCompleted = true
            )
            res.onSuccess {
                _snackbarMessage.value = "Профиль сохранён"
            }.onFailure {
                _snackbarMessage.value = it.localizedMessage ?: "Ошибка сохранения профиля"
            }
        }
    }

    fun skipOnboarding() {
        viewModelScope.launch {
            repository.updateProfileFields(
                userId = currentUserId,
                onboardingCompleted = true
            )
        }
    }

    fun updateAcademicProfile(
        universityName: String,
        groupName: String,
        subgroup: String,
        maxUsername: String
    ) {
        viewModelScope.launch {
            repository.updateProfileFields(
                userId = currentUserId,
                universityName = universityName,
                groupName = groupName,
                subgroup = subgroup,
                maxUsername = normalizeMaxHandle(maxUsername)
            ).onSuccess {
                _snackbarMessage.value = "Данные профиля обновлены"
            }.onFailure {
                _snackbarMessage.value = it.localizedMessage ?: "Не удалось сохранить данные"
            }
        }
    }

    fun updateSubgroup(subgroup: String) {
        viewModelScope.launch {
            val normalized = ScheduleLesson.normalizeSelectedSubgroup(subgroup)?.toString().orEmpty()
            repository.updateProfileFields(
                userId = currentUserId,
                subgroup = normalized
            ).onSuccess {
                val profile = (profileState.value as? UiState.Success)?.data
                val lessons = (lessonsState.value as? UiState.Success)?.data.orEmpty()
                val effectiveGroup = sharedSnapshotState.value?.groupName?.takeIf { it.isNotBlank() }
                    ?: profile?.groupName.orEmpty()
                val effectiveParity = (sharedSnapshotState.value?.weekParityOffset ?: profile?.weekParityOffset ?: 0L).toInt()
                WidgetScheduleStore.saveAndRefresh(
                    context = appContext,
                    lessons = lessons,
                    groupName = effectiveGroup,
                    parityOffset = effectiveParity,
                    selectedSubgroup = normalized
                )
                _snackbarMessage.value = if (normalized.isNotBlank()) {
                    "Выбрана подгруппа: п/г $normalized"
                } else {
                    "Показываются все подгруппы"
                }
            }.onFailure {
                _snackbarMessage.value = it.localizedMessage ?: "Не удалось обновить подгруппу"
            }
        }
    }

    fun updatePortalUrl(portalUrl: String) {
        viewModelScope.launch {
            val normalized = normalizeUrl(portalUrl)
            repository.updateProfileFields(
                userId = currentUserId,
                portalUrl = normalized
            ).onSuccess {
                _snackbarMessage.value = "Адрес личного кабинета обновлён"
            }.onFailure {
                _snackbarMessage.value = it.localizedMessage ?: "Не удалось сохранить адрес"
            }
        }
    }

    fun updateNotificationSettings(
        enabled: Boolean? = null,
        minutesBefore: Int? = null,
        muteWeekends: Boolean? = null
    ) {
        viewModelScope.launch {
            repository.updateProfileFields(
                userId = currentUserId,
                notificationsEnabled = enabled,
                reminderMinutesBefore = minutesBefore,
                muteWeekends = muteWeekends
            ).onFailure {
                _snackbarMessage.value = it.localizedMessage ?: "Не удалось обновить настройки уведомлений"
            }
        }
    }

    fun updateWeekParityOffset(offset: Int) {
        viewModelScope.launch {
            repository.updateProfileFields(
                userId = currentUserId,
                weekParityOffset = offset
            ).onSuccess {
                _snackbarMessage.value = "Порядок чётности недель обновлён"
            }
        }
    }

    fun updateThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            repository.updateProfileFields(
                userId = currentUserId,
                themeMode = mode
            )
        }
    }

    // --- Schedule Import & Sync ---

    fun saveAndSyncSource(url: String, sourceType: ScheduleSourceType) {
        viewModelScope.launch {
            val normalized = normalizeUrl(url)
            repository.updateProfileFields(
                userId = currentUserId,
                scheduleSourceUrl = normalized,
                scheduleSourceType = sourceType
            ).onSuccess {
                if (normalized.isNotBlank() && sourceType != ScheduleSourceType.MANUAL) {
                    syncScheduleFromUrl(normalized, sourceType)
                } else {
                    _snackbarMessage.value = "Источник расписания сохранён"
                }
            }.onFailure {
                _snackbarMessage.value = it.localizedMessage ?: "Ошибка сохранения источника"
            }
        }
    }

    fun syncCurrentSource() {
        val linkedHost = (profileState.value as? UiState.Success)?.data?.linkedHostUserId.orEmpty()
        if (linkedHost.isNotBlank()) {
            _snackbarMessage.value = "Расписание обновляется с сервера по ключу доступа"
            return
        }
        if (htmlScheduleService.hasAnyMaxAuthSession(appContext)) {
            syncFromSavedMaxSession(autoInsert = true)
        } else {
            _snackbarMessage.value = "Войдите в MAX во вкладке «MAX», чтобы обновлять расписание"
        }
    }

    /**
     * Runs background MAX WebView + SVG professor-hat extraction using the saved authorized session.
     * When autoInsert is true, extracted lessons are automatically saved into Firestore without manual prompts.
     */
    fun syncFromSavedMaxSession(
        autoInsert: Boolean = true,
        silentOnFailure: Boolean = false,
        onFinished: () -> Unit = {}
    ) {
        val linkedHost = (profileState.value as? UiState.Success)?.data?.linkedHostUserId.orEmpty()
        if (linkedHost.isNotBlank()) {
            if (!silentOnFailure) {
                _snackbarMessage.value = "Вы подключены к серверному расписанию — MAX не используется"
            }
            onFinished()
            return
        }
        if (_isSyncing.value) {
            onFinished()
            return
        }
        viewModelScope.launch {
            _isSyncing.value = true
            _syncStatusText.value = "Запуск фонового парсинга MAX…"
            val parityOffset = ((profileState.value as? UiState.Success)?.data?.weekParityOffset ?: 0L).toInt()
            val defaultDow = DateTimeUtils.isoDayOfWeek(_selectedDateMillis.value)
            val res = backgroundWebSyncService.syncInBackground(
                context = appContext,
                parityOffset = parityOffset,
                defaultDayOfWeek = defaultDow,
                onProgress = { stage ->
                    _syncStatusText.value = stage
                }
            )
            res.onSuccess { parsed ->
                if (autoInsert) {
                    _syncStatusText.value = "Сохранение пар (${parsed.lessons.size})…"
                    repository.batchAppendLessons(
                        userId = currentUserId,
                        lessons = parsed.lessons,
                        replaceMatchingDays = true
                    ).onSuccess { count ->
                        val currentProfile = (profileState.value as? UiState.Success)?.data
                        if (!parsed.detectedGroup.isNullOrBlank() && currentProfile?.groupName.isNullOrBlank()) {
                            repository.updateProfileFields(
                                userId = currentUserId,
                                groupName = parsed.detectedGroup
                            )
                        }
                        val nextWeekStart = DateTimeUtils.shiftDays(
                            DateTimeUtils.startOfWeekMillis(System.currentTimeMillis()),
                            7
                        )
                        val hasNextWeek = parsed.lessons.any { lesson ->
                            val ms = DateTimeUtils.parseIsoDateMillis(lesson.specificDate)
                            ms != null && ms >= nextWeekStart
                        }
                        _snackbarMessage.value = if (hasNextWeek) {
                            "MAX синхронизирован: обновлено пар ($count) — текущая и след. неделя"
                        } else {
                            "MAX синхронизирован в фоне: обновлено пар ($count)"
                        }
                    }.onFailure { err ->
                        if (!silentOnFailure) {
                            _snackbarMessage.value = err.localizedMessage ?: "Не удалось сохранить расписание из MAX"
                        }
                    }
                } else {
                    _pendingMaxImport.value = parsed
                }
            }.onFailure { err ->
                if (!silentOnFailure) {
                    _snackbarMessage.value = err.localizedMessage
                        ?: "Не удалось извлечь расписание из MAX в фоне"
                }
            }
            _syncStatusText.value = null
            _isSyncing.value = false
            onFinished()
        }
    }

    fun clearAllSchedule() {
        if (isViewingSharedSchedule.value) {
            _snackbarMessage.value = "Отключитесь от общего расписания в Настройках, чтобы редактировать своё"
            return
        }
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            _syncStatusText.value = "Очистка расписания…"
            repository.clearAllLessons(currentUserId)
                .onSuccess { deleted ->
                    _upcomingReminders.value = emptyList()
                    val profile = (profileState.value as? UiState.Success)?.data
                    WidgetScheduleStore.saveAndRefresh(
                        context = appContext,
                        lessons = emptyList(),
                        groupName = profile?.groupName.orEmpty(),
                        parityOffset = (profile?.weekParityOffset ?: 0L).toInt(),
                        selectedSubgroup = profile?.subgroup.orEmpty()
                    )
                    _snackbarMessage.value = if (deleted > 0) {
                        "Расписание очищено (удалено пар: $deleted)"
                    } else {
                        "Расписание уже пустое"
                    }
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Не удалось очистить расписание"
                }
            _syncStatusText.value = null
            _isSyncing.value = false
        }
    }

    private fun syncScheduleFromUrl(url: String, sourceType: ScheduleSourceType) {
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            val parityOffset = ((profileState.value as? UiState.Success)?.data?.weekParityOffset ?: 0L).toInt()
            val fetched = importEngine.fetchFromUrl(url, sourceType, parityOffset)
            fetched.onSuccess { parsed ->
                val saved = repository.replaceSyncedLessons(currentUserId, parsed, sourceType)
                saved.onSuccess { count ->
                    _snackbarMessage.value = "Синхронизировано занятий: $count"
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Ошибка записи расписания в облако"
                }
            }.onFailure { err ->
                _snackbarMessage.value = "Ошибка загрузки: ${err.localizedMessage ?: "проверьте ссылку"}"
            }
            _isSyncing.value = false
        }
    }

    fun importScheduleFromFile(uri: Uri) {
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            val parityOffset = ((profileState.value as? UiState.Success)?.data?.weekParityOffset ?: 0L).toInt()
            val imported = importEngine.importFromUri(appContext, uri, parityOffset)
            imported.onSuccess { parsed ->
                val source = parsed.firstOrNull()?.resolvedSource() ?: ScheduleSourceType.ICAL
                val saved = repository.replaceSyncedLessons(currentUserId, parsed, source)
                saved.onSuccess { count ->
                    _snackbarMessage.value = "Импортировано занятий из файла: $count"
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Ошибка сохранения импорта"
                }
            }.onFailure { err ->
                _snackbarMessage.value = "Не удалось импортировать файл: ${err.localizedMessage}"
            }
            _isSyncing.value = false
        }
    }

    fun parseMaxTextForPreview(rawText: String): Boolean =
        parseMaxCapturedData(rawText = rawText, rawHtml = "", interceptedJsons = emptyList(), svgCardsJson = "")

    fun parseMaxCapturedData(
        rawText: String,
        rawHtml: String = "",
        interceptedJsons: List<String> = emptyList(),
        svgCardsJson: String = "",
        accumulatedLessons: List<ScheduleLesson> = emptyList(),
        accumulatedGroup: String? = null
    ): Boolean {
        val parityOffset = ((profileState.value as? UiState.Success)?.data?.weekParityOffset ?: 0L).toInt()
        val defaultDow = DateTimeUtils.isoDayOfWeek(_selectedDateMillis.value)
        val collected = mutableListOf<ScheduleImportEngine.MaxParseResult>()

        if (accumulatedLessons.isNotEmpty()) {
            collected.add(
                ScheduleImportEngine.MaxParseResult(
                    lessons = accumulatedLessons,
                    detectedGroup = accumulatedGroup
                )
            )
        }

        // 1. Structured JSON intercepted from Mini App API
        if (interceptedJsons.isNotEmpty()) {
            for (payload in interceptedJsons) {
                val parsed = importEngine.parseMiniAppJson(payload, parityOffset = parityOffset)
                if (parsed.lessons.isNotEmpty()) {
                    collected.add(parsed)
                }
            }
        }

        // 2. Structured cards extracted via Professor's Hat SVG DOM CSS selector
        if (svgCardsJson.isNotBlank()) {
            val fromSvg = importEngine.parseProfessorHatCardsJson(
                cardsJson = svgCardsJson,
                defaultDayOfWeek = defaultDow
            )
            if (fromSvg.lessons.isNotEmpty()) {
                collected.add(fromSvg)
            }
        }

        // 3. HTML parser service (embedded JSON hydration + semantic SVG/card block parser)
        if (rawHtml.isNotBlank()) {
            val fromHtml = htmlScheduleService.parseScheduleHtml(
                html = rawHtml,
                defaultDayOfWeek = defaultDow,
                parityOffset = parityOffset
            )
            if (fromHtml.lessons.isNotEmpty()) {
                collected.add(fromHtml)
            }
        }

        // 4. Direct widget/chat text parser as fallback when nothing structured was collected
        if (collected.isEmpty() && rawText.isNotBlank()) {
            val fromText = importEngine.parseMaxBotText(rawText, defaultDayOfWeek = defaultDow)
            if (fromText.lessons.isNotEmpty()) {
                collected.add(fromText)
            }
        }

        val merged = importEngine.mergeMaxParseResults(collected)
        if (merged.lessons.isEmpty()) {
            _snackbarMessage.value =
                "Не удалось найти пары. Откройте виджет расписания в @vuz_schedule_bot и попробуйте снова."
            return false
        }
        _pendingMaxImport.value = merged
        return true
    }

    fun dismissMaxImportPreview() {
        _pendingMaxImport.value = null
    }

    fun confirmMaxImport(
        selectedLessons: List<ScheduleLesson>,
        replaceMatchingDays: Boolean,
        detectedGroup: String?
    ) {
        if (selectedLessons.isEmpty()) {
            _pendingMaxImport.value = null
            return
        }
        viewModelScope.launch {
            _isSyncing.value = true
            repository.batchAppendLessons(
                userId = currentUserId,
                lessons = selectedLessons,
                replaceMatchingDays = replaceMatchingDays
            ).onSuccess { count ->
                val currentProfile = (profileState.value as? UiState.Success)?.data
                if (!detectedGroup.isNullOrBlank() && currentProfile?.groupName.isNullOrBlank()) {
                    repository.updateProfileFields(
                        userId = currentUserId,
                        groupName = detectedGroup
                    )
                }
                _pendingMaxImport.value = null
                _snackbarMessage.value = "Загружено пар из MAX: $count"
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Не удалось сохранить пары из MAX"
            }
            _isSyncing.value = false
        }
    }

    // --- Lesson CRUD ---

    fun saveLesson(lesson: ScheduleLesson, onSaved: () -> Unit = {}) {
        if (isViewingSharedSchedule.value) {
            _snackbarMessage.value = "Нельзя изменять чужое расписание с сервера"
            return
        }
        viewModelScope.launch {
            repository.saveLesson(currentUserId, lesson)
                .onSuccess {
                    _snackbarMessage.value = if (lesson.id.isBlank()) "Пара добавлена" else "Пара обновлена"
                    onSaved()
                }
                .onFailure {
                    _snackbarMessage.value = it.localizedMessage ?: "Не удалось сохранить пару"
                }
        }
    }

    fun deleteLesson(lessonId: String) {
        if (isViewingSharedSchedule.value) {
            _snackbarMessage.value = "Нельзя удалять пары из общего расписания"
            return
        }
        viewModelScope.launch {
            repository.deleteLesson(currentUserId, lessonId)
                .onSuccess { _snackbarMessage.value = "Пара удалена" }
                .onFailure { _snackbarMessage.value = it.localizedMessage ?: "Ошибка удаления" }
        }
    }

    // --- Grade CRUD ---

    fun saveGrade(grade: GradeRecord, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            repository.saveGrade(currentUserId, grade)
                .onSuccess {
                    _snackbarMessage.value = if (grade.id.isBlank()) "Оценка добавлена" else "Запись обновлена"
                    onSaved()
                }
                .onFailure {
                    _snackbarMessage.value = it.localizedMessage ?: "Не удалось сохранить оценку"
                }
        }
    }

    fun deleteGrade(gradeId: String) {
        viewModelScope.launch {
            repository.deleteGrade(currentUserId, gradeId)
                .onSuccess { _snackbarMessage.value = "Запись удалена" }
                .onFailure { _snackbarMessage.value = it.localizedMessage ?: "Ошибка удаления" }
        }
    }

    // --- Deadline CRUD ---

    fun saveDeadline(deadline: StudentDeadline, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            repository.saveDeadline(currentUserId, deadline)
                .onSuccess {
                    _snackbarMessage.value = if (deadline.id.isBlank()) "Дедлайн создан" else "Дедлайн обновлён"
                    onSaved()
                }
                .onFailure {
                    _snackbarMessage.value = it.localizedMessage ?: "Не удалось сохранить дедлайн"
                }
        }
    }

    fun toggleDeadline(deadline: StudentDeadline) {
        viewModelScope.launch {
            repository.toggleDeadlineCompleted(currentUserId, deadline.id, !deadline.completed)
                .onFailure { _snackbarMessage.value = it.localizedMessage ?: "Ошибка обновления" }
        }
    }

    fun deleteDeadline(deadlineId: String) {
        viewModelScope.launch {
            repository.deleteDeadline(currentUserId, deadlineId)
                .onSuccess { _snackbarMessage.value = "Дедлайн удалён" }
                .onFailure { _snackbarMessage.value = it.localizedMessage ?: "Ошибка удаления" }
        }
    }

    // --- Server Schedule Sharing (Host & Client) ---

    fun enableScheduleSharing(rotateKey: Boolean = false) {
        if (_isShareBusy.value) return
        viewModelScope.launch {
            _isShareBusy.value = true
            try {
                val profile = (profileState.value as? UiState.Success)?.data
                val lessons = (ownLessonsState.value as? UiState.Success)?.data.orEmpty()
                repository.enableOrRotateScheduleShare(
                    userId = currentUserId,
                    profile = profile,
                    currentLessons = lessons,
                    rotateKey = rotateKey
                ).onSuccess { key ->
                    _snackbarMessage.value = if (rotateKey) {
                        "Новый ключ доступа создан: $key"
                    } else {
                        "Раздача расписания включена. Ключ: $key"
                    }
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Не удалось включить доступ по ключу"
                }
            } finally {
                _isShareBusy.value = false
            }
        }
    }

    fun disableScheduleSharing() {
        if (_isShareBusy.value) return
        viewModelScope.launch {
            _isShareBusy.value = true
            try {
                val currentKey = (profileState.value as? UiState.Success)?.data?.shareKey.orEmpty()
                repository.disableScheduleShare(
                    userId = currentUserId,
                    currentShareKey = currentKey
                ).onSuccess {
                    _snackbarMessage.value = "Раздача расписания по ключу отключена"
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Не удалось отключить раздачу"
                }
            } finally {
                _isShareBusy.value = false
            }
        }
    }

    fun approveShareClient(clientUserId: String) {
        if (_isShareBusy.value) return
        viewModelScope.launch {
            _isShareBusy.value = true
            try {
                val profile = (profileState.value as? UiState.Success)?.data
                val lessons = (ownLessonsState.value as? UiState.Success)?.data
                repository.approveShareClient(
                    hostUserId = currentUserId,
                    clientUserId = clientUserId,
                    profile = profile,
                    currentLessons = lessons
                ).onSuccess {
                    // Ensure latest snapshot is published for the newly approved client
                    if (profile != null && lessons != null) {
                        repository.publishSharedSnapshotIfActive(currentUserId, profile, lessons)
                    }
                    _snackbarMessage.value = "Подключение подтверждено"
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Не удалось подтвердить клиента"
                }
            } finally {
                _isShareBusy.value = false
            }
        }
    }

    fun removeShareClient(clientUserId: String) {
        if (_isShareBusy.value) return
        viewModelScope.launch {
            _isShareBusy.value = true
            try {
                val profile = (profileState.value as? UiState.Success)?.data
                val lessons = (ownLessonsState.value as? UiState.Success)?.data
                repository.removeShareClient(
                    hostUserId = currentUserId,
                    clientUserId = clientUserId,
                    profile = profile,
                    currentLessons = lessons
                ).onSuccess {
                    _snackbarMessage.value = "Доступ клиента отозван"
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Не удалось удалить клиента"
                }
            } finally {
                _isShareBusy.value = false
            }
        }
    }

    fun exportNamedIphoneHtml(
        context: Context,
        recipientName: String,
        defaultSubgroup: String
    ) {
        if (_isShareBusy.value) return
        val profile = (profileState.value as? UiState.Success)?.data
        if (!profile?.linkedHostUserId.isNullOrBlank()) {
            _snackbarMessage.value = "Сначала отключитесь от чужого расписания, чтобы выдавать именной HTML-доступ к своему"
            return
        }
        val projectId = runCatching { Firebase.app.options.projectId.orEmpty() }.getOrDefault("")
        val databaseId = appContext.getString(R.string.firestore_database_id)
        if (projectId.isBlank() || databaseId.isBlank()) {
            _snackbarMessage.value = "Облачный сервер не настроен"
            return
        }
        viewModelScope.launch {
            _isShareBusy.value = true
            try {
                val ownLessons = (ownLessonsState.value as? UiState.Success)?.data.orEmpty()
                repository.createNamedIphoneClient(
                    hostUserId = currentUserId,
                    profile = profile,
                    currentLessons = ownLessons,
                    recipientName = recipientName
                ).onSuccess { handle ->
                    IphoneExportHelper.shareNamedLiveHtmlForIphone(
                        context = context,
                        config = IphoneExportHelper.LiveIphoneHtmlConfig(
                            mode = IphoneExportHelper.LiveIphoneHtmlMode.NAMED,
                            projectId = projectId,
                            databaseId = databaseId,
                            hostUserId = handle.hostUserId,
                            webToken = handle.webToken,
                            clientName = handle.recipientName,
                            defaultSubgroup = defaultSubgroup
                        ),
                        initialLessons = ownLessons,
                        groupName = profile?.groupName.orEmpty(),
                        universityName = profile?.universityName.orEmpty(),
                        parityOffset = (profile?.weekParityOffset ?: 0L).toInt()
                    ).onSuccess {
                        _snackbarMessage.value =
                            "Клиент «${handle.recipientName}» добавлен в список доступа. Отправьте HTML на iPhone."
                    }.onFailure {
                        _snackbarMessage.value = "Клиент добавлен, но не удалось открыть меню отправки файла"
                    }
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Не удалось создать именной HTML для iPhone"
                }
            } finally {
                _isShareBusy.value = false
            }
        }
    }

    fun exportUniversalIphoneHtml(context: Context) {
        val projectId = runCatching { Firebase.app.options.projectId.orEmpty() }.getOrDefault("")
        val databaseId = appContext.getString(R.string.firestore_database_id)
        if (projectId.isBlank() || databaseId.isBlank()) {
            _snackbarMessage.value = "Облачный сервер не настроен"
            return
        }
        IphoneExportHelper.shareUniversalKeyHtmlForIphone(
            context = context,
            projectId = projectId,
            databaseId = databaseId
        ).onFailure {
            _snackbarMessage.value = "Не удалось создать пустой HTML-файл для iPhone"
        }
    }

    fun connectByShareKey(rawKey: String) {
        if (_isShareBusy.value) return
        viewModelScope.launch {
            _isShareBusy.value = true
            try {
                val profile = (profileState.value as? UiState.Success)?.data
                val firebaseUser = Firebase.auth.currentUser
                val myName = profile?.displayName?.takeIf { it.isNotBlank() }
                    ?: firebaseUser?.displayName?.takeIf { it.isNotBlank() }
                    ?: "Студент"
                val myEmail = profile?.email?.takeIf { it.isNotBlank() }
                    ?: firebaseUser?.email.orEmpty()
                repository.requestJoinScheduleByKey(
                    clientUserId = currentUserId,
                    rawKey = rawKey,
                    clientDisplayName = myName,
                    clientEmail = myEmail,
                    previousHostUserId = profile?.linkedHostUserId.orEmpty()
                ).onSuccess { (_, hostLabel) ->
                    _snackbarMessage.value = "Заявка отправлена ($hostLabel). Ожидайте подтверждения владельца."
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Не удалось подключиться по ключу"
                }
            } finally {
                _isShareBusy.value = false
            }
        }
    }

    fun disconnectFromSharedSchedule() {
        if (_isShareBusy.value) return
        viewModelScope.launch {
            _isShareBusy.value = true
            try {
                val hostUid = (profileState.value as? UiState.Success)?.data?.linkedHostUserId.orEmpty()
                repository.disconnectFromSharedSchedule(
                    clientUserId = currentUserId,
                    hostUserId = hostUid
                ).onSuccess {
                    _snackbarMessage.value = "Вы отключились от серверного расписания"
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Не удалось отключиться"
                }
            } finally {
                _isShareBusy.value = false
            }
        }
    }

    // --- Notifications Test ---

    fun sendTestNotification() {
        val sent = ClassReminderManager.sendTestNotification(appContext)
        _snackbarMessage.value = if (sent) {
            "Тестовое уведомление отправлено"
        } else {
            "Разрешите уведомления в системе, чтобы получать напоминания"
        }
    }

    private fun normalizeMaxHandle(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("@")) trimmed else "@$trimmed"
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private companion object {
        const val TAG = "MainViewModel"
        const val STOP_TIMEOUT_MS = 5000L
        const val AUTO_SYNC_FRESHNESS_MS = 25 * 60_000L
    }
}
