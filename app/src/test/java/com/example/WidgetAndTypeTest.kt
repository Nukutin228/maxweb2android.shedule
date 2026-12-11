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
        assertEquals("00:00:25", beforeFirst.countdownText)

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
        assertEquals("00:00:40", duringFirst.countdownText)

        // 2b. Break between first (ends 12:50) and second (starts 13:50) lessons today
        val duringBreakAtStart = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 11, 19, 12, 50)
        )
        assertNotNull(duringBreakAtStart)
        assertEquals("История России", duringBreakAtStart!!.lesson.title)
        assertTrue(duringBreakAtStart.isBreak)
        assertFalse(duringBreakAtStart.isOngoing)
        assertEquals("Перерыв 01:00", duringBreakAtStart.countdownText)

        val duringBreakMid = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 11, 19, 13, 15)
        )
        assertNotNull(duringBreakMid)
        assertTrue(duringBreakMid!!.isBreak)
        assertEquals("Перерыв 00:35", duringBreakMid.countdownText)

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
        assertEquals("00:21:50", afterToday.countdownText)

        // 4. Multi-day weekend gap (Tue 16:00 -> Thu 11:20 = 1d 19h 20m -> 01:19:20, or Mon 16:00 -> Thu 11:20 = 02:19:20)
        val multiDayGap = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 11, 16, 16, 0)
        )
        assertNotNull(multiDayGap)
        assertFalse(multiDayGap!!.isTomorrow)
        assertEquals(3, multiDayGap.daysUntil)
        assertEquals("02:19:20", multiDayGap.countdownText)
        assertEquals("02:17:40", DateTimeUtils.formatCountdownDdHhMm(2 * 24 * 60 + 17 * 60 + 40))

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
            WidgetScheduleStore.badgeTextColorResFor(LessonType.OTHER),
            WidgetScheduleStore.badgeTextColorResFor(LessonType.LECTURE, com.example.data.model.WidgetThemeStyle.LIQUID_GLASS),
            WidgetScheduleStore.badgeTextColorResFor(LessonType.PRACTICE, com.example.data.model.WidgetThemeStyle.LIQUID_GLASS),
            WidgetScheduleStore.badgeTextColorResFor(LessonType.LAB, com.example.data.model.WidgetThemeStyle.LIQUID_GLASS),
            WidgetScheduleStore.badgeTextColorResFor(LessonType.OTHER, com.example.data.model.WidgetThemeStyle.LIQUID_GLASS)
        )
        colorIds.forEach { resId ->
            val resolved = androidx.core.content.ContextCompat.getColor(context, resId)
            assertTrue("Expected opaque color for $resId", (resolved ushr 24) == 0xFF)
        }
        assertEquals("Настройки", context.getString(R.string.nav_profile))
    }

    @Test
    fun customLessonTypeAndLiquidGlassStylePersistAndRenderCleanly() {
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

        assertEquals(com.example.data.model.WidgetThemeStyle.MATERIAL_YOU, WidgetScheduleStore.getWidgetStyle(context))
        WidgetScheduleStore.setWidgetStyle(context, com.example.data.model.WidgetThemeStyle.LIQUID_GLASS)
        assertEquals(com.example.data.model.WidgetThemeStyle.LIQUID_GLASS, WidgetScheduleStore.getWidgetStyle(context))
        WidgetScheduleStore.setWidgetStyle(context, com.example.data.model.WidgetThemeStyle.MATERIAL_YOU)

        val backdrop = com.example.widget.WidgetGlassRenderer.createBackdropBitmap(widthDp = 320, heightDp = 120)
        assertTrue(backdrop.width in 210..460)
        assertTrue(backdrop.height in 108..420)
        // Verify pure achromatic colorless glass (R == G == B, zero blue tint) and translucent center
        val centerPixel = backdrop.getPixel(backdrop.width / 2, backdrop.height / 2)
        val centerA = android.graphics.Color.alpha(centerPixel)
        val centerR = android.graphics.Color.red(centerPixel)
        val centerG = android.graphics.Color.green(centerPixel)
        val centerB = android.graphics.Color.blue(centerPixel)
        assertTrue("Center should be semi-transparent so wallpaper shines through", centerA in 80..170)
        assertEquals(centerR, centerG)
        assertEquals(centerG, centerB)
        backdrop.recycle()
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
    fun timelineWidgetAdaptiveMetricsMarqueeAndCountdownTransitionWorkCleanly() {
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
        assertTrue(roomyTwoLessons.allowTwoLineTitle)
        assertFalse(roomyTwoLessons.shouldUseMarquee("Элективные курсы по физкультуре"))
        assertFalse(denseFiveLessons.allowTwoLineTitle)
        assertTrue(denseFiveLessons.shouldUseMarquee("Элективные курсы по физкультуре"))

        // Even with 2 roomy lessons, an extra-long discipline name activates TV-ticker marquee
        assertTrue(
            roomyTwoLessons.shouldUseMarquee(
                "Очень длинное название учебной дисциплины по теоретической и прикладной механике конструкций"
            )
        )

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

        // Full lesson type names used in widgets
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

        // 15:25 (break between lesson0 and lesson1) -> moves to lesson1 with "Перерыв 00:05"
        val duringBreak = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = allLessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 12, 11, 15, 25)
        )
        assertTrue(duringBreak!!.isBreak)
        assertEquals("Перерыв 00:05", duringBreak.countdownText)
        assertFalse(WidgetScheduleStore.matchesCountdownTarget(lesson0, duringBreak, dayOffset = 0))
        assertTrue(WidgetScheduleStore.matchesCountdownTarget(lesson1, duringBreak, dayOffset = 0))

        // 17:30 (after today's classes) -> moves to tomorrow0 when viewing Tomorrow tab
        val afterToday = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = allLessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 12, 11, 17, 30)
        )
        assertTrue(afterToday!!.isTomorrow)
        assertFalse(WidgetScheduleStore.matchesCountdownTarget(lesson1, afterToday, dayOffset = 0))
        assertTrue(WidgetScheduleStore.matchesCountdownTarget(tomorrow0, afterToday, dayOffset = 1))
    }
}
