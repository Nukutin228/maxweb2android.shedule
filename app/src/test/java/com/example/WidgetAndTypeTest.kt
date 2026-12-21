package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.LessonType
import com.example.data.model.ScheduleLesson
import com.example.util.DateTimeUtils
import com.example.widget.WidgetScheduleStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WidgetAndTypeTest {

    private fun millisAt(year: Int, month1Based: Int, day: Int, hour: Int, minute: Int): Long {
        return Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month1Based - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun lessonTypeShortAbbreviationsMatchRequiredLetters() {
        assertEquals("ЛЕК", LessonType.LECTURE.shortRu)
        assertEquals("П", LessonType.PRACTICE.shortRu)
        assertEquals("Лаб.", LessonType.LAB.shortRu)
    }

    @Test
    fun widgetResolvesUpcomingOngoingAndTomorrowCountdowns() {
        val lessons = listOf(
            ScheduleLesson(
                id = "t1",
                title = "Татарский язык и культура общения",
                lessonType = LessonType.PRACTICE.name,
                dayOfWeek = 4L,
                specificDate = "2026-11-19",
                startTime = "11:20",
                endTime = "12:50",
                room = "Корп. 1 • ауд. 14"
            ),
            ScheduleLesson(
                id = "t2",
                title = "История России",
                lessonType = LessonType.PRACTICE.name,
                dayOfWeek = 4L,
                specificDate = "2026-11-19",
                startTime = "13:50",
                endTime = "15:20",
                room = "1-17б"
            ),
            ScheduleLesson(
                id = "f1",
                title = "Физика, п/г 1",
                lessonType = LessonType.LAB.name,
                dayOfWeek = 5L,
                specificDate = "2026-11-20",
                startTime = "13:50",
                endTime = "15:20",
                room = "3-6а (УДЦ)"
            )
        )

        // 1. 25 minutes before first lesson (10:55 -> 11:20)
        val beforeFirst = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 11, 19, 10, 55)
        )
        assertNotNull(beforeFirst)
        assertEquals("Татарский язык и культура общения", beforeFirst!!.lesson.title)
        assertFalse(beforeFirst.isOngoing)
        assertFalse(beforeFirst.isTomorrow)
        assertFalse(beforeFirst.isBreak)
        assertEquals("До начала: 00:25", beforeFirst.countdownText)

        // 2. Ongoing first lesson with 40 minutes remaining (12:10 -> 12:50)
        val duringFirst = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 11, 19, 12, 10)
        )
        assertNotNull(duringFirst)
        assertEquals("Татарский язык и культура общения", duringFirst!!.lesson.title)
        assertTrue(duringFirst.isOngoing)
        assertFalse(duringFirst.isBreak)
        assertEquals("До конца: 00:40", duringFirst.countdownText)

        // 2b. Between first (ends 12:50) and second (starts 13:50) lessons today -> "До начала: HH:MM", no "Перерыв"
        val duringGapAtStart = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 11, 19, 12, 50)
        )
        assertNotNull(duringGapAtStart)
        assertEquals("История России", duringGapAtStart!!.lesson.title)
        assertFalse(duringGapAtStart.isBreak)
        assertFalse(duringGapAtStart.isOngoing)
        assertEquals("До начала: 01:00", duringGapAtStart.countdownText)

        val duringGapMid = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 11, 19, 13, 15)
        )
        assertNotNull(duringGapMid)
        assertFalse(duringGapMid!!.isBreak)
        assertEquals("До начала: 00:35", duringGapMid.countdownText)

        // 3. After today's last lesson (16:00) -> falls back to tomorrow's Physics lab (21h 50m)
        val afterToday = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 11, 19, 16, 0)
        )
        assertNotNull(afterToday)
        assertEquals("Физика, п/г 1", afterToday!!.lesson.title)
        assertTrue(afterToday.isTomorrow)
        assertEquals(1, afterToday.daysUntil)
        assertEquals("До начала: 21:50", afterToday.countdownText)

        // 4. Multi-day gap (Mon 16:00 -> Thu 11:20 = 67h 20m -> "До начала: 67:20")
        val multiDayGap = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 11, 16, 16, 0)
        )
        assertNotNull(multiDayGap)
        assertFalse(multiDayGap!!.isTomorrow)
        assertEquals(3, multiDayGap.daysUntil)
        assertEquals("До начала: 67:20", multiDayGap.countdownText)
        assertEquals("67:20", DateTimeUtils.formatCountdownHhMm(67 * 60 + 20))

        // 5. Empty schedule returns null
        assertNull(
            WidgetScheduleStore.resolveNextOrCurrentLesson(
                lessons = emptyList(),
                parityOffset = 0,
                nowMillis = millisAt(2026, 11, 19, 10, 0)
            )
        )
    }

    @Test
    fun widgetDaySwitcherFiltersTodayAndTomorrowCleanly() {
        val lessons = listOf(
            ScheduleLesson(
                id = "today1",
                title = "История России",
                lessonType = LessonType.PRACTICE.name,
                dayOfWeek = 4L,
                specificDate = "2026-11-19",
                startTime = "13:50",
                endTime = "15:20",
                room = "1-17б"
            ),
            ScheduleLesson(
                id = "tomorrow1",
                title = "Физика, п/г 1",
                lessonType = LessonType.LAB.name,
                dayOfWeek = 5L,
                specificDate = "2026-11-20",
                startTime = "13:50",
                endTime = "15:20",
                room = "3-6а (УДЦ)"
            ),
            ScheduleLesson(
                id = "tomorrow2",
                title = "Математика",
                lessonType = LessonType.LECTURE.name,
                dayOfWeek = 5L,
                specificDate = "2026-11-20",
                startTime = "17:10",
                endTime = "18:40",
                room = "2-26"
            )
        )

        val now = millisAt(2026, 11, 19, 9, 0)
        val today = WidgetScheduleStore.lessonsForDayOffset(lessons, parityOffset = 0, dayOffset = 0, nowMillis = now)
        val tomorrow = WidgetScheduleStore.lessonsForDayOffset(lessons, parityOffset = 0, dayOffset = 1, nowMillis = now)

        assertEquals(1, today.size)
        assertEquals("История России", today[0].title)
        assertEquals("1 • ауд. 17б", WidgetScheduleStore.formatLocationForWidget(today[0]))

        assertEquals(2, tomorrow.size)
        assertEquals("Физика, п/г 1", tomorrow[0].title)
        assertEquals("Лаб.", tomorrow[0].resolvedType().shortRu)
        assertEquals("3 • ауд. 6а (УДЦ)", WidgetScheduleStore.formatLocationForWidget(tomorrow[0]))
        assertEquals("Математика", tomorrow[1].title)
        assertEquals("ЛЕК", tomorrow[1].resolvedType().shortRu)
        assertEquals("2 • ауд. 26", WidgetScheduleStore.formatLocationForWidget(tomorrow[1]))
    }

    @Test
    fun widgetCacheAndSelectedDayPersistAcrossReads() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sample = listOf(
            ScheduleLesson(
                id = "l1",
                title = "Математика",
                lessonType = LessonType.LECTURE.name,
                dayOfWeek = DateTimeUtils.isoDayOfWeek(millisAt(2026, 11, 20, 12, 0)).toLong(),
                specificDate = "2026-11-20",
                startTime = "17:10",
                endTime = "18:40",
                room = "2 • ауд. 26"
            )
        )

        WidgetScheduleStore.saveCache(context, sample, groupName = "С261-02", parityOffset = 1)
        val loaded = WidgetScheduleStore.loadCache(context)
        assertEquals("С261-02", loaded.groupName)
        assertEquals(1, loaded.parityOffset)
        assertEquals(1, loaded.lessons.size)
        assertEquals("Математика", loaded.lessons[0].title)
        assertEquals("2 • ауд. 26", loaded.lessons[0].room)
        assertEquals("2026-11-20", loaded.lessons[0].specificDate)

        WidgetScheduleStore.setSelectedDayOffset(context, appWidgetId = 42, dayOffset = 1)
        assertEquals(1, WidgetScheduleStore.getSelectedDayOffset(context, appWidgetId = 42))
        WidgetScheduleStore.setSelectedDayOffset(context, appWidgetId = 42, dayOffset = 0)
        assertEquals(0, WidgetScheduleStore.getSelectedDayOffset(context, appWidgetId = 42))
    }

    @Test
    fun formattedLocationStripsLegacyKorpAndWeekOffsetsMatchThreeWeekWindow() {
        val legacy = ScheduleLesson(room = "Корп. 3 • ауд. 6а (УДЦ)")
        assertEquals("3 • ауд. 6а (УДЦ)", legacy.formattedLocation())
        assertEquals("3 • ауд. 6а (УДЦ)", WidgetScheduleStore.formatLocationForWidget(legacy))

        val dash = ScheduleLesson(room = "1-14")
        assertEquals("1 • ауд. 14", dash.formattedLocation())

        val bareBuilding = ScheduleLesson(room = "Корп. 2")
        assertEquals("2", bareBuilding.formattedLocation())

        val now = millisAt(2026, 11, 19, 12, 0)
        assertEquals(-1, DateTimeUtils.weekOffsetFromCurrent(millisAt(2026, 11, 12, 12, 0), now))
        assertEquals(0, DateTimeUtils.weekOffsetFromCurrent(millisAt(2026, 11, 20, 12, 0), now))
        assertEquals(1, DateTimeUtils.weekOffsetFromCurrent(millisAt(2026, 11, 26, 12, 0), now))

        assertTrue(DateTimeUtils.isValidHhMm("9:40"))
        assertEquals("09:40", DateTimeUtils.normalizeHhMm("9:40"))
    }

    @Test
    fun subgroupDetectionAndMinimalWidgetFilteringExcludeOtherSubgroup() {
        val physicsSub1 = ScheduleLesson(
            id = "p1",
            title = "Физика, п/г 1",
            lessonType = LessonType.LAB.name,
            dayOfWeek = 5L,
            specificDate = "2026-11-20",
            startTime = "13:50",
            endTime = "15:20",
            room = "3-6а (УДЦ)"
        )
        val physicsSub2 = ScheduleLesson(
            id = "p2",
            title = "Информатика (2 п/г)",
            lessonType = LessonType.LAB.name,
            dayOfWeek = 5L,
            specificDate = "2026-11-20",
            startTime = "15:30",
            endTime = "17:00",
            room = "2-11"
        )
        val commonMath = ScheduleLesson(
            id = "m1",
            title = "Математика",
            lessonType = LessonType.LECTURE.name,
            dayOfWeek = 5L,
            specificDate = "2026-11-20",
            startTime = "17:10",
            endTime = "18:40",
            room = "2-26"
        )

        assertEquals(1, physicsSub1.extractSubgroupNumber())
        assertEquals(2, physicsSub2.extractSubgroupNumber())
        assertNull(commonMath.extractSubgroupNumber())

        // User in subgroup 2 -> subgroup 1 is dimmed/excluded, subgroup 2 and common lessons are active
        assertTrue(physicsSub1.isOtherSubgroupFor("2"))
        assertFalse(physicsSub2.isOtherSubgroupFor("2"))
        assertFalse(commonMath.isOtherSubgroupFor("2"))
        assertFalse(physicsSub1.isOtherSubgroupFor(""))

        val lessons = listOf(physicsSub1, physicsSub2, commonMath)
        val morning = millisAt(2026, 11, 20, 12, 0)

        val nextForSub2 = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            selectedSubgroup = "2",
            nowMillis = morning
        )
        assertNotNull(nextForSub2)
        assertEquals("Информатика (2 п/г)", nextForSub2!!.lesson.title)

        val nextForSub1 = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            selectedSubgroup = "1",
            nowMillis = morning
        )
        assertNotNull(nextForSub1)
        assertEquals("Физика, п/г 1", nextForSub1!!.lesson.title)

        // Large widget day list must completely hide other-subgroup lessons
        val dayForSub2 = WidgetScheduleStore.lessonsForDayOffset(
            lessons = lessons,
            parityOffset = 0,
            dayOffset = 0,
            selectedSubgroup = "2",
            nowMillis = morning
        )
        assertEquals(2, dayForSub2.size)
        assertFalse(dayForSub2.any { it.title.contains("Физика") })
        assertTrue(dayForSub2.any { it.title.contains("Информатика") })
        assertTrue(dayForSub2.any { it.title.contains("Математика") })

        val dayForSub1 = WidgetScheduleStore.lessonsForDayOffset(
            lessons = lessons,
            parityOffset = 0,
            dayOffset = 0,
            selectedSubgroup = "1",
            nowMillis = morning
        )
        assertEquals(2, dayForSub1.size)
        assertTrue(dayForSub1.any { it.title.contains("Физика") })
        assertFalse(dayForSub1.any { it.title.contains("Информатика") })

        // Additional Russian subgroup notations
        assertEquals(1, ScheduleLesson(title = "Химия, пг 1").extractSubgroupNumber())
        assertEquals(2, ScheduleLesson(title = "Иностранный язык (2-я подгруппа)").extractSubgroupNumber())

        // Compact 2x1 vs expanded 4x1 / 2x2 checks
        assertTrue(com.example.widget.MinimalScheduleWidgetProvider.isCompactSize(widthDp = 160, heightDp = 80))
        assertFalse(com.example.widget.MinimalScheduleWidgetProvider.isCompactSize(widthDp = 320, heightDp = 80))
        assertFalse(com.example.widget.MinimalScheduleWidgetProvider.isCompactSize(widthDp = 160, heightDp = 140))

        // Cache preserves selectedSubgroup
        val context = ApplicationProvider.getApplicationContext<Context>()
        WidgetScheduleStore.saveCache(
            context = context,
            lessons = lessons,
            groupName = "С261-02",
            parityOffset = 0,
            selectedSubgroup = "2"
        )
        assertEquals("2", WidgetScheduleStore.loadCache(context).selectedSubgroup)
    }

    @Test
    fun largeWidgetHidesMetadataWhenCompactAndDaysBetweenMapsPagerWindow() {
        assertTrue(com.example.widget.LargeScheduleWidgetProvider.isCompactSize(widthDp = 210, heightDp = 240))
        assertTrue(com.example.widget.LargeScheduleWidgetProvider.isCompactSize(widthDp = 300, heightDp = 170))
        assertFalse(com.example.widget.LargeScheduleWidgetProvider.isCompactSize(widthDp = 280, heightDp = 240))
        assertFalse(com.example.widget.LargeScheduleWidgetProvider.isCompactSize(widthDp = 0, heightDp = 0))

        val prevMon = millisAt(2026, 11, 9, 0, 0)
        val currThu = millisAt(2026, 11, 19, 14, 0)
        val nextSun = millisAt(2026, 11, 29, 23, 0)
        assertEquals(0, DateTimeUtils.daysBetween(prevMon, prevMon))
        assertEquals(10, DateTimeUtils.daysBetween(prevMon, currThu))
        assertEquals(20, DateTimeUtils.daysBetween(prevMon, nextSun))
    }

    @Test
    fun mergeMaxParseResultsKeepsCurrentAndNextWeekSeparatelyAndGeneratesNextWeekJs() {
        val engine = com.example.data.sync.ScheduleImportEngine()
        val refNow = millisAt(2026, 11, 20, 13, 0) // Friday, current week Nov 16..22, next week Nov 23..29

        val currentWeekRes = com.example.data.sync.ScheduleImportEngine.MaxParseResult(
            lessons = listOf(
                ScheduleLesson(
                    title = "Математика",
                    lessonType = LessonType.LECTURE.name,
                    dayOfWeek = 5L,
                    specificDate = "2026-11-20",
                    startTime = "17:10",
                    endTime = "18:40",
                    room = "2 • ауд. 26"
                )
            ),
            detectedGroup = "С261-02"
        )
        val nextWeekRes = com.example.data.sync.ScheduleImportEngine.MaxParseResult(
            lessons = listOf(
                ScheduleLesson(
                    title = "Физика",
                    lessonType = LessonType.LAB.name,
                    dayOfWeek = 1L,
                    specificDate = "2026-11-23",
                    startTime = "09:40",
                    endTime = "11:10",
                    room = "3 • ауд. 6а"
                ),
                // Duplicate of current week lesson should be deduplicated cleanly
                ScheduleLesson(
                    title = "Математика",
                    lessonType = LessonType.LECTURE.name,
                    dayOfWeek = 5L,
                    specificDate = "2026-11-20",
                    startTime = "17:10",
                    endTime = "18:40",
                    room = "2 • ауд. 26"
                )
            ),
            detectedGroup = null
        )

        val merged = engine.mergeMaxParseResults(
            results = listOf(currentWeekRes, nextWeekRes),
            referenceMillis = refNow
        )
        assertEquals("С261-02", merged.detectedGroup)
        assertEquals(2, merged.lessons.size)
        assertEquals("2026-11-20", merged.lessons[0].specificDate)
        assertEquals("2026-11-23", merged.lessons[1].specificDate)

        val nextWeekJs = com.example.data.sync.MaxBackgroundWebSyncService.buildAutoOpenWeekJs(
            targetWeekOffset = 1,
            referenceMillis = refNow
        )
        assertTrue(nextWeekJs.contains("23 ноябр"))
        assertTrue(nextWeekJs.contains("2026-11-23"))
        assertTrue(nextWeekJs.contains("след"))
    }

    @Test
    fun materialYouWidgetColorsAndBadgesResolveCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val colorIds = listOf(
            R.color.widget_card_bg,
            R.color.widget_card_border,
            R.color.widget_row_bg,
            R.color.widget_row_active_bg,
            R.color.widget_pill_active_bg,
            R.color.widget_on_pill_active,
            R.color.widget_capsule_tomorrow_bg,
            R.color.widget_on_capsule_tomorrow,
            R.color.widget_countdown_next_bg,
            R.color.widget_on_countdown_next,
            R.color.widget_countdown_live_bg,
            R.color.widget_on_countdown_live,
            R.color.widget_text_primary,
            R.color.widget_text_accent,
            WidgetScheduleStore.badgeTextColorResFor(LessonType.LECTURE),
            WidgetScheduleStore.badgeTextColorResFor(LessonType.PRACTICE),
            WidgetScheduleStore.badgeTextColorResFor(LessonType.LAB),
            WidgetScheduleStore.badgeTextColorResFor(LessonType.OTHER)
        )
        colorIds.forEach { resId ->
            val resolved = androidx.core.content.ContextCompat.getColor(context, resId)
            assertTrue("Expected opaque color for $resId", (resolved ushr 24) == 0xFF)
        }
        assertEquals("Настройки", context.getString(R.string.nav_profile))
    }

    @Test
    fun customLessonTypeAndWidgetScrollModesPersistCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val zachet = ScheduleLesson(
            id = "z1",
            title = "Философия",
            lessonType = LessonType.EXAM.name,
            customLessonType = "Зачёт",
            dayOfWeek = 2L,
            specificDate = "2026-11-24",
            startTime = "09:40",
            endTime = "11:10",
            room = "1-202"
        )
        assertEquals("Зачёт", zachet.resolvedTypeLabel())
        assertEquals("Зачёт", zachet.resolvedTypeShortRu())

        val fallback = ScheduleLesson(
            title = "Алгебра",
            lessonType = LessonType.LECTURE.name,
            customLessonType = "   "
        )
        assertEquals("Лекция", fallback.resolvedTypeLabel())
        assertEquals("ЛЕК", fallback.resolvedTypeShortRu())

        WidgetScheduleStore.saveCache(
            context = context,
            lessons = listOf(zachet),
            groupName = "С261-02",
            parityOffset = 0
        )
        val reloaded = WidgetScheduleStore.loadCache(context)
        assertEquals("Зачёт", reloaded.lessons.first().customLessonType)
        assertEquals("Зачёт", reloaded.lessons.first().resolvedTypeShortRu())

        // All 3 scroll modes persist cleanly
        assertEquals(com.example.data.model.WidgetScrollMode.FEED, WidgetScheduleStore.getWidgetScrollMode(context))
        for (mode in com.example.data.model.WidgetScrollMode.entries) {
            WidgetScheduleStore.setWidgetScrollMode(context, mode)
            assertEquals(mode, WidgetScheduleStore.getWidgetScrollMode(context))
        }
        WidgetScheduleStore.setWidgetScrollMode(context, com.example.data.model.WidgetScrollMode.FEED)

        // Buttons mode day shifting & relative Russian labels
        assertEquals("Позавчера", WidgetScheduleStore.relativeDayButtonLabel(-2))
        assertEquals("Вчера", WidgetScheduleStore.relativeDayButtonLabel(-1))
        assertEquals("Сегодня", WidgetScheduleStore.relativeDayButtonLabel(0))
        assertEquals("Завтра", WidgetScheduleStore.relativeDayButtonLabel(1))
        assertEquals("Послезавтра", WidgetScheduleStore.relativeDayButtonLabel(2))
        assertEquals("Через 3 дня", WidgetScheduleStore.relativeDayButtonLabel(3))
        assertEquals("Через 5 дней", WidgetScheduleStore.relativeDayButtonLabel(5))
        assertEquals("3 дня назад", WidgetScheduleStore.relativeDayButtonLabel(-3))

        WidgetScheduleStore.setSelectedDayOffset(context, 42, 0)
        assertEquals(1, WidgetScheduleStore.shiftSelectedDayOffset(context, 42, +1))
        assertEquals(0, WidgetScheduleStore.shiftSelectedDayOffset(context, 42, -1))
        assertEquals(-1, WidgetScheduleStore.shiftSelectedDayOffset(context, 42, -1))
        WidgetScheduleStore.clearWidgetDayOffset(context, 42)
        assertEquals(0, WidgetScheduleStore.getSelectedDayOffset(context, 42))
    }

    @Test
    fun maxWebAutoOpenScriptGuardsAgainstSearchAndInfoLoop() {
        val js = com.example.data.sync.MaxBackgroundWebSyncService.MAX_WEB_AUTO_OPEN_WIDGET_JS
        // Must match "Посмотреть в приложении" (stem "приложени", not just "приложение")
        assertTrue(js.contains("посмотреть\\s+в\\s+приложени"))
        assertTrue(js.contains("/приложени/i"))
        // Must explicitly exclude Search / Profile / Info / Главное меню toolbar buttons
        assertTrue(js.contains("forbiddenBtnRegex"))
        assertTrue(js.contains("главное\\s+меню"))
        // Must detect being inside bot chat and never fall through to chat header click
        assertTrue(js.contains("isInsideBotChat"))
        assertTrue(js.contains("WAITING_IN_BOT_CHAT"))
        // Must recover if Bot Info screen or in-chat search is accidentally open
        assertTrue(js.contains("EXITED_BOT_INFO"))
        assertTrue(js.contains("CLOSED_SEARCH"))
        // Must notify both background/connect bridge and MAX tab bridge
        assertTrue(js.contains("VuzMaxBridge"))
        assertTrue(js.contains("VuzMaxTabBridge"))
        // Must fall back to searching vuz_schedule_bot if chat scrolled out of view and match search result rows
        assertTrue(js.contains("SEARCHED_BOT_IN_CHATS"))
        assertTrue(js.contains("cr.top < 28"))
        assertTrue(js.contains("TouchEvent"))
    }

    @Test
    fun timelineWidgetAdaptiveMetricsTickerAndCountdownTransitionWorkCleanly() {
        // 1. Adaptive font scaling shrinks smoothly as lesson count grows so zero space is wasted
        val roomyTwoLessons = com.example.widget.LargeScheduleWidgetProvider.computeRowMetrics(
            widthDp = 310,
            heightDp = 300,
            visibleCount = 2
        )
        val denseFiveLessons = com.example.widget.LargeScheduleWidgetProvider.computeRowMetrics(
            widthDp = 310,
            heightDp = 300,
            visibleCount = 5
        )
        assertTrue(roomyTwoLessons.titleSp > denseFiveLessons.titleSp)
        assertTrue(roomyTwoLessons.showRowMeta)
        assertFalse(roomyTwoLessons.shouldUseTicker("Физика"))

        // Long title triggers continuous horizontal ViewFlipper marquee with exact measured width
        val veryLongTitle = "Очень длинное название учебной дисциплины по теоретической и прикладной механике конструкций"
        assertTrue(denseFiveLessons.shouldUseTicker(veryLongTitle))
        assertTrue(roomyTwoLessons.shouldUseTicker(veryLongTitle))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val measuredWidthDp = com.example.widget.LargeScheduleWidgetProvider.measureTextWidthDp(
            context = context,
            text = veryLongTitle,
            textSizeSp = denseFiveLessons.titleSp
        )
        assertTrue(measuredWidthDp > denseFiveLessons.rowContentWidthDp)

        // 2. Inline countdown pill transitions automatically from Lesson 0 -> Lesson 1 -> Tomorrow Lesson 0
        val lesson0 = ScheduleLesson(
            id = "l0",
            title = "Элективные курсы по физкультуре",
            lessonType = LessonType.PRACTICE.name,
            dayOfWeek = 5L,
            specificDate = "2026-12-11",
            startTime = "13:50",
            endTime = "15:20",
            room = ""
        )
        val lesson1 = ScheduleLesson(
            id = "l1",
            title = "Теоретическая механика",
            lessonType = LessonType.PRACTICE.name,
            dayOfWeek = 5L,
            specificDate = "2026-12-11",
            startTime = "15:30",
            endTime = "17:00",
            room = "3-3 (УДЦ)"
        )
        val tomorrow0 = ScheduleLesson(
            id = "t0",
            title = "Физика",
            lessonType = LessonType.LAB.name,
            dayOfWeek = 6L,
            specificDate = "2026-12-12",
            startTime = "09:40",
            endTime = "11:10",
            room = "3-6а"
        )
        val allLessons = listOf(lesson0, lesson1, tomorrow0)

        // Full lesson type names used across app and widgets
        assertEquals("Практика", lesson0.resolvedTypeLabel())
        assertEquals("Лабораторная", tomorrow0.resolvedTypeLabel())

        // 13:30 (20 min before lesson0) -> attaches to lesson0 ONLY
        val beforeFirst = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = allLessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 12, 11, 13, 30)
        )
        assertTrue(WidgetScheduleStore.matchesCountdownTarget(lesson0, beforeFirst, dayOffset = 0))
        assertFalse(WidgetScheduleStore.matchesCountdownTarget(lesson1, beforeFirst, dayOffset = 0))
        assertFalse(WidgetScheduleStore.matchesCountdownTarget(tomorrow0, beforeFirst, dayOffset = 1))

        // 14:30 (during lesson0) -> stays on lesson0 with live remaining countdown
        val duringFirst = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = allLessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 12, 11, 14, 30)
        )
        assertTrue(duringFirst!!.isOngoing)
        assertTrue(WidgetScheduleStore.matchesCountdownTarget(lesson0, duringFirst, dayOffset = 0))
        assertFalse(WidgetScheduleStore.matchesCountdownTarget(lesson1, duringFirst, dayOffset = 0))

        // 15:25 (between lesson0 and lesson1) -> moves to lesson1 with "До начала: 00:05" (no "Перерыв")
        val betweenLessons = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = allLessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 12, 11, 15, 25)
        )
        assertFalse(betweenLessons!!.isBreak)
        assertEquals("До начала: 00:05", betweenLessons.countdownText)
        assertFalse(WidgetScheduleStore.matchesCountdownTarget(lesson0, betweenLessons, dayOffset = 0))
        assertTrue(WidgetScheduleStore.matchesCountdownTarget(lesson1, betweenLessons, dayOffset = 0))

        // 17:30 (after today's classes) -> moves to tomorrow0 when viewing Tomorrow tab or Tomorrow date page
        val todayStart = DateTimeUtils.startOfDayMillis(millisAt(2026, 12, 11, 17, 30))
        val tomorrowStart = DateTimeUtils.shiftDays(todayStart, 1)
        val afterToday = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = allLessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 12, 11, 17, 30)
        )
        assertTrue(afterToday!!.isTomorrow)
        assertFalse(WidgetScheduleStore.matchesCountdownTarget(lesson1, afterToday, dayOffset = 0))
        assertTrue(WidgetScheduleStore.matchesCountdownTarget(tomorrow0, afterToday, dayOffset = 1))
        assertFalse(WidgetScheduleStore.matchesCountdownTargetForDate(lesson1, afterToday, todayStart, todayStart))
        assertTrue(WidgetScheduleStore.matchesCountdownTargetForDate(tomorrow0, afterToday, tomorrowStart, todayStart))
    }

    @Test
    fun largeAndMinimalWidgetRemoteViewsInflateAndApplyWithoutActionException() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val parent = android.widget.FrameLayout(context)
        val now = millisAt(2026, 12, 11, 13, 30)
        val sampleLessons = listOf(
            ScheduleLesson(
                id = "w0",
                title = "Элективные курсы по физической культуре и спорту в высшей школе",
                lessonType = LessonType.PRACTICE.name,
                dayOfWeek = 5L,
                specificDate = "2026-12-11",
                startTime = "13:50",
                endTime = "15:20",
                room = ""
            ),
            ScheduleLesson(
                id = "w1",
                title = "Теоретическая механика",
                lessonType = LessonType.LECTURE.name,
                dayOfWeek = 5L,
                specificDate = "2026-12-11",
                startTime = "15:30",
                endTime = "17:00",
                room = "3-3 (УДЦ)"
            ),
            ScheduleLesson(
                id = "w2",
                title = "Инженерная графика",
                lessonType = LessonType.LAB.name,
                dayOfWeek = 5L,
                specificDate = "2026-12-11",
                startTime = "17:10",
                endTime = "18:40",
                room = "2-14"
            ),
            ScheduleLesson(
                id = "w3",
                title = "Философия",
                lessonType = LessonType.EXAM.name,
                customLessonType = "Зачёт",
                dayOfWeek = 5L,
                specificDate = "2026-12-11",
                startTime = "18:50",
                endTime = "20:20",
                room = "1-202"
            ),
            ScheduleLesson(
                id = "w4",
                title = "Основы российской государственности и права",
                lessonType = LessonType.SEMINAR.name,
                dayOfWeek = 5L,
                specificDate = "2026-12-11",
                startTime = "20:30",
                endTime = "22:00",
                room = "1-101"
            )
        )
        val populatedCache = com.example.widget.WidgetScheduleCache(
            lessons = sampleLessons,
            groupName = "С261-02",
            parityOffset = 0,
            selectedSubgroup = "",
            updatedAtMillis = now
        )
        val emptyCache = populatedCache.copy(lessons = emptyList())

        val expectedLabels = mapOf(
            -2 to "Позавчера",
            -1 to "Вчера",
            0 to "Сегодня",
            1 to "Завтра",
            2 to "Послезавтра",
            3 to "Через 3 дня",
            4 to "Через 4 дня",
            5 to "Через 5 дней",
            6 to "Через 6 дней"
        )

        for (mode in com.example.data.model.WidgetScrollMode.entries) {
            // 1. Top-level RemoteViews for each scroll mode (normal + forceResetToToday)
            val largeRoot = com.example.widget.LargeScheduleWidgetProvider.buildRemoteViews(
                context = context,
                appWidgetId = 10,
                cache = populatedCache,
                dayOffset = 1,
                scrollMode = mode,
                widthDp = 280,
                heightDp = 260,
                nowMillis = now,
                resetNonce = 0L,
                forceResetToToday = false
            )
            val inflatedRoot = largeRoot.apply(context, parent)
            assertNotNull(inflatedRoot)

            val largeRootReset = com.example.widget.LargeScheduleWidgetProvider.buildRemoteViews(
                context = context,
                appWidgetId = 10,
                cache = populatedCache,
                dayOffset = 1,
                scrollMode = mode,
                widthDp = 280,
                heightDp = 260,
                nowMillis = now,
                resetNonce = 1L,
                forceResetToToday = true
            )
            val inflatedReset = largeRootReset.apply(context, parent)
            assertNotNull(inflatedReset)

            if (mode == com.example.data.model.WidgetScrollMode.BUTTONS) {
                assertEquals(
                    android.view.View.VISIBLE,
                    inflatedRoot.findViewById<android.view.View>(R.id.widget_card_prev_btn).visibility
                )
                assertEquals(
                    android.view.View.VISIBLE,
                    inflatedRoot.findViewById<android.view.View>(R.id.widget_card_next_btn).visibility
                )
                assertEquals(
                    "Завтра",
                    inflatedRoot.findViewById<android.widget.TextView>(R.id.widget_card_today_btn).text.toString()
                )
                assertEquals(
                    "Сегодня",
                    inflatedReset.findViewById<android.widget.TextView>(R.id.widget_card_today_btn).text.toString()
                )
                assertEquals(
                    android.view.View.GONE,
                    inflatedRoot.findViewById<android.view.View>(R.id.widget_large_stack_pos).visibility
                )
            }

            // 2. All 9 day pages for this mode (Позавчера .. Сегодня .. +6 дней)
            WidgetScheduleStore.FEED_DAY_OFFSETS.forEachIndexed { feedIdx, dayOffset ->
                val cardViews = com.example.widget.LargeScheduleWidgetProvider.buildDayCardRemoteViews(
                    context = context,
                    appWidgetId = 10,
                    cache = populatedCache,
                    dayOffset = dayOffset,
                    scrollMode = mode,
                    widthDp = 280,
                    heightDp = 260,
                    nowMillis = now
                )
                val inflatedCard = cardViews.apply(context, parent)
                assertNotNull(inflatedCard)

                val todayBtn = inflatedCard.findViewById<android.widget.TextView>(R.id.widget_card_today_btn)
                val stackPos = inflatedCard.findViewById<android.widget.TextView>(R.id.widget_large_stack_pos)
                assertEquals(expectedLabels[dayOffset], todayBtn.text.toString())

                if (mode != com.example.data.model.WidgetScrollMode.BUTTONS) {
                    val expectedArrow = when (feedIdx) {
                        0 -> "↓"
                        WidgetScheduleStore.STACK_DAYS_COUNT - 1 -> "↑"
                        else -> "↕"
                    }
                    assertEquals("$expectedArrow ${feedIdx + 1}/${WidgetScheduleStore.STACK_DAYS_COUNT}", stackPos.text.toString())
                    assertEquals(
                        android.view.View.GONE,
                        inflatedCard.findViewById<android.view.View>(R.id.widget_card_prev_btn).visibility
                    )
                }

                if (dayOffset == 0) {
                    val row0 = inflatedCard.findViewById<android.view.View>(R.id.widget_row_0)
                    val row1 = inflatedCard.findViewById<android.view.View>(R.id.widget_row_1)
                    assertNotNull(row0.background)
                    assertNotNull(row1.background)
                    assertEquals("1", inflatedCard.findViewById<android.widget.TextView>(R.id.widget_row_0_num).text.toString())
                    assertEquals("2", inflatedCard.findViewById<android.widget.TextView>(R.id.widget_row_1_num).text.toString())
                    assertEquals("ДО НАЧАЛА: 00:20", inflatedCard.findViewById<android.widget.TextView>(R.id.widget_hero_headline).text.toString())
                    assertEquals("Практика", inflatedCard.findViewById<android.widget.TextView>(R.id.widget_hero_type).text.toString())
                    // Continuous marquee holds full untruncated title in both flipper children
                    val ticker0 = inflatedCard.findViewById<android.view.View>(R.id.widget_row_0_title_ticker)
                    assertEquals(android.view.View.VISIBLE, ticker0.visibility)
                    assertEquals(
                        "Элективные курсы по физической культуре и спорту в высшей школе",
                        inflatedCard.findViewById<android.widget.TextView>(R.id.widget_row_0_title_part1).text.toString()
                    )
                    val badge0 = inflatedCard.findViewById<android.widget.TextView>(R.id.widget_row_0_type)
                    assertEquals("Практика", badge0.text.toString())
                    val badge3 = inflatedCard.findViewById<android.widget.TextView>(R.id.widget_row_3_type)
                    assertEquals("Зачёт", badge3.text.toString())
                }
            }

            // 2b. Ongoing lesson on Today receives its highlighted active frame & Hero card headline
            val ongoingCard = com.example.widget.LargeScheduleWidgetProvider.buildDayCardRemoteViews(
                context = context,
                appWidgetId = 10,
                cache = populatedCache,
                dayOffset = 0,
                scrollMode = mode,
                widthDp = 280,
                heightDp = 260,
                nowMillis = millisAt(2026, 12, 11, 14, 30)
            ).apply(context, parent)
            assertNotNull(ongoingCard.findViewById<android.view.View>(R.id.widget_row_0).background)
            assertEquals(
                "ДО КОНЦА: 00:50",
                ongoingCard.findViewById<android.widget.TextView>(R.id.widget_hero_headline).text.toString()
            )
            assertEquals(
                "До конца: 00:50",
                ongoingCard.findViewById<android.widget.TextView>(R.id.widget_row_0_countdown).text.toString()
            )

            // 3. Empty day page (including past day -1 without countdown pill)
            val largeEmptyCard = com.example.widget.LargeScheduleWidgetProvider.buildDayCardRemoteViews(
                context = context,
                appWidgetId = 11,
                cache = emptyCache,
                dayOffset = -1,
                scrollMode = mode,
                widthDp = 220,
                heightDp = 180,
                nowMillis = now
            )
            val inflatedEmpty = largeEmptyCard.apply(context, parent)
            assertNotNull(inflatedEmpty)
            assertEquals("Вчера", inflatedEmpty.findViewById<android.widget.TextView>(R.id.widget_card_today_btn).text.toString())
        }

        // 4. Minimal widget: expanded (triggers ticker for long lesson 0) + compact 2x1
        val minExpanded = com.example.widget.MinimalScheduleWidgetProvider.buildRemoteViews(
            context = context,
            appWidgetId = 12,
            cache = populatedCache,
            widthDp = 300,
            heightDp = 96,
            nowMillis = now
        )
        val inflatedMinExp = minExpanded.apply(context, parent)
        assertNotNull(inflatedMinExp)
        assertEquals(
            "Практика",
            inflatedMinExp.findViewById<android.widget.TextView>(R.id.widget_min_type_badge).text.toString()
        )

        val minCompact = com.example.widget.MinimalScheduleWidgetProvider.buildRemoteViews(
            context = context,
            appWidgetId = 13,
            cache = populatedCache,
            widthDp = 160,
            heightDp = 80,
            nowMillis = now
        )
        assertNotNull(minCompact.apply(context, parent))

        // 5. Past days never show live countdown, and feed index mapping is exact
        val nextState = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = sampleLessons,
            parityOffset = 0,
            nowMillis = now
        )
        assertFalse(WidgetScheduleStore.matchesCountdownTarget(sampleLessons.first(), nextState, dayOffset = -1))
        assertFalse(WidgetScheduleStore.matchesCountdownTarget(sampleLessons.first(), nextState, dayOffset = -2))
        assertEquals(WidgetScheduleStore.TODAY_FEED_INDEX, WidgetScheduleStore.feedIndexForDayOffset(0))
        assertEquals(0, WidgetScheduleStore.dayOffsetForFeedIndex(WidgetScheduleStore.TODAY_FEED_INDEX))
        assertEquals(-2, WidgetScheduleStore.dayOffsetForFeedIndex(0))
        assertEquals(-1, WidgetScheduleStore.dayOffsetForFeedIndex(1))

        // 6. Stack reset nonce & feed init timestamp increment cleanly and clear on widget deletion
        val startNonce = WidgetScheduleStore.getStackResetNonce(context, 77)
        val nextNonce = WidgetScheduleStore.incrementStackResetNonce(context, 77)
        assertEquals(startNonce + 1L, nextNonce)
        WidgetScheduleStore.markFeedInitNow(context, 77, now)
        assertEquals(now, WidgetScheduleStore.getFeedInitAt(context, 77))
        WidgetScheduleStore.clearWidgetDayOffset(context, 77)
        assertEquals(0L, WidgetScheduleStore.getStackResetNonce(context, 77))
        assertEquals(0L, WidgetScheduleStore.getFeedInitAt(context, 77))
    }
}
