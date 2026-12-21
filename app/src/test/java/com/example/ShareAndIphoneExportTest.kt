package com.example

import com.example.data.firebase.VuzFirestoreRepository
import com.example.data.model.LessonType
import com.example.data.model.ScheduleLesson
import com.example.data.sync.MaxBackgroundWebSyncService
import com.example.util.IphoneExportHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShareAndIphoneExportTest {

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

    private fun sampleLessons(): List<ScheduleLesson> = listOf(
        ScheduleLesson(
            id = "l1",
            title = "Высшая математика, п/г 1",
            lessonType = LessonType.LECTURE.name,
            dayOfWeek = 4L,
            specificDate = "2026-11-19",
            startTime = "09:40",
            endTime = "11:10",
            room = "2-26",
            teacher = "Иванов И.И."
        ),
        ScheduleLesson(
            id = "l2",
            title = "Физика </script>, п/г 2",
            lessonType = LessonType.LAB.name,
            dayOfWeek = 4L,
            specificDate = "2026-11-19",
            startTime = "11:20",
            endTime = "12:50",
            room = "3-6а",
            teacher = "Петрова А.В."
        )
    )

    @Test
    fun icsExportBuildsValidCalendarAndRespectsSubgroupFilter() {
        val refMillis = millisAt(2026, 11, 19, 10, 0)
        val ics = IphoneExportHelper.buildIcsCalendar(
            lessons = sampleLessons(),
            groupName = "С261-02",
            parityOffset = 0,
            selectedSubgroup = "1",
            reminderMinutesBefore = 20,
            referenceMillis = refMillis
        )

        assertTrue(ics.contains("BEGIN:VCALENDAR"))
        assertTrue(ics.contains("END:VCALENDAR"))
        assertTrue(ics.contains("X-WR-CALNAME:Пары • С261-02"))
        assertTrue(ics.contains("SUMMARY:[Лекция] Высшая математика\\, п/г 1"))
        assertTrue(ics.contains("DTSTART:20261119T094000"))
        assertTrue(ics.contains("DTEND:20261119T111000"))
        assertTrue(ics.contains("LOCATION:2-26"))
        assertTrue(ics.contains("TRIGGER:-PT20M"))
        // Subgroup 2 lesson must be excluded when selectedSubgroup = "1"
        assertFalse(ics.contains("Петрова А.В."))
    }

    @Test
    fun htmlExportBuildsStandaloneIphoneWebAppWithSafeJsonEscaping() {
        val refMillis = millisAt(2026, 11, 19, 10, 0)
        val html = IphoneExportHelper.buildIphoneHtmlSchedule(
            lessons = sampleLessons(),
            groupName = "С261-02",
            universityName = "Казанский ГАУ",
            parityOffset = 0,
            selectedSubgroup = "1",
            referenceMillis = refMillis
        )

        assertTrue(html.contains("apple-mobile-web-app-capable"))
        assertTrue(html.contains("С261-02"))
        assertTrue(html.contains("Казанский ГАУ"))
        assertTrue(html.contains("const DATA = "))
        // Raw closing </script> inside lesson title must be escaped as <\/script>
        assertFalse(html.contains("Физика </script>"))
        assertTrue(html.contains("Физика <\\/script>"))
    }

    @Test
    fun shareKeyNormalizationAndValidationWork() {
        assertEquals("VUZ7K9M2", VuzFirestoreRepository.normalizeShareKey(" vuz-7k9m2 "))
        assertTrue(VuzFirestoreRepository.isValidShareKeyFormat("VUZ7K9M2"))
        assertFalse(VuzFirestoreRepository.isValidShareKeyFormat("ABC"))
        assertFalse(VuzFirestoreRepository.isValidShareKeyFormat("ABC_123"))

        val generated = VuzFirestoreRepository.generateRandomShareKey()
        assertEquals(8, generated.length)
        assertTrue(VuzFirestoreRepository.isValidShareKeyFormat(generated))
    }

    @Test
    fun backgroundAssetFilterBlocksHeavyMediaAndTrackersWhileAllowingScheduleCoreAssets() {
        assertTrue(MaxBackgroundWebSyncService.shouldSkipHeavyBackgroundAsset("https://cdn.max.ru/avatar.png?v=1"))
        assertTrue(MaxBackgroundWebSyncService.shouldSkipHeavyBackgroundAsset("https://max.ru/fonts/inter.woff2"))
        assertTrue(MaxBackgroundWebSyncService.shouldSkipHeavyBackgroundAsset("https://mc.yandex.ru/metrika/tag.js"))
        assertTrue(MaxBackgroundWebSyncService.shouldSkipHeavyBackgroundAsset("data:image/png;base64,AAAA"))

        assertFalse(MaxBackgroundWebSyncService.shouldSkipHeavyBackgroundAsset("https://schedule.vuz.ru/assets/app.js"))
        assertFalse(MaxBackgroundWebSyncService.shouldSkipHeavyBackgroundAsset("https://schedule.vuz.ru/assets/main.css"))
        assertFalse(MaxBackgroundWebSyncService.shouldSkipHeavyBackgroundAsset("https://schedule.vuz.ru/api/v1/lessons?group=1"))
        assertFalse(MaxBackgroundWebSyncService.shouldSkipHeavyBackgroundAsset("https://schedule.vuz.ru/icons/hat.svg"))

        assertTrue(MaxBackgroundWebSyncService.shouldSkipInBackgroundRequest("https://cdn.max.ru/avatar.png?v=1"))
        assertTrue(MaxBackgroundWebSyncService.shouldSkipInBackgroundRequest("https://mc.yandex.ru/metrika/tag.js"))
        assertFalse(MaxBackgroundWebSyncService.shouldSkipInBackgroundRequest("https://schedule.vuz.ru/fonts/inter.woff2"))
        assertFalse(MaxBackgroundWebSyncService.shouldSkipInBackgroundRequest("https://schedule.vuz.ru/assets/logo.png"))
    }

    @Test
    fun maxShellUrlMatchesOnlyMaxHostsNotWidgetQueryParams() {
        assertTrue(MaxBackgroundWebSyncService.isMaxShellUrl("https://web.max.ru"))
        assertTrue(MaxBackgroundWebSyncService.isMaxShellUrl("https://web.max.ru/chat/123"))
        assertTrue(MaxBackgroundWebSyncService.isMaxShellUrl("https://max.ru/vuz_schedule_bot"))
        assertFalse(MaxBackgroundWebSyncService.isMaxShellUrl("https://schedule.vuz.ru/?origin=https://web.max.ru"))
        assertFalse(MaxBackgroundWebSyncService.isMaxShellUrl("https://widget.university.ru/#WebAppPlatform=web.max.ru"))
    }

    @Test
    fun namedLiveIphoneHtmlContainsServerSyncRevocationAndEscapedSnapshot() {
        val token = VuzFirestoreRepository.generateSecureWebToken()
        assertTrue(VuzFirestoreRepository.isValidWebTokenFormat(token))
        val clientId = VuzFirestoreRepository.generateWebClientId()
        assertTrue(clientId.startsWith("web_"))
        assertTrue(clientId.length in 20..64)

        val html = IphoneExportHelper.buildLiveIphoneHtml(
            config = IphoneExportHelper.LiveIphoneHtmlConfig(
                mode = IphoneExportHelper.LiveIphoneHtmlMode.NAMED,
                projectId = "demo-vuz-proj",
                databaseId = "ai-studio-test-db",
                hostUserId = "host_uid_123",
                webToken = token,
                clientName = "Катя <script>",
                defaultSubgroup = "1"
            ),
            initialLessons = sampleLessons(),
            groupName = "С261-02",
            universityName = "Казанский ГАУ",
            parityOffset = 1
        )

        assertTrue(html.contains("\"mode\":\"NAMED\""))
        assertTrue(html.contains("\"projectId\":\"demo-vuz-proj\""))
        assertTrue(html.contains("\"databaseId\":\"ai-studio-test-db\""))
        assertTrue(html.contains("\"webToken\":\"$token\""))
        assertTrue(html.contains("/webAccess/"))
        assertTrue(html.contains("/webSnapshots/"))
        assertTrue(html.contains("wipeCacheAndRevoke"))
        assertTrue(html.contains("Доступ к расписанию закрыт владельцем"))
        assertTrue(html.contains("Офлайн • сохранённая копия"))
        assertTrue(html.contains("id=\"refreshBtn\""))
        // XSS guard: raw closing </script> inside lesson title must be escaped
        assertFalse(html.contains("Физика </script>"))
        assertTrue(html.contains("Физика <\\/script>"))
    }

    @Test
    fun universalKeyJoinIphoneHtmlContainsNoLessonsOrTokensAndUsesAtomicCommit() {
        val html = IphoneExportHelper.buildLiveIphoneHtml(
            config = IphoneExportHelper.LiveIphoneHtmlConfig(
                mode = IphoneExportHelper.LiveIphoneHtmlMode.KEY_JOIN,
                projectId = "demo-vuz-proj",
                databaseId = "ai-studio-test-db"
            ),
            initialLessons = sampleLessons(),
            groupName = "С261-02",
            universityName = "Казанский ГАУ"
        )

        assertTrue(html.contains("\"mode\":\"KEY_JOIN\""))
        assertTrue(html.contains("const INITIAL_SNAPSHOT = null;"))
        assertTrue(html.contains("\"hostUserId\":\"\""))
        assertTrue(html.contains("\"webToken\":\"\""))
        // Must not leak any lessons or host group data in empty universal template
        assertFalse(html.contains("Высшая математика"))
        assertFalse(html.contains("С261-02"))
        // Must use Firestore REST shareDirectory lookup + atomic :commit with REQUEST_TIME
        assertTrue(html.contains("shareDirectory/"))
        assertTrue(html.contains("DOC_BASE + ':commit'"))
        assertTrue(html.contains("REQUEST_TIME"))
        assertTrue(html.contains("id=\"connectScreen\""))
        assertTrue(html.contains("id=\"pendingScreen\""))
        assertTrue(html.contains("id=\"reconnectNewKeyBtn\""))
    }
}
