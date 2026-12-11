package com.example.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import com.example.R
import com.example.data.model.LessonType
import com.example.data.model.ScheduleLesson
import com.example.data.model.WidgetThemeStyle
import com.example.util.DateTimeUtils
import org.json.JSONArray
import org.json.JSONObject

data class WidgetScheduleCache(
    val lessons: List<ScheduleLesson>,
    val groupName: String,
    val parityOffset: Int,
    val selectedSubgroup: String = "",
    val updatedAtMillis: Long
)

data class WidgetNextLessonState(
    val lesson: ScheduleLesson,
    val isOngoing: Boolean,
    val isTomorrow: Boolean,
    val countdownText: String,
    val daysUntil: Int = 0,
    val isBreak: Boolean = false
)

object WidgetScheduleStore {
    private const val PREFS_NAME = "vuz_widget_schedule_cache"
    private const val KEY_LESSONS_JSON = "lessons_json"
    private const val KEY_GROUP_NAME = "group_name"
    private const val KEY_PARITY_OFFSET = "parity_offset"
    private const val KEY_SELECTED_SUBGROUP = "selected_subgroup"
    private const val KEY_UPDATED_AT = "updated_at_millis"
    private const val KEY_WIDGET_STYLE = "widget_theme_style"
    private const val KEY_DAY_OFFSET_PREFIX = "large_widget_day_offset_"

