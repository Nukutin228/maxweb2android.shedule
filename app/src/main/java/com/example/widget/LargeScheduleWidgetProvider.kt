package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.data.model.ScheduleLesson
import com.example.util.DateTimeUtils

/**
 * Large Home-Screen Widget:
 * - Compact single-capsule day switcher («Сегодня •◦» / «Завтра ◦•», tap capsule to toggle)
 *   without left/right arrows or redundant weekday/date lines.
 * - Live countdown timer badge («До конца ...» / «До начала ...») in the header.
 * - Automatically hides group, subgroup (п/г), and lesson count line when resized smaller.
 */
class LargeScheduleWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        updateWidgets(context, appWidgetManager, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        updateSingleWidget(context, appWidgetManager, appWidgetId, newOptions)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { id ->
            WidgetScheduleStore.clearWidgetDayOffset(context, id)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val manager = AppWidgetManager.getInstance(context) ?: return
        when (intent.action) {
            ACTION_SET_DAY -> {
                val widgetId = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID
                )
                val dayOffset = intent.getIntExtra(EXTRA_DAY_OFFSET, 0).coerceIn(0, 1)
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    WidgetScheduleStore.setSelectedDayOffset(context, widgetId, dayOffset)
                    val options = manager.getAppWidgetOptions(widgetId)
                    updateSingleWidget(context, manager, widgetId, options)
                }
            }
            ACTION_TOGGLE_DAY -> {
                val widgetId = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID
                )
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    val current = WidgetScheduleStore.getSelectedDayOffset(context, widgetId)
                    val next = if (current == 0) 1 else 0
                    WidgetScheduleStore.setSelectedDayOffset(context, widgetId, next)
                    val options = manager.getAppWidgetOptions(widgetId)
                    updateSingleWidget(context, manager, widgetId, options)
                }
            }
            ACTION_REFRESH -> {
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, LargeScheduleWidgetProvider::class.java)
                )
                updateWidgets(context, manager, ids)
            }
        }
    }

    companion object {
        const val ACTION_SET_DAY = "com.example.widget.ACTION_LARGE_SET_DAY"
        const val ACTION_TOGGLE_DAY = "com.example.widget.ACTION_LARGE_TOGGLE_DAY"
        const val ACTION_REFRESH = "com.example.widget.ACTION_LARGE_REFRESH"
        const val EXTRA_DAY_OFFSET = "extra_day_offset"

        private const val COMPACT_MIN_WIDTH_DP = 240
        private const val COMPACT_MIN_HEIGHT_DP = 200

        private data class RowIds(
            val container: Int,
            val start: Int,
            val end: Int,
            val title: Int,
            val room: Int,
            val type: Int
        )

        private val ROW_SLOTS = listOf(
            RowIds(R.id.widget_row_0, R.id.widget_row_0_start, R.id.widget_row_0_end, R.id.widget_row_0_title, R.id.widget_row_0_room, R.id.widget_row_0_type),
            RowIds(R.id.widget_row_1, R.id.widget_row_1_start, R.id.widget_row_1_end, R.id.widget_row_1_title, R.id.widget_row_1_room, R.id.widget_row_1_type),
            RowIds(R.id.widget_row_2, R.id.widget_row_2_start, R.id.widget_row_2_end, R.id.widget_row_2_title, R.id.widget_row_2_room, R.id.widget_row_2_type),
            RowIds(R.id.widget_row_3, R.id.widget_row_3_start, R.id.widget_row_3_end, R.id.widget_row_3_title, R.id.widget_row_3_room, R.id.widget_row_3_type),
            RowIds(R.id.widget_row_4, R.id.widget_row_4_start, R.id.widget_row_4_end, R.id.widget_row_4_title, R.id.widget_row_4_room, R.id.widget_row_4_type),
            RowIds(R.id.widget_row_5, R.id.widget_row_5_start, R.id.widget_row_5_end, R.id.widget_row_5_title, R.id.widget_row_5_room, R.id.widget_row_5_type)
        )

        fun updateWidgets(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray
        ) {
            appWidgetIds.forEach { appWidgetId ->
                val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
                updateSingleWidget(context, appWidgetManager, appWidgetId, options)
            }
        }

        private fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            options: Bundle?
        ) {
            val cache = WidgetScheduleStore.loadCache(context)
            val nowMillis = System.currentTimeMillis()
            val nowMinutes = DateTimeUtils.currentMinutesOfDay(nowMillis)

            val (widthDp, heightDp) = resolveWidgetSizeDp(options)
            val compactMetadataHidden = isCompactSize(widthDp, heightDp)

            val dayOffset = WidgetScheduleStore.getSelectedDayOffset(context, appWidgetId)
            val dayLessons = WidgetScheduleStore.lessonsForDayOffset(
                lessons = cache.lessons,
                parityOffset = cache.parityOffset,
                dayOffset = dayOffset,
                nowMillis = nowMillis
            )
            val nextState = WidgetScheduleStore.resolveNextOrCurrentLesson(
                lessons = cache.lessons,
                parityOffset = cache.parityOffset,
                selectedSubgroup = cache.selectedSubgroup,
                nowMillis = nowMillis
            )

            val views = RemoteViews(context.packageName, R.layout.widget_large_schedule)

            // Tap card rows / empty view / countdown to open main app
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val launchPending = PendingIntent.getActivity(
                context,
                3000 + appWidgetId,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_large_countdown, launchPending)
            views.setOnClickPendingIntent(R.id.widget_rows_container, launchPending)
            views.setOnClickPendingIntent(R.id.widget_large_empty, launchPending)

            // Unified Day Capsule: tap anywhere on the capsule to toggle Сегодня <-> Завтра
            val togglePending = buildToggleDayPendingIntent(context, appWidgetId, requestSalt = 6000)
            views.setOnClickPendingIntent(R.id.widget_large_day_capsule, togglePending)
            views.setTextViewText(
                R.id.widget_large_day_capsule,
                if (dayOffset == 0) "Сегодня •◦" else "Завтра ◦•"
            )
            views.setInt(
                R.id.widget_large_day_capsule,
                "setBackgroundResource",
                if (dayOffset == 0) R.drawable.widget_bg_pill_active else R.drawable.widget_bg_capsule_tomorrow
            )

            // Countdown timer badge in header
            if (nextState != null) {
                views.setViewVisibility(R.id.widget_large_countdown, View.VISIBLE)
                views.setTextViewText(R.id.widget_large_countdown, nextState.countdownText)
                views.setInt(
                    R.id.widget_large_countdown,
                    "setBackgroundResource",
                    if (nextState.isOngoing) {
                        R.drawable.widget_bg_countdown_live
                    } else {
                        R.drawable.widget_bg_countdown_next
                    }
                )
            } else {
                views.setViewVisibility(R.id.widget_large_countdown, View.GONE)
            }

            // Refresh button
            val refreshIntent = Intent(context, LargeScheduleWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                7000 + appWidgetId,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_large_refresh, refreshPending)

            // Hide Group + Subgroup + Lesson count automatically when resized smaller
            if (compactMetadataHidden) {
                views.setViewVisibility(R.id.widget_large_group_subtitle, View.GONE)
            } else {
                views.setViewVisibility(R.id.widget_large_group_subtitle, View.VISIBLE)
                val activeLessonsCount = dayLessons.count { !it.isOtherSubgroupFor(cache.selectedSubgroup) }
                val countLabel = formatLessonCountRu(activeLessonsCount)
                val subgroupLabel = ScheduleLesson
                    .normalizeSelectedSubgroup(cache.selectedSubgroup)
                    ?.let { "п/г $it" }
                val subtitle = buildString {
                    append(cache.groupName.ifBlank { "ВУЗ Таймлайн" })
                    if (subgroupLabel != null) append(" • $subgroupLabel")
                    append(" • $countLabel")
                }
                views.setTextViewText(R.id.widget_large_group_subtitle, subtitle)
            }

            val dayPrefix = if (dayOffset == 0) "Сегодня" else "Завтра"
            if (dayLessons.isEmpty()) {
                views.setViewVisibility(R.id.widget_large_empty, View.VISIBLE)
                views.setViewVisibility(R.id.widget_rows_container, View.GONE)
                views.setTextViewText(
                    R.id.widget_large_empty,
                    if (cache.lessons.isEmpty()) {
                        "Откройте приложение и синхронизируйте MAX"
                    } else {
                        "$dayPrefix занятий нет"
                    }
                )
            } else {
                views.setViewVisibility(R.id.widget_large_empty, View.GONE)
                views.setViewVisibility(R.id.widget_rows_container, View.VISIBLE)

                ROW_SLOTS.forEachIndexed { idx, slot ->
                    val lesson = dayLessons.getOrNull(idx)
                    if (lesson == null) {
                        views.setViewVisibility(slot.container, View.GONE)
                    } else {
                        views.setViewVisibility(slot.container, View.VISIBLE)
                        val isOtherSubgroup = lesson.isOtherSubgroupFor(cache.selectedSubgroup)
                        val startMin = DateTimeUtils.parseMinutesOfDay(lesson.startTime)
                        val endMin = DateTimeUtils.parseMinutesOfDay(lesson.endTime)
                        val isOngoing = !isOtherSubgroup && dayOffset == 0 && nowMinutes in startMin until endMin

                        views.setInt(
                            slot.container,
                            "setBackgroundResource",
                            when {
                                isOtherSubgroup -> R.drawable.widget_bg_row_dimmed
                                isOngoing -> R.drawable.widget_bg_row_active
                                else -> R.drawable.widget_bg_row
                            }
                        )
                        views.setTextViewText(slot.start, lesson.startTime)
                        views.setTextViewText(slot.end, lesson.endTime)
                        views.setTextViewText(slot.title, lesson.title)
                        views.setTextViewText(
                            slot.room,
                            WidgetScheduleStore.formatLocationForWidget(lesson)
                        )

                        views.setTextColor(
                            slot.start,
                            Color.parseColor(if (isOtherSubgroup) "#64748B" else "#F8FAFC")
                        )
                        views.setTextColor(
                            slot.end,
                            Color.parseColor(if (isOtherSubgroup) "#475569" else "#94A3B8")
                        )
                        views.setTextColor(
                            slot.title,
                            Color.parseColor(if (isOtherSubgroup) "#64748B" else "#F8FAFC")
                        )
                        views.setTextColor(
                            slot.room,
                            Color.parseColor(if (isOtherSubgroup) "#475569" else "#93C5FD")
                        )

                        val type = lesson.resolvedType()
                        views.setTextViewText(slot.type, type.shortRu)
                        views.setInt(
                            slot.type,
                            "setBackgroundResource",
                            if (isOtherSubgroup) R.drawable.widget_bg_pill else WidgetScheduleStore.badgeDrawableFor(type)
                        )
                        views.setTextColor(
                            slot.type,
                            Color.parseColor(if (isOtherSubgroup) "#94A3B8" else "#FFFFFF")
                        )
                    }
                }

                val overflow = dayLessons.size - ROW_SLOTS.size
                if (overflow > 0) {
                    views.setViewVisibility(R.id.widget_large_more, View.VISIBLE)
                    views.setTextViewText(
                        R.id.widget_large_more,
                        "+ ещё ${formatLessonCountRu(overflow)}"
                    )
                } else {
                    views.setViewVisibility(R.id.widget_large_more, View.GONE)
                }
            }

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        internal fun isCompactSize(widthDp: Int, heightDp: Int): Boolean {
            if (widthDp <= 0 && heightDp <= 0) return false
            val narrow = widthDp in 1 until COMPACT_MIN_WIDTH_DP
            val short = heightDp in 1 until COMPACT_MIN_HEIGHT_DP
            return narrow || short
        }

        private fun resolveWidgetSizeDp(options: Bundle?): Pair<Int, Int> {
            if (options == null) return 0 to 0
            var minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            var minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            if (minWidth <= 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                @Suppress("DEPRECATION")
                val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                val first = sizes?.firstOrNull()
                if (first != null) {
                    minWidth = first.width.toInt()
                    minHeight = first.height.toInt()
                }
            }
            return minWidth to minHeight
        }

        private fun buildToggleDayPendingIntent(
            context: Context,
            appWidgetId: Int,
            requestSalt: Int
        ): PendingIntent {
            val intent = Intent(context, LargeScheduleWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_DAY
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            return PendingIntent.getBroadcast(
                context,
                requestSalt + appWidgetId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun formatLessonCountRu(count: Int): String {
            val mod100 = count % 100
            val mod10 = count % 10
            val noun = when {
                mod100 in 11..14 -> "пар"
                mod10 == 1 -> "пара"
                mod10 in 2..4 -> "пары"
                else -> "пар"
            }
            return "$count $noun"
        }
    }
}
