package com.example.ui.portal

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.AssessmentType
import com.example.data.model.DeadlinePriority
import com.example.data.model.GradeRecord
import com.example.data.model.StudentDeadline
import com.example.util.DateTimeUtils

private val GradePresets = listOf(
    "5" to 5L,
    "4" to 4L,
    "3" to 3L,
    "Зачёт" to 0L,
    "2" to 2L
)

@Composable
fun GradeEditorDialog(
    initial: GradeRecord,
    knownSubjects: List<String>,
    onDismiss: () -> Unit,
    onSave: (GradeRecord) -> Unit
) {
    var subject by remember { mutableStateOf(initial.subject) }
    var semester by remember { mutableIntStateOf(initial.semester.toInt().coerceIn(1, 12)) }
    var assessmentType by remember { mutableStateOf(initial.resolvedAssessmentType()) }
    var gradeLabel by remember { mutableStateOf(initial.gradeLabel.ifBlank { "5" }) }
    var numericScore by remember { mutableLongStateOf(initial.numericScore) }
    var creditsText by remember { mutableStateOf(initial.credits.toString()) }
    var teacher by remember { mutableStateOf(initial.teacher) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) "Новая запись зачётки" else "Изменить оценку") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = subject,
                    onValueChange = {
                        subject = it.take(150)
                        errorText = null
                    },
                    label = { Text("Дисциплина *") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("grade_subject_input")
                )

                if (knownSubjects.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        knownSubjects.take(6).forEach { s ->
                            FilterChip(
                                selected = subject.equals(s, ignoreCase = true),
                                onClick = { subject = s; errorText = null },
                                label = { Text(s.take(24)) }
                            )
                        }
                    }
                }

                Text("Семестр", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    (1..10).forEach { sem ->
                        FilterChip(
                            selected = semester == sem,
                            onClick = { semester = sem },
                            label = { Text("$sem") }
                        )
                    }
                }

                Text("Тип контроля", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssessmentType.entries.forEach { t ->
                        FilterChip(
                            selected = assessmentType == t,
                            onClick = {
                                assessmentType = t
                                if (t == AssessmentType.CREDIT && gradeLabel in listOf("5", "4", "3", "2")) {
                                    gradeLabel = "Зачёт"
                                    numericScore = 0L
                                }
                            },
                            label = { Text(t.labelRu) }
                        )
                    }
                }

                Text("Оценка", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GradePresets.forEach { (label, score) ->
                        FilterChip(
                            selected = gradeLabel == label,
                            onClick = {
                                gradeLabel = label
                                numericScore = score
                            },
                            label = { Text(label) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = creditsText,
                        onValueChange = { creditsText = it.filter { ch -> ch.isDigit() }.take(2) },
                        label = { Text("ЗЕТ") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = teacher,
                        onValueChange = { teacher = it.take(120) },
                        label = { Text("Преподаватель") },
                        singleLine = true,
                        modifier = Modifier.weight(2f)
                    )
                }

                if (errorText != null) {
                    Text(
                        text = errorText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (subject.isBlank()) {
                        errorText = "Введите название предмета"
                        return@Button
                    }
                    onSave(
                        initial.copy(
                            subject = subject.trim(),
                            semester = semester.toLong(),
                            assessmentType = assessmentType.name,
                            gradeLabel = gradeLabel,
                            numericScore = numericScore,
                            credits = (creditsText.toLongOrNull() ?: 0L).coerceIn(0L, 20L),
                            teacher = teacher.trim(),
                            dateLabel = initial.dateLabel.ifBlank {
                                DateTimeUtils.formatDateDotRu(System.currentTimeMillis())
                            }
                        )
                    )
                },
                modifier = Modifier.testTag("save_grade_button")
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        }
    )
}

@Composable
fun DeadlineEditorDialog(
    initial: StudentDeadline,
    knownSubjects: List<String>,
    onDismiss: () -> Unit,
    onSave: (StudentDeadline) -> Unit
) {
    var title by remember { mutableStateOf(initial.title) }
    var subject by remember { mutableStateOf(initial.subject) }
    var dueDateMillis by remember {
        mutableLongStateOf(
            if (initial.dueDateMillis > 0L) initial.dueDateMillis
            else DateTimeUtils.shiftDays(DateTimeUtils.startOfDayMillis(), 3) + 18 * 3600_000L
        )
    }
    var priority by remember { mutableStateOf(initial.resolvedPriority()) }
    var notes by remember { mutableStateOf(initial.notes) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val quickOffsets = remember {
        listOf(
            "Сегодня" to 0,
            "Завтра" to 1,
            "+3 дня" to 3,
            "+7 дней" to 7,
            "+14 дней" to 14
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) "Новый дедлайн" else "Редактировать дедлайн") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = {
                        title = it.take(150)
                        errorText = null
                    },
                    label = { Text("Задача *") },
                    placeholder = { Text("Например: Сдать ЛР №3") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("deadline_title_input")
                )

                OutlinedTextField(
                    value = subject,
                    onValueChange = { subject = it.take(150) },
                    label = { Text("Предмет") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (knownSubjects.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        knownSubjects.take(6).forEach { s ->
                            FilterChip(
                                selected = subject.equals(s, ignoreCase = true),
                                onClick = { subject = s },
                                label = { Text(s.take(24)) }
                            )
                        }
                    }
                }

                Text(
                    text = "Срок сдачи: ${DateTimeUtils.formatShortDateRu(dueDateMillis)}",
                    style = MaterialTheme.typography.labelLarge
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val todayStart = DateTimeUtils.startOfDayMillis()
                    quickOffsets.forEach { (label, offsetDays) ->
                        val targetDay = DateTimeUtils.shiftDays(todayStart, offsetDays)
                        val selected = DateTimeUtils.startOfDayMillis(dueDateMillis) == targetDay
                        FilterChip(
                            selected = selected,
                            onClick = { dueDateMillis = targetDay + 18 * 3600_000L },
                            label = { Text(label) }
                        )
                    }
                }

                Text("Приоритет", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DeadlinePriority.entries.forEach { p ->
                        FilterChip(
                            selected = priority == p,
                            onClick = { priority = p },
                            label = { Text(p.labelRu) }
                        )
                    }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it.take(500) },
                    label = { Text("Комментарий") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                if (errorText != null) {
                    Text(
                        text = errorText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (title.isBlank()) {
                        errorText = "Введите название задачи"
                        return@Button
                    }
                    onSave(
                        initial.copy(
                            title = title.trim(),
                            subject = subject.trim(),
                            dueDateMillis = dueDateMillis,
                            priority = priority.name,
                            notes = notes.trim()
                        )
                    )
                },
                modifier = Modifier.testTag("save_deadline_button")
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        }
    )
}
