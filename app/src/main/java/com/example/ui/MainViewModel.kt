package com.example.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.VuzFirestoreRepository
import com.example.data.model.GradeRecord
import com.example.data.model.ScheduleLesson
import com.example.data.model.ScheduleSourceType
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
import com.example.util.DateTimeUtils
import com.example.widget.WidgetScheduleStore
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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

    val lessonsState: StateFlow<UiState<List<ScheduleLesson>>> = repository.observeLessons(currentUserId)
        .map<List<ScheduleLesson>, UiState<List<ScheduleLesson>>> { UiState.Success(it) }
        .catch { error -> emit(unwrapFlowError(error, "Не удалось загрузить расписание")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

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
            combine(profileState, lessonsState) { pState, lState ->
                val profile = (pState as? UiState.Success)?.data
                val lessons = (lState as? UiState.Success)?.data
                profile to lessons
            }.collect { (profile, lessons) ->
                if (profile != null && lessons != null) {
                    val myLessons = lessons.filterNot { it.isOtherSubgroupFor(profile.subgroup) }
                    val scheduled = ClassReminderManager.rescheduleAll(
                        context = appContext,
                        lessons = myLessons,
                        enabled = profile.notificationsEnabled,
                        parityOffset = profile.weekParityOffset.toInt(),
                        minutesBefore = profile.reminderMinutesBefore.toInt(),
                        muteWeekends = profile.muteWeekends
                    )
                    _upcomingReminders.value = scheduled
                    WidgetScheduleStore.saveAndRefresh(
                        context = appContext,
                        lessons = lessons,
                        groupName = profile.groupName,
                        parityOffset = profile.weekParityOffset.toInt(),
                        selectedSubgroup = profile.subgroup
                    )
                }
            }
        }
    }

    private fun autoSyncMaxOnLaunch() {
        if (!htmlScheduleService.isAutoSyncEnabled(appContext)) return
        if (!htmlScheduleService.hasAnyMaxAuthSession(appContext)) return
        viewModelScope.launch {
            delay(1_200L)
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
                WidgetScheduleStore.saveAndRefresh(
                    context = appContext,
                    lessons = lessons,
                    groupName = profile?.groupName.orEmpty(),
                    parityOffset = (profile?.weekParityOffset ?: 0L).toInt(),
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
    }
}
