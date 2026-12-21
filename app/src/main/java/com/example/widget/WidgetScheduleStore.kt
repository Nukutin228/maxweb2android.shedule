package com.example.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import com.example.R
import com.example.data.model.LessonType
import com.example.data.model.ScheduleLesson
import com.example.data.model.WidgetScrollMode
import com.example.util.DateTimeUtils
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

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
    private const val KEY_WIDGET_SCROLL_MODE = "widget_scroll_mode"
    private const val KEY_DAY_OFFSET_PREFIX = "large_widget_day_offset_"
    private const val KEY_STACK_NONCE_PREFIX = "large_widget_stack_nonce_"
    private const val KEY_FEED_INIT_AT_PREFIX = "large_widget_feed_init_at_"

    val FEED_DAY_OFFSETS: List<Int> = listOf(-2, -1, 0, 1, 2, 3, 4, 5, 6)
    const val MIN_DAY_OFFSET = -2
    const val MAX_DAY_OFFSET = 6
    const val MIN_BUTTONS_DAY_OFFSET = -7
    const val MAX_BUTTONS_DAY_OFFSET = 14
    const val TODAY_FEED_INDEX = 2
    val STACK_DAYS_COUNT: Int = FEED_DAY_OFFSETS.size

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

    fun getWidgetScrollMode(context: Context): WidgetScrollMode {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WidgetScrollMode.fromRaw(prefs.getString(KEY_WIDGET_SCROLL_MODE, null))
    }

    fun setWidgetScrollMode(context: Context, mode: WidgetScrollMode) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_WIDGET_SCROLL_MODE, mode.name)
            .apply()
    }

    fun dayOffsetForFeedIndex(feedIndex: Int): Int =
        FEED_DAY_OFFSETS[feedIndex.coerceIn(0, FEED_DAY_OFFSETS.lastIndex)]

    fun feedIndexForDayOffset(dayOffset: Int): Int {
        val clamped = dayOffset.coerceIn(MIN_DAY_OFFSET, MAX_DAY_OFFSET)
        val idx = FEED_DAY_OFFSETS.indexOf(clamped)
        return if (idx >= 0) idx else TODAY_FEED_INDEX
    }

    fun relativeDayButtonLabel(dayOffset: Int): String = when (dayOffset) {
        -2 -> "Позавчера"
        -1 -> "Вчера"
        0 -> "Сегодня"
        1 -> "Завтра"
        2 -> "Послезавтра"
        else -> {
            val n = abs(dayOffset)
            val mod100 = n % 100
            val mod10 = n % 10
            val noun = when {
                mod100 in 11..14 -> "дней"
                mod10 == 1 -> "день"
                mod10 in 2..4 -> "дня"
                else -> "дней"
            }
            if (dayOffset > 0) "Через $n $noun" else "$n $noun назад"
        }
    }

    fun getSelectedDayOffset(context: Context, appWidgetId: Int): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_DAY_OFFSET_PREFIX + appWidgetId, 0)
            .coerceIn(MIN_BUTTONS_DAY_OFFSET, MAX_BUTTONS_DAY_OFFSET)
    }

    fun setSelectedDayOffset(context: Context, appWidgetId: Int, dayOffset: Int) {
        val clamped = dayOffset.coerceIn(MIN_BUTTONS_DAY_OFFSET, MAX_BUTTONS_DAY_OFFSET)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_DAY_OFFSET_PREFIX + appWidgetId, clamped)
            .apply()
    }

    fun shiftSelectedDayOffset(context: Context, appWidgetId: Int, delta: Int): Int {
        val next = (getSelectedDayOffset(context, appWidgetId) + delta)
            .coerceIn(MIN_BUTTONS_DAY_OFFSET, MAX_BUTTONS_DAY_OFFSET)
        setSelectedDayOffset(context, appWidgetId, next)
        return next
    }

    fun getStackResetNonce(context: Context, appWidgetId: Int): Long {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_STACK_NONCE_PREFIX + appWidgetId, 0L)
    }

    fun incrementStackResetNonce(context: Context, appWidgetId: Int): Long {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val next = prefs.getLong(KEY_STACK_NONCE_PREFIX + appWidgetId, 0L) + 1L
        prefs.edit().putLong(KEY_STACK_NONCE_PREFIX + appWidgetId, next).apply()
        return next
    }

    fun getFeedInitAt(context: Context, appWidgetId: Int): Long {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_FEED_INIT_AT_PREFIX + appWidgetId, 0L)
    }

    fun markFeedInitNow(context: Context, appWidgetId: Int, nowMillis: Long = System.currentTimeMillis()) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_FEED_INIT_AT_PREFIX + appWidgetId, nowMillis)
            .apply()
    }

    fun clearWidgetDayOffset(context: Context, appWidgetId: Int) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_DAY_OFFSET_PREFIX + appWidgetId)
            .remove(KEY_STACK_NONCE_PREFIX + appWidgetId)
            .remove(KEY_FEED_INIT_AT_PREFIX + appWidgetId)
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

    fun refreshAllWidgets(context: Context, resetLargeToToday: Boolean = false) {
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
            LargeScheduleWidgetProvider.updateWidgets(
                context = appContext,
                appWidgetManager = manager,
                appWidgetIds = largeIds,
                forceResetToToday = resetLargeToToday
            )
        }
    }

    fun lessonsForDayOffset(
        lessons: List<ScheduleLesson>,
        parityOffset: Int,
        dayOffset: Int,
        selectedSubgroup: String = "",
        nowMillis: Long = System.currentTimeMillis()
    ): List<ScheduleLesson> {
        val clamped = dayOffset.coerceIn(MIN_BUTTONS_DAY_OFFSET, MAX_BUTTONS_DAY_OFFSET)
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

        // 1. Currently ongoing lesson -> show "До конца: HH:MM"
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
                countdownText = "До конца: ${DateTimeUtils.formatCountdownHhMm(remaining)}",
                daysUntil = 0,
                isBreak = false
            )
        }

        // 2. Next upcoming lesson today -> show "До начала: HH:MM"
        val upcomingToday = todayLessons.firstOrNull { lesson ->
            DateTimeUtils.parseMinutesOfDay(lesson.startTime) > nowMinutes
        }
        if (upcomingToday != null) {
            val startMin = DateTimeUtils.parseMinutesOfDay(upcomingToday.startTime)
            val minutesUntil = (startMin - nowMinutes).coerceAtLeast(1)
            return WidgetNextLessonState(
                lesson = upcomingToday,
                isOngoing = false,
                isTomorrow = false,
                countdownText = "До начала: ${DateTimeUtils.formatCountdownHhMm(minutesUntil)}",
                daysUntil = 0,
                isBreak = false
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
                countdownText = "До начала: ${DateTimeUtils.formatCountdownHhMm(minutesUntil)}",
                daysUntil = dayOffset,
                isBreak = false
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
     * Returns true if [lesson] on the currently displayed [dayOffset] is the exact lesson
     * targeted by [nextState]'s live countdown pill. Past days (< 0) never show a live countdown.
     */
    fun matchesCountdownTarget(
        lesson: ScheduleLesson,
        nextState: WidgetNextLessonState?,
        dayOffset: Int
    ): Boolean {
        if (nextState == null) return false
        if (dayOffset < 0 || dayOffset != nextState.daysUntil) return false
        return matchesSameLesson(lesson, nextState.lesson)
    }

    /**
     * Returns true if [lesson] on [displayedDateMillis] is the exact active/next lesson targeted
     * by [nextState] relative to [todayStartMillis]. Used by the in-app timeline screen.
     */
    fun matchesCountdownTargetForDate(
        lesson: ScheduleLesson,
        nextState: WidgetNextLessonState?,
        displayedDateMillis: Long,
        todayStartMillis: Long
    ): Boolean {
        if (nextState == null) return false
        val targetDateMillis = DateTimeUtils.shiftDays(todayStartMillis, nextState.daysUntil)
        if (DateTimeUtils.startOfDayMillis(displayedDateMillis) != DateTimeUtils.startOfDayMillis(targetDateMillis)) {
            return false
        }
        return matchesSameLesson(lesson, nextState.lesson)
    }

    private fun matchesSameLesson(lesson: ScheduleLesson, target: ScheduleLesson): Boolean {
        if (lesson.id.isNotBlank() && target.id.isNotBlank()) {
            return lesson.id == target.id
        }
        return lesson.startTime == target.startTime &&
            lesson.endTime == target.endTime &&
            lesson.title == target.title &&
            lesson.specificDate == target.specificDate
    }

    @DrawableRes
    fun badgeDrawableFor(type: LessonType): Int = when (type) {
        LessonType.LECTURE -> R.drawable.widget_bg_badge_lecture
        LessonType.PRACTICE -> R.drawable.widget_bg_badge_practice
        LessonType.LAB -> R.drawable.widget_bg_badge_lab
        LessonType.SEMINAR, LessonType.EXAM, LessonType.OTHER -> R.drawable.widget_bg_badge_other
    }

    @ColorRes
    fun badgeTextColorResFor(type: LessonType): Int = when (type) {
        LessonType.LECTURE -> R.color.widget_on_badge_lecture
        LessonType.PRACTICE -> R.color.widget_on_badge_practice
        LessonType.LAB -> R.color.widget_on_badge_lab
        LessonType.SEMINAR, LessonType.EXAM, LessonType.OTHER -> R.color.widget_on_badge_other
    }
}
