package com.example

import com.example.data.model.LessonType
import com.example.data.sync.MaxHtmlScheduleService
import com.example.data.sync.ScheduleImportEngine
import com.example.util.DateTimeUtils
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
class MaxHtmlScheduleServiceTest {

    private val importEngine = ScheduleImportEngine()
    private val service = MaxHtmlScheduleService(importEngine)

    private fun millisOf(year: Int, month1Based: Int, day: Int): Long =
        Calendar.getInstance().apply {
            set(year, month1Based - 1, day, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun parsesRealMaxWidgetHtmlWithExactDateBuildingsAndTeachers() {
        val refMillis = millisOf(2026, 11, 19) // Thursday, Nov 19, 2026
        val sampleWidgetHtml = """
            <!doctype html>
            <html>
            <head><title>Расписание занятий</title></head>
            <body>
              <header><span>Расписание занятий</span></header>
              <nav><button>Вчера</button><button>Сегодня</button><button>Завтра</button></nav>
              <main>
                <div class="group-title">C261-02</div>
                <div class="date-title">ПЯТНИЦА, 20 НОЯБРЯ</div>
                <div class="slot"><span>1.</span><span>Занятия нет</span></div>
                <div class="slot"><span>2.</span><span>Занятия нет</span></div>
                <div class="slot"><span>3.</span><span>Занятия нет</span></div>
                <div class="slot">
                  <span>4.</span>
                  <div class="card">
                    <div class="card-top"><span>13:50 - 15:20</span><span>Лабораторная работа</span></div>
                    <div class="subject">Физика, п/г 1</div>
                    <div class="location"><svg viewBox="0 0 24 24"><path d="M12 3L1 9l11 6 9-4.91"/></svg><span>3-6а (УДЦ)</span></div>
                    <div class="teacher"><svg viewBox="0 0 24 24"><circle cx="12" cy="8" r="4"/></svg><a>Смирнов С.Г.</a></div>
                  </div>
                </div>
                <div class="slot">
                  <span>5.</span>
                  <div class="card">
                    <div class="card-top"><span>15:30 - 17:00</span><span>Практическое занятие</span></div>
                    <div class="subject">Основы российской государственности</div>
                    <div class="location"><svg viewBox="0 0 24 24"><path d="M12 3L1 9l11 6 9-4.91"/></svg><span>2-2</span></div>
                    <div class="teacher"><svg viewBox="0 0 24 24"><circle cx="12" cy="8" r="4"/></svg><a>Давлетшина Л.А.</a></div>
                  </div>
                </div>
                <div class="slot">
                  <span>6.</span>
                  <div class="card">
                    <div class="card-top"><span>17:10 - 18:40</span><span>Лекция</span></div>
                    <div class="subject">Математика</div>
                    <div class="location"><svg viewBox="0 0 24 24"><path d="M12 3L1 9l11 6 9-4.91"/></svg><span>2-26</span></div>
                    <div class="teacher"><svg viewBox="0 0 24 24"><circle cx="12" cy="8" r="4"/></svg><a>Зиннатуллина А.Н.</a></div>
                  </div>
                </div>
              </main>
            </body>
            </html>
        """.trimIndent()

        val result = service.parseScheduleHtml(
            html = sampleWidgetHtml,
            defaultDayOfWeek = 1,
            referenceMillis = refMillis
        )

        assertEquals("C261-02", result.detectedGroup)
        assertEquals(3, result.lessons.size)

        val l1 = result.lessons[0]
        assertEquals(5L, l1.dayOfWeek)
        assertEquals("2026-11-20", l1.specificDate)
        assertEquals("13:50", l1.startTime)
        assertEquals("15:20", l1.endTime)
        assertEquals(LessonType.LAB, l1.resolvedType())
        assertEquals("Физика, п/г 1", l1.title)
        assertEquals("3 • ауд. 6а (УДЦ)", l1.room)
        assertEquals("3", l1.parsedBuilding())
        assertEquals("6а (УДЦ)", l1.parsedRoomOnly())
        assertEquals("Смирнов С.Г.", l1.teacher)

        val l2 = result.lessons[1]
        assertEquals("2026-11-20", l2.specificDate)
        assertEquals("2 • ауд. 2", l2.room)
        assertEquals("2", l2.parsedBuilding())
        assertEquals("2", l2.parsedRoomOnly())
        assertEquals("Давлетшина Л.А.", l2.teacher)

        val l3 = result.lessons[2]
        assertEquals("2026-11-20", l3.specificDate)
        assertEquals("2 • ауд. 26", l3.room)
        assertEquals("2", l3.parsedBuilding())
        assertEquals("26", l3.parsedRoomOnly())
        assertEquals("Зиннатуллина А.Н.", l3.teacher)
    }

    @Test
    fun filtersOutPreviousWeekAndNeverMixesTwoWeeks() {
        val refMillis = millisOf(2026, 11, 19) // Week starting Mon Nov 16, 2026
        val twoWeeksHtml = """
            <html><body>
              <div class="group-title">C261-02</div>
              <section>
                <div class="date-title">ПЯТНИЦА, 13 НОЯБРЯ</div>
                <div class="card">
                  <span>13:50 - 15:20</span><span>Лекция</span>
                  <div>Химия (прошлая неделя)</div>
                  <div><svg><path d="M12 3L1 9"/></svg><span>1-101</span></div>
                </div>
              </section>
              <section>
                <div class="date-title">ПЯТНИЦА, 20 НОЯБРЯ</div>
                <div class="card">
                  <span>13:50 - 15:20</span><span>Лабораторная работа</span>
                  <div>Физика (текущая неделя)</div>
                  <div><svg><path d="M12 3L1 9"/></svg><span>3-6а (УДЦ)</span></div>
                </div>
              </section>
              <section>
                <div class="date-title">ПЯТНИЦА, 27 НОЯБРЯ</div>
                <div class="card">
                  <span>13:50 - 15:20</span><span>Практическое занятие</span>
                  <div>Информатика (следующая неделя)</div>
                  <div><svg><path d="M12 3L1 9"/></svg><span>2-26</span></div>
                </div>
              </section>
            </body></html>
        """.trimIndent()

        val result = service.parseScheduleHtml(
            html = twoWeeksHtml,
            defaultDayOfWeek = 1,
            referenceMillis = refMillis,
            dropPastWeeks = true
        )

        // Previous week (Nov 13) MUST be excluded; Nov 20 and Nov 27 remain strictly separated by specificDate
        assertEquals(2, result.lessons.size)
        assertEquals("2026-11-20", result.lessons[0].specificDate)
        assertEquals("Физика (текущая неделя)", result.lessons[0].title)
        assertEquals("2026-11-27", result.lessons[1].specificDate)
        assertEquals("Информатика (следующая неделя)", result.lessons[1].title)

        // Verify DateTimeUtils.lessonsForDate never mixes Nov 20 and Nov 27
        val nov20Lessons = DateTimeUtils.lessonsForDate(result.lessons, millisOf(2026, 11, 20), parityOffset = 0)
        val nov27Lessons = DateTimeUtils.lessonsForDate(result.lessons, millisOf(2026, 11, 27), parityOffset = 0)
        assertEquals(1, nov20Lessons.size)
        assertEquals("Физика (текущая неделя)", nov20Lessons[0].title)
        assertEquals(1, nov27Lessons.size)
        assertEquals("Информатика (следующая неделя)", nov27Lessons[0].title)
    }

    @Test
    fun parsesProfessorHatSvgDomSelectorPayload() {
        val refMillis = millisOf(2026, 11, 19)
        val svgPayload = """
            {
              "group": "C261-02",
              "dateText": "ПЯТНИЦА, 20 НОЯБРЯ",
              "cards": [
                {
                  "dateText": "ПЯТНИЦА, 20 НОЯБРЯ",
                  "startTime": "13:50",
                  "endTime": "15:20",
                  "lessonType": "Лабораторная работа",
                  "title": "Физика, п/г 1",
                  "building": "3",
                  "room": "6а (УДЦ)",
                  "rawLocation": "3-6а (УДЦ)",
                  "teacher": "Смирнов С.Г."
                }
              ]
            }
        """.trimIndent()

        val result = importEngine.parseProfessorHatCardsJson(
            cardsJson = svgPayload,
            defaultDayOfWeek = 1,
            referenceMillis = refMillis
        )

        assertEquals("C261-02", result.detectedGroup)
        assertEquals(1, result.lessons.size)
        assertEquals("2026-11-20", result.lessons[0].specificDate)
        assertEquals(5L, result.lessons[0].dayOfWeek)
        assertEquals("3 • ауд. 6а (УДЦ)", result.lessons[0].room)
        assertEquals("3", result.lessons[0].parsedBuilding())
        assertEquals("6а (УДЦ)", result.lessons[0].parsedRoomOnly())
        assertEquals("Смирнов С.Г.", result.lessons[0].teacher)
    }

    @Test
    fun parsesEmbeddedJsonInsideHtmlScriptTagWithSpecificDate() {
        val refMillis = millisOf(2026, 11, 19)
        val htmlWithJson = """
            <html><body>
              <script id="__NEXT_DATA__" type="application/json">
              {
                "props": {
                  "group": "C261-02",
                  "days": [
                    {
                      "date": "2026-11-13",
                      "day_of_week": 5,
                      "lessons": [
                        {
                          "time_start": "13:50",
                          "time_end": "15:20",
                          "subject": "Старая пара прошлой недели",
                          "lesson_type": "Лекция",
                          "building": "1",
                          "auditorium": "10"
                        }
                      ]
                    },
                    {
                      "date": "2026-11-20",
                      "day_of_week": 5,
                      "lessons": [
                        {
                          "time_start": "13:50",
                          "time_end": "15:20",
                          "subject": "Физика, п/г 1",
                          "lesson_type": "Лабораторная работа",
                          "building": "3",
                          "auditorium": "6а (УДЦ)",
                          "teacher": "Смирнов С.Г."
                        }
                      ]
                    }
                  ]
                }
              }
              </script>
            </body></html>
        """.trimIndent()

        val result = service.parseScheduleHtml(
            html = htmlWithJson,
            referenceMillis = refMillis,
            dropPastWeeks = true
        )
        assertEquals("C261-02", result.detectedGroup)
        assertEquals(1, result.lessons.size)
        assertEquals("2026-11-20", result.lessons[0].specificDate)
        assertEquals("Физика, п/г 1", result.lessons[0].title)
        assertEquals("3 • ауд. 6а (УДЦ)", result.lessons[0].room)
        assertEquals("3", result.lessons[0].parsedBuilding())
        assertEquals("6а (УДЦ)", result.lessons[0].parsedRoomOnly())
    }

    @Test
    fun parsesFullCurrentWeekScheduleFromScreenshots() {
        val refMillis = millisOf(2026, 11, 19) // Thursday, Nov 19, 2026
        val fullWeekHtml = """
            <html><body>
              <nav>
                <button>Вчера</button><button>Сегодня</button><button>Завтра</button>
              </nav>
              <div class="group-title">C261-02</div>
              <section>
                <div class="date-title">ЧЕТВЕРГ, 19 НОЯБРЯ</div>
                <div class="slot"><span>1.</span><span>Занятия нет</span></div>
                <div class="slot"><span>2.</span><span>Занятия нет</span></div>
                <div class="card">
                  <span>11:20 - 12:50</span><span>Практическое занятие</span>
                  <div>Татарский язык и культура общения</div>
                  <div><svg><path d="M12 3L1 9"/></svg><span>1-14</span></div>
                  <div><svg><circle cx="12" cy="8" r="4"/></svg><a>Габдулхакова И.М.</a></div>
                </div>
                <div class="card">
                  <span>13:50 - 15:20</span><span>Практическое занятие</span>
                  <div>История России</div>
                  <div><svg><path d="M12 3L1 9"/></svg><span>1-17б</span></div>
                  <div><svg><circle cx="12" cy="8" r="4"/></svg><a>Гали Б.Т.</a></div>
                </div>
              </section>
              <section>
                <div class="date-title">ПЯТНИЦА, 20 НОЯБРЯ</div>
                <div class="card">
                  <span>13:50 - 15:20</span><span>Лабораторная работа</span>
                  <div>Физика, п/г 1</div>
                  <div><svg><path d="M12 3L1 9"/></svg><span>3-6а (УДЦ)</span></div>
                  <div><svg><circle cx="12" cy="8" r="4"/></svg><a>Смирнов С.Г.</a></div>
                </div>
              </section>
            </body></html>
        """.trimIndent()

        val result = service.parseScheduleHtml(
            html = fullWeekHtml,
            defaultDayOfWeek = 1,
            referenceMillis = refMillis
        )

        assertEquals("C261-02", result.detectedGroup)
        assertEquals(3, result.lessons.size)

        val thu1 = result.lessons[0]
        assertEquals("2026-11-19", thu1.specificDate)
        assertEquals(4L, thu1.dayOfWeek)
        assertEquals("Татарский язык и культура общения", thu1.title)
        assertEquals("1 • ауд. 14", thu1.room)
        assertEquals("1", thu1.parsedBuilding())
        assertEquals("14", thu1.parsedRoomOnly())
        assertEquals("Габдулхакова И.М.", thu1.teacher)

        val thu2 = result.lessons[1]
        assertEquals("2026-11-19", thu2.specificDate)
        assertEquals("История России", thu2.title)
        assertEquals("1 • ауд. 17б", thu2.room)
        assertEquals("1", thu2.parsedBuilding())
        assertEquals("17б", thu2.parsedRoomOnly())
        assertEquals("Гали Б.Т.", thu2.teacher)

        val fri1 = result.lessons[2]
        assertEquals("2026-11-20", fri1.specificDate)
        assertEquals(5L, fri1.dayOfWeek)
        assertEquals("Физика, п/г 1", fri1.title)
        assertEquals("3 • ауд. 6а (УДЦ)", fri1.room)
    }
}
