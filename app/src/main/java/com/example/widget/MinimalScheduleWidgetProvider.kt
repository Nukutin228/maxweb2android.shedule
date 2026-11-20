package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R

/**
 * Minimalist Home-Screen Widget:
 * - Compact size (e.g. 2x1, width < 220dp & height < 115dp): hides the countdown timer and refresh
 *   button so the 4 essentials (type badge, time, subject title, building & auditorium) remain
 *   crisp and never clip.
 * - Expanded size (e.g. 3x1, 4x1, 4x2+): fits everything cleanly — type badge, countdown timer
 *   to start/end, refresh button, subject title, lesson time, and building & auditorium.
 * - Automatically excludes lessons belonging to another subgroup when a subgroup (п/г) is selected.
 */
class MinimalScheduleWidgetProvider : AppWidgetProvider() {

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

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(
                ComponentName(context, MinimalScheduleWidgetProvider::class.java)
            )
            updateWidgets(context, manager, ids)
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.example.widget.ACTION_MINIMAL_REFRESH"
        private const val COMPACT_WIDTH_THRESHOLD_DP = 220
        private const val TALL_HEIGHT_THRESHOLD_DP = 115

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
            val nextState = WidgetScheduleStore.resolveNextOrCurrentLesson(
                lessons = cache.lessons,
                parityOffset = cache.parityOffset,
                selectedSubgroup = cache.selectedSubgroup,
                nowMillis = nowMillis
            )

            val (widthDp, heightDp) = resolveWidgetSizeDp(options)
            val useCompactLayout = isCompactSize(widthDp, heightDp)

            val views = if (useCompactLayout) {
                buildCompactViews(context, appWidgetId, cache, nextState)
            } else {
                buildExpandedViews(context, appWidgetId, cache, nextState, heightDp)
            }

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        internal fun isCompactSize(widthDp: Int, heightDp: Int): Boolean {
            if (widthDp <= 0) return false
            return widthDp < COMPACT_WIDTH_THRESHOLD_DP && heightDp < TALL_HEIGHT_THRESHOLD_DP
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

        private fun buildLaunchPendingIntent(context: Context, appWidgetId: Int): PendingIntent {
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context,
                1000 + appWidgetId,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildCompactViews(
            context: Context,
            appWidgetId: Int,
            cache: WidgetScheduleCache,
            nextState: WidgetNextLessonState?
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_minimal_compact)
            views.setOnClickPendingIntent(R.id.widget_min_root, buildLaunchPendingIntent(context, appWidgetId))

            if (nextState != null) {
                val lesson = nextState.lesson
                val type = lesson.resolvedType()

                views.setViewVisibility(R.id.widget_min_type_badge, View.VISIBLE)
                views.setTextViewText(R.id.widget_min_type_badge, type.shortRu)
                views.setInt(
                    R.id.widget_min_type_badge,
                    "setBackgroundResource",
                    WidgetScheduleStore.badgeDrawableFor(type)
                )

                val timePrefix = if (nextState.isTomorrow) "Завтра " else ""
                views.setViewVisibility(R.id.widget_min_time, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_min_time,
                    "$timePrefix${lesson.startTime}–${lesson.endTime}"
                )

                views.setTextViewText(R.id.widget_min_title, lesson.title)

                views.setViewVisibility(R.id.widget_min_room, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_min_room,
                    WidgetScheduleStore.formatLocationForWidget(lesson)
                )
            } else {
                views.setViewVisibility(R.id.widget_min_type_badge, View.GONE)
                views.setViewVisibility(R.id.widget_min_time, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_min_time,
                    if (cache.lessons.isEmpty()) "MAX" else "Свободно"
                )
                views.setTextViewText(
                    R.id.widget_min_title,
                    if (cache.lessons.isEmpty()) "Загрузите расписание" else "Пар нет"
                )
                views.setViewVisibility(R.id.widget_min_room, View.GONE)
            }

            return views
        }

        private fun buildExpandedViews(
            context: Context,
            appWidgetId: Int,
            cache: WidgetScheduleCache,
            nextState: WidgetNextLessonState?,
            heightDp: Int
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_minimal_schedule)
            views.setOnClickPendingIntent(R.id.widget_min_root, buildLaunchPendingIntent(context, appWidgetId))

            val refreshIntent = Intent(context, MinimalScheduleWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                2000 + appWidgetId,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_min_refresh, refreshPending)
            views.setInt(R.id.widget_min_title, "setMaxLines", if (heightDp >= TALL_HEIGHT_THRESHOLD_DP) 2 else 1)

            if (nextState != null) {
                val lesson = nextState.lesson
                val type = lesson.resolvedType()

                views.setViewVisibility(R.id.widget_min_type_badge, View.VISIBLE)
                views.setTextViewText(R.id.widget_min_type_badge, type.shortRu)
                views.setInt(
                    R.id.widget_min_type_badge,
                    "setBackgroundResource",
                    WidgetScheduleStore.badgeDrawableFor(type)
                )

                views.setViewVisibility(R.id.widget_min_countdown, View.VISIBLE)
                views.setTextViewText(R.id.widget_min_countdown, nextState.countdownText)
                views.setInt(
                    R.id.widget_min_countdown,
                    "setBackgroundResource",
                    if (nextState.isOngoing) {
                        R.drawable.widget_bg_countdown_live
                    } else {
                        R.drawable.widget_bg_countdown_next
                    }
                )

                views.setTextViewText(R.id.widget_min_title, lesson.title)
                views.setViewVisibility(R.id.widget_min_meta_row, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_min_time,
                    "${lesson.startTime}–${lesson.endTime}"
                )
                views.setTextViewText(
                    R.id.widget_min_room,
                    WidgetScheduleStore.formatLocationForWidget(lesson)
                )
            } else {
                views.setViewVisibility(R.id.widget_min_type_badge, View.GONE)
                views.setViewVisibility(R.id.widget_min_countdown, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_min_countdown,
                    if (cache.lessons.isEmpty()) "Синхронизируйте MAX" else "Свободно"
                )
                views.setInt(
                    R.id.widget_min_countdown,
                    "setBackgroundResource",
                    R.drawable.widget_bg_pill
                )
                views.setTextViewText(
                    R.id.widget_min_title,
                    if (cache.lessons.isEmpty()) "Расписание ещё не загружено" else "Сегодня и завтра пар нет"
                )
                views.setViewVisibility(R.id.widget_min_meta_row, View.GONE)
            }

            return views
        }
    }
}
