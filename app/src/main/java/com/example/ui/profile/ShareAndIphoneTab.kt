package com.example.ui.profile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.firebase.VuzFirestoreRepository
import com.example.data.model.ScheduleLesson
import com.example.data.model.ShareClientStatus
import com.example.data.model.ShareClientType
import com.example.data.model.SharedClientRecord
import com.example.data.model.StudentProfile
import com.example.util.IphoneExportHelper

@Composable
fun ShareAndIphoneTab(
    profile: StudentProfile?,
    lessons: List<ScheduleLesson>,
    effectiveGroupName: String,
    effectiveUniversityName: String,
    effectiveParityOffset: Int,
    shareClients: List<SharedClientRecord>,
    clientMembership: SharedClientRecord?,
    isShareBusy: Boolean,
    isViewingSharedSchedule: Boolean,
    onEnableShare: (rotateKey: Boolean) -> Unit,
    onDisableShare: () -> Unit,
    onApproveClient: (clientUserId: String) -> Unit,
    onRemoveClient: (clientUserId: String) -> Unit,
    onConnectByKey: (rawKey: String) -> Unit,
    onDisconnectShared: () -> Unit,
    onExportNamedIphoneHtml: (recipientName: String, defaultSubgroup: String) -> Unit,
    onExportUniversalIphoneHtml: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    var keyInput by remember { mutableStateOf("") }
    var clientToRemove by remember { mutableStateOf<SharedClientRecord?>(null) }
    var showRotateConfirm by remember { mutableStateOf(false) }
    var showNamedIphoneDialog by remember { mutableStateOf(false) }
    var namedRecipientInput by remember { mutableStateOf("") }
    var namedSubgroupInput by remember(profile?.subgroup) { mutableStateOf(profile?.subgroup.orEmpty()) }

    val hostShareKey = profile?.shareKey.orEmpty()
    val pendingClients = remember(shareClients) {
        shareClients.filter { it.resolvedStatus() == ShareClientStatus.PENDING }
    }
    val approvedClients = remember(shareClients) {
        shareClients.filter { it.resolvedStatus() == ShareClientStatus.APPROVED }
    }
    val linkedHostId = profile?.linkedHostUserId.orEmpty()
    val selectedSubgroup = profile?.subgroup.orEmpty()
    val reminderMinutes = (profile?.reminderMinutesBefore ?: 15L).toInt()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Host Server Sharing Card
        item(key = "host_share_card") {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Hub,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = "Раздача по ключу",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Другие получают ваше расписание с сервера без доступа к вашему MAX",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = hostShareKey.isNotBlank(),
                            enabled = !isShareBusy && linkedHostId.isBlank(),
                            onCheckedChange = { enable ->
                                if (enable) onEnableShare(false) else onDisableShare()
                            },
                            modifier = Modifier.testTag("toggle_schedule_share_switch")
                        )
                    }

                    if (linkedHostId.isNotBlank() && hostShareKey.isBlank()) {
                        Text(
                            text = "Сначала отключитесь от чужого расписания ниже, чтобы раздавать своё.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (hostShareKey.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "Ваш специальный ключ",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = hostShareKey.chunked(4).joinToString(" "),
                                    style = MaterialTheme.typography.headlineSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.testTag("host_share_key_text")
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilledTonalButton(
                                        onClick = {
                                            copyToClipboard(context, "Ключ расписания", hostShareKey)
                                            onShowMessage("Ключ $hostShareKey скопирован")
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("copy_share_key_button")
                                    ) {
                                        Icon(
                                            Icons.Outlined.ContentCopy,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Копировать", maxLines = 1)
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            shareTextInvite(
                                                context = context,
                                                key = hostShareKey,
                                                groupName = effectiveGroupName
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("send_share_key_button")
                                    ) {
                                        Icon(
                                            Icons.Outlined.Share,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Отправить", maxLines = 1)
                                    }
                                }
                                OutlinedButton(
                                    onClick = { showRotateConfirm = true },
                                    enabled = !isShareBusy,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("rotate_share_key_button")
                                ) {
                                    Icon(
                                        Icons.Outlined.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Сгенерировать новый ключ")
                                }
                            }
                        }

                        // Pending Approval Requests
                        if (pendingClients.isNotEmpty()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(
                                text = "Заявки на подтверждение (${pendingClients.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            pendingClients.forEach { client ->
                                PendingClientRow(
                                    client = client,
                                    enabled = !isShareBusy,
                                    onApprove = { onApproveClient(client.clientUserId) },
                                    onReject = { onRemoveClient(client.clientUserId) }
                                )
                            }
                        }

                        // Approved Connected Clients
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            text = "Подключённые клиенты (${approvedClients.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (approvedClients.isEmpty()) {
                            Text(
                                text = if (pendingClients.isEmpty()) {
                                    "Пока никто не подключён. Отправьте ключ одногруппникам — здесь появятся заявки для вашего подтверждения."
                                } else {
                                    "Нет подтверждённых клиентов. Подтвердите заявку выше."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            approvedClients.forEach { client ->
                                ApprovedClientRow(
                                    client = client,
                                    enabled = !isShareBusy,
                                    onRemoveClick = { clientToRemove = client }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Client Join by Key Card
        item(key = "client_join_card") {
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
                            imageVector = Icons.Outlined.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text("Подключиться по ключу", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = "Получайте расписание другого пользователя с сервера автоматически, без входа в чужой MAX.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (linkedHostId.isNotBlank()) {
                        val isApproved = isViewingSharedSchedule ||
                            clientMembership?.resolvedStatus() == ShareClientStatus.APPROVED
                        val statusColor = when {
                            isViewingSharedSchedule -> MaterialTheme.colorScheme.secondaryContainer
                            isApproved -> MaterialTheme.colorScheme.surfaceVariant
                            else -> MaterialTheme.colorScheme.tertiaryContainer
                        }
                        val statusOnColor = when {
                            isViewingSharedSchedule -> MaterialTheme.colorScheme.onSecondaryContainer
                            isApproved -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.onTertiaryContainer
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = statusColor,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = when {
                                        isViewingSharedSchedule -> "Подключено к серверу"
                                        isApproved -> "Подключено • ожидание данных владельца"
                                        else -> "Ожидает подтверждения владельца"
                                    },
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = statusOnColor
                                )
                                Text(
                                    text = buildString {
                                        append(profile?.linkedHostName?.ifBlank { "Владелец" } ?: "Владелец")
                                        val lk = profile?.linkedShareKey.orEmpty()
                                        if (lk.isNotBlank()) append(" • ключ $lk")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = statusOnColor
                                )
                                if (isViewingSharedSchedule && effectiveGroupName.isNotBlank()) {
                                    Text(
                                        text = "Группа: $effectiveGroupName (${lessons.size} пар)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = statusOnColor
                                    )
                                } else if (isApproved && !isViewingSharedSchedule) {
                                    Text(
                                        text = "Если владелец временно выключил раздачу, сейчас показано ваше локальное расписание.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = statusOnColor
                                    )
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = onDisconnectShared,
                            enabled = !isShareBusy,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("disconnect_shared_button")
                        ) {
                            Icon(
                                Icons.Outlined.LinkOff,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(if (isApproved) "Отключиться от расписания" else "Отменить заявку")
                        }
                    } else {
                        val normalizedInput = remember(keyInput) {
                            VuzFirestoreRepository.normalizeShareKey(keyInput)
                        }
                        OutlinedTextField(
                            value = keyInput,
                            onValueChange = { raw ->
                                keyInput = raw.uppercase().filter { it.isLetterOrDigit() || it == ' ' || it == '-' }.take(18)
                            },
                            label = { Text("Специальный ключ") },
                            placeholder = { Text("Например: ABCD1234") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (VuzFirestoreRepository.isValidShareKeyFormat(normalizedInput) && !isShareBusy) {
                                        onConnectByKey(normalizedInput)
                                    }
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("join_share_key_input")
                        )
                        Button(
                            onClick = { onConnectByKey(normalizedInput) },
                            enabled = !isShareBusy && VuzFirestoreRepository.isValidShareKeyFormat(normalizedInput),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("join_share_key_button")
                        ) {
                            if (isShareBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Подключение...")
                            } else {
                                Icon(
                                    Icons.Outlined.PersonAddAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Отправить заявку")
                            }
                        }
                    }
                }
            }
        }

        // 3. Live iPhone HTML & Apple Calendar Export Card
        item(key = "iphone_export_card") {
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
                            imageVector = Icons.Outlined.Devices,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text("Удобно для iPhone", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = "Живое веб-расписание для Safari с автообновлением с сервера, офлайн-кэшем и возможностью отозвать доступ в любой момент.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Button(
                        onClick = {
                            namedRecipientInput = ""
                            namedSubgroupInput = selectedSubgroup
                            showNamedIphoneDialog = true
                        },
                        enabled = !isShareBusy && linkedHostId.isBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("export_named_iphone_html_button")
                    ) {
                        if (isShareBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Подготовка HTML…")
                        } else {
                            Icon(
                                Icons.Outlined.Language,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Именной HTML (автообновление)")
                        }
                    }
                    Text(
                        text = "Сразу добавляет человека в «Подключённые клиенты» выше и создаёт персональный .html для iPhone. Удаление клиента мгновенно закроет доступ и очистит кэш на iPhone.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    FilledTonalButton(
                        onClick = onExportUniversalIphoneHtml,
                        enabled = !isShareBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("export_universal_iphone_html_button")
                    ) {
                        Icon(
                            Icons.Outlined.Key,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Пустой HTML (вход по ключу)")
                    }
                    Text(
                        text = "Лёгкий шаблон без пар и токенов: владелец iPhone сам вводит имя и ваш ключ доступа, а вы подтверждаете заявку в списке выше.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    OutlinedButton(
                        onClick = {
                            IphoneExportHelper.shareIcsForIphone(
                                context = context,
                                lessons = lessons,
                                groupName = effectiveGroupName,
                                parityOffset = effectiveParityOffset,
                                selectedSubgroup = selectedSubgroup,
                                reminderMinutesBefore = reminderMinutes
                            ).onFailure {
                                onShowMessage("Не удалось создать файл календаря")
                            }
                        },
                        enabled = lessons.isNotEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("export_iphone_ics_button")
                    ) {
                        Icon(
                            Icons.Outlined.CalendarMonth,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Apple Календарь (.ics)")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                IphoneExportHelper.sharePlainText(
                                    context = context,
                                    lessons = lessons,
                                    groupName = effectiveGroupName,
                                    parityOffset = effectiveParityOffset,
                                    selectedSubgroup = selectedSubgroup
                                ).onFailure {
                                    onShowMessage("Не удалось отправить текст")
                                }
                            },
                            enabled = lessons.isNotEmpty(),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("export_iphone_text_button")
                        ) {
                            Icon(
                                Icons.Outlined.Sms,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("В чат", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                val text = IphoneExportHelper.buildPlainTextSchedule(
                                    lessons = lessons,
                                    groupName = effectiveGroupName,
                                    parityOffset = effectiveParityOffset,
                                    selectedSubgroup = selectedSubgroup
                                )
                                copyToClipboard(context, "Расписание", text)
                                onShowMessage("Расписание недели скопировано")
                            },
                            enabled = lessons.isNotEmpty(),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("copy_schedule_text_button")
                        ) {
                            Icon(
                                Icons.Outlined.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Копировать", maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    val pendingRemoval = clientToRemove
    if (pendingRemoval != null) {
        val isIphoneClient = pendingRemoval.resolvedClientType() == ShareClientType.IPHONE_HTML
        AlertDialog(
            onDismissRequest = { clientToRemove = null },
            title = { Text("Отключить клиента?") },
            text = {
                Text(
                    if (isIphoneClient) {
                        "Пользователь «${pendingRemoval.clientDisplayName}» (iPhone HTML) потеряет доступ к расписанию, а кэш на его iPhone очистится при следующем открытии."
                    } else {
                        "Пользователь «${pendingRemoval.clientDisplayName}» потеряет доступ к вашему расписанию с сервера."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cid = pendingRemoval.clientUserId
                        clientToRemove = null
                        onRemoveClient(cid)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Удалить")
                }
            },
            dismissButton = {
                TextButton(onClick = { clientToRemove = null }) {
                    Text("Отмена")
                }
            }
        )
    }

    if (showNamedIphoneDialog) {
        val trimmedRecipient = namedRecipientInput.trim()
        AlertDialog(
            onDismissRequest = { showNamedIphoneDialog = false },
            title = { Text("Именной HTML для iPhone") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Укажите имя получателя — оно появится во вкладке «Доступ и iPhone», чтобы вы могли отозвать доступ при необходимости.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = namedRecipientInput,
                        onValueChange = { namedRecipientInput = it.take(60) },
                        label = { Text("Имя получателя") },
                        placeholder = { Text("Например: Катя (iPhone)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("named_iphone_recipient_input")
                    )
                    Text(
                        text = "Подгруппа по умолчанию",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val sgOptions = listOf("" to "Все", "1" to "п/г 1", "2" to "п/г 2", "3" to "п/г 3")
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        sgOptions.forEachIndexed { idx, (valStr, label) ->
                            SegmentedButton(
                                selected = namedSubgroupInput == valStr,
                                onClick = { namedSubgroupInput = valStr },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = sgOptions.size)
                            ) {
                                Text(label, maxLines = 1)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val finalName = trimmedRecipient.ifBlank { "iPhone" }
                        val finalSg = namedSubgroupInput
                        showNamedIphoneDialog = false
                        onExportNamedIphoneHtml(finalName, finalSg)
                    },
                    enabled = trimmedRecipient.isNotEmpty() && !isShareBusy,
                    modifier = Modifier.testTag("confirm_named_iphone_export_button")
                ) {
                    Text("Создать и отправить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNamedIphoneDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }

    if (showRotateConfirm) {
        AlertDialog(
            onDismissRequest = { showRotateConfirm = false },
            title = { Text("Обновить ключ доступа?") },
            text = {
                Text(
                    "Старый ключ перестанет принимать новые заявки. Уже подтверждённые клиенты останутся подключёнными."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRotateConfirm = false
                        onEnableShare(true)
                    }
                ) {
                    Text("Обновить ключ")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRotateConfirm = false }) {
                    Text("Отмена")
                }
            }
        )
    }
}

@Composable
private fun ClientTypeBadge(clientType: ShareClientType) {
    if (clientType != ShareClientType.IPHONE_HTML) return
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.primaryContainer
    ) {
        Text(
            text = "iPhone HTML",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun PendingClientRow(
    client: SharedClientRecord,
    enabled: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    val clientType = client.resolvedClientType()
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pending_client_row_${client.clientUserId}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = client.clientDisplayName.ifBlank { "Студент" },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    ClientTypeBadge(clientType)
                }
                val subtitle = when {
                    client.clientEmail.isNotBlank() -> client.clientEmail
                    clientType == ShareClientType.IPHONE_HTML -> "Заявка с веб-страницы iPhone по ключу"
                    else -> ""
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onApprove,
                enabled = enabled,
                modifier = Modifier.testTag("approve_client_${client.clientUserId}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = "Подтвердить клиента",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            IconButton(
                onClick = onReject,
                enabled = enabled,
                modifier = Modifier.testTag("reject_client_${client.clientUserId}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Отклонить заявку",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun ApprovedClientRow(
    client: SharedClientRecord,
    enabled: Boolean,
    onRemoveClick: () -> Unit
) {
    val clientType = client.resolvedClientType()
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("approved_client_row_${client.clientUserId}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = client.clientDisplayName.ifBlank { "Студент" },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    ClientTypeBadge(clientType)
                }
                val subtitle = when {
                    client.clientEmail.isNotBlank() -> client.clientEmail
                    clientType == ShareClientType.IPHONE_HTML -> "Автообновление с сервера • отзыв мгновенный"
                    else -> ""
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onRemoveClick,
                enabled = enabled,
                modifier = Modifier.testTag("remove_client_${client.clientUserId}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Удалить клиента",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun shareTextInvite(context: Context, key: String, groupName: String) {
    val msg = buildString {
        append("Подключайся к моему расписанию")
        if (groupName.isNotBlank()) append(" ($groupName)")
        append(" в приложении ВУЗ Таймлайн.\n\n")
        append("Открой Настройки → Доступ и iPhone → Подключиться по ключу:\n")
        append(key)
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, msg)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(
        Intent.createChooser(intent, "Отправить ключ доступа").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    )
}
