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
import com.example.data.model.WidgetThemeStyle
import com.example.util.DateTimeUtils

/**
 * Minimalist Home-Screen Widget:
 * - Matching timeline design: left accent dot + vertical rail, stretched center title with adaptive
 *   font scaling and smooth horizontal marquee (TV ticker), inline countdown (`00:00:00` or
 *   `Перерыв 00:00`), location pin + building/auditorium, and FULL lesson type label («Практика»,
 *   «Лекция», «Лабораторная», custom types).
 * - Supports Material You and pure colorless Liquid Glass styles.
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
            val style = WidgetScheduleStore.getWidgetStyle(context)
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
                buildCompactViews(context, appWidgetId, cache, nextState, style, widthDp, heightDp)
            } else {
                buildExpandedViews(context, appWidgetId, cache, nextState, style, widthDp, heightDp)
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

        private fun applyCardStyle(
            views: RemoteViews,
            style: WidgetThemeStyle,
            widthDp: Int,
            heightDp: Int,
            defaultWidthDp: Int,
            defaultHeightDp: Int
        ) {
            when (style) {
                WidgetThemeStyle.MATERIAL_YOU -> {
                    views.setViewVisibility(R.id.widget_glass_backdrop, View.GONE)
                    views.setViewVisibility(R.id.widget_glass_shimmer_flipper, View.GONE)
                    views.setInt(R.id.widget_min_content, "setBackgroundResource", R.drawable.widget_bg_card)
                }
                WidgetThemeStyle.LIQUID_GLASS -> {
                    val bmpW = if (widthDp > 0) widthDp else defaultWidthDp
                    val bmpH = if (heightDp > 0) heightDp else defaultHeightDp
                    val bitmap = WidgetGlassRenderer.createBackdropBitmap(bmpW, bmpH, cornerRadiusDp = 20f)
                    views.setImageViewBitmap(R.id.widget_glass_backdrop, bitmap)
                    views.setViewVisibility(R.id.widget_glass_backdrop, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_glass_shimmer_flipper, View.VISIBLE)
                    views.setInt(R.id.widget_min_content, "setBackgroundResource", android.R.color.transparent)
                }
            }
        }

        private fun applyTimelineRail(
            views: RemoteViews,
            isGlass: Boolean,
            isOngoing: Boolean
        ) {
            val dotRes = when {
                isGlass -> R.drawable.widget_glass_timeline_dot
                isOngoing -> R.drawable.widget_timeline_dot_live
                else -> R.drawable.widget_timeline_dot
            }
            val lineRes = when {
                isGlass -> R.drawable.widget_glass_timeline_line
                isOngoing -> R.drawable.widget_timeline_line_live
                else -> R.drawable.widget_timeline_line
            }
            views.setImageViewResource(R.id.widget_min_dot, dotRes)
            views.setImageViewResource(R.id.widget_min_line, lineRes)
        }

        private fun bindAdaptiveTitle(
            views: RemoteViews,
            title: String,
            titleSp: Float,
            primaryColor: Int,
            allowTwoLines: Boolean,
            contentWidthDp: Int
        ) {
            val approxCharsPerLine = (contentWidthDp / (titleSp * 0.56f)).toInt().coerceAtLeast(10)
            val useMarquee = !allowTwoLines || title.length > approxCharsPerLine * 2
            if (useMarquee) {
                views.setViewVisibility(R.id.widget_min_title, View.GONE)
                views.setViewVisibility(R.id.widget_min_title_marquee, View.VISIBLE)
                views.setTextViewText(R.id.widget_min_title_marquee, title)
                views.setTextColor(R.id.widget_min_title_marquee, primaryColor)
                views.setTextViewTextSize(R.id.widget_min_title_marquee, TypedValue.COMPLEX_UNIT_SP, titleSp)
                views.setBoolean(R.id.widget_min_title_marquee, "setSelected", true)
            } else {
                views.setViewVisibility(R.id.widget_min_title_marquee, View.GONE)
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
            style: WidgetThemeStyle,
            widthDp: Int,
            heightDp: Int
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_minimal_compact)
            views.setOnClickPendingIntent(R.id.widget_min_root, buildLaunchPendingIntent(context, appWidgetId))
            applyCardStyle(views, style, widthDp, heightDp, defaultWidthDp = 180, defaultHeightDp = 88)

            val isGlass = style == WidgetThemeStyle.LIQUID_GLASS
            val primaryColor = ContextCompat.getColor(
                context,
                if (isGlass) R.color.widget_glass_text_primary else R.color.widget_text_primary
            )
            val secondaryColor = ContextCompat.getColor(
                context,
                if (isGlass) R.color.widget_glass_text_secondary else R.color.widget_text_secondary
            )
            val accentColor = ContextCompat.getColor(
                context,
                if (isGlass) R.color.widget_glass_text_accent else R.color.widget_text_accent
            )

            applyTimelineRail(views, isGlass = isGlass, isOngoing = nextState?.isOngoing == true)
            views.setTextColor(R.id.widget_min_time, accentColor)
            views.setTextColor(R.id.widget_min_room, secondaryColor)

            val effW = if (widthDp > 0) widthDp else 170
            val contentWidthDp = (effW - 36).coerceAtLeast(100)

            if (nextState != null) {
                val lesson = nextState.lesson
                val type = lesson.resolvedType()

                val timePrefix = when {
                    nextState.isTomorrow -> "Завтра "
                    nextState.daysUntil > 1 -> "${DateTimeUtils.shortDayName(lesson.dayOfWeek.toInt())} "
                    else -> ""
                }
                views.setTextViewText(
                    R.id.widget_min_time,
                    "$timePrefix${lesson.startTime} — ${lesson.endTime}"
                )

                bindAdaptiveTitle(
                    views = views,
                    title = lesson.title,
                    titleSp = if (heightDp >= 86) 13.5f else 12.5f,
                    primaryColor = primaryColor,
                    allowTwoLines = false,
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
                    WidgetScheduleStore.badgeDrawableFor(type, style)
                )
                views.setTextColor(
                    R.id.widget_min_type_badge,
                    ContextCompat.getColor(context, WidgetScheduleStore.badgeTextColorResFor(type, style))
                )
            } else {
                views.setTextViewText(
                    R.id.widget_min_time,
                    if (cache.lessons.isEmpty()) "MAX" else "Свободно"
                )
                bindAdaptiveTitle(
                    views = views,
                    title = if (cache.lessons.isEmpty()) "Загрузите расписание" else "Пар нет",
                    titleSp = 13f,
                    primaryColor = primaryColor,
                    allowTwoLines = false,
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
            style: WidgetThemeStyle,
            widthDp: Int,
            heightDp: Int
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_minimal_schedule)
            views.setOnClickPendingIntent(R.id.widget_min_root, buildLaunchPendingIntent(context, appWidgetId))
            applyCardStyle(views, style, widthDp, heightDp, defaultWidthDp = 320, defaultHeightDp = 104)

            val isGlass = style == WidgetThemeStyle.LIQUID_GLASS
            val primaryColor = ContextCompat.getColor(
                context,
                if (isGlass) R.color.widget_glass_text_primary else R.color.widget_text_primary
            )
            val secondaryColor = ContextCompat.getColor(
                context,
                if (isGlass) R.color.widget_glass_text_secondary else R.color.widget_text_secondary
            )
            val accentColor = ContextCompat.getColor(
                context,
                if (isGlass) R.color.widget_glass_text_accent else R.color.widget_text_accent
            )

            applyTimelineRail(views, isGlass = isGlass, isOngoing = nextState?.isOngoing == true)
            views.setTextColor(R.id.widget_min_time, accentColor)
            views.setTextColor(R.id.widget_min_room, secondaryColor)
            views.setInt(R.id.widget_min_pin, "setColorFilter", secondaryColor)
            views.setInt(
                R.id.widget_min_refresh,
                "setBackgroundResource",
                if (isGlass) R.drawable.widget_glass_bg_pill else R.drawable.widget_bg_pill
            )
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
            val effH = if (heightDp > 0) heightDp else 104
            val allowTwoLines = effH >= TALL_HEIGHT_THRESHOLD_DP
            val titleSp = when {
                effH >= 140 -> 18f
                effH >= TALL_HEIGHT_THRESHOLD_DP -> 16.5f
                effH >= 84 -> 14.5f
                else -> 13.2f
            }
            val timeSp = if (effH >= TALL_HEIGHT_THRESHOLD_DP) 13.5f else 12.2f
            val roomSp = if (effH >= TALL_HEIGHT_THRESHOLD_DP) 12f else 11f
            val badgeSp = if (effH >= TALL_HEIGHT_THRESHOLD_DP) 10.5f else 9.8f
            val contentWidthDp = (effW - 44).coerceAtLeast(140)

            views.setTextViewTextSize(R.id.widget_min_time, TypedValue.COMPLEX_UNIT_SP, timeSp)
            views.setTextViewTextSize(R.id.widget_min_room, TypedValue.COMPLEX_UNIT_SP, roomSp)
            views.setTextViewTextSize(R.id.widget_min_type_badge, TypedValue.COMPLEX_UNIT_SP, badgeSp)

            if (nextState != null) {
                val lesson = nextState.lesson
                val type = lesson.resolvedType()

                val timePrefix = when {
                    nextState.isTomorrow -> "Завтра • "
                    nextState.daysUntil > 1 -> "${DateTimeUtils.shortDayName(lesson.dayOfWeek.toInt())} • "
                    else -> ""
                }
                views.setTextViewText(
                    R.id.widget_min_time,
                    "$timePrefix${lesson.startTime} — ${lesson.endTime}"
                )

                views.setViewVisibility(R.id.widget_min_countdown, View.VISIBLE)
                views.setTextViewText(R.id.widget_min_countdown, nextState.countdownText)
                val countdownBg = when {
                    isGlass && nextState.isOngoing -> R.drawable.widget_glass_bg_countdown_live
                    isGlass -> R.drawable.widget_glass_bg_countdown_next
                    nextState.isOngoing -> R.drawable.widget_bg_countdown_inline_live
                    else -> R.drawable.widget_bg_pill_active
                }
                val countdownFg = when {
                    isGlass && nextState.isOngoing -> R.color.widget_glass_on_countdown_live
                    isGlass -> R.color.widget_glass_on_countdown_next
                    nextState.isOngoing -> R.color.widget_on_badge_practice
                    else -> R.color.widget_on_pill_active
                }
                views.setInt(R.id.widget_min_countdown, "setBackgroundResource", countdownBg)
                views.setTextColor(R.id.widget_min_countdown, ContextCompat.getColor(context, countdownFg))

                bindAdaptiveTitle(
                    views = views,
                    title = lesson.title,
                    titleSp = titleSp,
                    primaryColor = primaryColor,
                    allowTwoLines = allowTwoLines,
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
                    WidgetScheduleStore.badgeDrawableFor(type, style)
                )
                views.setTextColor(
                    R.id.widget_min_type_badge,
                    ContextCompat.getColor(context, WidgetScheduleStore.badgeTextColorResFor(type, style))
                )
            } else {
                views.setTextViewText(
                    R.id.widget_min_time,
                    if (cache.lessons.isEmpty()) "ВУЗ Таймлайн" else "Свободно"
                )
                views.setViewVisibility(R.id.widget_min_countdown, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_min_countdown,
                    if (cache.lessons.isEmpty()) "MAX" else "00:00:00"
                )
                views.setInt(
                    R.id.widget_min_countdown,
                    "setBackgroundResource",
                    if (isGlass) R.drawable.widget_glass_bg_pill else R.drawable.widget_bg_pill
                )
                views.setTextColor(
                    R.id.widget_min_countdown,
                    ContextCompat.getColor(
                        context,
                        if (isGlass) R.color.widget_glass_on_pill else R.color.widget_on_pill
                    )
                )
                bindAdaptiveTitle(
                    views = views,
                    title = if (cache.lessons.isEmpty()) "Расписание ещё не загружено" else "В ближайшие дни пар нет",
                    titleSp = 14f,
                    primaryColor = primaryColor,
                    allowTwoLines = allowTwoLines,
                    contentWidthDp = contentWidthDp
                )
                views.setViewVisibility(R.id.widget_min_meta_row, View.GONE)
            }

            return views
        }
    }
}
