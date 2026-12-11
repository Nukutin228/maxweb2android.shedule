package com.example.util

import com.example.data.model.ScheduleLesson
import com.example.data.model.WeekParity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class DaySlot(
    val dateMillis: Long,
    val isoDate: String,
    val dayOfWeekIso: Int, // 1 = Mon .. 7 = Sun
    val dayOfMonth: Int,
    val shortDayName: String,
    val fullDateTitle: String,
    val isToday: Boolean
)

object DateTimeUtils {
    private val ruLocale = Locale("ru", "RU")
    private val shortDays = arrayOf("", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")
    private val fullDays = arrayOf(
        "", "Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота", "Воскресенье"
    )
    private val genitiveMonths = arrayOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря"
    )

    fun startOfDayMillis(millis: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun isoDayOfWeek(millis: Long): Int {
        val cal = Calendar.getInstance().apply { timeInMillis = millis }
        return when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            Calendar.SUNDAY -> 7
            else -> 1
        }
    }

    fun shortDayName(isoDay: Int): String = shortDays.getOrElse(isoDay) { "Пн" }

    fun fullDayName(isoDay: Int): String = fullDays.getOrElse(isoDay) { "Понедельник" }

    fun formatIsoDate(millis: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return fmt.format(Date(millis))
    }

