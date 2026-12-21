package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class ScheduleSourceType(val labelRu: String) {
    ICAL("iCal (.ics)"),
    JSON("JSON API"),
    MANUAL("Вручную");

    companion object {
        fun fromRaw(raw: String?): ScheduleSourceType =
            entries.firstOrNull { it.name == raw } ?: MANUAL
    }
}

enum class LessonType(val labelRu: String, val shortRu: String) {
    LECTURE("Лекция", "ЛЕК"),
    PRACTICE("Практика", "П"),
    LAB("Лабораторная", "Лаб."),
    SEMINAR("Семинар", "Сем."),
    EXAM("Экзамен / Зачёт", "Экз."),
    OTHER("Занятие", "Зан.");

    companion object {
        fun fromRaw(raw: String?): LessonType =
            entries.firstOrNull { it.name == raw } ?: OTHER
    }
}

enum class WeekParity(val labelRu: String, val shortRu: String) {
    ALL("Каждую неделю", "Все"),
    ODD("Числитель (нечёт.)", "Числ."),
    EVEN("Знаменатель (чёт.)", "Знам.");

    companion object {
        fun fromRaw(raw: String?): WeekParity =
            entries.firstOrNull { it.name == raw } ?: ALL
    }
}

enum class AssessmentType(val labelRu: String) {
    EXAM("Экзамен"),
    CREDIT("Зачёт"),
    DIFF_CREDIT("Дифзачёт"),
    COURSEWORK("Курсовая");

    companion object {
        fun fromRaw(raw: String?): AssessmentType =
            entries.firstOrNull { it.name == raw } ?: EXAM
    }
}

enum class DeadlinePriority(val labelRu: String) {
    LOW("Низкий"),
    MEDIUM("Средний"),
    HIGH("Срочно");

    companion object {
        fun fromRaw(raw: String?): DeadlinePriority =
            entries.firstOrNull { it.name == raw } ?: MEDIUM
    }
}

enum class ThemeMode(val labelRu: String) {
    SYSTEM("Системная"),
    LIGHT("Светлая"),
    DARK("Тёмная");

    companion object {
        fun fromRaw(raw: String?): ThemeMode =
            entries.firstOrNull { it.name == raw } ?: SYSTEM
    }
}

enum class WidgetScrollMode(
    val labelRu: String,
    val shortLabelRu: String,
    val descriptionRu: String
) {
    FEED(
        labelRu = "Лента",
        shortLabelRu = "Лента",
        descriptionRu = "Свайп вверх-вниз без наложения карточек (свободная прокрутка)"
    ),
    BUTTONS(
        labelRu = "Кнопки ‹ ›",
        shortLabelRu = "Кнопки",
        descriptionRu = "Чёткая фиксация дня без наложения — переключение стрелками ‹ ›"
    ),
    STACK(
        labelRu = "Стопка",
        shortLabelRu = "Стопка",
        descriptionRu = "Свайп вверх-вниз с жёсткой фиксацией каждого дня (колода)"
    );

    companion object {
        fun fromRaw(raw: String?): WidgetScrollMode =
            entries.firstOrNull { it.name == raw } ?: FEED
    }
}

enum class ShareClientStatus(val labelRu: String) {
    PENDING("Ожидает подтверждения"),
    APPROVED("Подтверждён");

