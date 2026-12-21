package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.TextPaint
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.model.ScheduleLesson
import com.example.data.model.WidgetScrollMode
import com.example.util.DateTimeUtils
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Large Home-Screen Widget (Material You):
 * Clean 2-block card inspired by minimal daily dashboard widgets:
 * - Header: Bold Day + Date | Relative Day Pill («Сегодня» / «Завтра» / ...) | Live Clock | Refresh
 * - Block 1 (Hero Status Card): Countdown headline («ДО КОНЦА: HH:MM» / «ДО НАЧАЛА: HH:MM»)
 *   + duplicated discipline (with true continuous horizontal marquee) + room & full lesson type badge
 * - Block 2 (Numbered Schedule Card): Framed numbered lesson rows with continuous marquee titles,
 *   muted past lessons, accented ongoing lesson, and time range on the right
 * - Footer: «Расписание» + «N пар» (+ swipe position cue)
 */
class LargeScheduleWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val now = System.currentTimeMillis()
        appWidgetIds.forEach { appWidgetId ->
            WidgetScheduleStore.markFeedInitNow(context, appWidgetId, now)
            val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
            updateSingleWidget(
                context = context,
                appWidgetManager = appWidgetManager,
                appWidgetId = appWidgetId,
                options = options,
                forceResetToToday = true
            )
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val now = System.currentTimeMillis()
        val initAt = WidgetScheduleStore.getFeedInitAt(context, appWidgetId)
        val justPlaced = initAt == 0L || (now - initAt) in 0L..3_000L
        if (initAt == 0L) {
            WidgetScheduleStore.markFeedInitNow(context, appWidgetId, now)
        }
        updateSingleWidget(
            context = context,
            appWidgetManager = appWidgetManager,
            appWidgetId = appWidgetId,
            options = newOptions,
            forceResetToToday = justPlaced
        )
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
        val widgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        when (intent.action) {
            ACTION_STACK_CLICK -> {
                when (intent.getStringExtra(EXTRA_CLICK_ACTION)) {
                    CLICK_JUMP_TODAY -> jumpToToday(context, manager, widgetId)
                    CLICK_REFRESH -> {
                        val ids = manager.getAppWidgetIds(
                            ComponentName(context, LargeScheduleWidgetProvider::class.java)
                        )
                        updateWidgets(context, manager, ids)
                    }
                    else -> launchMainApp(context)
                }
            }
            ACTION_PREV_DAY -> shiftDayForButtonsMode(context, manager, widgetId, delta = -1)
            ACTION_NEXT_DAY -> shiftDayForButtonsMode(context, manager, widgetId, delta = +1)
            ACTION_JUMP_TODAY, ACTION_SET_DAY -> jumpToToday(context, manager, widgetId)
            ACTION_TOGGLE_DAY, ACTION_REFRESH -> {
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, LargeScheduleWidgetProvider::class.java)
                )
                updateWidgets(context, manager, ids)
            }
        }
    }

    private fun shiftDayForButtonsMode(
        context: Context,
        manager: AppWidgetManager,
        widgetId: Int,
        delta: Int
    ) {
        val targetIds = if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            intArrayOf(widgetId)
        } else {
            manager.getAppWidgetIds(ComponentName(context, LargeScheduleWidgetProvider::class.java))
        }
        targetIds.forEach { id ->
            WidgetScheduleStore.shiftSelectedDayOffset(context, id, delta)
            val options = manager.getAppWidgetOptions(id)
            updateSingleWidget(context, manager, id, options, forceResetToToday = false)
        }
    }

    private fun jumpToToday(context: Context, manager: AppWidgetManager, widgetId: Int) {
        val scrollMode = WidgetScheduleStore.getWidgetScrollMode(context)
        val targetIds = if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            intArrayOf(widgetId)
        } else {
            manager.getAppWidgetIds(ComponentName(context, LargeScheduleWidgetProvider::class.java))
        }
        targetIds.forEach { id ->
            WidgetScheduleStore.setSelectedDayOffset(context, id, 0)
            if (scrollMode == WidgetScrollMode.STACK) {
                WidgetScheduleStore.incrementStackResetNonce(context, id)
            }
            val options = manager.getAppWidgetOptions(id)
            updateSingleWidget(context, manager, id, options, forceResetToToday = true)
        }
    }

    private fun launchMainApp(context: Context) {
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        runCatching { context.startActivity(launchIntent) }
    }

    internal data class AdaptiveRowMetrics(
        val heroHeadlineSp: Float,
        val heroTitleSp: Float,
        val numSp: Float,
        val timeSp: Float,
        val titleSp: Float,
        val roomSp: Float,
        val badgeSp: Float,
        val countdownSp: Float,
        val showRowMeta: Boolean,
        val showFooter: Boolean,
        val heroContentWidthDp: Int,
        val rowContentWidthDp: Int
    ) {
        fun shouldUseTicker(title: String, availableDp: Int = rowContentWidthDp, sp: Float = titleSp): Boolean {
            val capacity = (availableDp / (sp * 0.56f)).toInt().coerceAtLeast(10)
            return title.trim().length > capacity
        }
    }

    companion object {
        const val ACTION_STACK_CLICK = "com.example.widget.ACTION_LARGE_STACK_CLICK"
        const val ACTION_JUMP_TODAY = "com.example.widget.ACTION_LARGE_JUMP_TODAY"
        const val ACTION_PREV_DAY = "com.example.widget.ACTION_LARGE_PREV_DAY"
        const val ACTION_NEXT_DAY = "com.example.widget.ACTION_LARGE_NEXT_DAY"
        const val ACTION_SET_DAY = "com.example.widget.ACTION_LARGE_SET_DAY"
        const val ACTION_TOGGLE_DAY = "com.example.widget.ACTION_LARGE_TOGGLE_DAY"
        const val ACTION_REFRESH = "com.example.widget.ACTION_LARGE_REFRESH"
        const val EXTRA_DAY_OFFSET = "extra_day_offset"
        const val EXTRA_CLICK_ACTION = "extra_stack_click_action"

        const val CLICK_JUMP_TODAY = "jump_today"
        const val CLICK_REFRESH = "refresh"
        const val CLICK_OPEN_APP = "open_app"

        private data class RowIds(
            val container: Int,
            val num: Int,
            val titleWrap: Int,
            val titleTicker: Int,
            val titlePart1: Int,
            val titlePart2: Int,
            val meta: Int,
            val pin: Int,
            val room: Int,
            val type: Int,
            val time: Int,
            val countdown: Int
        )

        private val ROW_SLOTS = listOf(
            RowIds(
                R.id.widget_row_0, R.id.widget_row_0_num,
                R.id.widget_row_0_title, R.id.widget_row_0_title_ticker,
                R.id.widget_row_0_title_part1, R.id.widget_row_0_title_part2,
                R.id.widget_row_0_meta, R.id.widget_row_0_pin,
                R.id.widget_row_0_room, R.id.widget_row_0_type,
                R.id.widget_row_0_time, R.id.widget_row_0_countdown
            ),
            RowIds(
                R.id.widget_row_1, R.id.widget_row_1_num,
                R.id.widget_row_1_title, R.id.widget_row_1_title_ticker,
                R.id.widget_row_1_title_part1, R.id.widget_row_1_title_part2,
                R.id.widget_row_1_meta, R.id.widget_row_1_pin,
                R.id.widget_row_1_room, R.id.widget_row_1_type,
                R.id.widget_row_1_time, R.id.widget_row_1_countdown
            ),
            RowIds(
                R.id.widget_row_2, R.id.widget_row_2_num,
                R.id.widget_row_2_title, R.id.widget_row_2_title_ticker,
                R.id.widget_row_2_title_part1, R.id.widget_row_2_title_part2,
                R.id.widget_row_2_meta, R.id.widget_row_2_pin,
                R.id.widget_row_2_room, R.id.widget_row_2_type,
                R.id.widget_row_2_time, R.id.widget_row_2_countdown
            ),
            RowIds(
                R.id.widget_row_3, R.id.widget_row_3_num,
                R.id.widget_row_3_title, R.id.widget_row_3_title_ticker,
                R.id.widget_row_3_title_part1, R.id.widget_row_3_title_part2,
                R.id.widget_row_3_meta, R.id.widget_row_3_pin,
                R.id.widget_row_3_room, R.id.widget_row_3_type,
                R.id.widget_row_3_time, R.id.widget_row_3_countdown
            ),
            RowIds(
                R.id.widget_row_4, R.id.widget_row_4_num,
                R.id.widget_row_4_title, R.id.widget_row_4_title_ticker,
                R.id.widget_row_4_title_part1, R.id.widget_row_4_title_part2,
                R.id.widget_row_4_meta, R.id.widget_row_4_pin,
                R.id.widget_row_4_room, R.id.widget_row_4_type,
                R.id.widget_row_4_time, R.id.widget_row_4_countdown
            ),
            RowIds(
                R.id.widget_row_5, R.id.widget_row_5_num,
                R.id.widget_row_5_title, R.id.widget_row_5_title_ticker,
                R.id.widget_row_5_title_part1, R.id.widget_row_5_title_part2,
                R.id.widget_row_5_meta, R.id.widget_row_5_pin,
                R.id.widget_row_5_room, R.id.widget_row_5_type,
                R.id.widget_row_5_time, R.id.widget_row_5_countdown
            )
        )

        /**
         * Measures single-line width of [text] in dp for accurate continuous ViewFlipper marquee sizing.
         */
        internal fun measureTextWidthDp(
            context: Context,
            text: String,
            textSizeSp: Float,
            bold: Boolean = true
        ): Float {
            if (text.isEmpty()) return 0f
            val dm = context.resources.displayMetrics
            val paint = TextPaint().apply {
                textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, textSizeSp, dm)
                typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            val px = paint.measureText(text)
            val density = dm.density.coerceAtLeast(1f)
            val pxDp = ceil(px / density)
            val fallbackDp = ceil(text.length * textSizeSp * (if (bold) 0.56f else 0.52f))
            return maxOf(pxDp, fallbackDp) + 8f
        }

        fun updateWidgets(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
            forceResetToToday: Boolean = false
        ) {
            appWidgetIds.forEach { appWidgetId ->
                val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
                val firstInit = WidgetScheduleStore.getFeedInitAt(context, appWidgetId) == 0L
                if (firstInit) {
                    WidgetScheduleStore.markFeedInitNow(context, appWidgetId)
                }
                if (forceResetToToday) {
                    WidgetScheduleStore.setSelectedDayOffset(context, appWidgetId, 0)
                    WidgetScheduleStore.incrementStackResetNonce(context, appWidgetId)
                }
                updateSingleWidget(
                    context = context,
                    appWidgetManager = appWidgetManager,
                    appWidgetId = appWidgetId,
                    options = options,
                    forceResetToToday = forceResetToToday || firstInit
                )
            }
        }

        private fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            options: Bundle?,
            forceResetToToday: Boolean
        ) {
            val cache = WidgetScheduleStore.loadCache(context)
            val scrollMode = WidgetScheduleStore.getWidgetScrollMode(context)
            val selectedDayOffset = if (forceResetToToday) {
                0
            } else {
                WidgetScheduleStore.getSelectedDayOffset(context, appWidgetId)
            }
            val resetNonce = WidgetScheduleStore.getStackResetNonce(context, appWidgetId)
            val nowMillis = System.currentTimeMillis()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                @Suppress("DEPRECATION")
                val reportedSizes = options
                    ?.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                    ?.filter { it.width > 0f && it.height > 0f }
                    ?.distinctBy { it.width.roundToInt() to it.height.roundToInt() }
                    ?.take(3)
                    .orEmpty()

                if (reportedSizes.isNotEmpty()) {
                    val sizeMap = LinkedHashMap<SizeF, RemoteViews>(reportedSizes.size)
                    reportedSizes.forEach { sizeF ->
                        sizeMap[sizeF] = buildRemoteViews(
                            context = context,
                            appWidgetId = appWidgetId,
                            cache = cache,
                            dayOffset = selectedDayOffset,
                            scrollMode = scrollMode,
                            widthDp = sizeF.width.roundToInt(),
                            heightDp = sizeF.height.roundToInt(),
                            nowMillis = nowMillis,
                            resetNonce = resetNonce,
                            forceResetToToday = forceResetToToday
                        )
                    }
                    appWidgetManager.updateAppWidget(appWidgetId, RemoteViews(sizeMap))
                    return
                }
            }

            val (widthDp, heightDp) = resolveWidgetSizeDp(context, options)
            val views = buildRemoteViews(
                context = context,
                appWidgetId = appWidgetId,
                cache = cache,
                dayOffset = selectedDayOffset,
                scrollMode = scrollMode,
                widthDp = widthDp,
                heightDp = heightDp,
                nowMillis = nowMillis,
                resetNonce = resetNonce,
                forceResetToToday = forceResetToToday
            )
            appWidgetManager.updateAppWidget(appWidgetId, views)
            if (scrollMode != WidgetScrollMode.BUTTONS && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                @Suppress("DEPRECATION")
                appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_day_stack)
            }
        }

        internal fun buildRemoteViews(
            context: Context,
            appWidgetId: Int,
            cache: WidgetScheduleCache,
            dayOffset: Int = 0,
            scrollMode: WidgetScrollMode = WidgetScrollMode.FEED,
            widthDp: Int,
            heightDp: Int,
            nowMillis: Long = System.currentTimeMillis(),
            resetNonce: Long = 0L,
            forceResetToToday: Boolean = false
        ): RemoteViews {
            val resolvedHeightDp = if (heightDp > 0) heightDp.coerceAtLeast(120) else 260
            val resolvedWidthDp = if (widthDp > 0) widthDp.coerceAtLeast(160) else 300

            if (scrollMode == WidgetScrollMode.BUTTONS) {
                return buildDayCardRemoteViews(
                    context = context,
                    appWidgetId = appWidgetId,
                    cache = cache,
                    dayOffset = if (forceResetToToday) 0 else dayOffset,
                    scrollMode = WidgetScrollMode.BUTTONS,
                    widthDp = resolvedWidthDp,
                    heightDp = resolvedHeightDp,
                    nowMillis = nowMillis
                )
            }

            val layoutRes = if (scrollMode == WidgetScrollMode.STACK) {
                R.layout.widget_large_stack
            } else {
                R.layout.widget_large_schedule
            }
            val views = RemoteViews(context.packageName, layoutRes)

            views.setEmptyView(R.id.widget_day_stack, R.id.widget_stack_empty)
            views.setOnClickPendingIntent(
                R.id.widget_stack_empty,
                buildLaunchPendingIntent(context, appWidgetId)
            )
            views.setPendingIntentTemplate(
                R.id.widget_day_stack,
                buildStackTemplatePendingIntent(context, appWidgetId)
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val itemsBuilder = RemoteViews.RemoteCollectionItems.Builder()
                    .setHasStableIds(true)
                    .setViewTypeCount(1)
                WidgetScheduleStore.FEED_DAY_OFFSETS.forEachIndexed { index, offset ->
                    val pageViews = buildDayCardRemoteViews(
                        context = context,
                        appWidgetId = appWidgetId,
                        cache = cache,
                        dayOffset = offset,
                        scrollMode = scrollMode,
                        widthDp = resolvedWidthDp,
                        heightDp = resolvedHeightDp,
                        nowMillis = nowMillis
                    )
                    itemsBuilder.addItem(resetNonce * 100L + index.toLong(), pageViews)
                }
                views.setRemoteAdapter(R.id.widget_day_stack, itemsBuilder.build())
            } else {
                val serviceIntent = Intent(context, ScheduleDayStackService::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    putExtra(ScheduleDayStackService.EXTRA_WIDTH_DP, resolvedWidthDp)
                    putExtra(ScheduleDayStackService.EXTRA_HEIGHT_DP, resolvedHeightDp)
                    putExtra(ScheduleDayStackService.EXTRA_SCROLL_MODE, scrollMode.name)
                    data = Uri.parse("vuzfeed://widget/$appWidgetId/$resetNonce/${scrollMode.name}/$resolvedHeightDp")
                }
                @Suppress("DEPRECATION")
                views.setRemoteAdapter(R.id.widget_day_stack, serviceIntent)
            }

            if (forceResetToToday) {
                val targetIndex = WidgetScheduleStore.feedIndexForDayOffset(0)
                if (scrollMode == WidgetScrollMode.STACK) {
                    views.setInt(R.id.widget_day_stack, "setDisplayedChild", targetIndex)
                } else {
                    views.setScrollPosition(R.id.widget_day_stack, targetIndex)
                }
            }

            return views
        }

        internal fun buildDayCardRemoteViews(
            context: Context,
            appWidgetId: Int = 0,
            cache: WidgetScheduleCache,
            dayOffset: Int,
            scrollMode: WidgetScrollMode = WidgetScrollMode.FEED,
            widthDp: Int,
            heightDp: Int,
            nowMillis: Long = System.currentTimeMillis()
        ): RemoteViews {
            val clampedOffset = if (scrollMode == WidgetScrollMode.BUTTONS) {
                dayOffset.coerceIn(
                    WidgetScheduleStore.MIN_BUTTONS_DAY_OFFSET,
                    WidgetScheduleStore.MAX_BUTTONS_DAY_OFFSET
                )
            } else {
                dayOffset.coerceIn(
                    WidgetScheduleStore.MIN_DAY_OFFSET,
                    WidgetScheduleStore.MAX_DAY_OFFSET
                )
            }

            val views = RemoteViews(context.packageName, R.layout.widget_large_day_card)
            val exactHeightDp = if (heightDp > 0) heightDp.coerceAtLeast(120) else 260
            val exactWidthDp = if (widthDp > 0) widthDp.coerceAtLeast(160) else 300

            when (scrollMode) {
                WidgetScrollMode.FEED -> {
                    views.setInt(R.id.widget_large_content, "setBackgroundResource", 0)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        views.setViewLayoutHeight(
                            R.id.widget_large_content,
                            exactHeightDp.toFloat(),
                            TypedValue.COMPLEX_UNIT_DIP
                        )
                    } else {
                        val heightPx = TypedValue.applyDimension(
                            TypedValue.COMPLEX_UNIT_DIP,
                            exactHeightDp.toFloat(),
                            context.resources.displayMetrics
                        ).roundToInt()
                        views.setInt(R.id.widget_large_content, "setMinimumHeight", heightPx)
                    }
                }
                WidgetScrollMode.STACK, WidgetScrollMode.BUTTONS -> {
                    views.setInt(R.id.widget_large_content, "setBackgroundResource", R.drawable.widget_bg_card)
                }
            }

            if (scrollMode == WidgetScrollMode.BUTTONS) {
                views.setViewVisibility(R.id.widget_card_prev_btn, View.VISIBLE)
                views.setViewVisibility(R.id.widget_card_next_btn, View.VISIBLE)

                val launchPending = buildLaunchPendingIntent(context, appWidgetId)
                views.setOnClickPendingIntent(R.id.widget_card_root, launchPending)
                views.setOnClickPendingIntent(R.id.widget_large_content, launchPending)
                views.setOnClickPendingIntent(
                    R.id.widget_card_prev_btn,
                    buildActionBroadcastPendingIntent(context, appWidgetId, ACTION_PREV_DAY, 5100)
                )
                views.setOnClickPendingIntent(
                    R.id.widget_card_next_btn,
                    buildActionBroadcastPendingIntent(context, appWidgetId, ACTION_NEXT_DAY, 5200)
                )
                views.setOnClickPendingIntent(
                    R.id.widget_card_today_btn,
                    buildActionBroadcastPendingIntent(context, appWidgetId, ACTION_JUMP_TODAY, 5300)
                )
                views.setOnClickPendingIntent(
                    R.id.widget_card_refresh_btn,
                    buildActionBroadcastPendingIntent(context, appWidgetId, ACTION_REFRESH, 5400)
                )
            } else {
                views.setViewVisibility(R.id.widget_card_prev_btn, View.GONE)
                views.setViewVisibility(R.id.widget_card_next_btn, View.GONE)

                val openAppFillIn = Intent().apply {
                    putExtra(EXTRA_CLICK_ACTION, CLICK_OPEN_APP)
                    putExtra(EXTRA_DAY_OFFSET, clampedOffset)
                }
                val jumpTodayFillIn = Intent().apply {
                    putExtra(EXTRA_CLICK_ACTION, CLICK_JUMP_TODAY)
                }
                val refreshFillIn = Intent().apply {
                    putExtra(EXTRA_CLICK_ACTION, CLICK_REFRESH)
                }
                views.setOnClickFillInIntent(R.id.widget_card_root, openAppFillIn)
                views.setOnClickFillInIntent(R.id.widget_large_content, openAppFillIn)
                views.setOnClickFillInIntent(R.id.widget_card_today_btn, jumpTodayFillIn)
                views.setOnClickFillInIntent(R.id.widget_card_refresh_btn, refreshFillIn)
            }

            val primaryColor = ContextCompat.getColor(context, R.color.widget_text_primary)
            val secondaryColor = ContextCompat.getColor(context, R.color.widget_text_secondary)
            val mutedColor = ContextCompat.getColor(context, R.color.widget_text_muted)
            val accentColor = ContextCompat.getColor(context, R.color.widget_text_accent)
            val dimmedColor = ContextCompat.getColor(context, R.color.widget_text_dimmed)
            val dimmedSecondaryColor = ContextCompat.getColor(context, R.color.widget_text_dimmed_secondary)
            val activeHeadlineColor = ContextCompat.getColor(context, R.color.widget_on_countdown_live)

            val todayStart = DateTimeUtils.startOfDayMillis(nowMillis)
            val targetDateMillis = DateTimeUtils.shiftDays(todayStart, clampedOffset)
            val targetDow = DateTimeUtils.isoDayOfWeek(targetDateMillis)
            val nowMinutes = DateTimeUtils.currentMinutesOfDay(nowMillis)
            val isTodayCard = clampedOffset == 0

            val dayLessons = WidgetScheduleStore.lessonsForDayOffset(
                lessons = cache.lessons,
                parityOffset = cache.parityOffset,
                dayOffset = clampedOffset,
                selectedSubgroup = cache.selectedSubgroup,
                nowMillis = nowMillis
            )
            val nextState = WidgetScheduleStore.resolveNextOrCurrentLesson(
                lessons = cache.lessons,
                parityOffset = cache.parityOffset,
                selectedSubgroup = cache.selectedSubgroup,
                nowMillis = nowMillis
            )

            val effectiveCardHeightDp = if (scrollMode == WidgetScrollMode.STACK) {
                (exactHeightDp * 0.90f).roundToInt().coerceAtLeast(110)
            } else {
                exactHeightDp
            }
            val visibleCount = dayLessons.size.coerceAtMost(ROW_SLOTS.size)
            val metrics = computeRowMetrics(
                widthDp = exactWidthDp,
                heightDp = effectiveCardHeightDp,
                visibleCount = visibleCount
            )

            // Header: Bold Day + Date | Relative Day Pill | Live Clock | Refresh
            views.setTextViewText(
                R.id.widget_large_date,
                "${DateTimeUtils.fullDayName(targetDow)}\n${DateTimeUtils.formatShortDateRu(targetDateMillis)}"
            )
            views.setTextColor(R.id.widget_large_date, primaryColor)

            views.setTextViewText(
                R.id.widget_card_today_btn,
                WidgetScheduleStore.relativeDayButtonLabel(clampedOffset)
            )
            val todayBg = if (isTodayCard) R.drawable.widget_bg_pill_active else R.drawable.widget_bg_countdown_next
            val todayFg = if (isTodayCard) R.color.widget_on_pill_active else R.color.widget_on_countdown_next
            views.setInt(R.id.widget_card_today_btn, "setBackgroundResource", todayBg)
            views.setTextColor(R.id.widget_card_today_btn, ContextCompat.getColor(context, todayFg))

            views.setTextViewText(R.id.widget_large_clock, DateTimeUtils.formatCurrentClock(nowMillis))
            views.setTextColor(R.id.widget_large_clock, mutedColor)
            views.setInt(R.id.widget_card_refresh_btn, "setColorFilter", accentColor)

            // Block 1: Hero Status Card (Countdown + Duplicated Discipline + Auditorium & Type)
            bindHeroStatusCard(
                context = context,
                views = views,
                cache = cache,
                dayLessons = dayLessons,
                nextState = nextState,
                clampedOffset = clampedOffset,
                metrics = metrics,
                primaryColor = primaryColor,
                secondaryColor = secondaryColor,
                activeHeadlineColor = activeHeadlineColor
            )

            // Block 2: Numbered Schedule List Card with Framed Lessons
            if (dayLessons.isEmpty()) {
                views.setViewVisibility(R.id.widget_rows_container, View.GONE)
                views.setViewVisibility(R.id.widget_large_empty_container, View.VISIBLE)
                val emptyText = if (cache.lessons.isEmpty()) {
                    "Откройте приложение,\nчтобы загрузить расписание"
                } else {
                    "На этот день занятий нет"
                }
                views.setTextViewText(R.id.widget_large_empty, emptyText)
                views.setTextColor(R.id.widget_large_empty, secondaryColor)

                if (nextState != null && clampedOffset >= 0) {
                    views.setViewVisibility(R.id.widget_large_empty_countdown, View.VISIBLE)
                    views.setTextViewText(R.id.widget_large_empty_countdown, nextState.countdownText)
                    views.setInt(R.id.widget_large_empty_countdown, "setBackgroundResource", R.drawable.widget_bg_pill_active)
                    views.setTextColor(
                        R.id.widget_large_empty_countdown,
                        ContextCompat.getColor(context, R.color.widget_on_pill_active)
                    )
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
                        val isOngoing = isTodayCard && nowMinutes in startMin until endMin
                        val isPast = isTodayCard && nowMinutes >= endMin

                        val rowBg = when {
                            isOngoing -> R.drawable.widget_bg_row_active
                            isPast -> R.drawable.widget_bg_row_dimmed
                            else -> R.drawable.widget_bg_row_item
                        }
                        views.setInt(slot.container, "setBackgroundResource", rowBg)

                        val numColor = when {
                            isOngoing -> accentColor
                            isPast -> dimmedColor
                            else -> mutedColor
                        }
                        val titleColor = when {
                            isOngoing -> activeHeadlineColor
                            isPast -> dimmedColor
                            else -> primaryColor
                        }
                        val metaColor = when {
                            isOngoing -> activeHeadlineColor
                            isPast -> dimmedSecondaryColor
                            else -> secondaryColor
                        }
                        val timeColor = when {
                            isOngoing -> accentColor
                            isPast -> dimmedColor
                            else -> mutedColor
                        }

                        // Left Number (1, 2, 3...)
                        views.setTextViewText(slot.num, "${idx + 1}")
                        views.setTextColor(slot.num, numColor)
                        views.setTextViewTextSize(slot.num, TypedValue.COMPLEX_UNIT_SP, metrics.numSp)

                        // Center Discipline Title (Static or True Continuous Horizontal Marquee)
                        bindContinuousMarquee(
                            context = context,
                            views = views,
                            staticViewId = slot.titleWrap,
                            tickerViewId = slot.titleTicker,
                            part1Id = slot.titlePart1,
                            part2Id = slot.titlePart2,
                            title = lesson.title,
                            textSizeSp = metrics.titleSp,
                            textColor = titleColor,
                            availableWidthDp = metrics.rowContentWidthDp
                        )

                        // Always populate room & full type label (tests and roomy cards read these)
                        val type = lesson.resolvedType()
                        views.setInt(slot.pin, "setColorFilter", metaColor)
                        views.setTextViewText(slot.room, WidgetScheduleStore.formatLocationForWidget(lesson))
                        views.setTextColor(slot.room, metaColor)
                        views.setTextViewTextSize(slot.room, TypedValue.COMPLEX_UNIT_SP, metrics.roomSp)

                        views.setTextViewText(slot.type, lesson.resolvedTypeLabel())
                        views.setTextViewTextSize(slot.type, TypedValue.COMPLEX_UNIT_SP, metrics.badgeSp)
                        views.setInt(slot.type, "setBackgroundResource", WidgetScheduleStore.badgeDrawableFor(type))
                        views.setTextColor(
                            slot.type,
                            ContextCompat.getColor(context, WidgetScheduleStore.badgeTextColorResFor(type))
                        )
                        views.setViewVisibility(
                            slot.meta,
                            if (metrics.showRowMeta) View.VISIBLE else View.GONE
                        )

                        // Right Time Range ("13:50–15:20")
                        views.setTextViewText(slot.time, "${lesson.startTime}–${lesson.endTime}")
                        views.setTextColor(slot.time, timeColor)
                        views.setTextViewTextSize(slot.time, TypedValue.COMPLEX_UNIT_SP, metrics.timeSp)

                        // Optional compact live countdown pill
                        val isTargetLesson = WidgetScheduleStore.matchesCountdownTarget(lesson, nextState, clampedOffset)
                        if (isTargetLesson && nextState != null) {
                            views.setViewVisibility(slot.countdown, View.VISIBLE)
                            views.setTextViewText(slot.countdown, nextState.countdownText)
                            views.setTextViewTextSize(slot.countdown, TypedValue.COMPLEX_UNIT_SP, metrics.countdownSp)
                            val countdownBg = if (nextState.isOngoing) {
                                R.drawable.widget_bg_countdown_inline_live
                            } else {
                                R.drawable.widget_bg_pill_active
                            }
                            val countdownFg = if (nextState.isOngoing) {
                                R.color.widget_on_badge_practice
                            } else {
                                R.color.widget_on_pill_active
                            }
                            views.setInt(slot.countdown, "setBackgroundResource", countdownBg)
                            views.setTextColor(slot.countdown, ContextCompat.getColor(context, countdownFg))
                        } else {
                            views.setViewVisibility(slot.countdown, View.GONE)
                        }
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

            // Footer: Left "Расписание" + Right "N пар" (+ swipe position cue)
            if (metrics.showFooter) {
                views.setViewVisibility(R.id.widget_large_footer_row, View.VISIBLE)
                val subgroupLabel = ScheduleLesson.normalizeSelectedSubgroup(cache.selectedSubgroup)
                    ?.let { " • п/г $it" }
                    .orEmpty()
                views.setTextViewText(R.id.widget_large_footer, "Расписание$subgroupLabel")
                views.setTextColor(R.id.widget_large_footer, mutedColor)

                views.setTextViewText(R.id.widget_large_count, formatLessonCountRu(dayLessons.size))
                views.setTextColor(R.id.widget_large_count, mutedColor)

                if (scrollMode == WidgetScrollMode.BUTTONS) {
                    views.setViewVisibility(R.id.widget_large_stack_pos, View.GONE)
                } else {
                    views.setViewVisibility(R.id.widget_large_stack_pos, View.VISIBLE)
                    val feedIdx = WidgetScheduleStore.feedIndexForDayOffset(clampedOffset)
                    val total = WidgetScheduleStore.STACK_DAYS_COUNT
                    val arrow = when (feedIdx) {
                        0 -> "↓"
                        total - 1 -> "↑"
                        else -> "↕"
                    }
                    views.setTextViewText(R.id.widget_large_stack_pos, "$arrow ${feedIdx + 1}/$total")
                    views.setInt(R.id.widget_large_stack_pos, "setBackgroundResource", R.drawable.widget_bg_pill)
                    views.setTextColor(
                        R.id.widget_large_stack_pos,
                        ContextCompat.getColor(context, R.color.widget_on_pill)
                    )
                }
            } else {
                views.setViewVisibility(R.id.widget_large_footer_row, View.GONE)
            }

            return views
        }

        private fun bindHeroStatusCard(
            context: Context,
            views: RemoteViews,
            cache: WidgetScheduleCache,
            dayLessons: List<ScheduleLesson>,
            nextState: WidgetNextLessonState?,
            clampedOffset: Int,
            metrics: AdaptiveRowMetrics,
            primaryColor: Int,
            secondaryColor: Int,
            activeHeadlineColor: Int
        ) {
            val heroLesson: ScheduleLesson?
            val heroHeadline: String
            val heroSubTitle: String
            val heroRoomPrefix: String
            val isHeroOngoing: Boolean

            when {
                // Active or upcoming lesson on this day (e.g., today or tomorrow matched by nextState)
                nextState != null && nextState.daysUntil == clampedOffset -> {
                    heroLesson = nextState.lesson
                    isHeroOngoing = nextState.isOngoing
                    heroHeadline = nextState.countdownText.uppercase()
                    heroSubTitle = heroLesson.title
                    heroRoomPrefix = ""
                }
                // Today's classes have ended -> show countdown to the next upcoming class
                clampedOffset == 0 && nextState != null -> {
                    heroLesson = nextState.lesson
                    isHeroOngoing = false
                    heroHeadline = nextState.countdownText.uppercase()
                    heroSubTitle = heroLesson.title
                    val dayCue = if (nextState.isTomorrow) {
                        "Завтра"
                    } else {
                        DateTimeUtils.shortDayName(heroLesson.dayOfWeek.toInt())
                    }
                    heroRoomPrefix = "$dayCue • ${heroLesson.startTime} • "
                }
                // Browsing another day with classes -> highlight its first lesson
                dayLessons.isNotEmpty() -> {
                    heroLesson = dayLessons.first()
                    isHeroOngoing = false
                    heroHeadline = if (clampedOffset < 0) {
                        "ЗАНЯТИЯ ЗАВЕРШЕНЫ"
                    } else {
                        "ПЕРВАЯ ПАРА В ${heroLesson.startTime}"
                    }
                    heroSubTitle = heroLesson.title
                    heroRoomPrefix = ""
                }
                // Day has no classes
                else -> {
                    heroLesson = null
                    isHeroOngoing = false
                    heroHeadline = if (cache.lessons.isEmpty()) "НЕТ ДАННЫХ" else "ЗАНЯТИЙ НЕТ"
                    heroSubTitle = if (cache.lessons.isEmpty()) {
                        "Откройте приложение для загрузки"
                    } else {
                        "На этот день пары не запланированы"
                    }
                    heroRoomPrefix = ""
                }
            }

            views.setInt(
                R.id.widget_hero_card,
                "setBackgroundResource",
                if (isHeroOngoing) R.drawable.widget_bg_hero_active else R.drawable.widget_bg_hero
            )

            val headlineColor = if (isHeroOngoing) activeHeadlineColor else primaryColor
            val titleColor = if (isHeroOngoing) activeHeadlineColor else secondaryColor

            views.setTextViewText(R.id.widget_hero_headline, heroHeadline)
            views.setTextColor(R.id.widget_hero_headline, headlineColor)
            views.setTextViewTextSize(R.id.widget_hero_headline, TypedValue.COMPLEX_UNIT_SP, metrics.heroHeadlineSp)

            bindContinuousMarquee(
                context = context,
                views = views,
                staticViewId = R.id.widget_hero_title,
                tickerViewId = R.id.widget_hero_title_ticker,
                part1Id = R.id.widget_hero_title_part1,
                part2Id = R.id.widget_hero_title_part2,
                title = heroSubTitle,
                textSizeSp = metrics.heroTitleSp,
                textColor = titleColor,
                availableWidthDp = metrics.heroContentWidthDp
            )

            if (heroLesson != null) {
                val type = heroLesson.resolvedType()
                views.setViewVisibility(R.id.widget_hero_meta_row, View.VISIBLE)
                views.setInt(R.id.widget_hero_pin, "setColorFilter", titleColor)
                views.setTextViewText(
                    R.id.widget_hero_room,
                    "$heroRoomPrefix${WidgetScheduleStore.formatLocationForWidget(heroLesson)}"
                )
                views.setTextColor(R.id.widget_hero_room, titleColor)
                views.setTextViewTextSize(R.id.widget_hero_room, TypedValue.COMPLEX_UNIT_SP, metrics.roomSp)

                views.setTextViewText(R.id.widget_hero_type, heroLesson.resolvedTypeLabel())
                views.setTextViewTextSize(R.id.widget_hero_type, TypedValue.COMPLEX_UNIT_SP, metrics.badgeSp)
                views.setInt(R.id.widget_hero_type, "setBackgroundResource", WidgetScheduleStore.badgeDrawableFor(type))
                views.setTextColor(
                    R.id.widget_hero_type,
                    ContextCompat.getColor(context, WidgetScheduleStore.badgeTextColorResFor(type))
                )
            } else {
                views.setViewVisibility(R.id.widget_hero_meta_row, View.GONE)
            }
        }

        private fun bindContinuousMarquee(
            context: Context,
            views: RemoteViews,
            staticViewId: Int,
            tickerViewId: Int,
            part1Id: Int,
            part2Id: Int,
            title: String,
            textSizeSp: Float,
            textColor: Int,
            availableWidthDp: Int
        ) {
            val clean = title.trim()
            val measuredWidthDp = measureTextWidthDp(
                context = context,
                text = clean,
                textSizeSp = textSizeSp,
                bold = true
            )
            val useMarquee = measuredWidthDp > availableWidthDp.toFloat()

            if (useMarquee) {
                views.setViewVisibility(staticViewId, View.GONE)
                views.setViewVisibility(tickerViewId, View.VISIBLE)
                views.setTextViewText(part1Id, clean)
                views.setTextViewText(part2Id, clean)
                views.setTextColor(part1Id, textColor)
                views.setTextColor(part2Id, textColor)
                views.setTextViewTextSize(part1Id, TypedValue.COMPLEX_UNIT_SP, textSizeSp)
                views.setTextViewTextSize(part2Id, TypedValue.COMPLEX_UNIT_SP, textSizeSp)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    views.setViewLayoutWidth(part1Id, measuredWidthDp, TypedValue.COMPLEX_UNIT_DIP)
                    views.setViewLayoutWidth(part2Id, measuredWidthDp, TypedValue.COMPLEX_UNIT_DIP)
                }
            } else {
                views.setViewVisibility(tickerViewId, View.GONE)
                views.setViewVisibility(staticViewId, View.VISIBLE)
                views.setTextViewText(staticViewId, clean)
                views.setTextColor(staticViewId, textColor)
                views.setTextViewTextSize(staticViewId, TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            }
        }

        internal fun computeRowMetrics(
            widthDp: Int,
            heightDp: Int,
            visibleCount: Int
        ): AdaptiveRowMetrics {
            val effW = if (widthDp > 0) widthDp else 300
            val effH = if (heightDp > 0) heightDp else 260
            val safeCount = visibleCount.coerceAtLeast(1)
            val showFooter = !(effH < 165 || (safeCount >= 5 && effH < 215))

            val heroBlockDp = if (effH >= 320) 76f else 66f
            val chromeDp = 36f + heroBlockDp + if (showFooter) 22f else 0f
            val perLessonDp = ((effH - chromeDp).coerceAtLeast(22f)) / safeCount.toFloat()

            val narrow = effW < 250
            val heroContentWidthDp = (effW - 48).coerceAtLeast(125)
            // Number (16dp) + padding + right time range (~68dp) + margins (~42dp)
            val rowContentWidthDp = (effW - 142).coerceAtLeast(95)
            val showRowMeta = perLessonDp >= 34f || safeCount <= 3

            return when {
                perLessonDp >= 64f -> AdaptiveRowMetrics(
                    heroHeadlineSp = if (narrow) 16.5f else 18.5f,
                    heroTitleSp = if (narrow) 12.5f else 13.5f,
                    numSp = 13f,
                    timeSp = if (narrow) 11f else 12f,
                    titleSp = if (narrow) 13.5f else 14.5f,
                    roomSp = 10.5f,
                    badgeSp = 9.5f,
                    countdownSp = 9f,
                    showRowMeta = true,
                    showFooter = showFooter,
                    heroContentWidthDp = heroContentWidthDp,
                    rowContentWidthDp = rowContentWidthDp
                )
                perLessonDp >= 42f -> AdaptiveRowMetrics(
                    heroHeadlineSp = if (narrow) 15.5f else 17f,
                    heroTitleSp = if (narrow) 12f else 12.8f,
                    numSp = 12f,
                    timeSp = if (narrow) 10.5f else 11.2f,
                    titleSp = if (narrow) 12.2f else 13f,
                    roomSp = 9.8f,
                    badgeSp = 9f,
                    countdownSp = 8.6f,
                    showRowMeta = true,
                    showFooter = showFooter,
                    heroContentWidthDp = heroContentWidthDp,
                    rowContentWidthDp = rowContentWidthDp
                )
                perLessonDp >= 30f -> AdaptiveRowMetrics(
                    heroHeadlineSp = if (narrow) 14.5f else 16f,
                    heroTitleSp = 11.8f,
                    numSp = 11.2f,
                    timeSp = 10.2f,
                    titleSp = if (narrow) 11.5f else 12.2f,
                    roomSp = 9.2f,
                    badgeSp = 8.5f,
                    countdownSp = 8.2f,
                    showRowMeta = showRowMeta,
                    showFooter = showFooter,
                    heroContentWidthDp = heroContentWidthDp,
                    rowContentWidthDp = rowContentWidthDp
                )
                else -> AdaptiveRowMetrics(
                    heroHeadlineSp = 14f,
                    heroTitleSp = 11.2f,
                    numSp = 10.5f,
                    timeSp = 9.8f,
                    titleSp = 11.2f,
                    roomSp = 8.8f,
                    badgeSp = 8.2f,
                    countdownSp = 8f,
                    showRowMeta = false,
                    showFooter = showFooter,
                    heroContentWidthDp = heroContentWidthDp,
                    rowContentWidthDp = rowContentWidthDp
                )
            }
        }

        private const val COMPACT_MIN_WIDTH_DP = 240
        private const val COMPACT_MIN_HEIGHT_DP = 200

        internal fun isCompactSize(widthDp: Int, heightDp: Int): Boolean {
            if (widthDp <= 0 && heightDp <= 0) return false
            val narrow = widthDp in 1 until COMPACT_MIN_WIDTH_DP
            val short = heightDp in 1 until COMPACT_MIN_HEIGHT_DP
            return narrow || short
        }

        private fun resolveWidgetSizeDp(context: Context, options: Bundle?): Pair<Int, Int> {
            if (options == null) return 300 to 260
            val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            val maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
            val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)

            var widthDp = if (isLandscape) {
                if (maxW > 0) maxW else minW
            } else {
                if (minW > 0) minW else maxW
            }
            var heightDp = if (isLandscape) {
                if (minH > 0) minH else maxH
            } else {
                if (maxH > 0) maxH else minH
            }

            if ((widthDp <= 0 || heightDp <= 0) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                @Suppress("DEPRECATION")
                val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                val first = sizes?.firstOrNull()
                if (first != null) {
                    if (widthDp <= 0) widthDp = first.width.roundToInt()
                    if (heightDp <= 0) heightDp = first.height.roundToInt()
                }
            }
            return (if (widthDp > 0) widthDp else 300) to (if (heightDp > 0) heightDp else 260)
        }

        private fun buildActionBroadcastPendingIntent(
            context: Context,
            appWidgetId: Int,
            action: String,
            requestCodeBase: Int
        ): PendingIntent {
            val intent = Intent(context, LargeScheduleWidgetProvider::class.java).apply {
                this.action = action
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            return PendingIntent.getBroadcast(
                context,
                requestCodeBase + appWidgetId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildStackTemplatePendingIntent(
            context: Context,
            appWidgetId: Int
        ): PendingIntent {
            val intent = Intent(context, LargeScheduleWidgetProvider::class.java).apply {
                action = ACTION_STACK_CLICK
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            return PendingIntent.getBroadcast(context, 7000 + appWidgetId, intent, flags)
        }

        private fun buildLaunchPendingIntent(
            context: Context,
            appWidgetId: Int
        ): PendingIntent {
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context,
                4000 + appWidgetId,
                launchIntent,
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
