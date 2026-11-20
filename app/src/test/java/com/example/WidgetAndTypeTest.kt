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
        assertEquals("Л", LessonType.LECTURE.shortRu)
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
        assertEquals("До начала 25 мин", beforeFirst.countdownText)

        // 2. Ongoing first lesson with 40 minutes remaining (12:10 -> 12:50)
        val duringFirst = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 11, 19, 12, 10)
        )
        assertNotNull(duringFirst)
        assertEquals("Татарский язык и культура общения", duringFirst!!.lesson.title)
        assertTrue(duringFirst.isOngoing)
        assertEquals("До конца 40 мин", duringFirst.countdownText)

        // 3. After today's last lesson (16:00) -> falls back to tomorrow's Physics lab
        val afterToday = WidgetScheduleStore.resolveNextOrCurrentLesson(
            lessons = lessons,
            parityOffset = 0,
            nowMillis = millisAt(2026, 11, 19, 16, 0)
        )
        assertNotNull(afterToday)
        assertEquals("Физика, п/г 1", afterToday!!.lesson.title)
        assertTrue(afterToday.isTomorrow)
        assertTrue(afterToday.countdownText.startsWith("Завтра • до начала"))

        // 4. Empty schedule returns null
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
        assertEquals("Л", tomorrow[1].resolvedType().shortRu)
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
}
