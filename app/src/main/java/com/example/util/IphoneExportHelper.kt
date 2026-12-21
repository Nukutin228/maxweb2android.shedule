package com.example.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.data.model.ScheduleLesson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object IphoneExportHelper {

    private const val EXPORT_WINDOW_DAYS = 21

    fun buildIcsCalendar(
        lessons: List<ScheduleLesson>,
        groupName: String,
        parityOffset: Int,
        selectedSubgroup: String = "",
        reminderMinutesBefore: Int = 15,
        referenceMillis: Long = System.currentTimeMillis()
    ): String {
        val calName = if (groupName.isNotBlank()) "Пары • $groupName" else "Расписание пар"
        val baseMonday = DateTimeUtils.shiftDays(DateTimeUtils.startOfWeekMillis(referenceMillis), -7)
        val dtStampFmt = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val dtLocalFmt = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US)
        val dtStamp = dtStampFmt.format(Date(referenceMillis))
        val safeReminder = reminderMinutesBefore.coerceIn(0, 180)

        val sb = StringBuilder()
        sb.append("BEGIN:VCALENDAR\r\n")
        sb.append("VERSION:2.0\r\n")
        sb.append("PRODID:-//VuzTimeline//Schedule Export//RU\r\n")
        sb.append("CALSCALE:GREGORIAN\r\n")
        sb.append("METHOD:PUBLISH\r\n")
        sb.append("X-WR-CALNAME:").append(escapeIcsText(calName)).append("\r\n")

        for (dayOffset in 0 until EXPORT_WINDOW_DAYS) {
            val dayMillis = DateTimeUtils.shiftDays(baseMonday, dayOffset)
            val dayLessons = DateTimeUtils.lessonsForDate(
                allLessons = lessons,
                dateMillis = dayMillis,
                parityOffset = parityOffset,
                parityOverride = null
            ).filterNot { it.isOtherSubgroupFor(selectedSubgroup) }

            val isoDay = DateTimeUtils.formatIsoDate(dayMillis)
            for (lesson in dayLessons) {
                val startMs = DateTimeUtils.combineDateAndTimeMillis(dayMillis, lesson.startTime)
                var endMs = DateTimeUtils.combineDateAndTimeMillis(dayMillis, lesson.endTime)
                if (endMs <= startMs) {
                    endMs = startMs + 90L * 60_000L
                }
                val typeTag = lesson.resolvedTypeLabel()
                val summary = if (typeTag.isNotBlank()) "[$typeTag] ${lesson.title}" else lesson.title
                val subgroupNum = lesson.extractSubgroupNumber()
                val descriptionParts = buildList {
                    add("Тип: ${lesson.resolvedTypeLabel()}")
                    if (subgroupNum != null) add("Подгруппа: п/г $subgroupNum")
                    if (lesson.teacher.isNotBlank()) add("Преподаватель: ${lesson.teacher}")
                    if (lesson.notes.isNotBlank()) add("Заметка: ${lesson.notes}")
                }
                val uidSeed = "$isoDay|${lesson.startTime}|${lesson.endTime}|${lesson.title}|${lesson.room}|${subgroupNum ?: 0}"
                val uid = "${shortHash(uidSeed)}@vuztimeline.app"

                sb.append("BEGIN:VEVENT\r\n")
                sb.append("UID:").append(uid).append("\r\n")
                sb.append("DTSTAMP:").append(dtStamp).append("\r\n")
                sb.append("DTSTART:").append(dtLocalFmt.format(Date(startMs))).append("\r\n")
                sb.append("DTEND:").append(dtLocalFmt.format(Date(endMs))).append("\r\n")
                sb.append("SUMMARY:").append(escapeIcsText(summary)).append("\r\n")
                if (lesson.room.isNotBlank()) {
                    sb.append("LOCATION:").append(escapeIcsText(lesson.room)).append("\r\n")
                }
                if (descriptionParts.isNotEmpty()) {
                    sb.append("DESCRIPTION:").append(escapeIcsText(descriptionParts.joinToString("\n"))).append("\r\n")
                }
                if (safeReminder > 0) {
                    sb.append("BEGIN:VALARM\r\n")
                    sb.append("ACTION:DISPLAY\r\n")
                    sb.append("DESCRIPTION:").append(escapeIcsText("Скоро пара: ${lesson.title}")).append("\r\n")
                    sb.append("TRIGGER:-PT").append(safeReminder).append("M\r\n")
                    sb.append("END:VALARM\r\n")
                }
                sb.append("END:VEVENT\r\n")
            }
        }

        sb.append("END:VCALENDAR\r\n")
        return sb.toString()
    }

    fun buildIphoneHtmlSchedule(
        lessons: List<ScheduleLesson>,
        groupName: String,
        universityName: String = "",
        parityOffset: Int = 0,
        selectedSubgroup: String = "",
        referenceMillis: Long = System.currentTimeMillis()
    ): String {
        val baseMonday = DateTimeUtils.shiftDays(DateTimeUtils.startOfWeekMillis(referenceMillis), -7)
        val daysArray = JSONArray()

        for (dayOffset in 0 until EXPORT_WINDOW_DAYS) {
            val dayMillis = DateTimeUtils.shiftDays(baseMonday, dayOffset)
            val isoDate = DateTimeUtils.formatIsoDate(dayMillis)
            val dow = DateTimeUtils.isoDayOfWeek(dayMillis)
            val dayLessons = DateTimeUtils.lessonsForDate(
                allLessons = lessons,
                dateMillis = dayMillis,
                parityOffset = parityOffset,
                parityOverride = null
            )
            val lessonsJson = JSONArray()
            for (l in dayLessons) {
                lessonsJson.put(
                    JSONObject().apply {
                        put("title", l.title)
                        put("typeTag", l.resolvedTypeLabel())
                        put("typeLabel", l.resolvedTypeLabel())
                        put("start", l.startTime)
                        put("end", l.endTime)
                        put("room", l.room)
                        put("teacher", l.teacher)
                        put("notes", l.notes)
                        put("subgroup", l.extractSubgroupNumber() ?: 0)
                    }
                )
            }
            daysArray.put(
                JSONObject().apply {
                    put("iso", isoDate)
                    put("weekIdx", dayOffset / 7) // 0=prev, 1=curr, 2=next
                    put("dow", dow)
                    put("shortDay", DateTimeUtils.shortDayName(dow))
                    put("fullTitle", "${DateTimeUtils.fullDayName(dow)}, ${DateTimeUtils.formatShortDateRu(dayMillis)}")
                    put("dom", DateTimeUtils.formatIsoDate(dayMillis).takeLast(2).toIntOrNull() ?: 1)
                    put("lessons", lessonsJson)
                }
            )
        }

        val payloadJson = JSONObject().apply {
            put("groupName", groupName.ifBlank { "Расписание" })
            put("university", universityName)
            put("defaultSubgroup", ScheduleLesson.normalizeSelectedSubgroup(selectedSubgroup) ?: 0)
            put("generatedIso", DateTimeUtils.formatIsoDate(referenceMillis))
            put("days", daysArray)
        }.toString().replace("</", "<\\/")

        val safeTitle = escapeHtml(if (groupName.isNotBlank()) "Расписание • $groupName" else "Расписание пар")
        val safeGroupHeader = escapeHtml(groupName.ifBlank { "Расписание" })
        val safeUniHeader = escapeHtml(universityName)

        return """<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, viewport-fit=cover">
<meta name="apple-mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-status-bar-style" content="default">
<meta name="apple-mobile-web-app-title" content="$safeGroupHeader">
<title>$safeTitle</title>
<style>
:root {
  --bg: #f2f4f8;
  --card: #ffffff;
  --text: #111827;
  --muted: #6b7280;
  --border: #e5e7eb;
  --accent: #2563eb;
  --accent-soft: #dbeafe;
  --accent-text: #1d4ed8;
  --live-bg: #ecfdf5;
  --live-border: #10b981;
  --live-text: #065f46;
}
@media (prefers-color-scheme: dark) {
  :root {
    --bg: #0b0f17;
    --card: #151c28;
    --text: #f3f4f6;
    --muted: #9ca3af;
    --border: #263142;
    --accent: #60a5fa;
    --accent-soft: #1e3a8a;
    --accent-text: #bfdbfe;
    --live-bg: #064e3b;
    --live-border: #34d399;
    --live-text: #d1fae5;
  }
}
* { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
body {
  margin: 0;
  font-family: -apple-system, BlinkMacSystemFont, "SF Pro Text", "Segoe UI", Roboto, sans-serif;
  background: var(--bg);
  color: var(--text);
  padding: env(safe-area-inset-top) 0 env(safe-area-inset-bottom) 0;
}
.header {
  position: sticky;
  top: 0;
  z-index: 10;
  background: var(--card);
  border-bottom: 1px solid var(--border);
  padding: 14px 16px 12px;
}
.title-row { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
h1 { margin: 0; font-size: 21px; font-weight: 700; }
.subtitle { font-size: 13px; color: var(--muted); margin-top: 2px; }
.today-btn {
  border: none; background: var(--accent-soft); color: var(--accent-text);
  font-weight: 600; font-size: 13px; padding: 6px 12px; border-radius: 10px;
}
.weeks {
  display: grid; grid-template-columns: repeat(3, 1fr); gap: 4px;
  margin-top: 10px; background: var(--bg); padding: 3px; border-radius: 12px;
}
.week-btn {
  border: none; background: transparent; color: var(--muted);
  font-size: 13px; font-weight: 600; padding: 7px 4px; border-radius: 9px;
}
.week-btn.active { background: var(--card); color: var(--text); box-shadow: 0 1px 3px rgba(0,0,0,0.08); }
.days {
  display: grid; grid-template-columns: repeat(7, 1fr); gap: 4px; margin-top: 10px;
}
.day-btn {
  border: 1px solid transparent; background: transparent; color: var(--text);
  border-radius: 12px; padding: 6px 2px; display: flex; flex-direction: column; align-items: center; gap: 2px;
}
.day-btn.today { border-color: var(--accent); }
.day-btn.active { background: var(--accent); color: #fff; border-color: var(--accent); }
.day-btn .dn { font-size: 11px; opacity: 0.78; }
.day-btn .dd { font-size: 14px; font-weight: 700; }
.dots { display: flex; gap: 2px; height: 5px; align-items: center; }
.dot { width: 4px; height: 4px; border-radius: 50%; background: var(--accent); }
.day-btn.active .dot { background: #fff; }
.subgroups {
  display: flex; gap: 6px; padding: 10px 16px 2px; overflow-x: auto;
}
.sg-btn {
  border: 1px solid var(--border); background: var(--card); color: var(--muted);
  font-size: 12px; font-weight: 600; padding: 6px 12px; border-radius: 999px;
}
.sg-btn.active { background: var(--accent-soft); color: var(--accent-text); border-color: var(--accent); }
.main { padding: 12px 16px 32px; max-width: 680px; margin: 0 auto; display: flex; flex-direction: column; gap: 10px; }
.live-banner {
  background: var(--live-bg); border: 1px solid var(--live-border); color: var(--live-text);
  border-radius: 14px; padding: 10px 12px; font-size: 13px; font-weight: 600;
}
.card {
  background: var(--card); border: 1px solid var(--border); border-radius: 16px;
  padding: 12px 14px; display: flex; gap: 12px;
}
.card.dimmed { opacity: 0.45; }
.card.now { border-color: var(--accent); box-shadow: 0 0 0 1px var(--accent); }
.time-col { width: 52px; flex-shrink: 0; text-align: right; font-variant-numeric: tabular-nums; }
.time-start { font-size: 14px; font-weight: 700; }
.time-end { font-size: 12px; color: var(--muted); margin-top: 2px; }
.info-col { flex: 1; min-width: 0; }
.badges { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 4px; align-items: center; }
.badge {
  font-size: 11px; font-weight: 700; padding: 2px 7px; border-radius: 6px;
  background: var(--accent-soft); color: var(--accent-text);
}
.title { font-size: 15px; font-weight: 600; line-height: 1.3; }
.meta { font-size: 13px; color: var(--muted); margin-top: 4px; }
.empty { text-align: center; padding: 36px 16px; color: var(--muted); background: var(--card); border: 1px solid var(--border); border-radius: 16px; }
.tip { font-size: 12px; color: var(--muted); text-align: center; padding: 10px 16px 20px; }
</style>
</head>
<body>
<div class="header">
  <div class="title-row">
    <div>
      <h1 id="groupTitle">$safeGroupHeader</h1>
      <div class="subtitle" id="daySubtitle">$safeUniHeader</div>
    </div>
    <button class="today-btn" id="todayBtn">Сегодня</button>
  </div>
  <div class="weeks">
    <button class="week-btn" data-w="0">Прошлая</button>
    <button class="week-btn" data-w="1">Текущая</button>
    <button class="week-btn" data-w="2">Следующая</button>
  </div>
  <div class="days" id="daysRow"></div>
</div>
<div class="subgroups" id="subgroupRow"></div>
<div class="main" id="lessonsHost"></div>
<div class="tip">Совет для iPhone: откройте в Safari → «Поделиться» → «На экран „Домой“», чтобы пользоваться расписанием офлайн как приложением.</div>
<script>
const DATA = $payloadJson;
const pad = n => String(n).padStart(2, '0');
const localTodayIso = () => {
  const d = new Date();
  return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate());
};
const toMin = hhmm => {
  const [h, m] = (hhmm || '00:00').split(':').map(Number);
  return (h || 0) * 60 + (m || 0);
};
let selectedIso = localTodayIso();
if (!DATA.days.some(d => d.iso === selectedIso)) {
  selectedIso = DATA.days[7]?.iso || DATA.days[0]?.iso || '';
}
let selectedSubgroup = Number(localStorage.getItem('vuz_sg') ?? DATA.defaultSubgroup ?? 0);

function esc(s) {
  return String(s || '').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');
}

function render() {
  const todayIso = localTodayIso();
  const activeDay = DATA.days.find(d => d.iso === selectedIso) || DATA.days[0];
  if (!activeDay) return;
  const activeWeek = activeDay.weekIdx;

  document.getElementById('daySubtitle').textContent =
    activeDay.fullTitle + (DATA.university ? ' • ' + DATA.university : '');

  document.querySelectorAll('.week-btn').forEach(btn => {
    const w = Number(btn.dataset.w);
    btn.classList.toggle('active', w === activeWeek);
    btn.onclick = () => {
      const target = DATA.days.find(d => d.weekIdx === w && d.dow === activeDay.dow) || DATA.days.find(d => d.weekIdx === w);
      if (target) { selectedIso = target.iso; render(); }
    };
  });

  document.getElementById('todayBtn').onclick = () => {
    const t = DATA.days.find(d => d.iso === todayIso) || DATA.days[7] || DATA.days[0];
    if (t) { selectedIso = t.iso; render(); }
  };

  const daysRow = document.getElementById('daysRow');
  daysRow.innerHTML = '';
  DATA.days.filter(d => d.weekIdx === activeWeek).forEach(d => {
    const btn = document.createElement('button');
    btn.className = 'day-btn' + (d.iso === todayIso ? ' today' : '') + (d.iso === activeDay.iso ? ' active' : '');
    const count = d.lessons.filter(l => !selectedSubgroup || !l.subgroup || l.subgroup === selectedSubgroup).length;
    let dots = '';
    for (let i = 0; i < Math.min(4, count); i++) dots += '<span class="dot"></span>';
    btn.innerHTML = '<span class="dn">' + esc(d.shortDay) + '</span><span class="dd">' + d.dom + '</span><span class="dots">' + dots + '</span>';
    btn.onclick = () => { selectedIso = d.iso; render(); };
    daysRow.appendChild(btn);
  });

  const sgRow = document.getElementById('subgroupRow');
  sgRow.innerHTML = '';
  [[0,'Все п/г'],[1,'п/г 1'],[2,'п/г 2'],[3,'п/г 3']].forEach(([val, lbl]) => {
    const btn = document.createElement('button');
    btn.className = 'sg-btn' + (selectedSubgroup === val ? ' active' : '');
    btn.textContent = lbl;
    btn.onclick = () => {
      selectedSubgroup = val;
      localStorage.setItem('vuz_sg', String(val));
      render();
    };
    sgRow.appendChild(btn);
  });

  const host = document.getElementById('lessonsHost');
  host.innerHTML = '';

  const now = new Date();
  const nowMin = now.getHours() * 60 + now.getMinutes();
  const myLessons = activeDay.lessons.filter(l => !selectedSubgroup || !l.subgroup || l.subgroup === selectedSubgroup);

  if (activeDay.iso === todayIso && myLessons.length > 0) {
    const current = myLessons.find(l => nowMin >= toMin(l.start) && nowMin < toMin(l.end));
    const next = myLessons.find(l => nowMin < toMin(l.start));
    const banner = document.createElement('div');
    banner.className = 'live-banner';
    if (current) {
      const left = toMin(current.end) - nowMin;
      banner.textContent = 'Сейчас идёт: ' + current.title + ' • до конца ' + left + ' мин';
    } else if (next) {
      const until = toMin(next.start) - nowMin;
      banner.textContent = 'Следующая пара в ' + next.start + ': ' + next.title + ' (через ' + until + ' мин)';
    } else {
      banner.textContent = 'На сегодня пары закончились';
    }
    host.appendChild(banner);
  }

  if (activeDay.lessons.length === 0) {
    const empty = document.createElement('div');
    empty.className = 'empty';
    empty.textContent = 'В этот день занятий нет';
    host.appendChild(empty);
    return;
  }

  activeDay.lessons.forEach(l => {
    const isOther = selectedSubgroup > 0 && l.subgroup > 0 && l.subgroup !== selectedSubgroup;
    const isNow = !isOther && activeDay.iso === todayIso && nowMin >= toMin(l.start) && nowMin < toMin(l.end);
    const card = document.createElement('div');
    card.className = 'card' + (isOther ? ' dimmed' : '') + (isNow ? ' now' : '');
    const badges = [
      '<span class="badge">' + esc(l.typeTag) + '</span>',
      l.subgroup > 0 ? '<span class="badge">п/г ' + l.subgroup + '</span>' : ''
    ].join('');
    const meta = [l.room, l.teacher, l.notes].filter(Boolean).join(' • ');
    card.innerHTML =
      '<div class="time-col"><div class="time-start">' + esc(l.start) + '</div><div class="time-end">' + esc(l.end) + '</div></div>' +
      '<div class="info-col"><div class="badges">' + badges + '</div><div class="title">' + esc(l.title) + '</div>' +
      (meta ? '<div class="meta">' + esc(meta) + '</div>' : '') + '</div>';
    host.appendChild(card);
  });
}
render();
setInterval(render, 30000);
</script>
</body>
</html>"""
    }

    fun buildPlainTextSchedule(
        lessons: List<ScheduleLesson>,
        groupName: String,
        parityOffset: Int = 0,
        selectedSubgroup: String = "",
        referenceMillis: Long = System.currentTimeMillis()
    ): String {
        val currentMonday = DateTimeUtils.startOfWeekMillis(referenceMillis)
        val sb = StringBuilder()
        sb.append("Расписание")
        if (groupName.isNotBlank()) sb.append(" • ").append(groupName)
        val sgNum = ScheduleLesson.normalizeSelectedSubgroup(selectedSubgroup)
        if (sgNum != null) sb.append(" (п/г ").append(sgNum).append(")")
        sb.append("\n\n")

        var totalPrinted = 0
        for (offset in 0..6) {
            val dayMillis = DateTimeUtils.shiftDays(currentMonday, offset)
            val dayLessons = DateTimeUtils.lessonsForDate(
                allLessons = lessons,
                dateMillis = dayMillis,
                parityOffset = parityOffset,
                parityOverride = null
            ).filterNot { it.isOtherSubgroupFor(selectedSubgroup) }
            if (dayLessons.isEmpty()) continue

            val dow = DateTimeUtils.isoDayOfWeek(dayMillis)
            sb.append("📅 ").append(DateTimeUtils.fullDayName(dow))
                .append(", ").append(DateTimeUtils.formatShortDateRu(dayMillis))
                .append("\n")
            for (lesson in dayLessons) {
                totalPrinted++
                sb.append("• ").append(lesson.startTime).append("–").append(lesson.endTime)
                    .append(" [").append(lesson.resolvedTypeLabel()).append("] ")
                    .append(lesson.title)
                if (lesson.room.isNotBlank()) {
                    sb.append(" — ").append(lesson.room)
                }
                if (lesson.teacher.isNotBlank()) {
                    sb.append(" (").append(lesson.teacher).append(")")
                }
                sb.append("\n")
            }
            sb.append("\n")
        }

        if (totalPrinted == 0) {
            sb.append("На текущую неделю занятий не найдено.")
        }
        return sb.toString().trim()
    }

    enum class LiveIphoneHtmlMode {
        NAMED,
        KEY_JOIN
    }

    data class LiveIphoneHtmlConfig(
        val mode: LiveIphoneHtmlMode,
        val projectId: String,
        val databaseId: String,
        val hostUserId: String = "",
        val webToken: String = "",
        val clientName: String = "",
        val defaultSubgroup: String = ""
    )

    fun buildLiveIphoneHtml(
        config: LiveIphoneHtmlConfig,
        initialLessons: List<ScheduleLesson> = emptyList(),
        groupName: String = "",
        universityName: String = "",
        parityOffset: Int = 0
    ): String {
        val defaultSg = ScheduleLesson.normalizeSelectedSubgroup(config.defaultSubgroup) ?: 0
        val configJson = JSONObject().apply {
            put("mode", config.mode.name)
            put("projectId", config.projectId.trim())
            put("databaseId", config.databaseId.trim())
            put("hostUserId", if (config.mode == LiveIphoneHtmlMode.NAMED) config.hostUserId.trim() else "")
            put("webToken", if (config.mode == LiveIphoneHtmlMode.NAMED) config.webToken.trim() else "")
            put("clientName", if (config.mode == LiveIphoneHtmlMode.NAMED) config.clientName.trim() else "")
            put("defaultSubgroup", defaultSg)
        }.toString().replace("</", "<\\/")

        val initialSnapshotJson = if (config.mode == LiveIphoneHtmlMode.NAMED) {
            val lessonsArr = JSONArray()
            for (l in initialLessons.take(200)) {
                lessonsArr.put(
                    JSONObject().apply {
                        put("title", l.title)
                        put("lessonType", l.resolvedType().name)
                        put("customLessonType", l.customLessonType.trim().take(40))
                        put("dayOfWeek", l.dayOfWeek.coerceIn(1L, 7L))
                        put("specificDate", l.specificDate)
                        put("weekParity", l.resolvedParity().name)
                        put("startTime", l.startTime)
                        put("endTime", l.endTime)
                        put("room", l.room)
                        put("teacher", l.teacher)
                        put("notes", l.notes)
                    }
                )
            }
            JSONObject().apply {
                put("groupName", groupName.ifBlank { "Расписание" })
                put("universityName", universityName)
                put("weekParityOffset", parityOffset.coerceIn(0, 1))
                put("lessons", lessonsArr)
                put("syncedAt", System.currentTimeMillis())
            }.toString().replace("</", "<\\/")
        } else {
            "null"
        }

        val pageTitleText = when {
            config.mode == LiveIphoneHtmlMode.NAMED && groupName.isNotBlank() -> "Расписание • $groupName"
            config.mode == LiveIphoneHtmlMode.NAMED -> "Расписание пар"
            else -> "ВУЗ Таймлайн • Подключение"
        }
        val appShortTitle = when {
            config.mode == LiveIphoneHtmlMode.NAMED && groupName.isNotBlank() -> groupName
            else -> "Расписание"
        }
        val safeTitle = escapeHtml(pageTitleText)
        val safeShortTitle = escapeHtml(appShortTitle)

        return """<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, viewport-fit=cover">
<meta name="apple-mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-status-bar-style" content="default">
<meta name="apple-mobile-web-app-title" content="$safeShortTitle">
<title>$safeTitle</title>
<style>
:root {
  --bg: #f2f4f8;
  --card: #ffffff;
  --text: #111827;
  --muted: #6b7280;
  --border: #e5e7eb;
  --accent: #2563eb;
  --accent-soft: #dbeafe;
  --accent-text: #1d4ed8;
  --live-bg: #ecfdf5;
  --live-border: #10b981;
  --live-text: #065f46;
  --warn-bg: #fffbeb;
  --warn-border: #f59e0b;
  --warn-text: #92400e;
  --err-bg: #fef2f2;
  --err-border: #ef4444;
  --err-text: #991b1b;
}
@media (prefers-color-scheme: dark) {
  :root {
    --bg: #0b0f17;
    --card: #151c28;
    --text: #f3f4f6;
    --muted: #9ca3af;
    --border: #263142;
    --accent: #60a5fa;
    --accent-soft: #1e3a8a;
    --accent-text: #bfdbfe;
    --live-bg: #064e3b;
    --live-border: #34d399;
    --live-text: #d1fae5;
    --warn-bg: #451a03;
    --warn-border: #fbbf24;
    --warn-text: #fde68a;
    --err-bg: #450a0a;
    --err-border: #f87171;
    --err-text: #fecaca;
  }
}
* { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
body {
  margin: 0;
  font-family: -apple-system, BlinkMacSystemFont, "SF Pro Text", "Segoe UI", Roboto, sans-serif;
  background: var(--bg);
  color: var(--text);
  padding: env(safe-area-inset-top) 0 env(safe-area-inset-bottom) 0;
  min-height: 100vh;
}
.hidden { display: none !important; }
.header {
  position: sticky;
  top: 0;
  z-index: 10;
  background: var(--card);
  border-bottom: 1px solid var(--border);
  padding: 12px 16px 12px;
}
.title-row { display: flex; justify-content: space-between; align-items: flex-start; gap: 8px; }
h1 { margin: 0; font-size: 20px; font-weight: 700; line-height: 1.2; }
.subtitle { font-size: 13px; color: var(--muted); margin-top: 2px; }
.sync-pill {
  display: inline-flex; align-items: center; gap: 6px;
  font-size: 11px; font-weight: 600; margin-top: 6px;
  padding: 3px 9px; border-radius: 999px;
  background: var(--bg); color: var(--muted); border: 1px solid var(--border);
}
.sync-pill.ok { background: var(--live-bg); color: var(--live-text); border-color: var(--live-border); }
.sync-pill.offline { background: var(--warn-bg); color: var(--warn-text); border-color: var(--warn-border); }
.sync-dot { width: 6px; height: 6px; border-radius: 50%; background: currentColor; }
.header-actions { display: flex; gap: 6px; flex-shrink: 0; }
.hdr-btn {
  border: none; background: var(--accent-soft); color: var(--accent-text);
  font-weight: 600; font-size: 13px; padding: 8px 11px; border-radius: 10px;
  min-height: 36px; cursor: pointer;
}
.hdr-btn.secondary {
  background: var(--bg); color: var(--text); border: 1px solid var(--border);
}
.hdr-btn:disabled { opacity: 0.55; }
.weeks {
  display: grid; grid-template-columns: repeat(3, 1fr); gap: 4px;
  margin-top: 10px; background: var(--bg); padding: 3px; border-radius: 12px;
}
.week-btn {
  border: none; background: transparent; color: var(--muted);
  font-size: 13px; font-weight: 600; padding: 7px 4px; border-radius: 9px; cursor: pointer;
}
.week-btn.active { background: var(--card); color: var(--text); box-shadow: 0 1px 3px rgba(0,0,0,0.08); }
.days {
  display: grid; grid-template-columns: repeat(7, 1fr); gap: 4px; margin-top: 10px;
}
.day-btn {
  border: 1px solid transparent; background: transparent; color: var(--text);
  border-radius: 12px; padding: 6px 2px; display: flex; flex-direction: column; align-items: center; gap: 2px; cursor: pointer;
}
.day-btn.today { border-color: var(--accent); }
.day-btn.active { background: var(--accent); color: #fff; border-color: var(--accent); }
.day-btn .dn { font-size: 11px; opacity: 0.78; }
.day-btn .dd { font-size: 14px; font-weight: 700; }
.dots { display: flex; gap: 2px; height: 5px; align-items: center; }
.dot { width: 4px; height: 4px; border-radius: 50%; background: var(--accent); }
.day-btn.active .dot { background: #fff; }
.subgroups {
  display: flex; gap: 6px; padding: 10px 16px 2px; overflow-x: auto; max-width: 680px; margin: 0 auto;
}
.sg-btn {
  border: 1px solid var(--border); background: var(--card); color: var(--muted);
  font-size: 12px; font-weight: 600; padding: 6px 12px; border-radius: 999px; cursor: pointer; white-space: nowrap;
}
.sg-btn.active { background: var(--accent-soft); color: var(--accent-text); border-color: var(--accent); }
.main { padding: 12px 16px 28px; max-width: 680px; margin: 0 auto; display: flex; flex-direction: column; gap: 10px; }
.live-banner {
  background: var(--live-bg); border: 1px solid var(--live-border); color: var(--live-text);
  border-radius: 14px; padding: 10px 12px; font-size: 13px; font-weight: 600;
}
.card {
  background: var(--card); border: 1px solid var(--border); border-radius: 16px;
  padding: 12px 14px; display: flex; gap: 12px;
}
.card.dimmed { opacity: 0.45; }
.card.now { border-color: var(--accent); box-shadow: 0 0 0 1px var(--accent); }
.time-col { width: 52px; flex-shrink: 0; text-align: right; font-variant-numeric: tabular-nums; }
.time-start { font-size: 14px; font-weight: 700; }
.time-end { font-size: 12px; color: var(--muted); margin-top: 2px; }
.info-col { flex: 1; min-width: 0; }
.badges { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 4px; align-items: center; }
.badge {
  font-size: 11px; font-weight: 700; padding: 2px 7px; border-radius: 6px;
  background: var(--accent-soft); color: var(--accent-text);
}
.title { font-size: 15px; font-weight: 600; line-height: 1.3; }
.meta { font-size: 13px; color: var(--muted); margin-top: 4px; }
.empty { text-align: center; padding: 36px 16px; color: var(--muted); background: var(--card); border: 1px solid var(--border); border-radius: 16px; }
.tip { font-size: 12px; color: var(--muted); text-align: center; padding: 8px 16px 24px; max-width: 680px; margin: 0 auto; }

/* Standalone screens: Connect / Pending / Revoked */
.screen-wrap {
  max-width: 440px; margin: 0 auto; padding: 28px 18px 40px;
  display: flex; flex-direction: column; gap: 14px;
}
.panel {
  background: var(--card); border: 1px solid var(--border); border-radius: 20px;
  padding: 20px; display: flex; flex-direction: column; gap: 12px;
}
.panel h2 { margin: 0; font-size: 20px; font-weight: 700; }
.panel p { margin: 0; font-size: 14px; color: var(--muted); line-height: 1.45; }
.field-label { font-size: 12px; font-weight: 600; color: var(--muted); margin-bottom: 4px; display: block; }
.text-input {
  width: 100%; border: 1px solid var(--border); background: var(--bg); color: var(--text);
  border-radius: 12px; padding: 12px 14px; font-size: 16px; outline: none;
}
.text-input:focus { border-color: var(--accent); }
.key-input { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; letter-spacing: 1.5px; text-transform: uppercase; font-weight: 700; }
.primary-btn {
  width: 100%; border: none; background: var(--accent); color: #fff;
  font-size: 15px; font-weight: 700; padding: 13px 16px; border-radius: 13px; cursor: pointer;
}
.primary-btn:disabled { opacity: 0.55; }
.outline-btn {
  width: 100%; border: 1px solid var(--border); background: transparent; color: var(--text);
  font-size: 14px; font-weight: 600; padding: 11px 14px; border-radius: 13px; cursor: pointer;
}
.alert-box {
  border-radius: 12px; padding: 10px 12px; font-size: 13px; line-height: 1.4;
}
.alert-err { background: var(--err-bg); border: 1px solid var(--err-border); color: var(--err-text); }
.alert-warn { background: var(--warn-bg); border: 1px solid var(--warn-border); color: var(--warn-text); }
.status-icon { font-size: 34px; line-height: 1; }
</style>
</head>
<body>

<!-- 1. Connect by Key Screen (KEY_JOIN mode) -->
<div id="connectScreen" class="screen-wrap hidden">
  <div class="panel">
    <div class="status-icon">🔑</div>
    <h2>Подключение к расписанию</h2>
    <p>Введите ваше имя и специальный ключ от владельца расписания в приложении «ВУЗ Таймлайн». После подтверждения расписание будет обновляться автоматически.</p>
    <div>
      <label class="field-label" for="joinNameInput">Ваше имя (увидит владелец)</label>
      <input id="joinNameInput" class="text-input" type="text" maxlength="60" placeholder="Например: Алексей (iPhone)" autocomplete="name">
    </div>
    <div>
      <label class="field-label" for="joinKeyInput">Ключ доступа</label>
      <input id="joinKeyInput" class="text-input key-input" type="text" maxlength="18" placeholder="ABCD1234" autocomplete="off" autocapitalize="characters">
    </div>
    <div id="connectError" class="alert-box alert-err hidden"></div>
    <button id="connectSubmitBtn" class="primary-btn">Отправить заявку</button>
  </div>
  <div class="tip">Для сохранения подключения откройте этот файл в Safari (Поделиться → Открыть в Safari).</div>
</div>

<!-- 2. Pending Approval Screen (KEY_JOIN mode) -->
<div id="pendingScreen" class="screen-wrap hidden">
  <div class="panel">
    <div class="status-icon">⏳</div>
    <h2>Ожидает подтверждения</h2>
    <p id="pendingDetails">Заявка отправлена владельцу расписания. Как только он подтвердит вас во вкладке «Доступ и iPhone», расписание откроется здесь автоматически.</p>
    <div id="pendingStatusNote" class="alert-box alert-warn">Проверяем статус каждые 5 секунд…</div>
    <button id="checkStatusBtn" class="primary-btn">Проверить статус</button>
    <button id="changeKeyFromPendingBtn" class="outline-btn">Ввести другой ключ</button>
  </div>
</div>

<!-- 3. Revoked Screen (NAMED & KEY_JOIN) -->
<div id="revokedScreen" class="screen-wrap hidden">
  <div class="panel">
    <div class="status-icon">🔒</div>
    <h2>Доступ к расписанию закрыт владельцем</h2>
    <p id="revokedDetails">Владелец расписания отключил доступ или остановил раздачу. Сохранённая копия расписания на этом iPhone очищена.</p>
    <button id="retryAfterRevokeBtn" class="outline-btn">Проверить доступ снова</button>
    <button id="reconnectNewKeyBtn" class="primary-btn hidden">Подключиться по новому ключу</button>
  </div>
</div>

<!-- 4. Live Schedule View -->
<div id="scheduleScreen" class="hidden">
  <div class="header">
    <div class="title-row">
      <div style="min-width:0;flex:1;">
        <h1 id="groupTitle">$safeShortTitle</h1>
        <div class="subtitle" id="daySubtitle"></div>
        <div id="syncPill" class="sync-pill"><span class="sync-dot"></span><span id="syncLabel">Загрузка…</span></div>
      </div>
      <div class="header-actions">
        <button class="hdr-btn secondary" id="refreshBtn" title="Обновить с сервера">Обновить</button>
        <button class="hdr-btn" id="todayBtn">Сегодня</button>
      </div>
    </div>
    <div class="weeks">
      <button class="week-btn" data-w="0">Прошлая</button>
      <button class="week-btn" data-w="1">Текущая</button>
      <button class="week-btn" data-w="2">Следующая</button>
    </div>
    <div class="days" id="daysRow"></div>
  </div>
  <div class="subgroups" id="subgroupRow"></div>
  <div class="main" id="lessonsHost"></div>
  <div class="tip">Совет для iPhone: откройте в Safari → «Поделиться» → «На экран „Домой“», чтобы расписание обновлялось и работало офлайн как приложение.</div>
</div>

<script>
const CONFIG = $configJson;
const INITIAL_SNAPSHOT = $initialSnapshotJson;
const DOC_BASE = 'https://firestore.googleapis.com/v1/projects/' +
  encodeURIComponent(CONFIG.projectId) + '/databases/' +
  encodeURIComponent(CONFIG.databaseId) + '/documents';
const DOC_NAME_PREFIX = 'projects/' + CONFIG.projectId + '/databases/' + CONFIG.databaseId + '/documents/';

const SCOPE_KEY = CONFIG.mode === 'NAMED' ? ('named_' + CONFIG.webToken) : 'keyjoin';
const CACHE_KEY = 'vuz_sched_cache_' + SCOPE_KEY;
const REVOKED_KEY = 'vuz_revoked_' + SCOPE_KEY;
const SESSION_KEY = 'vuz_session_keyjoin';
const SG_KEY = 'vuz_sg_' + SCOPE_KEY;

const SHORT_DAYS = ['', 'Пн', 'Вт', 'Ср', 'Чт', 'Пт', 'Сб', 'Вс'];
const FULL_DAYS = ['', 'Понедельник', 'Вторник', 'Среда', 'Четверг', 'Пятница', 'Суббота', 'Воскресенье'];
const MONTHS_GEN = ['января','февраля','марта','апреля','мая','июня','июля','августа','сентября','октября','ноября','декабря'];
const TYPE_SHORT = { LECTURE:'Лекция', PRACTICE:'Практика', LAB:'Лабораторная', SEMINAR:'Семинар', EXAM:'Экзамен / Зачёт', OTHER:'Занятие' };

const SG_AFTER_RE = /(?:п\s*\/\s*г|п\.\s*г\.?|пг|подгрупп[аеы]?|подгр\.?)\s*№?\s*([1-4])\b/iu;
const SG_BEFORE_RE = /\b([1-4])\s*(?:[-–]?(?:я|й|ая)\s*)?(?:п\s*\/\s*г|п\.\s*г\.?|пг|подгрупп[аеы]?|подгр\.?)/iu;

function lsGet(k) { try { return localStorage.getItem(k); } catch (_) { return null; } }
function lsSet(k, v) { try { localStorage.setItem(k, v); } catch (_) {} }
function lsRemove(k) { try { localStorage.removeItem(k); } catch (_) {} }

function esc(s) {
  return String(s == null ? '' : s)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

function pad(n) { return String(n).padStart(2, '0'); }
function toIso(d) { return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate()); }
function localTodayIso() { return toIso(new Date()); }
function isoDow(d) { const g = d.getDay(); return g === 0 ? 7 : g; }
function startOfWeek(d) {
  const res = new Date(d.getFullYear(), d.getMonth(), d.getDate());
  res.setDate(res.getDate() - (isoDow(res) - 1));
  return res;
}
function addDays(d, n) {
  const res = new Date(d.getFullYear(), d.getMonth(), d.getDate());
  res.setDate(res.getDate() + n);
  return res;
}
function isoWeekNumber(d) {
  const tmp = new Date(Date.UTC(d.getFullYear(), d.getMonth(), d.getDate()));
  tmp.setUTCDate(tmp.getUTCDate() + 4 - (tmp.getUTCDay() || 7));
  const yearStart = new Date(Date.UTC(tmp.getUTCFullYear(), 0, 1));
  return Math.ceil((((tmp - yearStart) / 86400000) + 1) / 7);
}
function weekParityForDate(d, offset) {
  return ((isoWeekNumber(d) + (Number(offset) || 0)) % 2 === 1) ? 'ODD' : 'EVEN';
}
function toMin(hhmm) {
  const parts = String(hhmm || '00:00').split(':').map(Number);
  return (parts[0] || 0) * 60 + (parts[1] || 0);
}
function extractSubgroup(title, notes) {
  const combined = String(title || '') + ' ' + String(notes || '');
  const m1 = SG_AFTER_RE.exec(combined);
  if (m1) return Number(m1[1]) || 0;
  const m2 = SG_BEFORE_RE.exec(combined);
  if (m2) return Number(m2[1]) || 0;
  return 0;
}
function randomAlphaNum(len) {
  const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789';
  let out = '';
  if (window.crypto && window.crypto.getRandomValues) {
    const arr = new Uint32Array(len);
    window.crypto.getRandomValues(arr);
    for (let i = 0; i < len; i++) out += chars[arr[i] % chars.length];
    return out;
  }
  for (let i = 0; i < len; i++) out += chars[Math.floor(Math.random() * chars.length)];
  return out;
}

// --- Firestore REST v1 Helpers ---
function parseFsValue(v) {
  if (!v || typeof v !== 'object') return null;
  if ('stringValue' in v) return v.stringValue;
  if ('integerValue' in v) return Number(v.integerValue);
  if ('doubleValue' in v) return Number(v.doubleValue);
  if ('booleanValue' in v) return Boolean(v.booleanValue);
  if ('nullValue' in v) return null;
  if ('timestampValue' in v) return v.timestampValue;
  if ('arrayValue' in v) return (v.arrayValue.values || []).map(parseFsValue);
  if ('mapValue' in v) {
    const obj = {};
    const f = v.mapValue.fields || {};
    Object.keys(f).forEach(k => { obj[k] = parseFsValue(f[k]); });
    return obj;
  }
  return null;
}
function parseFsDoc(json) {
  const obj = {};
  const f = (json && json.fields) || {};
  Object.keys(f).forEach(k => { obj[k] = parseFsValue(f[k]); });
  return obj;
}
async function fetchFsDoc(relPath) {
  try {
    const res = await fetch(DOC_BASE + '/' + relPath, { method: 'GET', cache: 'no-store' });
    if (res.status === 200) {
      const json = await res.json();
      return { ok: true, status: 200, data: parseFsDoc(json), revoked: false, offline: false };
    }
    if (res.status === 403 || res.status === 404) {
      return { ok: false, status: res.status, revoked: true, offline: false };
    }
    return { ok: false, status: res.status, revoked: false, offline: false };
  } catch (_) {
    return { ok: false, status: 0, revoked: false, offline: true };
  }
}

// --- State ---
let session = null;
let currentSnapshot = null;
let selectedIso = localTodayIso();
let selectedSubgroup = Number(lsGet(SG_KEY) ?? CONFIG.defaultSubgroup ?? 0);
let syncState = { kind: 'idle', label: 'Загрузка…' };
let isSyncing = false;
let pendingPollTimer = null;

function activeCredentials() {
  if (CONFIG.mode === 'NAMED') {
    return { hostUserId: CONFIG.hostUserId, webToken: CONFIG.webToken, clientName: CONFIG.clientName };
  }
  return session;
}

function loadCachedSnapshot() {
  const raw = lsGet(CACHE_KEY);
  if (raw) {
    try {
      const parsed = JSON.parse(raw);
      if (parsed && Array.isArray(parsed.lessons)) return parsed;
    } catch (_) {}
  }
  return null;
}

function saveCachedSnapshot(snap) {
  currentSnapshot = snap;
  lsSet(CACHE_KEY, JSON.stringify(snap));
}

function wipeCacheAndRevoke() {
  stopPendingPoll();
  currentSnapshot = null;
  lsRemove(CACHE_KEY);
  lsSet(REVOKED_KEY, '1');
  const host = document.getElementById('lessonsHost');
  if (host) host.innerHTML = '';
  showOnlyScreen('revokedScreen');
  const reconnectBtn = document.getElementById('reconnectNewKeyBtn');
  if (reconnectBtn) reconnectBtn.classList.toggle('hidden', CONFIG.mode !== 'KEY_JOIN');
}

function showOnlyScreen(id) {
  ['connectScreen', 'pendingScreen', 'revokedScreen', 'scheduleScreen'].forEach(sid => {
    const el = document.getElementById(sid);
    if (el) el.classList.toggle('hidden', sid !== id);
  });
}

function setSyncPill(kind, label) {
  syncState = { kind, label };
  const pill = document.getElementById('syncPill');
  const txt = document.getElementById('syncLabel');
  if (!pill || !txt) return;
  pill.className = 'sync-pill' + (kind === 'ok' ? ' ok' : (kind === 'offline' ? ' offline' : ''));
  txt.textContent = label;
}

function formatSyncTime(ms) {
  const d = new Date(ms || Date.now());
  return pad(d.getHours()) + ':' + pad(d.getMinutes());
}

function stopPendingPoll() {
  if (pendingPollTimer) {
    clearInterval(pendingPollTimer);
    pendingPollTimer = null;
  }
}

function startPendingPoll() {
  stopPendingPoll();
  pendingPollTimer = setInterval(() => {
    if (!document.hidden) syncFromServer(false);
  }, 5000);
}

// --- Dynamic 3-week Builder ---
function buildThreeWeeks(snapshot) {
  const lessons = (snapshot && Array.isArray(snapshot.lessons)) ? snapshot.lessons : [];
  const parityOffset = Number(snapshot && snapshot.weekParityOffset) || 0;
  const baseMonday = addDays(startOfWeek(new Date()), -7);
  const days = [];
  for (let offset = 0; offset < 21; offset++) {
    const date = addDays(baseMonday, offset);
    const iso = toIso(date);
    const dow = isoDow(date);
    const parity = weekParityForDate(date, parityOffset);
    const matched = lessons.filter(l => {
      const sd = String(l.specificDate || '').trim();
      if (sd) return sd === iso;
      if (Number(l.dayOfWeek) !== dow) return false;
      const wp = String(l.weekParity || 'ALL');
      return wp === 'ALL' || wp === parity;
    }).map(l => ({
      title: String(l.title || ''),
      typeTag: String(l.customLessonType || '').trim() || TYPE_SHORT[l.lessonType] || 'Занятие',
      start: String(l.startTime || '08:00'),
      end: String(l.endTime || '09:30'),
      room: String(l.room || ''),
      teacher: String(l.teacher || ''),
      notes: String(l.notes || ''),
      subgroup: extractSubgroup(l.title, l.notes)
    })).sort((a, b) => a.start.localeCompare(b.start) || a.end.localeCompare(b.end) || a.title.localeCompare(b.title));

    days.push({
      iso,
      weekIdx: Math.floor(offset / 7),
      dow,
      shortDay: SHORT_DAYS[dow],
      fullTitle: FULL_DAYS[dow] + ', ' + date.getDate() + ' ' + MONTHS_GEN[date.getMonth()],
      dom: date.getDate(),
      lessons: matched
    });
  }
  return days;
}

function renderSchedule() {
  if (!currentSnapshot) return;
  showOnlyScreen('scheduleScreen');
  const days = buildThreeWeeks(currentSnapshot);
  const todayIso = localTodayIso();
  if (!days.some(d => d.iso === selectedIso)) {
    selectedIso = days.some(d => d.iso === todayIso) ? todayIso : (days[7] ? days[7].iso : days[0].iso);
  }
  const activeDay = days.find(d => d.iso === selectedIso) || days[0];
  const activeWeek = activeDay.weekIdx;

  document.getElementById('groupTitle').textContent = currentSnapshot.groupName || 'Расписание';
  const uni = currentSnapshot.universityName || '';
  document.getElementById('daySubtitle').textContent = activeDay.fullTitle + (uni ? ' • ' + uni : '');
  setSyncPill(syncState.kind, syncState.label);

  document.querySelectorAll('.week-btn').forEach(btn => {
    const w = Number(btn.dataset.w);
    btn.classList.toggle('active', w === activeWeek);
    btn.onclick = () => {
      const target = days.find(d => d.weekIdx === w && d.dow === activeDay.dow) || days.find(d => d.weekIdx === w);
      if (target) { selectedIso = target.iso; renderSchedule(); }
    };
  });

  document.getElementById('todayBtn').onclick = () => {
    const t = days.find(d => d.iso === todayIso) || days[7] || days[0];
    if (t) { selectedIso = t.iso; renderSchedule(); }
  };

  const daysRow = document.getElementById('daysRow');
  daysRow.innerHTML = '';
  days.filter(d => d.weekIdx === activeWeek).forEach(d => {
    const btn = document.createElement('button');
    btn.className = 'day-btn' + (d.iso === todayIso ? ' today' : '') + (d.iso === activeDay.iso ? ' active' : '');
    const count = d.lessons.filter(l => !selectedSubgroup || !l.subgroup || l.subgroup === selectedSubgroup).length;
    let dots = '';
    for (let i = 0; i < Math.min(4, count); i++) dots += '<span class="dot"></span>';
    btn.innerHTML = '<span class="dn">' + esc(d.shortDay) + '</span><span class="dd">' + d.dom + '</span><span class="dots">' + dots + '</span>';
    btn.onclick = () => { selectedIso = d.iso; renderSchedule(); };
    daysRow.appendChild(btn);
  });

  const sgRow = document.getElementById('subgroupRow');
  sgRow.innerHTML = '';
  [[0, 'Все п/г'], [1, 'п/г 1'], [2, 'п/г 2'], [3, 'п/г 3']].forEach(([val, lbl]) => {
    const btn = document.createElement('button');
    btn.className = 'sg-btn' + (selectedSubgroup === val ? ' active' : '');
    btn.textContent = lbl;
    btn.onclick = () => {
      selectedSubgroup = val;
      lsSet(SG_KEY, String(val));
      renderSchedule();
    };
    sgRow.appendChild(btn);
  });

  const host = document.getElementById('lessonsHost');
  host.innerHTML = '';

  const now = new Date();
  const nowMin = now.getHours() * 60 + now.getMinutes();
  const myLessons = activeDay.lessons.filter(l => !selectedSubgroup || !l.subgroup || l.subgroup === selectedSubgroup);

  if (activeDay.iso === todayIso && myLessons.length > 0) {
    const current = myLessons.find(l => nowMin >= toMin(l.start) && nowMin < toMin(l.end));
    const next = myLessons.find(l => nowMin < toMin(l.start));
    const banner = document.createElement('div');
    banner.className = 'live-banner';
    if (current) {
      const left = toMin(current.end) - nowMin;
      banner.textContent = 'Сейчас идёт: ' + current.title + ' • до конца ' + left + ' мин';
    } else if (next) {
      const until = toMin(next.start) - nowMin;
      banner.textContent = 'Следующая пара в ' + next.start + ': ' + next.title + ' (через ' + until + ' мин)';
    } else {
      banner.textContent = 'На сегодня пары закончились';
    }
    host.appendChild(banner);
  }

  if (activeDay.lessons.length === 0) {
    const empty = document.createElement('div');
    empty.className = 'empty';
    empty.textContent = 'В этот день занятий нет';
    host.appendChild(empty);
    return;
  }

  activeDay.lessons.forEach(l => {
    const isOther = selectedSubgroup > 0 && l.subgroup > 0 && l.subgroup !== selectedSubgroup;
    const isNow = !isOther && activeDay.iso === todayIso && nowMin >= toMin(l.start) && nowMin < toMin(l.end);
    const card = document.createElement('div');
    card.className = 'card' + (isOther ? ' dimmed' : '') + (isNow ? ' now' : '');
    const badges = [
      '<span class="badge">' + esc(l.typeTag) + '</span>',
      l.subgroup > 0 ? '<span class="badge">п/г ' + l.subgroup + '</span>' : ''
    ].join('');
    const meta = [l.room, l.teacher, l.notes].filter(Boolean).join(' • ');
    card.innerHTML =
      '<div class="time-col"><div class="time-start">' + esc(l.start) + '</div><div class="time-end">' + esc(l.end) + '</div></div>' +
      '<div class="info-col"><div class="badges">' + badges + '</div><div class="title">' + esc(l.title) + '</div>' +
      (meta ? '<div class="meta">' + esc(meta) + '</div>' : '') + '</div>';
    host.appendChild(card);
  });
}

// --- Live Sync Engine ---
async function syncFromServer(userInitiated, isRetry) {
  const creds = activeCredentials();
  if (!creds || !creds.hostUserId || !creds.webToken) return;
  if (isSyncing && !isRetry) return;
  isSyncing = true;
  const refreshBtn = document.getElementById('refreshBtn');
  if (refreshBtn) { refreshBtn.disabled = true; refreshBtn.textContent = '…'; }
  if (currentSnapshot) setSyncPill('idle', 'Обновление…');

  try {
    const accessRes = await fetchFsDoc(
      'scheduleShares/' + encodeURIComponent(creds.hostUserId) +
      '/webAccess/' + encodeURIComponent(creds.webToken)
    );
    if (accessRes.revoked) {
      wipeCacheAndRevoke();
      return;
    }
    if (accessRes.offline || !accessRes.ok) {
      if (currentSnapshot) {
        setSyncPill('offline', 'Офлайн • сохранённая копия');
      } else if (CONFIG.mode === 'KEY_JOIN' && session) {
        const note = document.getElementById('pendingStatusNote');
        if (note) note.textContent = 'Нет связи с сервером — повторим автоматически…';
      }
      return;
    }

    const access = accessRes.data;
    if (access.status === 'PENDING') {
      currentSnapshot = null;
      lsRemove(CACHE_KEY);
      lsRemove(REVOKED_KEY);
      showPendingScreen();
      startPendingPoll();
      return;
    }

    if (access.status !== 'APPROVED' || !access.feedSecret) {
      wipeCacheAndRevoke();
      return;
    }

    stopPendingPoll();
    const snapRes = await fetchFsDoc(
      'scheduleShares/' + encodeURIComponent(creds.hostUserId) +
      '/webSnapshots/' + encodeURIComponent(access.feedSecret)
    );
    if (snapRes.revoked) {
      // Handle rare secret rotation race by retrying webAccess once
      if (!isRetry) {
        isSyncing = false;
        return await syncFromServer(userInitiated, true);
      }
      wipeCacheAndRevoke();
      return;
    }
    if (snapRes.offline || !snapRes.ok) {
      if (currentSnapshot) {
        setSyncPill('offline', 'Офлайн • сохранённая копия');
      }
      return;
    }

    lsRemove(REVOKED_KEY);
    const freshSnap = {
      groupName: String(snapRes.data.groupName || 'Расписание'),
      universityName: String(snapRes.data.universityName || ''),
      weekParityOffset: Number(snapRes.data.weekParityOffset) || 0,
      lessons: Array.isArray(snapRes.data.lessons) ? snapRes.data.lessons : [],
      syncedAt: Date.now()
    };
    saveCachedSnapshot(freshSnap);
    setSyncPill('ok', 'Обновлено ' + formatSyncTime(freshSnap.syncedAt));
    renderSchedule();
  } finally {
    isSyncing = false;
    if (refreshBtn) { refreshBtn.disabled = false; refreshBtn.textContent = 'Обновить'; }
  }
}

function showPendingScreen() {
  showOnlyScreen('pendingScreen');
  const details = document.getElementById('pendingDetails');
  const note = document.getElementById('pendingStatusNote');
  if (details && session) {
    const label = [session.hostDisplayName, session.groupName].filter(Boolean).join(' • ');
    details.textContent = 'Заявка от «' + session.clientName + '» отправлена (' +
      (label || ('ключ ' + session.shareKey)) +
      '). Как только владелец нажмёт «Подтвердить», расписание откроется автоматически.';
  }
  if (note) note.textContent = 'Проверяем статус каждые 5 секунд…';
}

// --- Universal KEY_JOIN Submit Flow ---
async function submitKeyJoin() {
  const nameEl = document.getElementById('joinNameInput');
  const keyEl = document.getElementById('joinKeyInput');
  const errEl = document.getElementById('connectError');
  const btn = document.getElementById('connectSubmitBtn');
  const cleanName = String(nameEl.value || '').trim().slice(0, 60);
  const cleanKey = String(keyEl.value || '').trim().toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 16);

  const showErr = msg => { errEl.textContent = msg; errEl.classList.remove('hidden'); };
  errEl.classList.add('hidden');

  if (!cleanName) { showErr('Введите ваше имя, чтобы владелец узнал вас в списке заявок.'); return; }
  if (cleanKey.length < 6 || cleanKey.length > 16) {
    showErr('Введите корректный ключ доступа (от 6 до 16 латинских букв и цифр).');
    return;
  }

  btn.disabled = true;
  btn.textContent = 'Подключение…';
  try {
    const dirRes = await fetchFsDoc('shareDirectory/' + encodeURIComponent(cleanKey));
    if (dirRes.offline) {
      showErr('Нет подключения к интернету. Проверьте сеть и попробуйте снова.');
      return;
    }
    if (!dirRes.ok || !dirRes.data || dirRes.data.active !== true || !dirRes.data.hostUserId) {
      showErr('Ключ не найден или раздача расписания отключена владельцем.');
      return;
    }

    const hostUserId = String(dirRes.data.hostUserId);
    const clientId = 'web_' + randomAlphaNum(24);
    const webToken = randomAlphaNum(32);

    const commitBody = {
      writes: [
        {
          update: {
            name: DOC_NAME_PREFIX + 'scheduleShares/' + hostUserId + '/clients/' + clientId,
            fields: {
              hostUserId: { stringValue: hostUserId },
              clientUserId: { stringValue: clientId },
              shareKey: { stringValue: cleanKey },
              clientDisplayName: { stringValue: cleanName },
              clientEmail: { stringValue: '' },
              clientType: { stringValue: 'IPHONE_HTML' },
              webToken: { stringValue: webToken },
              status: { stringValue: 'PENDING' }
            }
          },
          currentDocument: { exists: false },
          updateTransforms: [
            { fieldPath: 'createdAt', setToServerValue: 'REQUEST_TIME' },
            { fieldPath: 'updatedAt', setToServerValue: 'REQUEST_TIME' }
          ]
        },
        {
          update: {
            name: DOC_NAME_PREFIX + 'scheduleShares/' + hostUserId + '/webAccess/' + webToken,
            fields: {
              hostUserId: { stringValue: hostUserId },
              clientId: { stringValue: clientId },
              webToken: { stringValue: webToken },
              shareKey: { stringValue: cleanKey },
              status: { stringValue: 'PENDING' },
              feedSecret: { stringValue: '' }
            }
          },
          currentDocument: { exists: false },
          updateTransforms: [
            { fieldPath: 'createdAt', setToServerValue: 'REQUEST_TIME' },
            { fieldPath: 'updatedAt', setToServerValue: 'REQUEST_TIME' }
          ]
        }
      ]
    };

    const commitRes = await fetch(DOC_BASE + ':commit', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(commitBody)
    });

    if (!commitRes.ok) {
      showErr('Не удалось отправить заявку. Возможно, владелец сменил ключ или выключил раздачу.');
      return;
    }

    session = {
      hostUserId,
      shareKey: cleanKey,
      hostDisplayName: String(dirRes.data.hostDisplayName || ''),
      groupName: String(dirRes.data.groupName || ''),
      clientId,
      webToken,
      clientName: cleanName
    };
    lsSet(SESSION_KEY, JSON.stringify(session));
    lsRemove(REVOKED_KEY);
    lsRemove(CACHE_KEY);
    showPendingScreen();
    startPendingPoll();
    syncFromServer(true);
  } catch (_) {
    showErr('Ошибка сети при отправке заявки. Попробуйте снова.');
  } finally {
    btn.disabled = false;
    btn.textContent = 'Отправить заявку';
  }
}

function resetKeyJoinSession() {
  stopPendingPoll();
  session = null;
  currentSnapshot = null;
  lsRemove(SESSION_KEY);
  lsRemove(CACHE_KEY);
  lsRemove(REVOKED_KEY);
  const errEl = document.getElementById('connectError');
  if (errEl) errEl.classList.add('hidden');
  showOnlyScreen('connectScreen');
}

// --- Wire Buttons & Boot ---
document.getElementById('refreshBtn').onclick = () => syncFromServer(true);
document.getElementById('connectSubmitBtn').onclick = submitKeyJoin;
document.getElementById('checkStatusBtn').onclick = () => syncFromServer(true);
document.getElementById('changeKeyFromPendingBtn').onclick = resetKeyJoinSession;
document.getElementById('reconnectNewKeyBtn').onclick = resetKeyJoinSession;
document.getElementById('retryAfterRevokeBtn').onclick = () => syncFromServer(true);
document.getElementById('joinKeyInput').addEventListener('keydown', e => {
  if (e.key === 'Enter') submitKeyJoin();
});
document.addEventListener('visibilitychange', () => {
  if (!document.hidden) syncFromServer(false);
});
window.addEventListener('online', () => syncFromServer(false));
setInterval(() => { if (currentSnapshot) renderSchedule(); }, 30000);

(function boot() {
  if (CONFIG.mode === 'NAMED') {
    if (lsGet(REVOKED_KEY) === '1') {
      showOnlyScreen('revokedScreen');
      syncFromServer(false);
      return;
    }
    const cached = loadCachedSnapshot();
    currentSnapshot = cached || INITIAL_SNAPSHOT;
    if (currentSnapshot) {
      setSyncPill('idle', 'Синхронизация…');
      renderSchedule();
    }
    syncFromServer(false);
  } else {
    const rawSession = lsGet(SESSION_KEY);
    if (rawSession) {
      try { session = JSON.parse(rawSession); } catch (_) { session = null; }
    }
    if (!session || !session.hostUserId || !session.webToken) {
      showOnlyScreen('connectScreen');
      return;
    }
    if (lsGet(REVOKED_KEY) === '1') {
      showOnlyScreen('revokedScreen');
      document.getElementById('reconnectNewKeyBtn').classList.remove('hidden');
      syncFromServer(false);
      return;
    }
    const cached = loadCachedSnapshot();
    if (cached) {
      currentSnapshot = cached;
      setSyncPill('idle', 'Синхронизация…');
      renderSchedule();
    } else {
      showPendingScreen();
    }
    syncFromServer(false);
  }
})();
</script>
</body>
</html>"""
    }

    fun shareNamedLiveHtmlForIphone(
        context: Context,
        config: LiveIphoneHtmlConfig,
        initialLessons: List<ScheduleLesson>,
        groupName: String,
        universityName: String,
        parityOffset: Int
    ): Result<Unit> = runCatching {
        val content = buildLiveIphoneHtml(
            config = config,
            initialLessons = initialLessons,
            groupName = groupName,
            universityName = universityName,
            parityOffset = parityOffset
        )
        val recipientSlug = safeSlug(config.clientName.ifBlank { groupName })
        shareExportFile(
            context = context,
            fileName = "vuz_iphone_${recipientSlug}.html",
            mimeType = "text/html",
            chooserTitle = "Отправить именной HTML для iPhone (${config.clientName})",
            content = content
        )
    }

    fun shareUniversalKeyHtmlForIphone(
        context: Context,
        projectId: String,
        databaseId: String
    ): Result<Unit> = runCatching {
        val content = buildLiveIphoneHtml(
            config = LiveIphoneHtmlConfig(
                mode = LiveIphoneHtmlMode.KEY_JOIN,
                projectId = projectId,
                databaseId = databaseId
            )
        )
        shareExportFile(
            context = context,
            fileName = "vuz_iphone_connect.html",
            mimeType = "text/html",
            chooserTitle = "Отправить пустой HTML для iPhone (вход по ключу)",
            content = content
        )
    }

    fun shareIcsForIphone(
        context: Context,
        lessons: List<ScheduleLesson>,
        groupName: String,
        parityOffset: Int,
        selectedSubgroup: String,
        reminderMinutesBefore: Int
    ): Result<Unit> = runCatching {
        val content = buildIcsCalendar(
            lessons = lessons,
            groupName = groupName,
            parityOffset = parityOffset,
            selectedSubgroup = selectedSubgroup,
            reminderMinutesBefore = reminderMinutesBefore
        )
        shareExportFile(
            context = context,
            fileName = "vuz_schedule_${safeSlug(groupName)}.ics",
            mimeType = "text/calendar",
            chooserTitle = "Отправить календарь (.ics) на iPhone",
            content = content
        )
    }

    fun shareHtmlForIphone(
        context: Context,
        lessons: List<ScheduleLesson>,
        groupName: String,
        universityName: String,
        parityOffset: Int,
        selectedSubgroup: String
    ): Result<Unit> = runCatching {
        val content = buildIphoneHtmlSchedule(
            lessons = lessons,
            groupName = groupName,
            universityName = universityName,
            parityOffset = parityOffset,
            selectedSubgroup = selectedSubgroup
        )
        shareExportFile(
            context = context,
            fileName = "vuz_schedule_${safeSlug(groupName)}.html",
            mimeType = "text/html",
            chooserTitle = "Отправить веб-расписание для Safari (.html)",
            content = content
        )
    }

    fun sharePlainText(
        context: Context,
        lessons: List<ScheduleLesson>,
        groupName: String,
        parityOffset: Int,
        selectedSubgroup: String
    ): Result<Unit> = runCatching {
        val text = buildPlainTextSchedule(
            lessons = lessons,
            groupName = groupName,
            parityOffset = parityOffset,
            selectedSubgroup = selectedSubgroup
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Расписание ${groupName.ifBlank { "ВУЗ" }}")
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, "Отправить расписание текстом").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun shareExportFile(
        context: Context,
        fileName: String,
        mimeType: String,
        chooserTitle: String,
        content: String
    ) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        // Clean stale export files so cache stays tidy
        dir.listFiles()?.filter { it.name != fileName }?.forEach { runCatching { it.delete() } }
        val target = File(dir, fileName)
        target.writeText(content, Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            target
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            clipData = ClipData.newUri(context.contentResolver, fileName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun safeSlug(raw: String): String {
        val cleaned = raw.trim().lowercase(Locale.US).replace(Regex("[^a-z0-9_-]"), "_")
        return cleaned.trim('_').take(24).ifBlank { "vuz" }
    }

    private fun escapeIcsText(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\r\n", "\n")
        .replace("\r", "\n")
        .replace("\n", "\\n")
        .replace(",", "\\,")
        .replace(";", "\\;")

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private fun shortHash(seed: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }
}