    fun saveCache(
        context: Context,
        lessons: List<ScheduleLesson>,
        groupName: String,
        parityOffset: Int,
        selectedSubgroup: String = "",
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val arr = JSONArray()
        lessons.forEach { lesson ->
            arr.put(
                JSONObject().apply {
                    put("id", lesson.id)
                    put("title", lesson.title)
                    put("lessonType", lesson.lessonType)
                    put("customLessonType", lesson.customLessonType)
                    put("dayOfWeek", lesson.dayOfWeek)
                    put("specificDate", lesson.specificDate)
                    put("weekParity", lesson.weekParity)
                    put("startTime", lesson.startTime)
                    put("endTime", lesson.endTime)
                    put("room", lesson.room)
                    put("teacher", lesson.teacher)
                    put("notes", lesson.notes)
                }
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LESSONS_JSON, arr.toString())
            .putString(KEY_GROUP_NAME, groupName.trim())
            .putInt(KEY_PARITY_OFFSET, parityOffset)
            .putString(KEY_SELECTED_SUBGROUP, selectedSubgroup.trim())
            .putLong(KEY_UPDATED_AT, nowMillis)
            .apply()
    }

    fun loadCache(context: Context): WidgetScheduleCache {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawJson = prefs.getString(KEY_LESSONS_JSON, null).orEmpty()
        val groupName = prefs.getString(KEY_GROUP_NAME, "").orEmpty()
        val parityOffset = prefs.getInt(KEY_PARITY_OFFSET, 0)
        val selectedSubgroup = prefs.getString(KEY_SELECTED_SUBGROUP, "").orEmpty()
        val updatedAt = prefs.getLong(KEY_UPDATED_AT, 0L)

        val lessons = mutableListOf<ScheduleLesson>()
        if (rawJson.isNotBlank()) {
            runCatching {
                val arr = JSONArray(rawJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title").trim()
                    if (title.isEmpty()) continue
                    lessons.add(
                        ScheduleLesson(
                            id = obj.optString("id"),
                            title = title,
                            lessonType = obj.optString("lessonType", LessonType.OTHER.name),
                            customLessonType = obj.optString("customLessonType", ""),
                            dayOfWeek = obj.optLong("dayOfWeek", 1L),
                            specificDate = obj.optString("specificDate"),
                            weekParity = obj.optString("weekParity", "ALL"),
                            startTime = obj.optString("startTime", "09:40"),
                            endTime = obj.optString("endTime", "11:10"),
                            room = obj.optString("room"),
                            teacher = obj.optString("teacher"),
                            notes = obj.optString("notes")
                        )
                    )
                }
            }
        }
        return WidgetScheduleCache(
            lessons = lessons,
            groupName = groupName,
            parityOffset = parityOffset,
            selectedSubgroup = selectedSubgroup,
            updatedAtMillis = updatedAt
        )
    }

    fun getWidgetStyle(context: Context): WidgetThemeStyle {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WidgetThemeStyle.fromRaw(prefs.getString(KEY_WIDGET_STYLE, null))
    }

    fun setWidgetStyle(context: Context, style: WidgetThemeStyle) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_WIDGET_STYLE, style.name)
            .apply()
    }

    fun getSelectedDayOffset(context: Context, appWidgetId: Int): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_DAY_OFFSET_PREFIX + appWidgetId, 0).coerceIn(0, 1)
    }

    fun setSelectedDayOffset(context: Context, appWidgetId: Int, dayOffset: Int) {
        val clamped = dayOffset.coerceIn(0, 1)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_DAY_OFFSET_PREFIX + appWidgetId, clamped)
            .apply()
    }

    fun clearWidgetDayOffset(context: Context, appWidgetId: Int) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_DAY_OFFSET_PREFIX + appWidgetId)
            .apply()
    }

    fun saveAndRefresh(
        context: Context,
        lessons: List<ScheduleLesson>,
        groupName: String,
        parityOffset: Int,
        selectedSubgroup: String = ""
    ) {
        saveCache(
            context = context,
            lessons = lessons,
            groupName = groupName,
            parityOffset = parityOffset,
            selectedSubgroup = selectedSubgroup
        )
        refreshAllWidgets(context)
    }

    fun refreshAllWidgets(context: Context) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext) ?: return

        val minimalIds = manager.getAppWidgetIds(
            ComponentName(appContext, MinimalScheduleWidgetProvider::class.java)
        )
        if (minimalIds.isNotEmpty()) {
            MinimalScheduleWidgetProvider.updateWidgets(appContext, manager, minimalIds)
        }

        val largeIds = manager.getAppWidgetIds(
            ComponentName(appContext, LargeScheduleWidgetProvider::class.java)
        )
        if (largeIds.isNotEmpty()) {
            LargeScheduleWidgetProvider.updateWidgets(appContext, manager, largeIds)
        }
    }

    fun lessonsForDayOffset(
        lessons: List<ScheduleLesson>,
        parityOffset: Int,
        dayOffset: Int,
        selectedSubgroup: String = "",
        nowMillis: Long = System.currentTimeMillis()
    ): List<ScheduleLesson> {
        val clamped = dayOffset.coerceIn(0, 1)
        val targetDateMillis = DateTimeUtils.shiftDays(
            DateTimeUtils.startOfDayMillis(nowMillis),
            clamped
        )
        val eligibleLessons = lessons.filterNot { it.isOtherSubgroupFor(selectedSubgroup) }
        return DateTimeUtils.lessonsForDate(
            allLessons = eligibleLessons,
            dateMillis = targetDateMillis,
            parityOffset = parityOffset
        )
    }

    fun resolveNextOrCurrentLesson(
        lessons: List<ScheduleLesson>,
        parityOffset: Int,
        selectedSubgroup: String = "",
        nowMillis: Long = System.currentTimeMillis()
    ): WidgetNextLessonState? {
        val eligibleLessons = lessons.filterNot { it.isOtherSubgroupFor(selectedSubgroup) }
        if (eligibleLessons.isEmpty()) return null

        val todayStart = DateTimeUtils.startOfDayMillis(nowMillis)
        val nowMinutes = DateTimeUtils.currentMinutesOfDay(nowMillis)

        val todayLessons = DateTimeUtils.lessonsForDate(
            allLessons = eligibleLessons,
            dateMillis = todayStart,
            parityOffset = parityOffset
        )

        // 1. Currently ongoing lesson -> show remaining DD:HH:MM until end
        val ongoing = todayLessons.firstOrNull { lesson ->
            val startMin = DateTimeUtils.parseMinutesOfDay(lesson.startTime)
            val endMin = DateTimeUtils.parseMinutesOfDay(lesson.endTime)
            nowMinutes in startMin until endMin
        }
        if (ongoing != null) {
            val endMin = DateTimeUtils.parseMinutesOfDay(ongoing.endTime)
            val remaining = (endMin - nowMinutes).coerceAtLeast(1)
            return WidgetNextLessonState(
                lesson = ongoing,
                isOngoing = true,
                isTomorrow = false,
                countdownText = DateTimeUtils.formatCountdownDdHhMm(remaining),
                daysUntil = 0
            )
        }

        // 2. Next upcoming lesson today -> if a lesson already ended today, show break "Перерыв HH:MM"
        val upcomingToday = todayLessons.firstOrNull { lesson ->
            DateTimeUtils.parseMinutesOfDay(lesson.startTime) > nowMinutes
        }
        if (upcomingToday != null) {
            val startMin = DateTimeUtils.parseMinutesOfDay(upcomingToday.startTime)
            val minutesUntil = (startMin - nowMinutes).coerceAtLeast(1)
            val isBreakBetweenLessons = todayLessons.any { lesson ->
                DateTimeUtils.parseMinutesOfDay(lesson.endTime) <= nowMinutes
            }
            val countdown = if (isBreakBetweenLessons) {
                "Перерыв ${DateTimeUtils.formatCountdownHhMm(minutesUntil)}"
            } else {
                DateTimeUtils.formatCountdownDdHhMm(minutesUntil)
            }
            return WidgetNextLessonState(
                lesson = upcomingToday,
                isOngoing = false,
                isTomorrow = false,
                countdownText = countdown,
                daysUntil = 0,
                isBreak = isBreakBetweenLessons
            )
        }

        // 3. Scan upcoming days (tomorrow up to 7 days ahead) for the next lesson
        for (dayOffset in 1..7) {
            val targetStart = DateTimeUtils.shiftDays(todayStart, dayOffset)
            val nextLesson = DateTimeUtils.lessonsForDate(
                allLessons = eligibleLessons,
                dateMillis = targetStart,
                parityOffset = parityOffset
            ).firstOrNull() ?: continue

            val startMin = DateTimeUtils.parseMinutesOfDay(nextLesson.startTime)
            val minutesUntil = (dayOffset * 24 * 60 - nowMinutes + startMin).coerceAtLeast(1)
            return WidgetNextLessonState(
                lesson = nextLesson,
                isOngoing = false,
                isTomorrow = dayOffset == 1,
                countdownText = DateTimeUtils.formatCountdownDdHhMm(minutesUntil),
                daysUntil = dayOffset
            )
        }

        return null
    }

    fun formatLocationForWidget(lesson: ScheduleLesson): String {
        val building = lesson.parsedBuilding()
        val roomOnly = lesson.parsedRoomOnly()
        return when {
            !building.isNullOrBlank() && roomOnly.isNotBlank() -> "$building • ауд. $roomOnly"
            !building.isNullOrBlank() -> building
            roomOnly.isNotBlank() -> {
                if (roomOnly.startsWith("ауд", ignoreCase = true)) roomOnly else "ауд. $roomOnly"
            }
            else -> "Аудитория не указана"
        }
    }

    /**
     * Returns true if [lesson] on the currently displayed [dayOffset] (0 = today, 1 = tomorrow)
     * is the exact lesson targeted by [nextState]'s live countdown pill.
     */
    fun matchesCountdownTarget(
        lesson: ScheduleLesson,
        nextState: WidgetNextLessonState?,
        dayOffset: Int
    ): Boolean {
        if (nextState == null) return false
        val dayMatches = when (dayOffset.coerceIn(0, 1)) {
            0 -> nextState.daysUntil == 0
            1 -> nextState.isTomorrow && nextState.daysUntil == 1
            else -> false
        }
        if (!dayMatches) return false
        val target = nextState.lesson
        if (lesson.id.isNotBlank() && target.id.isNotBlank()) {
            return lesson.id == target.id
        }
        return lesson.startTime == target.startTime &&
            lesson.endTime == target.endTime &&
            lesson.title == target.title &&
            lesson.specificDate == target.specificDate
    }

    @DrawableRes
    fun badgeDrawableFor(
        type: LessonType,
        style: WidgetThemeStyle = WidgetThemeStyle.MATERIAL_YOU
    ): Int = when (style) {
        WidgetThemeStyle.MATERIAL_YOU -> when (type) {
            LessonType.LECTURE -> R.drawable.widget_bg_badge_lecture
            LessonType.PRACTICE -> R.drawable.widget_bg_badge_practice
            LessonType.LAB -> R.drawable.widget_bg_badge_lab
            LessonType.SEMINAR, LessonType.EXAM, LessonType.OTHER -> R.drawable.widget_bg_badge_other
        }
        WidgetThemeStyle.LIQUID_GLASS -> when (type) {
            LessonType.LECTURE -> R.drawable.widget_glass_bg_badge_lecture
            LessonType.PRACTICE -> R.drawable.widget_glass_bg_badge_practice
            LessonType.LAB -> R.drawable.widget_glass_bg_badge_lab
            LessonType.SEMINAR, LessonType.EXAM, LessonType.OTHER -> R.drawable.widget_glass_bg_badge_other
        }
    }

    @ColorRes
    fun badgeTextColorResFor(
        type: LessonType,
        style: WidgetThemeStyle = WidgetThemeStyle.MATERIAL_YOU
    ): Int = when (style) {
        WidgetThemeStyle.MATERIAL_YOU -> when (type) {
            LessonType.LECTURE -> R.color.widget_on_badge_lecture
            LessonType.PRACTICE -> R.color.widget_on_badge_practice
            LessonType.LAB -> R.color.widget_on_badge_lab
            LessonType.SEMINAR, LessonType.EXAM, LessonType.OTHER -> R.color.widget_on_badge_other
        }
        WidgetThemeStyle.LIQUID_GLASS -> when (type) {
            LessonType.LECTURE -> R.color.widget_glass_on_badge_lecture
            LessonType.PRACTICE -> R.color.widget_glass_on_badge_practice
            LessonType.LAB -> R.color.widget_glass_on_badge_lab
            LessonType.SEMINAR, LessonType.EXAM, LessonType.OTHER -> R.color.widget_glass_on_badge_other
        }
    }
}