    companion object {
        fun fromRaw(raw: String?): ShareClientStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class ShareClientType(val labelRu: String) {
    ANDROID("Android"),
    IPHONE_HTML("iPhone HTML");

    companion object {
        fun fromRaw(raw: String?): ShareClientType =
            entries.firstOrNull { it.name == raw } ?: ANDROID
    }
}

@Keep
@IgnoreExtraProperties
data class StudentProfile(
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val universityName: String = "",
    val groupName: String = "",
    val subgroup: String = "",
    val maxUsername: String = "",
    val scheduleSourceUrl: String = "",
    val scheduleSourceType: String = ScheduleSourceType.MANUAL.name,
    val portalUrl: String = "",
    val weekParityOffset: Long = 0L,
    val reminderMinutesBefore: Long = 15L,
    val notificationsEnabled: Boolean = true,
    val muteWeekends: Boolean = false,
    val themeMode: String = ThemeMode.SYSTEM.name,
    val onboardingCompleted: Boolean = false,
    val shareKey: String = "",
    val linkedHostUserId: String = "",
    val linkedHostName: String = "",
    val linkedShareKey: String = "",
    @ServerTimestamp val lastSyncedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedSourceType(): ScheduleSourceType = ScheduleSourceType.fromRaw(scheduleSourceType)
    fun resolvedThemeMode(): ThemeMode = ThemeMode.fromRaw(themeMode)
}

@Keep
@IgnoreExtraProperties
data class ShareDirectoryEntry(
    val shareKey: String = "",
    val hostUserId: String = "",
    val hostDisplayName: String = "",
    val groupName: String = "",
    val universityName: String = "",
    val active: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ScheduleShareHostMeta(
    val hostUserId: String = "",
    val shareKey: String = "",
    val hostDisplayName: String = "",
    val universityName: String = "",
    val groupName: String = "",
    val weekParityOffset: Long = 0L,
    val active: Boolean = true,
    @ServerTimestamp val lastSyncedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SharedClientRecord(
    @DocumentId val id: String = "",
    val hostUserId: String = "",
    val clientUserId: String = "",
    val shareKey: String = "",
    val clientDisplayName: String = "",
    val clientEmail: String = "",
    val clientType: String = ShareClientType.ANDROID.name,
    val webToken: String = "",
    val status: String = ShareClientStatus.PENDING.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedStatus(): ShareClientStatus = ShareClientStatus.fromRaw(status)
    fun resolvedClientType(): ShareClientType = ShareClientType.fromRaw(clientType)
}

@Keep
@IgnoreExtraProperties
data class ScheduleLesson(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val lessonType: String = LessonType.LECTURE.name,
    val customLessonType: String = "",
    val dayOfWeek: Long = 1L,
    val specificDate: String = "",
    val weekParity: String = WeekParity.ALL.name,
    val startTime: String = "09:40",
    val endTime: String = "11:10",
    val room: String = "",
    val teacher: String = "",
    val notes: String = "",
    val source: String = ScheduleSourceType.MANUAL.name,
    val externalUid: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedType(): LessonType = LessonType.fromRaw(lessonType)
    fun resolvedTypeLabel(): String = customLessonType.trim().ifBlank { resolvedType().labelRu }
    fun resolvedTypeShortRu(): String {
        val custom = customLessonType.trim()
        return if (custom.isNotEmpty()) custom.take(14) else resolvedType().shortRu
    }
    fun resolvedParity(): WeekParity = WeekParity.fromRaw(weekParity)
    fun resolvedSource(): ScheduleSourceType = ScheduleSourceType.fromRaw(source)

    fun parsedBuilding(): String? {
        val raw = room.trim()
        if (raw.isEmpty()) return null
        Regex("(?iu)корп\\.?\\s*([0-9A-Za-zА-Яа-яЁё]+)").find(raw)?.let {
            return it.groupValues[1]
        }
        Regex("^([0-9]{1,2}[A-Za-zА-Яа-яЁё]?)\\s*•\\s*(?i:ауд\\.?)").find(raw)?.let {
            return it.groupValues[1]
        }
        Regex("^([0-9]{1,2}[A-Za-zА-Яа-яЁё]?)\\s*[-–—]\\s*[0-9]{1,4}").find(raw)?.let {
            return it.groupValues[1]
        }
        Regex("^([0-9]{1,2}[A-Za-zА-Яа-яЁё]?)$").matchEntire(raw)?.let {
            return it.groupValues[1]
        }
        return null
    }

    fun parsedRoomOnly(): String {
        val raw = room.trim()
        if (raw.isEmpty()) return ""
        Regex("(?iu)ауд\\.?\\s*(.+)$").find(raw)?.let {
            return it.groupValues[1].trim()
        }
        Regex("^[0-9]{1,2}[A-Za-zА-Яа-яЁё]?\\s*[-–—•]\\s*(.+)$").find(raw)?.let {
            return it.groupValues[1].trim()
        }
        if (Regex("^(?iu)(?:корп\\.?\\s*)?[0-9]{1,2}[A-Za-zА-Яа-яЁё]?$").matches(raw)) {
            return ""
        }
        return raw
    }

    /**
     * Formats building + auditorium cleanly without the word "Корп.", keeping only the building number.
     * Examples: "Корп. 3 • ауд. 6а (УДЦ)" -> "3 • ауд. 6а (УДЦ)", "2-26" -> "2 • ауд. 26", "Корп. 3" -> "3".
     */
    fun formattedLocation(): String {
        val raw = room.trim()
        if (raw.isEmpty()) return ""
        val building = parsedBuilding()
        val roomOnly = parsedRoomOnly()
        return when {
            !building.isNullOrBlank() && roomOnly.isNotBlank() -> "$building • ауд. $roomOnly"
            !building.isNullOrBlank() -> building
            else -> raw.replace(Regex("(?iu)корп\\.?\\s*"), "").trim()
        }
    }

    /**
     * Extracts the subgroup number (1..4) from lesson title or notes, e.g.:
     * "Физика, п/г 1" -> 1, "Информатика (2 п/г)" -> 2, "Английский подгруппа 1" -> 1.
     * Returns null for common lessons attended by the whole group.
     */
    fun extractSubgroupNumber(): Int? {
        val combined = "$title $notes"
        if (combined.isBlank()) return null
        SUBGROUP_AFTER_LABEL_REGEX.find(combined)?.let { match ->
            return match.groupValues[1].toIntOrNull()
        }
        SUBGROUP_BEFORE_LABEL_REGEX.find(combined)?.let { match ->
            return match.groupValues[1].toIntOrNull()
        }
        return null
    }

    /**
     * Returns true ONLY when the user has selected a specific subgroup (1..4) AND this lesson
     * explicitly belongs to a different subgroup. Whole-group lessons always return false.
     */
    fun isOtherSubgroupFor(selectedSubgroup: String?): Boolean {
        val userSubgroup = normalizeSelectedSubgroup(selectedSubgroup) ?: return false
        val lessonSubgroup = extractSubgroupNumber() ?: return false
        return lessonSubgroup != userSubgroup
    }

    companion object {
        private val SUBGROUP_AFTER_LABEL_REGEX =
            Regex("(?iu)(?:п\\s*/\\s*г|п\\.\\s*г\\.?|пг|подгрупп[аеы]?|подгр\\.?)\\s*№?\\s*([1-4])\\b")
        private val SUBGROUP_BEFORE_LABEL_REGEX =
            Regex("(?iu)\\b([1-4])\\s*(?:[-–]?(?:я|й|ая)\\s*)?(?:п\\s*/\\s*г|п\\.\\s*г\\.?|пг|подгрупп[аеы]?|подгр\\.?)")

        fun normalizeSelectedSubgroup(raw: String?): Int? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            if (trimmed.equals("все", ignoreCase = true) || trimmed.equals("all", ignoreCase = true)) {
                return null
            }
            val digit = Regex("([1-4])").find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
            return digit?.takeIf { it in 1..4 }
        }
    }
}

@Keep
@IgnoreExtraProperties
data class GradeRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val subject: String = "",
    val semester: Long = 1L,
    val assessmentType: String = AssessmentType.EXAM.name,
    val gradeLabel: String = "5",
    val numericScore: Long = 5L,
    val credits: Long = 3L,
    val teacher: String = "",
    val dateLabel: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedAssessmentType(): AssessmentType = AssessmentType.fromRaw(assessmentType)
}

@Keep
@IgnoreExtraProperties
data class StudentDeadline(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val subject: String = "",
    val dueDateMillis: Long = 0L,
    val priority: String = DeadlinePriority.MEDIUM.name,
    val completed: Boolean = false,
    val notes: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedPriority(): DeadlinePriority = DeadlinePriority.fromRaw(priority)
}

data class UniversityPortalPreset(
    val shortName: String,
    val fullName: String,
    val portalUrl: String
)

val DefaultPortalPresets = listOf(
    UniversityPortalPreset("Казанский ГАУ (ЛК)", "Казанский ГАУ", "https://lk.kazgau.ru"),
    UniversityPortalPreset("Казанский ГАУ (Moodle)", "Казанский ГАУ", "https://moodle.kazgau.ru"),
    UniversityPortalPreset("МГТУ им. Баумана", "МГТУ им. Н.Э. Баумана", "https://lks.bmstu.ru"),
    UniversityPortalPreset("РТУ МИРЭА", "РТУ МИРЭА", "https://lk.mirea.ru"),
    UniversityPortalPreset("РУДН", "РУДН", "https://lk.rudn.ru"),
    UniversityPortalPreset("ДВФУ", "Дальневосточный федеральный университет", "https://cabinet.dvfu.ru"),
    UniversityPortalPreset("ИТМО", "Университет ИТМО", "https://my.itmo.ru"),
    UniversityPortalPreset("НИУ ВШЭ", "НИУ ВШЭ", "https://smartlms.hse.ru"),
    UniversityPortalPreset("МГИМО", "МГИМО МИД России", "https://lk.mgimo.ru")
)
