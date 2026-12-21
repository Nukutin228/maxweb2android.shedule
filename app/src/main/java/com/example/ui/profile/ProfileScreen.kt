package com.example.ui.profile

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.ScheduleLesson
import com.example.data.model.ShareClientStatus
import com.example.data.model.SharedClientRecord
import com.example.data.model.StudentProfile
import com.example.data.model.ThemeMode
import com.example.data.model.WidgetScrollMode
import com.example.notifications.ClassReminderManager
import com.example.notifications.ScheduledReminder
import com.example.ui.notifications.notificationsSettingsSection
import com.example.util.DateTimeUtils
import com.example.widget.WidgetScheduleStore

@Composable
fun ProfileScreen(
    profile: StudentProfile?,
    lessons: List<ScheduleLesson>,
    effectiveGroupName: String,
    effectiveUniversityName: String,
    effectiveParityOffset: Int,
    shareClients: List<SharedClientRecord>,
    clientMembership: SharedClientRecord?,
    isShareBusy: Boolean,
    isViewingSharedSchedule: Boolean,
    isSyncing: Boolean,
    autoSyncMaxEnabled: Boolean,
    lessonsCount: Int,
    upcomingReminders: List<ScheduledReminder>,
    onSaveAcademicProfile: (university: String, group: String, subgroup: String, maxHandle: String) -> Unit,
    onUpdateSubgroup: (String) -> Unit,
    onOpenMaxConnect: () -> Unit,
    onToggleAutoSyncMax: (Boolean) -> Unit,
    onBackgroundSyncMax: () -> Unit,
    onUpdateNotificationSettings: (enabled: Boolean?, minutesBefore: Int?, muteWeekends: Boolean?) -> Unit,
    onSendTestNotification: () -> Unit,
    onClearSchedule: () -> Unit,
    onUpdateThemeMode: (ThemeMode) -> Unit,
    onEnableShare: (rotateKey: Boolean) -> Unit,
    onDisableShare: () -> Unit,
    onApproveShareClient: (String) -> Unit,
    onRemoveShareClient: (String) -> Unit,
    onConnectByShareKey: (String) -> Unit,
    onDisconnectShared: () -> Unit,
    onExportNamedIphoneHtml: (recipientName: String, defaultSubgroup: String) -> Unit,
    onExportUniversalIphoneHtml: () -> Unit,
    onShowMessage: (String) -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    var selectedSettingsTab by remember { mutableIntStateOf(0) }
    val pendingClientsCount = remember(shareClients) {
        shareClients.count { it.resolvedStatus() == ShareClientStatus.PENDING }
    }
    BackHandler(enabled = selectedSettingsTab != 0) {
        selectedSettingsTab = 0
    }
    var permissionGranted by remember {
        mutableStateOf(ClassReminderManager.hasNotificationPermission(context))
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionGranted = granted
    }
    var showClearScheduleConfirm by remember { mutableStateOf(false) }
    var university by remember { mutableStateOf(profile?.universityName.orEmpty()) }
    var group by remember { mutableStateOf(profile?.groupName.orEmpty()) }
    var maxHandle by remember { mutableStateOf(profile?.maxUsername.orEmpty()) }
    var widgetScrollMode by remember { mutableStateOf(WidgetScheduleStore.getWidgetScrollMode(context)) }
    val selectedSubgroupNum = remember(profile?.subgroup) {
        com.example.data.model.ScheduleLesson.normalizeSelectedSubgroup(profile?.subgroup)
    }
    val previewNextLesson = remember(lessons, effectiveParityOffset, profile?.subgroup) {
        WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = effectiveParityOffset,
            selectedSubgroup = profile?.subgroup.orEmpty()
        )
    }

    LaunchedEffect(profile?.updatedAt) {
        if (profile != null) {
            university = profile.universityName
            group = profile.groupName
            maxHandle = profile.maxUsername
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column {
                Text(
                    text = "Настройки",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = profile?.email?.takeIf { it.isNotBlank() } ?: "Google-аккаунт подключён",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_subtabs_row")
            ) {
                val shareTabLabel = if (pendingClientsCount > 0) {
                    "Доступ и iPhone ($pendingClientsCount)"
                } else {
                    "Доступ и iPhone"
                }
                val tabs = listOf("Основные", shareTabLabel)
                tabs.forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = selectedSettingsTab == idx,
                        onClick = { selectedSettingsTab = idx },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = tabs.size),
                        modifier = Modifier.testTag(if (idx == 0) "settings_tab_general" else "settings_tab_sharing")
                    ) {
                        Text(label, maxLines = 1)
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        if (selectedSettingsTab == 1) {
            ShareAndIphoneTab(
                profile = profile,
                lessons = lessons,
                effectiveGroupName = effectiveGroupName,
                effectiveUniversityName = effectiveUniversityName,
                effectiveParityOffset = effectiveParityOffset,
                shareClients = shareClients,
                clientMembership = clientMembership,
                isShareBusy = isShareBusy,
                isViewingSharedSchedule = isViewingSharedSchedule,
                onEnableShare = onEnableShare,
                onDisableShare = onDisableShare,
                onApproveClient = onApproveShareClient,
                onRemoveClient = onRemoveShareClient,
                onConnectByKey = onConnectByShareKey,
                onDisconnectShared = onDisconnectShared,
                onExportNamedIphoneHtml = onExportNamedIphoneHtml,
                onExportUniversalIphoneHtml = onExportUniversalIphoneHtml,
                onShowMessage = onShowMessage
            )
        } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Subgroup (п/г) quick filter selector
            item(key = "subgroup_selector") {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Моя подгруппа (п/г)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Пары другой подгруппы будут приглушены в расписании и полностью скрыты на виджетах рабочего стола.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val options = listOf(
                            "" to "Все",
                            "1" to "п/г 1",
                            "2" to "п/г 2",
                            "3" to "п/г 3"
                        )
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_subgroup_selector")
                        ) {
                            options.forEachIndexed { idx, (value, label) ->
                                val isSelected = if (value.isEmpty()) {
                                    selectedSubgroupNum == null
                                } else {
                                    selectedSubgroupNum?.toString() == value
                                }
                                SegmentedButton(
                                    selected = isSelected,
                                    onClick = { onUpdateSubgroup(value) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = idx,
                                        count = options.size
                                    ),
                                    modifier = Modifier.testTag("subgroup_option_${value.ifEmpty { "all" }}")
                                ) {
                                    Text(label, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // 2. Academic Info + MAX Profile Binding
            item(key = "academic_and_max") {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Outlined.PersonOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text("Профиль студента и MAX", style = MaterialTheme.typography.titleMedium)
                        }

                        OutlinedTextField(
                            value = university,
                            onValueChange = { university = it.take(150) },
                            label = { Text("Университет") },
                            placeholder = { Text("Например: Казанский ГАУ") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_university_input")
                        )

                        OutlinedTextField(
                            value = group,
                            onValueChange = { group = it.take(60) },
                            label = { Text("Группа") },
                            placeholder = { Text("С261-02") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_group_input")
                        )

                        OutlinedTextField(
                            value = maxHandle,
                            onValueChange = { maxHandle = it.take(64) },
                            label = { Text("Профиль MAX (@username)") },
                            placeholder = { Text("@student_max") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_max_handle_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    onSaveAcademicProfile(
                                        university,
                                        group,
                                        selectedSubgroupNum?.toString().orEmpty(),
                                        maxHandle
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("save_profile_button")
                            ) {
                                Text("Сохранить")
                            }
                            OutlinedButton(
                                onClick = onOpenMaxConnect,
                                modifier = Modifier.testTag("open_max_bot_button")
                            ) {
                                Icon(
                                    Icons.Outlined.Link,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Привязать MAX")
                            }
                        }
                    }
                }
            }

            // 2. MAX Schedule Synchronization
            item(key = "schedule_sync_source") {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Link,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text("Синхронизация с MAX", style = MaterialTheme.typography.titleMedium)
                        }

                        profile?.lastSyncedAt?.let { syncedTs ->
                            Text(
                                text = "Последняя синхронизация: ${DateTimeUtils.formatDateTimeRu(syncedTs.toDate().time)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Button(
                            onClick = onOpenMaxConnect,
                            enabled = !isSyncing,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_max_connect_profile_button")
                        ) {
                            Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Подключить MAX (@vuz_schedule_bot)")
                        }

                        FilledTonalButton(
                            onClick = onBackgroundSyncMax,
                            enabled = !isSyncing,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("background_sync_max_button")
                        ) {
                            if (isSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Обновление из MAX...")
                            } else {
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Обновить из MAX в фоне")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Авто-синхронизация MAX в фоне", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Само запускает бот расписания, открывает «Текущая неделя» и загружает все пары с корпусами",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = autoSyncMaxEnabled,
                                onCheckedChange = onToggleAutoSyncMax,
                                modifier = Modifier.testTag("auto_sync_max_switch")
                            )
                        }
                    }
                }
            }

            // 3. Home-Screen Widget Settings (Scroll / Navigation Mode)
            item(key = "widget_settings_card") {
                WidgetStyleSettingsCard(
                    selectedScrollMode = widgetScrollMode,
                    nextLessonState = previewNextLesson,
                    onSelectScrollMode = { newMode ->
                        widgetScrollMode = newMode
                        WidgetScheduleStore.setWidgetScrollMode(context, newMode)
                        WidgetScheduleStore.refreshAllWidgets(context, resetLargeToToday = true)
                        onShowMessage("Режим виджета: ${newMode.labelRu}")
                    }
                )
            }

            // 4. Appearance & Theme Mode
            item(key = "theme_card") {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Оформление", style = MaterialTheme.typography.titleMedium)
                        val currentTheme = profile?.resolvedThemeMode() ?: ThemeMode.SYSTEM
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            ThemeMode.entries.forEachIndexed { idx, mode ->
                                SegmentedButton(
                                    selected = currentTheme == mode,
                                    onClick = { onUpdateThemeMode(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = idx,
                                        count = ThemeMode.entries.size
                                    )
                                ) {
                                    Text(mode.labelRu, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // 4. Notification Preferences & Queue (moved from separate tab)
            notificationsSettingsSection(
                profile = profile,
                upcomingReminders = upcomingReminders,
                permissionGranted = permissionGranted,
                onRequestPermission = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                onUpdateSettings = onUpdateNotificationSettings,
                onSendTestNotification = onSendTestNotification
            )

            // 5. Reset / Clear Schedule
            item(key = "clear_schedule_card") {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Сброс расписания",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (lessonsCount > 0) {
                                "Удалить все сохранённые занятия ($lessonsCount), чтобы загрузить чистое расписание заново."
                            } else {
                                "В расписании сейчас нет сохранённых занятий."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = { showClearScheduleConfirm = true },
                            enabled = !isSyncing && lessonsCount > 0,
                            border = BorderStroke(
                                1.dp,
                                if (lessonsCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("clear_schedule_button")
                        ) {
                            Icon(
                                Icons.Outlined.DeleteSweep,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Очистить расписание")
                        }
                    }
                }
            }

            // 5. Sign Out
            item(key = "sign_out") {
                OutlinedButton(
                    onClick = onSignOut,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("sign_out_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.Logout,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Выйти из Google-аккаунта")
                }
                Spacer(Modifier.height(12.dp))
            }
        }
        }
    }

    if (showClearScheduleConfirm) {
        AlertDialog(
            onDismissRequest = { showClearScheduleConfirm = false },
            icon = {
                Icon(
                    imageVector = Icons.Outlined.DeleteSweep,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text("Очистить расписание?") },
            text = {
                Text(
                    "Все занятия ($lessonsCount) будут удалены из расписания и облака. После этого можно загрузить свежую неделю из MAX."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearScheduleConfirm = false
                        onClearSchedule()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_clear_schedule_button")
                ) {
                    Text("Очистить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearScheduleConfirm = false }) {
                    Text("Отмена")
                }
            }
        )
    }
}