    fun formatShortDateRu(millis: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = millis }
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val month = genitiveMonths[cal.get(Calendar.MONTH)]
        return "$day $month"
    }

    fun formatDateTimeRu(millis: Long): String {
        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", ruLocale)
        return fmt.format(Date(millis))
    }

    fun formatDateDotRu(millis: Long): String {
        val fmt = SimpleDateFormat("dd.MM.yyyy", ruLocale)
        return fmt.format(Date(millis))
    }

    fun weekParityForDate(millis: Long, parityOffset: Int): WeekParity {
        val cal = Calendar.getInstance(ruLocale).apply {
            firstDayOfWeek = Calendar.MONDAY
            minimalDaysInFirstWeek = 4
            timeInMillis = millis
        }
        val weekOfYear = cal.get(Calendar.WEEK_OF_YEAR)
        val adjusted = (weekOfYear + parityOffset) % 2
        return if (adjusted == 1) WeekParity.ODD else WeekParity.EVEN
    }

    fun weekNumberForDate(millis: Long): Int {
        val cal = Calendar.getInstance(ruLocale).apply {
            firstDayOfWeek = Calendar.MONDAY
            minimalDaysInFirstWeek = 4
            timeInMillis = millis
        }
        return cal.get(Calendar.WEEK_OF_YEAR)
    }

    fun startOfWeekMillis(millis: Long = System.currentTimeMillis()): Long {
        val dayStart = startOfDayMillis(millis)
        val isoDow = isoDayOfWeek(dayStart)
        val cal = Calendar.getInstance().apply {
            timeInMillis = dayStart
            add(Calendar.DAY_OF_MONTH, -(isoDow - 1))
        }
        return cal.timeInMillis
    }

    fun weekOffsetFromCurrent(
        dateMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        val currentWeekStart = startOfWeekMillis(nowMillis)
        val targetWeekStart = startOfWeekMillis(dateMillis)
        val diffDays = kotlin.math.round((targetWeekStart - currentWeekStart).toDouble() / 86_400_000.0).toInt()
        return diffDays / 7
    }

    fun daysBetween(startMillis: Long, endMillis: Long): Int {
        val startDay = startOfDayMillis(startMillis)
        val endDay = startOfDayMillis(endMillis)
        return kotlin.math.round((endDay - startDay).toDouble() / 86_400_000.0).toInt()
    }

    fun parseIsoDateMillis(isoDate: String): Long? {
        val clean = isoDate.trim()
        if (!Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$").matches(clean)) return null
        return try {
            val parts = clean.split("-")
            val cal = Calendar.getInstance().apply {
                set(Calendar.YEAR, parts[0].toInt())
                set(Calendar.MONTH, parts[1].toInt() - 1)
                set(Calendar.DAY_OF_MONTH, parts[2].toInt())
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            cal.timeInMillis
        } catch (_: Exception) {
            null
        }
    }

    fun formatShortIsoDateRu(isoDate: String): String {
        val millis = parseIsoDateMillis(isoDate) ?: return ""
        return formatShortDateRu(millis)
    }

    fun buildWeekSlots(anchorDateMillis: Long): List<DaySlot> {
        val todayStart = startOfDayMillis()
        val anchorStart = startOfDayMillis(anchorDateMillis)
        val isoDow = isoDayOfWeek(anchorStart)
        val mondayCal = Calendar.getInstance().apply {
            timeInMillis = anchorStart
            add(Calendar.DAY_OF_MONTH, -(isoDow - 1))
        }
        return (0..6).map { offset ->
            val cal = Calendar.getInstance().apply {
                timeInMillis = mondayCal.timeInMillis
                add(Calendar.DAY_OF_MONTH, offset)
            }
            val dayMillis = cal.timeInMillis
            val dow = offset + 1
            val dom = cal.get(Calendar.DAY_OF_MONTH)
            val month = genitiveMonths[cal.get(Calendar.MONTH)]
            DaySlot(
                dateMillis = dayMillis,
                isoDate = formatIsoDate(dayMillis),
                dayOfWeekIso = dow,
                dayOfMonth = dom,
                shortDayName = shortDayName(dow),
                fullDateTitle = "${fullDayName(dow)}, $dom $month",
                isToday = dayMillis == todayStart
            )
        }
    }

    fun shiftDays(millis: Long, days: Int): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = startOfDayMillis(millis)
            add(Calendar.DAY_OF_MONTH, days)
        }
        return cal.timeInMillis
    }

    fun parseMinutesOfDay(hhmm: String): Int {
        val parts = hhmm.trim().split(":")
        if (parts.size != 2) return 0
        val h = parts[0].toIntOrNull() ?: return 0
        val m = parts[1].toIntOrNull() ?: return 0
        return (h.coerceIn(0, 23) * 60) + m.coerceIn(0, 59)
    }

    fun currentMinutesOfDay(nowMillis: Long = System.currentTimeMillis()): Int {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    fun formatCurrentClock(nowMillis: Long = System.currentTimeMillis()): String {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        return String.format(
            Locale.US,
            "%02d:%02d",
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE)
        )
    }

    fun isValidHhMm(value: String): Boolean {
        return Regex("^([01]?[0-9]|2[0-3]):[0-5][0-9]$").matches(value.trim())
    }

    fun normalizeHhMm(value: String): String {
        val trimmed = value.trim()
        val parts = trimmed.split(":")
        if (parts.size != 2) return trimmed
        val h = parts[0].toIntOrNull() ?: return trimmed
        val m = parts[1].toIntOrNull() ?: return trimmed
        return String.format(Locale.US, "%02d:%02d", h.coerceIn(0, 23), m.coerceIn(0, 59))
    }

    fun formatDurationRu(minutes: Int): String {
        val safe = minutes.coerceAtLeast(0)
        val hours = safe / 60
        val mins = safe % 60
        return when {
            hours > 0 && mins > 0 -> "${hours} ч ${mins} мин"
            hours > 0 -> "${hours} ч"
            else -> "$mins мин"
        }
    }

    fun formatCountdownDdHhMm(totalMinutes: Int): String {
        val safe = totalMinutes.coerceAtLeast(0)
        val days = safe / (24 * 60)
        val hours = (safe % (24 * 60)) / 60
        val mins = safe % 60
        return String.format(Locale.US, "%02d:%02d:%02d", days, hours, mins)
    }

    fun formatCountdownHhMm(totalMinutes: Int): String {
        val safe = totalMinutes.coerceAtLeast(0)
        val hours = safe / 60
        val mins = safe % 60
        return String.format(Locale.US, "%02d:%02d", hours, mins)
    }

    fun lessonsForDate(
        allLessons: List<ScheduleLesson>,
        dateMillis: Long,
        parityOffset: Int,
        parityOverride: WeekParity? = null
    ): List<ScheduleLesson> {
        val isoDate = formatIsoDate(dateMillis)
        val isoDow = isoDayOfWeek(dateMillis).toLong()
        val effectiveParity = parityOverride ?: weekParityForDate(dateMillis, parityOffset)

        return allLessons.filter { lesson ->
            if (lesson.specificDate.isNotBlank()) {
                lesson.specificDate == isoDate
            } else {
                lesson.dayOfWeek == isoDow &&
                    (lesson.resolvedParity() == WeekParity.ALL || lesson.resolvedParity() == effectiveParity)
            }
        }.sortedBy { parseMinutesOfDay(it.startTime) }
    }

    fun combineDateAndTimeMillis(dayStartMillis: Long, hhmm: String): Long {
        val minutes = parseMinutesOfDay(hhmm)
        val cal = Calendar.getInstance().apply {
            timeInMillis = startOfDayMillis(dayStartMillis)
            set(Calendar.HOUR_OF_DAY, minutes / 60)
            set(Calendar.MINUTE, minutes % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }
}
