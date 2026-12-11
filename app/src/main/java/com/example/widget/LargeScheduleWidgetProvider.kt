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
import com.example.data.model.ScheduleLesson
import com.example.data.model.WidgetThemeStyle
import com.example.util.DateTimeUtils

/**
 * Large Home-Screen Widget:
 * - Header: calendar icon + 2-line date, segmented «Сегодня | Завтра ›» capsule, refresh orb.
 * - Vertical timeline rail (dot + accent line) with lessons stretched evenly (weight=1) so no
 *   blank vertical space remains regardless of lesson count or widget size.
 * - Inline countdown pill (`00:00:00` DD:HH:MM or `Перерыв 00:00` HH:MM) attached directly to the
 *   currently ongoing or next upcoming lesson and transitioning automatically from lesson to lesson.
 * - Adaptive font scaling + continuous horizontal marquee (TV-ticker style) when space is tight.
 * - Full lesson type labels («Практика», «Лекция», «Лабораторная», custom types like «Зачёт»).
 * - Supports Material You and colorless Liquid Glass styles.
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

    internal data class AdaptiveRowMetrics(
        val timeSp: Float,
        val titleSp: Float,
        val roomSp: Float,
        val badgeSp: Float,
        val countdownSp: Float,
        val allowTwoLineTitle: Boolean,
        val showFooter: Boolean,
        val contentWidthDp: Int
    ) {
        fun shouldUseMarquee(title: String): Boolean {
            if (!allowTwoLineTitle) return true
            val approxCharsPerLine = (contentWidthDp / (titleSp * 0.56f)).toInt().coerceAtLeast(12)
            return title.length > approxCharsPerLine * 2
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
            val dot: Int,
            val line: Int,
            val time: Int,
            val countdown: Int,
            val titleWrap: Int,
            val titleMarquee: Int,
            val pin: Int,
            val room: Int,
            val type: Int
        )

        private val ROW_SLOTS = listOf(
            RowIds(
                R.id.widget_row_0, R.id.widget_row_0_dot, R.id.widget_row_0_line,
                R.id.widget_row_0_time, R.id.widget_row_0_countdown,
                R.id.widget_row_0_title, R.id.widget_row_0_title_marquee,
                R.id.widget_row_0_pin, R.id.widget_row_0_room, R.id.widget_row_0_type
            ),
            RowIds(
                R.id.widget_row_1, R.id.widget_row_1_dot, R.id.widget_row_1_line,
                R.id.widget_row_1_time, R.id.widget_row_1_countdown,
                R.id.widget_row_1_title, R.id.widget_row_1_title_marquee,
                R.id.widget_row_1_pin, R.id.widget_row_1_room, R.id.widget_row_1_type
            ),
            RowIds(
                R.id.widget_row_2, R.id.widget_row_2_dot, R.id.widget_row_2_line,
                R.id.widget_row_2_time, R.id.widget_row_2_countdown,
                R.id.widget_row_2_title, R.id.widget_row_2_title_marquee,
                R.id.widget_row_2_pin, R.id.widget_row_2_room, R.id.widget_row_2_type
            ),
            RowIds(
                R.id.widget_row_3, R.id.widget_row_3_dot, R.id.widget_row_3_line,
                R.id.widget_row_3_time, R.id.widget_row_3_countdown,
                R.id.widget_row_3_title, R.id.widget_row_3_title_marquee,
                R.id.widget_row_3_pin, R.id.widget_row_3_room, R.id.widget_row_3_type
            ),
            RowIds(
                R.id.widget_row_4, R.id.widget_row_4_dot, R.id.widget_row_4_line,
                R.id.widget_row_4_time, R.id.widget_row_4_countdown,
                R.id.widget_row_4_title, R.id.widget_row_4_title_marquee,
                R.id.widget_row_4_pin, R.id.widget_row_4_room, R.id.widget_row_4_type
            ),
            RowIds(
                R.id.widget_row_5, R.id.widget_row_5_dot, R.id.widget_row_5_line,
                R.id.widget_row_5_time, R.id.widget_row_5_countdown,
                R.id.widget_row_5_title, R.id.widget_row_5_title_marquee,
                R.id.widget_row_5_pin, R.id.widget_row_5_room, R.id.widget_row_5_type
            )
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
            val style = WidgetScheduleStore.getWidgetStyle(context)
            val isGlass = style == WidgetThemeStyle.LIQUID_GLASS
            val nowMillis = System.currentTimeMillis()
            val nowMinutes = DateTimeUtils.currentMinutesOfDay(nowMillis)

            val (widthDp, heightDp) = resolveWidgetSizeDp(options)
            val dayOffset = WidgetScheduleStore.getSelectedDayOffset(context, appWidgetId)
            val targetDateMillis = DateTimeUtils.shiftDays(
                DateTimeUtils.startOfDayMillis(nowMillis),
                dayOffset
            )
            val targetIsoDow = DateTimeUtils.isoDayOfWeek(targetDateMillis)

            val dayLessons = WidgetScheduleStore.lessonsForDayOffset(
                lessons = cache.lessons,
                parityOffset = cache.parityOffset,
                dayOffset = dayOffset,
                selectedSubgroup = cache.selectedSubgroup,
                nowMillis = nowMillis
            )
            val nextState = WidgetScheduleStore.resolveNextOrCurrentLesson(
                lessons = cache.lessons,
                parityOffset = cache.parityOffset,
                selectedSubgroup = cache.selectedSubgroup,
                nowMillis = nowMillis
            )

            val visibleCount = dayLessons.size.coerceAtMost(ROW_SLOTS.size)
            val metrics = computeRowMetrics(widthDp, heightDp, visibleCount)

            val views = RemoteViews(context.packageName, R.layout.widget_large_schedule)

            // Card background: Material You vs pure colorless Liquid Glass with flowing shimmer
            when (style) {
                WidgetThemeStyle.MATERIAL_YOU -> {
                    views.setViewVisibility(R.id.widget_glass_backdrop, View.GONE)
                    views.setViewVisibility(R.id.widget_glass_shimmer_flipper, View.GONE)
                    views.setInt(R.id.widget_large_content, "setBackgroundResource", R.drawable.widget_bg_card)
                }
                WidgetThemeStyle.LIQUID_GLASS -> {
                    val bmpW = if (widthDp > 0) widthDp else 320
                    val bmpH = if (heightDp > 0) heightDp else 280
                    val bitmap = WidgetGlassRenderer.createBackdropBitmap(bmpW, bmpH, cornerRadiusDp = 20f)
                    views.setImageViewBitmap(R.id.widget_glass_backdrop, bitmap)
                    views.setViewVisibility(R.id.widget_glass_backdrop, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_glass_shimmer_flipper, View.VISIBLE)
                    views.setInt(R.id.widget_large_content, "setBackgroundResource", android.R.color.transparent)
                }
            }

            val primaryColor = ContextCompat.getColor(
                context,
                if (isGlass) R.color.widget_glass_text_primary else R.color.widget_text_primary
            )
            val secondaryColor = ContextCompat.getColor(
                context,
                if (isGlass) R.color.widget_glass_text_secondary else R.color.widget_text_secondary
            )
            val mutedColor = ContextCompat.getColor(
                context,
                if (isGlass) R.color.widget_glass_text_muted else R.color.widget_text_muted
            )
            val accentColor = ContextCompat.getColor(
                context,
                if (isGlass) R.color.widget_glass_text_accent else R.color.widget_text_accent
            )
            val onPillActiveColor = ContextCompat.getColor(
                context,
                if (isGlass) R.color.widget_glass_on_pill_active else R.color.widget_on_pill_active
            )

            // Launch main app when tapping schedule content or empty area
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val launchPending = PendingIntent.getActivity(
                context,
                3000 + appWidgetId,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_rows_container, launchPending)
            views.setOnClickPendingIntent(R.id.widget_large_empty_container, launchPending)
            views.setOnClickPendingIntent(R.id.widget_large_date, launchPending)

            // Header: Calendar icon + 2-line formatted date
            val narrowHeader = widthDp in 1 until 260
            val veryNarrowHeader = widthDp in 1 until 220
            views.setViewVisibility(
                R.id.widget_large_calendar_icon,
                if (veryNarrowHeader) View.GONE else View.VISIBLE
            )
            views.setInt(R.id.widget_large_calendar_icon, "setColorFilter", accentColor)

            val dayTitle = if (narrowHeader) {
                DateTimeUtils.shortDayName(targetIsoDow)
            } else {
                DateTimeUtils.fullDayName(targetIsoDow)
            }
            val dateLine = "$dayTitle,\n${DateTimeUtils.formatShortDateRu(targetDateMillis)}"
            views.setTextViewText(R.id.widget_large_date, dateLine)
            views.setTextColor(R.id.widget_large_date, accentColor)
            views.setTextViewTextSize(
                R.id.widget_large_date,
                TypedValue.COMPLEX_UNIT_SP,
                if (narrowHeader) 10.5f else 11.5f
            )

            // Header: Segmented «Сегодня | Завтра ›» capsule
            views.setInt(
                R.id.widget_large_day_toggle,
                "setBackgroundResource",
                if (isGlass) R.drawable.widget_glass_bg_toggle_track else R.drawable.widget_bg_toggle_track
            )
            views.setOnClickPendingIntent(
                R.id.widget_large_tab_today,
                buildSetDayPendingIntent(context, appWidgetId, dayOffset = 0, requestSalt = 5000)
            )
            views.setOnClickPendingIntent(
                R.id.widget_large_tab_tomorrow,
                buildSetDayPendingIntent(context, appWidgetId, dayOffset = 1, requestSalt = 6000)
            )

            val activePillBg = if (isGlass) R.drawable.widget_glass_bg_pill_active else R.drawable.widget_bg_pill_active
            val toggleTextSp = if (narrowHeader) 10f else 11f
            views.setTextViewTextSize(R.id.widget_large_tab_today, TypedValue.COMPLEX_UNIT_SP, toggleTextSp)
            views.setTextViewTextSize(R.id.widget_large_tab_tomorrow, TypedValue.COMPLEX_UNIT_SP, toggleTextSp)

            if (dayOffset == 0) {
                views.setTextViewText(R.id.widget_large_tab_today, "Сегодня")
                views.setTextViewText(R.id.widget_large_tab_tomorrow, "Завтра ›")
                views.setInt(R.id.widget_large_tab_today, "setBackgroundResource", activePillBg)
                views.setTextColor(R.id.widget_large_tab_today, onPillActiveColor)
                views.setInt(R.id.widget_large_tab_tomorrow, "setBackgroundResource", android.R.color.transparent)
                views.setTextColor(R.id.widget_large_tab_tomorrow, secondaryColor)
            } else {
                views.setTextViewText(R.id.widget_large_tab_today, "‹ Сегодня")
                views.setTextViewText(R.id.widget_large_tab_tomorrow, "Завтра")
                views.setInt(R.id.widget_large_tab_today, "setBackgroundResource", android.R.color.transparent)
                views.setTextColor(R.id.widget_large_tab_today, secondaryColor)
                views.setInt(R.id.widget_large_tab_tomorrow, "setBackgroundResource", activePillBg)
                views.setTextColor(R.id.widget_large_tab_tomorrow, onPillActiveColor)
            }

            // Header: Circular Refresh Icon Button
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
            views.setInt(
                R.id.widget_large_refresh,
                "setBackgroundResource",
                if (isGlass) R.drawable.widget_glass_bg_pill else R.drawable.widget_bg_pill
            )
            views.setInt(R.id.widget_large_refresh, "setColorFilter", accentColor)

            // Body: Empty state OR stretched vertical timeline rows
            var inlineCountdownAttached = false
            val dayPrefix = if (dayOffset == 0) "Сегодня" else "Завтра"

            if (dayLessons.isEmpty()) {
                views.setViewVisibility(R.id.widget_large_empty_container, View.VISIBLE)
                views.setViewVisibility(R.id.widget_rows_container, View.GONE)
                views.setTextColor(R.id.widget_large_empty, mutedColor)
                views.setTextViewText(
                    R.id.widget_large_empty,
                    if (cache.lessons.isEmpty()) {
                        "Откройте приложение и синхронизируйте MAX"
                    } else {
                        "$dayPrefix занятий нет"
                    }
                )
                if (nextState != null) {
                    inlineCountdownAttached = true
                    views.setViewVisibility(R.id.widget_large_empty_countdown, View.VISIBLE)
                    views.setTextViewText(R.id.widget_large_empty_countdown, nextState.countdownText)
                    val bgRes = if (isGlass) R.drawable.widget_glass_bg_countdown_next else R.drawable.widget_bg_pill_active
                    val fgRes = if (isGlass) R.color.widget_glass_on_countdown_next else R.color.widget_on_pill_active
                    views.setInt(R.id.widget_large_empty_countdown, "setBackgroundResource", bgRes)
                    views.setTextColor(R.id.widget_large_empty_countdown, ContextCompat.getColor(context, fgRes))
                } else {
                    views.setViewVisibility(R.id.widget_large_empty_countdown, View.GONE)
                }
            } else {
                views.setViewVisibility(R.id.widget_large_empty_container, View.GONE)
                views.setViewVisibility(R.id.widget_rows_container, View.VISIBLE)

                ROW_SLOTS.forEachIndexed { idx, slot ->
                    val lesson = dayLessons.getOrNull(idx)
                    if (lesson == null) {
                        views.setViewVisibility(slot.container, View.GONE)
                    } else {
                        views.setViewVisibility(slot.container, View.VISIBLE)
                        val startMin = DateTimeUtils.parseMinutesOfDay(lesson.startTime)
                        val endMin = DateTimeUtils.parseMinutesOfDay(lesson.endTime)
                        val isOngoing = dayOffset == 0 && nowMinutes in startMin until endMin

                        // Timeline left rail dot + line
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
                        views.setImageViewResource(slot.dot, dotRes)
                        views.setImageViewResource(slot.line, lineRes)

                        // Time range ("13:50 — 15:20")
                        views.setTextViewText(slot.time, "${lesson.startTime} — ${lesson.endTime}")
                        views.setTextColor(slot.time, accentColor)
                        views.setTextViewTextSize(slot.time, TypedValue.COMPLEX_UNIT_SP, metrics.timeSp)

                        // Inline countdown pill (transitions automatically across lessons)
                        val isTargetLesson = WidgetScheduleStore.matchesCountdownTarget(lesson, nextState, dayOffset)
                        if (isTargetLesson && nextState != null) {
                            inlineCountdownAttached = true
                            views.setViewVisibility(slot.countdown, View.VISIBLE)
                            views.setTextViewText(slot.countdown, nextState.countdownText)
                            views.setTextViewTextSize(slot.countdown, TypedValue.COMPLEX_UNIT_SP, metrics.countdownSp)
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
                            views.setInt(slot.countdown, "setBackgroundResource", countdownBg)
                            views.setTextColor(slot.countdown, ContextCompat.getColor(context, countdownFg))
                        } else {
                            views.setViewVisibility(slot.countdown, View.GONE)
                        }

                        // Discipline title: 2-line crisp wrap when roomy, smooth TV-ticker marquee when tight
                        val useMarquee = metrics.shouldUseMarquee(lesson.title)
                        if (useMarquee) {
                            views.setViewVisibility(slot.titleWrap, View.GONE)
                            views.setViewVisibility(slot.titleMarquee, View.VISIBLE)
                            views.setTextViewText(slot.titleMarquee, lesson.title)
                            views.setTextColor(slot.titleMarquee, primaryColor)
                            views.setTextViewTextSize(slot.titleMarquee, TypedValue.COMPLEX_UNIT_SP, metrics.titleSp)
                            views.setBoolean(slot.titleMarquee, "setSelected", true)
                        } else {
                            views.setViewVisibility(slot.titleMarquee, View.GONE)
                            views.setViewVisibility(slot.titleWrap, View.VISIBLE)
                            views.setTextViewText(slot.titleWrap, lesson.title)
                            views.setTextColor(slot.titleWrap, primaryColor)
                            views.setTextViewTextSize(slot.titleWrap, TypedValue.COMPLEX_UNIT_SP, metrics.titleSp)
                        }

                        // Bottom metadata row: Location pin + auditorium + FULL lesson type badge
                        views.setInt(slot.pin, "setColorFilter", secondaryColor)
                        views.setTextViewText(slot.room, WidgetScheduleStore.formatLocationForWidget(lesson))
                        views.setTextColor(slot.room, secondaryColor)
                        views.setTextViewTextSize(slot.room, TypedValue.COMPLEX_UNIT_SP, metrics.roomSp)

                        val type = lesson.resolvedType()
                        views.setTextViewText(slot.type, lesson.resolvedTypeLabel())
                        views.setTextViewTextSize(slot.type, TypedValue.COMPLEX_UNIT_SP, metrics.badgeSp)
                        views.setInt(
                            slot.type,
                            "setBackgroundResource",
                            WidgetScheduleStore.badgeDrawableFor(type, style)
                        )
                        views.setTextColor(
                            slot.type,
                            ContextCompat.getColor(context, WidgetScheduleStore.badgeTextColorResFor(type, style))
                        )
                    }
                }

                val overflow = dayLessons.size - ROW_SLOTS.size
                if (overflow > 0) {
                    views.setViewVisibility(R.id.widget_large_more, View.VISIBLE)
                    views.setTextColor(R.id.widget_large_more, mutedColor)
                    views.setTextViewText(
                        R.id.widget_large_more,
                        "+ ещё ${formatLessonCountRu(overflow)}"
                    )
                } else {
                    views.setViewVisibility(R.id.widget_large_more, View.GONE)
                }
            }

            // Footer: "Обновлено: 13:30 • 2 пары" (+ subtle fallback timer if next lesson isn't on this tab)
            if (metrics.showFooter) {
                views.setViewVisibility(R.id.widget_large_footer_row, View.VISIBLE)
                val updatedClock = DateTimeUtils.formatCurrentClock(nowMillis)
                val countLabel = formatLessonCountRu(dayLessons.size)
                val subgroupLabel = ScheduleLesson
                    .normalizeSelectedSubgroup(cache.selectedSubgroup)
                    ?.let { " • п/г $it" }
                    .orEmpty()
                views.setTextViewText(
                    R.id.widget_large_footer,
                    "Обновлено: $updatedClock • $countLabel$subgroupLabel"
                )
                views.setTextColor(R.id.widget_large_footer, mutedColor)

                if (!inlineCountdownAttached && nextState != null) {
                    views.setViewVisibility(R.id.widget_large_footer_countdown, View.VISIBLE)
                    views.setTextViewText(R.id.widget_large_footer_countdown, nextState.countdownText)
                    val footerBadgeBg = if (isGlass) R.drawable.widget_glass_bg_countdown_next else R.drawable.widget_bg_countdown_next
                    val footerBadgeFg = if (isGlass) R.color.widget_glass_on_countdown_next else R.color.widget_on_countdown_next
                    views.setInt(R.id.widget_large_footer_countdown, "setBackgroundResource", footerBadgeBg)
                    views.setTextColor(
                        R.id.widget_large_footer_countdown,
                        ContextCompat.getColor(context, footerBadgeFg)
                    )
                } else {
                    views.setViewVisibility(R.id.widget_large_footer_countdown, View.GONE)
                }
            } else {
                views.setViewVisibility(R.id.widget_large_footer_row, View.GONE)
            }

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        internal fun computeRowMetrics(
            widthDp: Int,
            heightDp: Int,
            visibleCount: Int
        ): AdaptiveRowMetrics {
            val effW = if (widthDp > 0) widthDp else 300
            val effH = if (heightDp > 0) heightDp else 280
            val safeCount = visibleCount.coerceAtLeast(1)
            val showFooter = !(effH < 155 || (safeCount >= 5 && effH < 225))
            val chromeDp = 62f + if (showFooter) 20f else 0f
            val perLessonDp = ((effH - chromeDp).coerceAtLeast(36f)) / safeCount.toFloat()
            val narrow = effW < 245
            val contentWidthDp = (effW - 48).coerceAtLeast(120)

            return when {
                perLessonDp >= 120f -> AdaptiveRowMetrics(
                    timeSp = if (narrow) 13f else 14f,
                    titleSp = if (narrow) 16.5f else 18.5f,
                    roomSp = 12f,
                    badgeSp = 11f,
                    countdownSp = 10.5f,
                    allowTwoLineTitle = true,
                    showFooter = showFooter,
                    contentWidthDp = contentWidthDp
                )
                perLessonDp >= 86f -> AdaptiveRowMetrics(
                    timeSp = if (narrow) 12.5f else 13.5f,
                    titleSp = if (narrow) 14.5f else 16.5f,
                    roomSp = 11.5f,
                    badgeSp = 10.5f,
                    countdownSp = 10f,
                    allowTwoLineTitle = true,
                    showFooter = showFooter,
                    contentWidthDp = contentWidthDp
                )
                perLessonDp >= 64f -> AdaptiveRowMetrics(
                    timeSp = if (narrow) 11.5f else 12.2f,
                    titleSp = if (narrow) 13.2f else 14.5f,
                    roomSp = 10.5f,
                    badgeSp = 9.8f,
                    countdownSp = 9.5f,
                    allowTwoLineTitle = false,
                    showFooter = showFooter,
                    contentWidthDp = contentWidthDp
                )
                perLessonDp >= 48f -> AdaptiveRowMetrics(
                    timeSp = 11f,
                    titleSp = if (narrow) 12.2f else 13.2f,
                    roomSp = 9.8f,
                    badgeSp = 9.2f,
                    countdownSp = 9f,
                    allowTwoLineTitle = false,
                    showFooter = showFooter,
                    contentWidthDp = contentWidthDp
                )
                else -> AdaptiveRowMetrics(
                    timeSp = 10.2f,
                    titleSp = 11.5f,
                    roomSp = 9.2f,
                    badgeSp = 8.8f,
                    countdownSp = 8.5f,
                    allowTwoLineTitle = false,
                    showFooter = showFooter,
                    contentWidthDp = contentWidthDp
                )
            }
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

        private fun buildSetDayPendingIntent(
            context: Context,
            appWidgetId: Int,
            dayOffset: Int,
            requestSalt: Int
        ): PendingIntent {
            val intent = Intent(context, LargeScheduleWidgetProvider::class.java).apply {
                action = ACTION_SET_DAY
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                putExtra(EXTRA_DAY_OFFSET, dayOffset)
            }
            return PendingIntent.getBroadcast(
                context,
                requestSalt + appWidgetId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        internal fun formatLessonCountRu(count: Int): String {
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
