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
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.util.DateTimeUtils

/**
 * Minimalist Home-Screen Widget (Material You):
 * - Bold Hero Status Card: «ДО КОНЦА: HH:MM» / «ДО НАЧАЛА: HH:MM» + duplicated discipline title
 *   (with true continuous horizontal marquee when overflowing) + auditorium + full lesson type pill.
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
            val (widthDp, heightDp) = resolveWidgetSizeDp(options)
            val views = buildRemoteViews(
                context = context,
                appWidgetId = appWidgetId,
                cache = cache,
                widthDp = widthDp,
                heightDp = heightDp,
                nowMillis = System.currentTimeMillis()
            )
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        internal fun buildRemoteViews(
            context: Context,
            appWidgetId: Int,
            cache: WidgetScheduleCache,
            widthDp: Int,
            heightDp: Int,
            nowMillis: Long = System.currentTimeMillis()
        ): RemoteViews {
            val nextState = WidgetScheduleStore.resolveNextOrCurrentLesson(
                lessons = cache.lessons,
                parityOffset = cache.parityOffset,
                selectedSubgroup = cache.selectedSubgroup,
                nowMillis = nowMillis
            )
            return if (isCompactSize(widthDp, heightDp)) {
                buildCompactViews(context, appWidgetId, cache, nextState, widthDp, heightDp)
            } else {
                buildExpandedViews(context, appWidgetId, cache, nextState, widthDp, heightDp, nowMillis)
            }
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

        private fun bindContinuousMarqueeTitle(
            context: Context,
            views: RemoteViews,
            title: String,
            titleSp: Float,
            primaryColor: Int,
            contentWidthDp: Int
        ) {
            val measuredWidthDp = LargeScheduleWidgetProvider.measureTextWidthDp(
                context = context,
                text = title,
                textSizeSp = titleSp,
                bold = true
            )
            val useMarquee = measuredWidthDp > contentWidthDp.toFloat()

            if (useMarquee) {
                views.setViewVisibility(R.id.widget_min_title, View.GONE)
                views.setViewVisibility(R.id.widget_min_title_ticker, View.VISIBLE)
                views.setTextViewText(R.id.widget_min_title_part1, title)
                views.setTextViewText(R.id.widget_min_title_part2, title)
                views.setTextColor(R.id.widget_min_title_part1, primaryColor)
                views.setTextColor(R.id.widget_min_title_part2, primaryColor)
                views.setTextViewTextSize(R.id.widget_min_title_part1, TypedValue.COMPLEX_UNIT_SP, titleSp)
                views.setTextViewTextSize(R.id.widget_min_title_part2, TypedValue.COMPLEX_UNIT_SP, titleSp)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    views.setViewLayoutWidth(R.id.widget_min_title_part1, measuredWidthDp, TypedValue.COMPLEX_UNIT_DIP)
                    views.setViewLayoutWidth(R.id.widget_min_title_part2, measuredWidthDp, TypedValue.COMPLEX_UNIT_DIP)
                }
            } else {
                views.setViewVisibility(R.id.widget_min_title_ticker, View.GONE)
                views.setViewVisibility(R.id.widget_min_title, View.VISIBLE)
                views.setTextViewText(R.id.widget_min_title, title)
                views.setTextColor(R.id.widget_min_title, primaryColor)
                views.setTextViewTextSize(R.id.widget_min_title, TypedValue.COMPLEX_UNIT_SP, titleSp)
            }
        }

        private fun buildCompactViews(
            context: Context,
            appWidgetId: Int,
            cache: WidgetScheduleCache,
            nextState: WidgetNextLessonState?,
            widthDp: Int,
            heightDp: Int
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_minimal_compact)
            views.setOnClickPendingIntent(R.id.widget_min_root, buildLaunchPendingIntent(context, appWidgetId))

            val primaryColor = ContextCompat.getColor(context, R.color.widget_text_primary)
            val secondaryColor = ContextCompat.getColor(context, R.color.widget_text_secondary)
            val accentColor = ContextCompat.getColor(context, R.color.widget_text_accent)

            views.setTextColor(R.id.widget_min_room, secondaryColor)
            val effW = if (widthDp > 0) widthDp else 170
            val contentWidthDp = (effW - 22).coerceAtLeast(100)
            val titleSp = if (heightDp >= 86) 13f else 12f

            if (nextState != null) {
                val lesson = nextState.lesson
                val type = lesson.resolvedType()

                views.setTextViewText(
                    R.id.widget_min_countdown,
                    nextState.countdownText.uppercase()
                )
                views.setTextColor(
                    R.id.widget_min_countdown,
                    if (nextState.isOngoing) accentColor else primaryColor
                )

                bindContinuousMarqueeTitle(
                    context = context,
                    views = views,
                    title = lesson.title,
                    titleSp = titleSp,
                    primaryColor = primaryColor,
                    contentWidthDp = contentWidthDp
                )

                views.setViewVisibility(R.id.widget_min_meta_row, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_min_room,
                    WidgetScheduleStore.formatLocationForWidget(lesson)
                )
                views.setViewVisibility(R.id.widget_min_type_badge, View.VISIBLE)
                views.setTextViewText(R.id.widget_min_type_badge, lesson.resolvedTypeLabel())
                views.setInt(
                    R.id.widget_min_type_badge,
                    "setBackgroundResource",
                    WidgetScheduleStore.badgeDrawableFor(type)
                )
                views.setTextColor(
                    R.id.widget_min_type_badge,
                    ContextCompat.getColor(context, WidgetScheduleStore.badgeTextColorResFor(type))
                )
            } else {
                views.setTextViewText(
                    R.id.widget_min_countdown,
                    if (cache.lessons.isEmpty()) "MAX" else "ЗАНЯТИЙ НЕТ"
                )
                views.setTextColor(R.id.widget_min_countdown, primaryColor)
                bindContinuousMarqueeTitle(
                    context = context,
                    views = views,
                    title = if (cache.lessons.isEmpty()) "Загрузите расписание" else "Свободно",
                    titleSp = titleSp,
                    primaryColor = secondaryColor,
                    contentWidthDp = contentWidthDp
                )
                views.setViewVisibility(R.id.widget_min_meta_row, View.GONE)
            }

            return views
        }

        private fun buildExpandedViews(
            context: Context,
            appWidgetId: Int,
            cache: WidgetScheduleCache,
            nextState: WidgetNextLessonState?,
            widthDp: Int,
            heightDp: Int,
            nowMillis: Long
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_minimal_schedule)
            views.setOnClickPendingIntent(R.id.widget_min_root, buildLaunchPendingIntent(context, appWidgetId))

            val primaryColor = ContextCompat.getColor(context, R.color.widget_text_primary)
            val secondaryColor = ContextCompat.getColor(context, R.color.widget_text_secondary)
            val mutedColor = ContextCompat.getColor(context, R.color.widget_text_muted)
            val accentColor = ContextCompat.getColor(context, R.color.widget_text_accent)
            val activeHeadlineColor = ContextCompat.getColor(context, R.color.widget_on_countdown_live)

            views.setTextColor(R.id.widget_min_time, accentColor)
            views.setTextColor(R.id.widget_min_clock, mutedColor)
            views.setTextViewText(R.id.widget_min_clock, DateTimeUtils.formatCurrentClock(nowMillis))
            views.setTextColor(R.id.widget_min_room, secondaryColor)
            views.setInt(R.id.widget_min_pin, "setColorFilter", secondaryColor)
            views.setInt(R.id.widget_min_refresh, "setColorFilter", accentColor)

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

            val effW = if (widthDp > 0) widthDp else 310
            val effH = if (heightDp > 0) heightDp else 108
            val headlineSp = when {
                effH >= 140 -> 21f
                effH >= TALL_HEIGHT_THRESHOLD_DP -> 19f
                effH >= 88 -> 17f
                else -> 15.5f
            }
            val titleSp = when {
                effH >= 140 -> 14.5f
                effH >= TALL_HEIGHT_THRESHOLD_DP -> 13.8f
                else -> 13f
            }
            val timeSp = if (effW < 280) 11.2f else 12f
            val roomSp = if (effH >= TALL_HEIGHT_THRESHOLD_DP) 11.5f else 10.8f
            val badgeSp = if (effH >= TALL_HEIGHT_THRESHOLD_DP) 10.2f else 9.5f
            val contentWidthDp = (effW - 48).coerceAtLeast(130)

            views.setTextViewTextSize(R.id.widget_min_time, TypedValue.COMPLEX_UNIT_SP, timeSp)
            views.setTextViewTextSize(R.id.widget_min_countdown, TypedValue.COMPLEX_UNIT_SP, headlineSp)
            views.setTextViewTextSize(R.id.widget_min_room, TypedValue.COMPLEX_UNIT_SP, roomSp)
            views.setTextViewTextSize(R.id.widget_min_type_badge, TypedValue.COMPLEX_UNIT_SP, badgeSp)

            if (nextState != null) {
                val lesson = nextState.lesson
                val type = lesson.resolvedType()

                views.setInt(
                    R.id.widget_min_hero_box,
                    "setBackgroundResource",
                    if (nextState.isOngoing) R.drawable.widget_bg_hero_active else R.drawable.widget_bg_hero
                )

                val timePrefix = when {
                    nextState.isTomorrow -> "Завтра • "
                    nextState.daysUntil > 1 -> "${DateTimeUtils.shortDayName(lesson.dayOfWeek.toInt())} • "
                    else -> ""
                }
                views.setTextViewText(
                    R.id.widget_min_time,
                    "$timePrefix${lesson.startTime} — ${lesson.endTime}"
                )

                views.setTextViewText(R.id.widget_min_countdown, nextState.countdownText.uppercase())
                views.setTextColor(
                    R.id.widget_min_countdown,
                    if (nextState.isOngoing) activeHeadlineColor else primaryColor
                )

                bindContinuousMarqueeTitle(
                    context = context,
                    views = views,
                    title = lesson.title,
                    titleSp = titleSp,
                    primaryColor = if (nextState.isOngoing) activeHeadlineColor else primaryColor,
                    contentWidthDp = contentWidthDp
                )

                views.setViewVisibility(R.id.widget_min_meta_row, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_min_room,
                    WidgetScheduleStore.formatLocationForWidget(lesson)
                )
                views.setViewVisibility(R.id.widget_min_type_badge, View.VISIBLE)
                views.setTextViewText(R.id.widget_min_type_badge, lesson.resolvedTypeLabel())
                views.setInt(
                    R.id.widget_min_type_badge,
                    "setBackgroundResource",
                    WidgetScheduleStore.badgeDrawableFor(type)
                )
                views.setTextColor(
                    R.id.widget_min_type_badge,
                    ContextCompat.getColor(context, WidgetScheduleStore.badgeTextColorResFor(type))
                )
            } else {
                views.setInt(
                    R.id.widget_min_hero_box,
                    "setBackgroundResource",
                    R.drawable.widget_bg_hero
                )
                views.setTextViewText(
                    R.id.widget_min_time,
                    if (cache.lessons.isEmpty()) "ВУЗ Таймлайн" else "Расписание"
                )
                views.setTextViewText(
                    R.id.widget_min_countdown,
                    if (cache.lessons.isEmpty()) "НЕТ ДАННЫХ" else "ЗАНЯТИЙ НЕТ"
                )
                views.setTextColor(R.id.widget_min_countdown, primaryColor)
                bindContinuousMarqueeTitle(
                    context = context,
                    views = views,
                    title = if (cache.lessons.isEmpty()) "Расписание ещё не загружено" else "В ближайшие дни пар нет",
                    titleSp = 13f,
                    primaryColor = secondaryColor,
                    contentWidthDp = contentWidthDp
                )
                views.setViewVisibility(R.id.widget_min_meta_row, View.GONE)
            }

            return views
        }
    }
}
