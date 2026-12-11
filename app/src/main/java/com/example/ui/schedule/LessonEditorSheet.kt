package com.example.ui.schedule

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.LessonType
import com.example.data.model.ScheduleLesson
import com.example.data.model.ScheduleSourceType
import com.example.data.model.WeekParity
import com.example.util.DateTimeUtils

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton

private val StandardSlots = listOf(
    "09:40" to "11:10",
    "11:20" to "12:50",
    "13:50" to "15:20",
    "15:30" to "17:00",
    "17:10" to "18:40",
    "18:50" to "20:20"
)

private val CustomTypeSuggestions = listOf(
    "Зачёт",
    "Дифзачёт",
    "Коллоквиум",
    "Консультация",
    "Защита",
    "Пересдача"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LessonEditorSheet(
    initial: ScheduleLesson,
    onDismiss: () -> Unit,
    onSave: (ScheduleLesson) -> Unit
) {
    var title by remember { mutableStateOf(initial.title) }
    var selectedType by remember { mutableStateOf(initial.resolvedType()) }
    var customType by remember { mutableStateOf(initial.customLessonType) }
    var dayOfWeek by remember { mutableIntStateOf(initial.dayOfWeek.toInt().coerceIn(1, 7)) }
    var startTime by remember { mutableStateOf(initial.startTime) }
    var endTime by remember { mutableStateOf(initial.endTime) }
    var room by remember { mutableStateOf(initial.room) }
    var teacher by remember { mutableStateOf(initial.teacher) }
    var notes by remember { mutableStateOf(initial.notes) }
    var errorText by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (initial.id.isBlank()) "Новая пара" else "Редактировать пару",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            OutlinedTextField(
                value = title,
                onValueChange = {
                    title = it.take(150)
                    errorText = null
                },
                label = { Text("Предмет *") },
                placeholder = { Text("Например: Алгоритмы и структуры данных") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("lesson_title_input")
            )

            // Lesson Type Chips + Custom User-Typed Lesson Type
            Text("Тип занятия и цвет", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LessonType.entries.forEach { type ->
                    FilterChip(
                        selected = selectedType == type,
                        onClick = { selectedType = type },
                        label = { Text(type.labelRu) },
                        modifier = Modifier.testTag("lesson_type_chip_${type.name}")
                    )
                }
            }

            OutlinedTextField(
                value = customType,
                onValueChange = { customType = it.take(40) },
                label = { Text("Свой тип занятия (необязательно)") },
                placeholder = { Text("Например: Зачёт, Коллоквиум, Защита") },
                singleLine = true,
                trailingIcon = {
                    if (customType.isNotEmpty()) {
                        IconButton(
                            onClick = { customType = "" },
                            modifier = Modifier.testTag("clear_custom_type_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Очистить свой тип",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("lesson_custom_type_input")
            )

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CustomTypeSuggestions.forEach { preset ->
                    val isSelected = customType.trim().equals(preset, ignoreCase = true)
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            if (isSelected) {
                                customType = ""
                            } else {
                                customType = preset
                                if (preset == "Зачёт" || preset == "Дифзачёт" || preset == "Пересдача") {
                                    selectedType = LessonType.EXAM
                                }
                            }
                        },
                        label = { Text(preset, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("custom_type_preset_$preset")
                    )
                }
            }

            // Day of Week Chips
            Text("День недели", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                (1..7).forEach { dow ->
                    FilterChip(
                        selected = dayOfWeek == dow,
                        onClick = { dayOfWeek = dow },
                        label = { Text(DateTimeUtils.shortDayName(dow)) }
                    )
                }
            }

            // Quick standard university bell presets
            Text("Время пары (ЧЧ:ММ)", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StandardSlots.forEach { (s, e) ->
                    FilterChip(
                        selected = DateTimeUtils.normalizeHhMm(startTime) == s &&
                            DateTimeUtils.normalizeHhMm(endTime) == e,
                        onClick = {
                            startTime = s
                            endTime = e
                            errorText = null
                        },
                        label = { Text("$s–$e", style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = startTime,
                    onValueChange = {
                        startTime = it.take(5)
                        errorText = null
                    },
                    label = { Text("Начало") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("lesson_start_input")
                )
                OutlinedTextField(
                    value = endTime,
                    onValueChange = {
                        endTime = it.take(5)
                        errorText = null
                    },
                    label = { Text("Окончание") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("lesson_end_input")
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = room,
                    onValueChange = { room = it.take(100) },
                    label = { Text("Аудитория") },
                    placeholder = { Text("3-6а или 3 • ауд. 6а") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("lesson_room_input")
                )
                OutlinedTextField(
                    value = teacher,
                    onValueChange = { teacher = it.take(120) },
                    label = { Text("Преподаватель") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("lesson_teacher_input")
                )
            }

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it.take(500) },
                label = { Text("Заметка") },
                placeholder = { Text("Ссылка на зум, корпус или материалы") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            if (errorText != null) {
                Text(
                    text = errorText.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Отмена")
                }
                Button(
                    onClick = {
                        when {
                            title.isBlank() -> errorText = "Введите название предмета"
                            !DateTimeUtils.isValidHhMm(startTime) || !DateTimeUtils.isValidHhMm(endTime) ->
                                errorText = "Укажите время в формате ЧЧ:ММ (например, 09:40)"
                            else -> onSave(
                                initial.copy(
                                    title = title.trim(),
                                    lessonType = selectedType.name,
                                    customLessonType = customType.trim().take(40),
                                    dayOfWeek = dayOfWeek.toLong(),
                                    weekParity = initial.weekParity.ifBlank { WeekParity.ALL.name },
                                    startTime = DateTimeUtils.normalizeHhMm(startTime),
                                    endTime = DateTimeUtils.normalizeHhMm(endTime),
                                    room = room.trim(),
                                    teacher = teacher.trim(),
                                    notes = notes.trim(),
                                    source = if (initial.id.isBlank()) ScheduleSourceType.MANUAL.name else initial.source
                                )
                            )
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("save_lesson_button")
                ) {
                    Text("Сохранить")
                }
            }
        }
    }
}
