package com.example.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.example.data.model.WidgetScrollMode

/**
 * Fallback RemoteViewsService for Android 7–11 (API 24–30) supporting both FEED (ListView)
 * and STACK (StackView) widget scroll modes. On Android 12+ (API 31+), the widget uses
 * synchronous RemoteViews.RemoteCollectionItems directly without IPC service binding delay.
 */
class ScheduleDayStackService : RemoteViewsService() {

    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val appWidgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        val widthDp = intent.getIntExtra(EXTRA_WIDTH_DP, 300)
        val heightDp = intent.getIntExtra(EXTRA_HEIGHT_DP, 260)
        val scrollMode = WidgetScrollMode.fromRaw(intent.getStringExtra(EXTRA_SCROLL_MODE))
        return DayFeedFactory(
            context = applicationContext,
            appWidgetId = appWidgetId,
            widthDp = widthDp,
            heightDp = heightDp,
            scrollMode = scrollMode
        )
    }

    private class DayFeedFactory(
        private val context: Context,
        private val appWidgetId: Int,
        private val widthDp: Int,
        private val heightDp: Int,
        private var scrollMode: WidgetScrollMode
    ) : RemoteViewsFactory {

        private var cache: WidgetScheduleCache = WidgetScheduleStore.loadCache(context)
        private var resetNonce: Long = WidgetScheduleStore.getStackResetNonce(context, appWidgetId)
        private var nowMillis: Long = System.currentTimeMillis()

        override fun onCreate() {
            reloadState()
        }

        override fun onDataSetChanged() {
            reloadState()
        }

        private fun reloadState() {
            cache = WidgetScheduleStore.loadCache(context)
            scrollMode = WidgetScheduleStore.getWidgetScrollMode(context)
            resetNonce = WidgetScheduleStore.getStackResetNonce(context, appWidgetId)
            nowMillis = System.currentTimeMillis()
        }

        override fun onDestroy() = Unit

        override fun getCount(): Int = WidgetScheduleStore.STACK_DAYS_COUNT

        override fun getViewAt(position: Int): RemoteViews {
            val dayOffset = WidgetScheduleStore.dayOffsetForFeedIndex(position)
            return LargeScheduleWidgetProvider.buildDayCardRemoteViews(
                context = context,
                appWidgetId = appWidgetId,
                cache = cache,
                dayOffset = dayOffset,
                scrollMode = scrollMode,
                widthDp = widthDp,
                heightDp = heightDp,
                nowMillis = nowMillis
            )
        }

        override fun getLoadingView(): RemoteViews? = null

        override fun getViewTypeCount(): Int = 1

        override fun getItemId(position: Int): Long = resetNonce * 100L + position

        override fun hasStableIds(): Boolean = true
    }

    companion object {
        const val EXTRA_WIDTH_DP = "extra_stack_width_dp"
        const val EXTRA_HEIGHT_DP = "extra_stack_height_dp"
        const val EXTRA_SCROLL_MODE = "extra_scroll_mode"
    }
}
