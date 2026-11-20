package com.example.data.sync

import android.content.Context
import android.net.Uri
import com.example.data.model.LessonType
import com.example.data.model.ScheduleLesson
import com.example.data.model.ScheduleSourceType
import com.example.data.model.WeekParity
import com.example.util.DateTimeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class ScheduleImportEngine(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    suspend fun fetchFromUrl(
        rawUrl: String,
        sourceType: ScheduleSourceType,
        parityOffset: Int
    ): Result<List<ScheduleLesson>> = withContext(Dispatchers.IO) {
        try {
            val trimmed = rawUrl.trim()
            require(trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
                "Ссылка должна начинаться с https:// или http://"
            }
            val request = Request.Builder()
                .url(trimmed)
                .header("Accept", "text/calendar, application/json, text/plain, */*")
                .header("User-Agent", "VuzTimelineAndroid/1.0")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Сервер вернул ошибку HTTP ${response.code}")
                    )
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    return@withContext Result.failure(
                        IllegalStateException("Сервер вернул пустой ответ")
                    )
                }
                val lessons = when {
                    sourceType == ScheduleSourceType.JSON || body.trimStart().startsWith("{") || body.trimStart().startsWith("[") ->
                        parseJson(body)
                    else ->
                        parseIcs(body, parityOffset)
                }
                if (lessons.isEmpty()) {
                    Result.failure(IllegalStateException("Не удалось найти занятия в полученном файле"))
                } else {
                    Result.success(lessons)
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        parityOffset: Int
    ): Result<List<ScheduleLesson>> = withContext(Dispatchers.IO) {
        try {
            val content = context.contentResolver.openInputStream(uri)?.use { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
            } ?: return@withContext Result.failure(
                IllegalStateException("Не удалось прочитать выбранный файл")
            )

            val lessons = if (content.trimStart().startsWith("{") || content.trimStart().startsWith("[")) {
                parseJson(content)
            } else {
                parseIcs(content, parityOffset)
            }
            if (lessons.isEmpty()) {
                Result.failure(IllegalStateException("В файле не найдено ни одного занятия"))
            } else {
                Result.success(lessons)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Pure-Kotlin RFC 5545 iCalendar (.ics) parser supporting line unfolding, TZID/UTC times,
     * RRULE weekly/biweekly recurrence, and Russian academic lesson type detection.
     */
    fun parseIcs(rawContent: String, parityOffset: Int = 0): List<ScheduleLesson> {
        val unfolded = unfoldIcsLines(rawContent)
        val lessons = mutableListOf<ScheduleLesson>()
        var inEvent = false
        var summary = ""
        var dtStartRaw = ""
        var dtStartTz = ""
        var dtEndRaw = ""
        var dtEndTz = ""
        var location = ""
        var description = ""
        var rrule = ""
        var uid = ""

        fun resetEvent() {
            summary = ""
            dtStartRaw = ""
            dtStartTz = ""
            dtEndRaw = ""
            dtEndTz = ""
            location = ""
            description = ""
            rrule = ""
            uid = ""
        }

        for (line in unfolded) {
            when {
                line.equals("BEGIN:VEVENT", ignoreCase = true) -> {
                    inEvent = true
                    resetEvent()
                }
                line.equals("END:VEVENT", ignoreCase = true) -> {
                    if (inEvent && summary.isNotBlank() && dtStartRaw.isNotBlank()) {
                        buildLessonFromEvent(
                            summary = unescapeIcsText(summary),
                            dtStartRaw = dtStartRaw,
                            dtStartTz = dtStartTz,
                            dtEndRaw = dtEndRaw,
                            dtEndTz = dtEndTz,
                            location = unescapeIcsText(location),
                            description = unescapeIcsText(description),
                            rrule = rrule,
                            uid = uid,
                            parityOffset = parityOffset
                        )?.let { lessons.add(it) }
                    }
                    inEvent = false
                }
                inEvent -> {
                    val colonIdx = line.indexOf(':')
                    if (colonIdx <= 0) continue
                    val keyPart = line.substring(0, colonIdx)
                    val value = line.substring(colonIdx + 1).trim()
                    val baseKey = keyPart.substringBefore(';').uppercase(Locale.US)
                    val tzid = extractTzid(keyPart)

                    when (baseKey) {
                        "SUMMARY" -> summary = value
                        "DTSTART" -> {
                            dtStartRaw = value
                            dtStartTz = tzid
                        }
                        "DTEND" -> {
                            dtEndRaw = value
                            dtEndTz = tzid
                        }
                        "LOCATION" -> location = value
                        "DESCRIPTION" -> description = value
                        "RRULE" -> rrule = value
                        "UID" -> uid = value
                    }
                }
            }
        }
        return lessons
    }

    private fun buildLessonFromEvent(
        summary: String,
        dtStartRaw: String,
        dtStartTz: String,
        dtEndRaw: String,
        dtEndTz: String,
        location: String,
        description: String,
        rrule: String,
        uid: String,
        parityOffset: Int
    ): ScheduleLesson? {
        val startMillis = parseIcsTimestamp(dtStartRaw, dtStartTz) ?: return null
        val endMillis = parseIcsTimestamp(dtEndRaw, dtEndTz) ?: (startMillis + 95 * 60_000L)

        val startCal = Calendar.getInstance().apply { timeInMillis = startMillis }
        val endCal = Calendar.getInstance().apply { timeInMillis = endMillis }

        val startTime = String.format(
            Locale.US, "%02d:%02d",
            startCal.get(Calendar.HOUR_OF_DAY),
            startCal.get(Calendar.MINUTE)
        )
        val endTime = String.format(
            Locale.US, "%02d:%02d",
            endCal.get(Calendar.HOUR_OF_DAY),
            endCal.get(Calendar.MINUTE)
        )

        val dayOfWeek = DateTimeUtils.isoDayOfWeek(startMillis).toLong()
        val isRecurring = rrule.contains("FREQ=WEEKLY", ignoreCase = true)
        val isBiweekly = rrule.contains("INTERVAL=2", ignoreCase = true)

        val weekParity = when {
            isRecurring && isBiweekly -> DateTimeUtils.weekParityForDate(startMillis, parityOffset)
            isRecurring -> WeekParity.ALL
            else -> WeekParity.ALL
        }

        val specificDate = if (isRecurring) "" else DateTimeUtils.formatIsoDate(startMillis)
        val detectedType = detectLessonType("$summary $description")
        val extractedTeacher = extractTeacherFromDescription(description)

        return ScheduleLesson(
            title = summary.trim().take(150),
            lessonType = detectedType.name,
            dayOfWeek = dayOfWeek,
            specificDate = specificDate,
            weekParity = weekParity.name,
            startTime = startTime,
            endTime = endTime,
            room = location.trim().take(100),
            teacher = extractedTeacher.take(120),
            notes = description.trim().take(500),
            source = ScheduleSourceType.ICAL.name,
            externalUid = uid.trim().take(128)
        )
    }

    private fun unfoldIcsLines(raw: String): List<String> {
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n")
        val result = mutableListOf<String>()
        for (line in normalized.split("\n")) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && result.isNotEmpty()) {
                result[result.lastIndex] = result.last() + line.substring(1)
            } else if (line.isNotBlank()) {
                result.add(line)
            }
        }
        return result
    }

    private fun extractTzid(keyPart: String): String {
        val parts = keyPart.split(";")
        for (part in parts) {
            if (part.startsWith("TZID=", ignoreCase = true)) {
                return part.substringAfter('=').trim('"')
            }
        }
        return ""
    }

    private fun parseIcsTimestamp(raw: String, tzid: String): Long? {
        val clean = raw.trim()
        return try {
            when {
                clean.endsWith("Z") && clean.length >= 16 -> {
                    SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }.parse(clean)?.time
                }
                clean.contains("T") && clean.length >= 15 -> {
                    SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).apply {
                        timeZone = if (tzid.isNotBlank()) TimeZone.getTimeZone(tzid) else TimeZone.getDefault()
                    }.parse(clean.take(15))?.time
                }
                clean.length == 8 -> {
                    SimpleDateFormat("yyyyMMdd", Locale.US).parse(clean)?.time
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun unescapeIcsText(text: String): String =
        text.replace("\\n", "\n")
            .replace("\\N", "\n")
            .replace("\\,", ",")
            .replace("\\;", ";")
            .replace("\\\\", "\\")

    private fun extractTeacherFromDescription(description: String): String {
        if (description.isBlank()) return ""
        val lines = description.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        val labeled = lines.firstOrNull { line ->
            line.startsWith("Преподаватель:", ignoreCase = true) ||
                line.startsWith("Преп.:", ignoreCase = true) ||
                line.startsWith("Teacher:", ignoreCase = true)
        }
        return if (labeled != null) {
            labeled.substringAfter(':').trim()
        } else {
            lines.firstOrNull { it.length in 5..60 && !it.startsWith("http") }.orEmpty()
        }
    }

    /**
     * Parses university JSON schedule payloads (arrays or objects containing lessons/schedule/items).
     */
    fun parseJson(rawJson: String): List<ScheduleLesson> {
        val trimmed = rawJson.trim()
        val array = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> {
                val root = JSONObject(trimmed)
                root.optJSONArray("lessons")
                    ?: root.optJSONArray("schedule")
                    ?: root.optJSONArray("items")
                    ?: root.optJSONArray("data")
                    ?: JSONArray()
            }
            else -> JSONArray()
        }

        val lessons = mutableListOf<ScheduleLesson>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val title = obj.firstNonBlank("title", "subject", "discipline", "name")
            if (title.isBlank()) continue

            val startRaw = obj.firstNonBlank("startTime", "start", "beginLesson", "time_start")
            val endRaw = obj.firstNonBlank("endTime", "end", "endLesson", "time_end")
            val startTime = normalizeHhMm(startRaw) ?: "09:00"
            val endTime = normalizeHhMm(endRaw) ?: "10:35"

            val specificDate = obj.firstNonBlank("specificDate", "date")
                .let { if (Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$").matches(it)) it else "" }
            val dayOfWeek = obj.optInt("dayOfWeek", obj.optInt("weekday", 0)).let { d ->
                when {
                    d in 1..7 -> d.toLong()
                    specificDate.isNotBlank() -> {
                        val parsed = try {
                            SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(specificDate)?.time
                        } catch (_: Exception) {
                            null
                        }
                        if (parsed != null) DateTimeUtils.isoDayOfWeek(parsed).toLong() else 1L
                    }
                    else -> 1L
                }
            }

            val parityRaw = obj.firstNonBlank("weekParity", "parity", "weekType").uppercase(Locale.US)
            val weekParity = when {
                parityRaw.contains("ODD") || parityRaw.contains("ЧИСЛ") || parityRaw == "1" -> WeekParity.ODD
                parityRaw.contains("EVEN") || parityRaw.contains("ЗНАМ") || parityRaw == "2" -> WeekParity.EVEN
                else -> WeekParity.ALL
            }

            val typeRaw = obj.firstNonBlank("lessonType", "type", "kind", "kindOfWork")
            val lessonType = detectLessonType("$typeRaw $title")
            val room = obj.firstNonBlank("room", "auditorium", "place", "location")
            val teacher = obj.firstNonBlank("teacher", "lecturer", "professor")
            val notes = obj.firstNonBlank("notes", "description", "comment")
            val extUid = obj.firstNonBlank("externalUid", "uid", "id")

            lessons.add(
                ScheduleLesson(
                    title = title.take(150),
                    lessonType = lessonType.name,
                    dayOfWeek = dayOfWeek,
                    specificDate = specificDate,
                    weekParity = weekParity.name,
                    startTime = startTime,
                    endTime = endTime,
                    room = room.take(100),
                    teacher = teacher.take(120),
                    notes = notes.take(500),
                    source = ScheduleSourceType.JSON.name,
                    externalUid = extUid.ifBlank { "json_$i" }.take(128)
                )
            )
        }
        return lessons
    }

    private fun JSONObject.firstNonBlank(vararg keys: String): String {
        for (key in keys) {
            val value = optString(key, "").trim()
            if (value.isNotEmpty() && value != "null") return value
        }
        return ""
    }

    private fun normalizeHhMm(raw: String): String? {
        val match = Regex("([0-2]?[0-9]):([0-5][0-9])").find(raw) ?: return null
        val h = match.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: return null
        val m = match.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: return null
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    data class MaxParseResult(
        val lessons: List<ScheduleLesson>,
        val detectedGroup: String? = null
    )

    /**
     * Recursively parses structured JSON payloads intercepted from MAX Mini App widgets
     * (e.g. @vuz_schedule_bot / schedule.vk-apps.com / Галактика РУЗ / Апекс-ВУЗ).
     * Pins dated items to their exact specificDate (YYYY-MM-DD) and filters out stale
     * previous-week entries so two weeks never mix into one day.
     */
    fun parseMiniAppJson(
        rawJson: String,
        parityOffset: Int = 0,
        referenceMillis: Long = System.currentTimeMillis(),
        dropPastWeeks: Boolean = true
    ): MaxParseResult {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty() || (!trimmed.startsWith("{") && !trimmed.startsWith("["))) {
            return MaxParseResult(emptyList(), null)
        }
        val lessons = mutableListOf<ScheduleLesson>()
        val seenKeys = mutableSetOf<String>()
        var detectedGroup: String? = null

        fun parseDateToMillis(dateStr: String): Long? {
            val clean = dateStr.trim().take(10)
            return try {
                when {
                    Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(clean) ->
                        SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(clean)?.time
                    Regex("^\\d{2}\\.\\d{2}\\.\\d{4}$").matches(clean) ->
                        SimpleDateFormat("dd.MM.yyyy", Locale.US).parse(clean)?.time
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }

        fun extractTextField(obj: JSONObject, vararg keys: String): String {
            for (key in keys) {
                if (!obj.has(key) || obj.isNull(key)) continue
                val value = obj.opt(key) ?: continue
                when (value) {
                    is String -> {
                        val s = value.trim()
                        if (s.isNotEmpty() && s != "null") return s
                    }
                    is JSONObject -> {
                        val nested = value.firstNonBlank(
                            "name", "title", "full_name", "fullName", "short_name", "shortName",
                            "fio", "label", "number", "auditorium", "room", "cabinet", "value"
                        )
                        if (nested.isNotBlank()) return nested
                    }
                    is JSONArray -> {
                        val parts = mutableListOf<String>()
                        for (idx in 0 until value.length()) {
                            val elem = value.opt(idx)
                            when (elem) {
                                is String -> if (elem.isNotBlank()) parts.add(elem.trim())
                                is JSONObject -> {
                                    val nested = elem.firstNonBlank(
                                        "fio", "full_name", "fullName", "name", "short_name", "title", "number"
                                    )
                                    if (nested.isNotBlank()) parts.add(nested)
                                }
                            }
                        }
                        if (parts.isNotEmpty()) return parts.joinToString(", ")
                    }
                }
            }
            return ""
        }

        fun resolveDayOfWeek(obj: JSONObject, inheritedDay: Int?, inheritedDateMillis: Long?): Int {
            val numericDow = listOf("dayOfWeek", "day_of_week", "weekday", "week_day", "dayNumber", "day_number", "day")
                .firstNotNullOfOrNull { key ->
                    val v = obj.optInt(key, -1)
                    if (v in 1..7) v else null
                }
            if (numericDow != null) return numericDow

            val textDow = extractTextField(obj, "dayOfWeek", "day_of_week", "weekday", "day_name", "dayName", "day")
            if (textDow.isNotBlank()) {
                detectDayHeading(textDow.lowercase(Locale("ru", "RU")))?.let { return it }
            }

            if (inheritedDateMillis != null) {
                return DateTimeUtils.isoDayOfWeek(inheritedDateMillis)
            }
            return inheritedDay ?: 1
        }

        fun resolveParity(obj: JSONObject, inheritedParity: WeekParity, dateMillis: Long?): WeekParity {
            val parityRaw = extractTextField(obj, "weekParity", "week_parity", "parity", "weekType", "week_type", "week")
                .uppercase(Locale.US)
            return when {
                parityRaw.contains("ODD") || parityRaw.contains("ЧИСЛ") || parityRaw.contains("НЕЧ") || parityRaw == "1" -> WeekParity.ODD
                parityRaw.contains("EVEN") || parityRaw.contains("ЗНАМ") || parityRaw.contains("ЧЕТ") || parityRaw.contains("ЧЁТ") || parityRaw == "2" -> WeekParity.EVEN
                obj.has("is_even") && !obj.isNull("is_even") ->
                    if (obj.optBoolean("is_even")) WeekParity.EVEN else WeekParity.ODD
                obj.has("isEven") && !obj.isNull("isEven") ->
                    if (obj.optBoolean("isEven")) WeekParity.EVEN else WeekParity.ODD
                inheritedParity != WeekParity.ALL -> inheritedParity
                dateMillis != null -> WeekParity.ALL
                else -> WeekParity.ALL
            }
        }

        fun tryExtractLesson(
            obj: JSONObject,
            inheritedDay: Int?,
            inheritedDateIso: String,
            inheritedDateMillis: Long?,
            inheritedParity: WeekParity
        ): Boolean {
            val title = extractTextField(
                obj, "discipline", "subject", "lesson_name", "lessonName", "title", "name", "course", "subject_name"
            )
            val startRaw = extractTextField(
                obj, "startTime", "start_time", "time_start", "timeStart", "beginLesson", "begin_lesson", "begin", "start", "from", "time"
            )
            val endRaw = extractTextField(
                obj, "endTime", "end_time", "time_end", "timeEnd", "endLesson", "end_lesson", "finish", "end", "to"
            )

            // Must look like an actual lesson (have a title AND at least a recognizable time)
            if (title.isBlank()) return false
            val timeRangeInStart = Regex("(\\d{1,2})[:.](\\d{2})\\s*[-–—]\\s*(\\d{1,2})[:.](\\d{2})").find(startRaw)
            val startTime = if (timeRangeInStart != null) {
                String.format(
                    Locale.US, "%02d:%02d",
                    timeRangeInStart.groupValues[1].toInt().coerceIn(0, 23),
                    timeRangeInStart.groupValues[2].toInt().coerceIn(0, 59)
                )
            } else {
                normalizeHhMm(startRaw)
            } ?: return false

            val endTime = if (timeRangeInStart != null) {
                String.format(
                    Locale.US, "%02d:%02d",
                    timeRangeInStart.groupValues[3].toInt().coerceIn(0, 23),
                    timeRangeInStart.groupValues[4].toInt().coerceIn(0, 59)
                )
            } else {
                normalizeHhMm(endRaw) ?: run {
                    val mins = DateTimeUtils.parseMinutesOfDay(startTime) + 90
                    String.format(Locale.US, "%02d:%02d", (mins / 60).coerceAtMost(23), mins % 60)
                }
            }

            val ownDateRaw = extractTextField(obj, "date", "lesson_date", "lessonDate", "specificDate", "day_date")
            val ownDateMillis = parseDateToMillis(ownDateRaw) ?: inheritedDateMillis
            val dateIso = if (ownDateMillis != null) {
                DateTimeUtils.formatIsoDate(ownDateMillis)
            } else {
                inheritedDateIso
            }

            val dow = resolveDayOfWeek(obj, inheritedDay, ownDateMillis)
            val parity = resolveParity(obj, inheritedParity, ownDateMillis)
            val typeRaw = extractTextField(obj, "lessonType", "lesson_type", "kindOfWork", "kind_of_work", "kind", "type", "format")
            val rawRoom = extractTextField(obj, "auditorium", "auditory", "room", "classroom", "cabinet", "place", "location")
            val rawBuilding = extractTextField(obj, "building", "building_number", "buildingNumber", "corpus", "housing", "building_name", "campus")
            val formattedRoom = formatBuildingAndRoom(rawBuilding = rawBuilding, rawRoom = rawRoom)
            val teacher = extractTextField(obj, "teacher", "teachers", "lecturer", "lecturers", "professor", "tutor", "educator")
            val notes = extractTextField(obj, "notes", "comment", "description", "subgroup", "sub_group")
            val extUid = extractTextField(obj, "id", "uid", "lesson_id", "externalUid")

            val validSpecificDate = if (Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$").matches(dateIso)) {
                dateIso
            } else {
                ""
            }
            val dateBucket = validSpecificDate.ifBlank { "dow_$dow" }
            val dedupKey = "${dateBucket}_${parity.name}_${startTime}_${endTime}_${title.lowercase(Locale("ru", "RU"))}"
            if (seenKeys.add(dedupKey)) {
                lessons.add(
                    ScheduleLesson(
                        title = title.take(150),
                        lessonType = detectLessonType("$typeRaw $title").name,
                        dayOfWeek = dow.toLong(),
                        specificDate = validSpecificDate,
                        weekParity = parity.name,
                        startTime = startTime,
                        endTime = endTime,
                        room = formattedRoom.take(100),
                        teacher = teacher.take(120),
                        notes = notes.take(500),
                        source = ScheduleSourceType.JSON.name,
                        externalUid = extUid.ifBlank { "max_widget_${lessons.size}" }.take(128)
                    )
                )
            }
            return true
        }

        fun walk(
            node: Any?,
            inheritedDay: Int?,
            inheritedDateIso: String,
            inheritedDateMillis: Long?,
            inheritedParity: WeekParity,
            depth: Int
        ) {
            if (node == null || depth > 8) return
            when (node) {
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        walk(node.opt(i), inheritedDay, inheritedDateIso, inheritedDateMillis, inheritedParity, depth + 1)
                    }
                }
                is JSONObject -> {
                    if (detectedGroup == null) {
                        val grp = extractTextField(node, "group", "group_name", "groupName", "academic_group")
                        if (grp.length in 2..32 && !grp.contains(" ")) {
                            detectedGroup = grp
                        }
                    }

                    val localDateRaw = extractTextField(node, "date", "day_date", "dayDate")
                    val localDateMillis = parseDateToMillis(localDateRaw) ?: inheritedDateMillis
                    val localDateIso = if (localDateMillis != null) {
                        DateTimeUtils.formatIsoDate(localDateMillis)
                    } else {
                        inheritedDateIso
                    }

                    val localDay = run {
                        val num = listOf("dayOfWeek", "day_of_week", "weekday", "week_day", "day_number")
                            .firstNotNullOfOrNull { k -> node.optInt(k, -1).takeIf { it in 1..7 } }
                        num ?: extractTextField(node, "day_name", "dayName", "weekday", "day")
                            .takeIf { it.isNotBlank() }
                            ?.let { detectDayHeading(it.lowercase(Locale("ru", "RU"))) }
                            ?: localDateMillis?.let { DateTimeUtils.isoDayOfWeek(it) }
                            ?: inheritedDay
                    }

                    val localParity = resolveParity(node, inheritedParity, localDateMillis)

                    if (tryExtractLesson(node, localDay, localDateIso, localDateMillis, localParity)) {
                        return
                    }

                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val keyDow = detectDayHeading(key.lowercase(Locale("ru", "RU")))
                            ?: detectEnglishDayHeading(key.lowercase(Locale.US))
                        val keyDateMillis = parseDateToMillis(key)
                        val nextDay = keyDow ?: keyDateMillis?.let { DateTimeUtils.isoDayOfWeek(it) } ?: localDay
                        val nextDateMillis = keyDateMillis ?: localDateMillis
                        val nextDateIso = if (nextDateMillis != null) DateTimeUtils.formatIsoDate(nextDateMillis) else localDateIso

                        val child = node.opt(key)
                        if (child is JSONObject || child is JSONArray) {
                            walk(child, nextDay, nextDateIso, nextDateMillis, localParity, depth + 1)
                        }
                    }
                }
            }
        }

        try {
            val root: Any = if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed)
            walk(root, null, "", null, WeekParity.ALL, 0)
        } catch (_: Exception) {
            return MaxParseResult(emptyList(), null)
        }

        val filtered = filterStalePastWeeks(lessons, referenceMillis = referenceMillis, dropPastWeeks = dropPastWeeks)
        return MaxParseResult(lessons = filtered, detectedGroup = detectedGroup)
    }

    /**
     * Parses structured JSON extracted by the Professor's Hat SVG DOM selector script
     * ({ group, dateText, cards: [{ dateText, startTime, endTime, lessonType, title, building, room, rawLocation, teacher }] }).
     */
    fun parseProfessorHatCardsJson(
        cardsJson: String,
        defaultDayOfWeek: Int = 1,
        referenceMillis: Long = System.currentTimeMillis(),
        dropPastWeeks: Boolean = true
    ): MaxParseResult {
        val trimmed = cardsJson.trim()
        if (!trimmed.startsWith("{")) return MaxParseResult(emptyList(), null)
        return try {
            val root = JSONObject(trimmed)
            val detectedGroup = root.optString("group", "").trim().takeIf { it.length in 2..32 }
            val globalDateText = root.optString("dateText", "").trim()
            val globalDateParsed = parseRussianDateToIso(globalDateText.lowercase(Locale("ru", "RU")), referenceMillis)
            val globalDay = globalDateParsed?.second
                ?: detectDayHeading(globalDateText.lowercase(Locale("ru", "RU")))
                ?: defaultDayOfWeek.coerceIn(1, 7)
            val globalIsoDate = globalDateParsed?.first.orEmpty()

            val cards = root.optJSONArray("cards") ?: return MaxParseResult(emptyList(), detectedGroup)
            val lessons = mutableListOf<ScheduleLesson>()
            val seen = mutableSetOf<String>()

            for (i in 0 until cards.length()) {
                val c = cards.optJSONObject(i) ?: continue
                val title = c.optString("title", "").trim().take(150)
                val startTime = normalizeHhMm(c.optString("startTime", "")) ?: continue
                val endTime = normalizeHhMm(c.optString("endTime", "")) ?: run {
                    val mins = DateTimeUtils.parseMinutesOfDay(startTime) + 90
                    String.format(Locale.US, "%02d:%02d", (mins / 60).coerceAtMost(23), mins % 60)
                }
                if (title.isBlank()) continue

                val cardDateText = c.optString("dateText", "").trim()
                val cardDateParsed = if (cardDateText.isNotBlank()) {
                    parseRussianDateToIso(cardDateText.lowercase(Locale("ru", "RU")), referenceMillis)
                } else {
                    null
                }
                val specificDate = cardDateParsed?.first ?: globalIsoDate
                val dow = cardDateParsed?.second
                    ?: cardDateText.takeIf { it.isNotBlank() }?.let { detectDayHeading(it.lowercase(Locale("ru", "RU"))) }
                    ?: globalDay

                val rawBuilding = c.optString("building", "").trim()
                val rawRoom = c.optString("room", "").trim().ifBlank { c.optString("rawLocation", "").trim() }
                val formattedRoom = formatBuildingAndRoom(rawBuilding = rawBuilding, rawRoom = rawRoom)
                val teacher = c.optString("teacher", "").trim().take(120)
                val typeRaw = c.optString("lessonType", "").trim()

                val dateBucket = specificDate.ifBlank { "dow_$dow" }
                val dedupKey = "${dateBucket}_${startTime}_${endTime}_${title.lowercase(Locale("ru", "RU"))}"
                if (seen.add(dedupKey)) {
                    lessons.add(
                        ScheduleLesson(
                            title = title,
                            lessonType = detectLessonType("$typeRaw $title").name,
                            dayOfWeek = dow.toLong(),
                            specificDate = specificDate,
                            weekParity = WeekParity.ALL.name,
                            startTime = startTime,
                            endTime = endTime,
                            room = formattedRoom.take(100),
                            teacher = teacher,
                            notes = "",
                            source = ScheduleSourceType.JSON.name,
                            externalUid = "max_svg_${dateBucket}_${startTime}_$i".take(128)
                        )
                    )
                }
            }
            val filtered = filterStalePastWeeks(lessons, referenceMillis = referenceMillis, dropPastWeeks = dropPastWeeks)
            MaxParseResult(lessons = filtered, detectedGroup = detectedGroup)
        } catch (_: Exception) {
            MaxParseResult(emptyList(), null)
        }
    }

    /**
     * Parses schedule text from MAX (@vuz_schedule_bot) — supports multi-line bot cards,
     * Mini App widget DOMs (e.g. "13:50 - 15:20\nЛабораторная работа\nФизика, п/г 1\n3-6а (УДЦ)\nСмирнов С.Г."),
     * split-line start/end times, building-dash-room tokens ("3-6а (УДЦ)", "2-2", "2-26"),
     * exact Russian date headings ("ПЯТНИЦА, 20 НОЯБРЯ"), and filters out stale previous-week
     * history so two weeks never mix.
     */
    fun parseMaxBotText(
        rawText: String,
        defaultDayOfWeek: Int = 1,
        referenceMillis: Long = System.currentTimeMillis(),
        dropPastWeeks: Boolean = true
    ): MaxParseResult {
        val rawLines = rawText.replace("\r\n", "\n")
            .replace("\r", "\n")
            .split("\n")
            .map { stripLeadingDecorations(it).trim() }
            .filter { it.isNotEmpty() }
        if (rawLines.isEmpty()) return MaxParseResult(emptyList(), null)

        // Pre-merge split-line times common in visual Mini App widgets ("08:30" followed by "10:00")
        val singleTimeRegex = Regex("^([0-2]?[0-9])[:.]([0-5][0-9])$")
        val lines = mutableListOf<String>()
        var idx = 0
        while (idx < rawLines.size) {
            val curr = rawLines[idx]
            val next = rawLines.getOrNull(idx + 1)
            val m1 = singleTimeRegex.matchEntire(curr)
            val m2 = next?.let { singleTimeRegex.matchEntire(it) }
            if (m1 != null && m2 != null) {
                val startMins = (m1.groupValues[1].toIntOrNull() ?: 0) * 60 + (m1.groupValues[2].toIntOrNull() ?: 0)
                val endMins = (m2.groupValues[1].toIntOrNull() ?: 0) * 60 + (m2.groupValues[2].toIntOrNull() ?: 0)
                if (endMins > startMins && (endMins - startMins) in 25..240) {
                    lines.add("$curr – $next")
                    idx += 2
                    continue
                }
            }
            lines.add(curr)
            idx++
        }

        val timeRangeRegex = Regex("(\\d{1,2})[:.](\\d{2})\\s*[-–—]\\s*(\\d{1,2})[:.](\\d{2})")
        val paraLabelRegex = Regex("(?iu)^\\d{1,2}\\s*пара(?![\\p{L}\\d])[\\s:()\\-–—]*")
        val slotNumberOnlyRegex = Regex("^\\d{1,2}\\.?$")
        val buildingRoomRegex = Regex(
            "^([0-9]{1,2}[А-Яа-яЁёA-Za-z]?)\\s*[-–—]\\s*([0-9]{1,4}[А-Яа-яЁёA-Za-z]?(?:\\s*[/,][\\s0-9А-Яа-яЁёA-Za-z]+)?(?:\\s*\\([^)]{1,40}\\))?)$"
        )
        val roomLineRegex = Regex("(?iu)(?:ауд\\.?|аудитория|каб\\.?|к\\.|корп\\.?|здание|зал)\\s*[№#]?\\s*.*")
        val roomInlineRegex = Regex("(?iu)(?:ауд\\.?|аудитория|каб\\.?|к\\.|корп\\.?)\\s*[№#]?\\s*[\\wА-Яа-яЁё\\-./]+")
        val fioRegex = Regex("(?:(?:доц\\.|проф\\.|ст\\.\\s*преп\\.|асс\\.|преп\\.)\\s*)?[А-ЯЁ][а-яё]+\\s+[А-ЯЁ]\\.[\\s]?[А-ЯЁ]\\.")
        val groupRegex = Regex("(?iu)(?:группа|гр\\.)\\s*[:\\-]?\\s*([\\wА-Яа-яЁё\\-./]+)")
        val standaloneGroupRegex = Regex("^[A-Za-zА-Яа-яЁё]{1,5}\\d{2,4}[-/]\\d{1,3}[A-Za-zА-Яа-яЁё]?$")
        val widgetChromeNoise = setOf(
            "расписание занятий", "вчера", "сегодня", "завтра", "занятия нет", "занятий нет", "пар нет"
        )
        val ignoreNoisePrefixes = listOf(
            "изменения:", "нажмите", "выберите", "главное меню", "расписание на ", "неделя:", "группа:"
        )

        var currentDay = defaultDayOfWeek.coerceIn(1, 7)
        var currentSpecificDate = ""
        var currentParity = WeekParity.ALL
        var detectedGroup: String? = null
        val result = mutableListOf<ScheduleLesson>()
        val seenKeys = mutableSetOf<String>()

        var pendingStart: String? = null
        var pendingEnd: String? = null
        val pendingLines = mutableListOf<String>()

        fun isPureLessonTypeLine(lower: String): Boolean {
            val clean = lower.trim(' ', '.', ':', '-', '–', '—', '(', ')')
            return clean == "лекция" ||
                clean == "лекции" ||
                clean == "практика" ||
                clean == "практическое занятие" ||
                clean == "практические занятия" ||
                clean == "лабораторная" ||
                clean == "лабораторная работа" ||
                clean == "лабораторное занятие" ||
                clean == "семинар" ||
                clean == "семинарское занятие" ||
                clean == "экзамен" ||
                clean == "зачёт" ||
                clean == "зачет" ||
                clean == "дифзачёт" ||
                clean == "дифзачет" ||
                clean == "консультация" ||
                clean == "занятие" ||
                clean == "лк" || clean == "пр" || clean == "лр" || clean == "пз"
        }

        fun flushPending() {
            val s = pendingStart ?: return
            val e = pendingEnd ?: return
            if (pendingLines.isEmpty()) {
                pendingStart = null
                pendingEnd = null
                return
            }

            val joined = pendingLines.joinToString("\n")
            var room = ""
            var teacher = ""
            val titleCandidates = mutableListOf<String>()
            val extraNotes = mutableListOf<String>()
            var typeHintLine = ""

            for (rawLine in pendingLines) {
                val lower = rawLine.lowercase(Locale("ru", "RU"))
                if (slotNumberOnlyRegex.matches(rawLine) || lower in widgetChromeNoise) {
                    continue
                }
                if (ignoreNoisePrefixes.any { lower.startsWith(it) }) {
                    extraNotes.add(rawLine)
                    continue
                }

                // Pure lesson type badge (often placed BEFORE subject title in MAX Mini App widget!)
                if (isPureLessonTypeLine(lower)) {
                    typeHintLine = "$typeHintLine $rawLine"
                    continue
                }

                // Exact building-dash-room token from MAX widget (e.g. "3-6а (УДЦ)", "2-2", "2-26")
                val bldgMatch = buildingRoomRegex.matchEntire(rawLine)
                if (room.isBlank() && bldgMatch != null) {
                    room = formatBuildingAndRoom(
                        rawBuilding = bldgMatch.groupValues[1],
                        rawRoom = bldgMatch.groupValues[2]
                    )
                    continue
                }

                // Labeled room/building line ("Ауд. 214", "Корп. 3, ауд. 6а", "Каб. 12")
                if (room.isBlank() && (lower.startsWith("ауд") || lower.startsWith("каб") || lower.startsWith("корп") || lower.startsWith("зд."))) {
                    room = formatBuildingAndRoom(rawBuilding = "", rawRoom = rawLine)
                    continue
                }

                // Teacher or combined type+teacher line (e.g., "Смирнов С.Г." or "Лекция • доц. Иванов А.А.")
                val fioMatch = fioRegex.find(rawLine)
                val looksLikeTypePrefix = lower.startsWith("лекц") || lower.startsWith("практ") ||
                    lower.startsWith("лаб") || lower.startsWith("семин") || lower.startsWith("экзам") ||
                    lower.startsWith("зачёт") || lower.startsWith("зачет") || lower.startsWith("преподаватель")

                if (fioMatch != null && (rawLine.length <= fioMatch.value.length + 14 || looksLikeTypePrefix || rawLine.contains("•") || titleCandidates.isNotEmpty())) {
                    if (teacher.isBlank()) teacher = fioMatch.value.trim()
                    if (looksLikeTypePrefix) typeHintLine = "$typeHintLine $rawLine"
                    continue
                }
                if (looksLikeTypePrefix && titleCandidates.isNotEmpty()) {
                    typeHintLine = "$typeHintLine $rawLine"
                    continue
                }

                titleCandidates.add(rawLine)
            }

            if (room.isBlank()) {
                val fallbackRoom = roomLineRegex.find(joined)?.value?.trim()
                    ?: roomInlineRegex.find(joined)?.value?.trim().orEmpty()
                if (fallbackRoom.isNotBlank()) {
                    room = formatBuildingAndRoom(rawBuilding = "", rawRoom = fallbackRoom)
                }
            }
            if (teacher.isBlank()) {
                teacher = fioRegex.find(joined)?.value?.trim().orEmpty()
            }

            val rawTitle = titleCandidates.firstOrNull().orEmpty()
            val cleanedTitle = rawTitle
                .replace(room, "")
                .replace(teacher, "")
                .replace(Regex("\\s{2,}"), " ")
                .trim(' ', '-', '–', '—', ',', ';', '|', '•')
                .ifBlank { rawTitle }
                .take(150)

            if (cleanedTitle.isNotBlank()) {
                val dateBucket = currentSpecificDate.ifBlank { "dow_$currentDay" }
                val dedupKey = "${dateBucket}_${currentParity.name}_${s}_${e}_${cleanedTitle.lowercase(Locale("ru", "RU"))}"
                if (seenKeys.add(dedupKey)) {
                    result.add(
                        ScheduleLesson(
                            title = cleanedTitle,
                            lessonType = detectLessonType("$typeHintLine $joined").name,
                            dayOfWeek = currentDay.toLong(),
                            specificDate = currentSpecificDate,
                            weekParity = currentParity.name,
                            startTime = s,
                            endTime = e,
                            room = room.take(100),
                            teacher = teacher.take(120),
                            notes = (titleCandidates.drop(1) + extraNotes).joinToString(" • ").take(500),
                            source = ScheduleSourceType.MANUAL.name,
                            externalUid = ""
                        )
                    )
                }
            }
            pendingStart = null
            pendingEnd = null
            pendingLines.clear()
        }

        for (line in lines) {
            val lower = line.lowercase(Locale("ru", "RU"))

            // Skip empty-slot markers & widget navigation chrome
            if (lower in widgetChromeNoise) {
                if (lower == "занятия нет" || lower == "занятий нет") {
                    flushPending()
                }
                continue
            }
            if (slotNumberOnlyRegex.matches(line)) {
                flushPending()
                continue
            }

            // Extract group if mentioned in MAX bot/widget header ("Группа: ..." or standalone "C261-02")
            if (detectedGroup == null) {
                val labeled = groupRegex.find(line)?.groupValues?.getOrNull(1)?.trim()
                when {
                    labeled != null && labeled.length in 2..30 -> detectedGroup = labeled
                    pendingStart == null && standaloneGroupRegex.matches(line) -> {
                        detectedGroup = line
                        continue
                    }
                }
            }

            // Detect week parity in headers
            if (!timeRangeRegex.containsMatchIn(line)) {
                when {
                    lower.contains("нечёт") || lower.contains("нечет") || lower.contains("числител") || lower.contains("верхн") ->
                        currentParity = WeekParity.ODD
                    lower.contains("чётн") || lower.contains("четн") || lower.contains("знаменател") || lower.contains("нижн") ->
                        currentParity = WeekParity.EVEN
                }
            }

            if (!timeRangeRegex.containsMatchIn(line)) {
                val parsedDate = parseRussianDateToIso(lower, referenceMillis)
                if (parsedDate != null) {
                    flushPending()
                    currentSpecificDate = parsedDate.first
                    currentDay = parsedDate.second
                    continue
                }
                val detectedDow = detectDayHeading(lower) ?: detectDateHeadingDow(lower)
                if (detectedDow != null) {
                    flushPending()
                    currentDay = detectedDow
                    currentSpecificDate = ""
                    continue
                }
            }

            val timeMatch = timeRangeRegex.find(line)
            if (timeMatch != null) {
                flushPending()
                val sh = timeMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: 8
                val sm = timeMatch.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: 0
                val eh = timeMatch.groupValues[3].toIntOrNull()?.coerceIn(0, 23) ?: 9
                val em = timeMatch.groupValues[4].toIntOrNull()?.coerceIn(0, 59) ?: 30
                pendingStart = String.format(Locale.US, "%02d:%02d", sh, sm)
                pendingEnd = String.format(Locale.US, "%02d:%02d", eh, em)

                val withoutTime = line.removeRange(timeMatch.range)
                    .replace(paraLabelRegex, "")
                    .trim(' ', '-', '–', '—', '|', '•', ':', '(', ')')
                if (withoutTime.isNotBlank() && !slotNumberOnlyRegex.matches(withoutTime)) {
                    pendingLines.add(withoutTime)
                }
            } else if (pendingStart != null) {
                if (lower.startsWith("изменения:") || lower.startsWith("расписание на ")) {
                    flushPending()
                } else {
                    pendingLines.add(line)
                }
            }
        }
        flushPending()
        val filtered = filterStalePastWeeks(result, referenceMillis = referenceMillis, dropPastWeeks = dropPastWeeks)
        return MaxParseResult(lessons = filtered, detectedGroup = detectedGroup)
    }

    /**
     * Prevents mixing previous week's schedule with the current week:
     * - If lessons span past weeks (< Monday of current week) AND current/future weeks,
     *   stale past-week lessons are dropped.
     * - If ALL dated lessons are in the past (e.g. archive/test view spanning multiple past weeks),
     *   only the most recent week present is kept so two weeks never pile onto one weekday.
     * - Undated lessons are untouched.
     */
    fun filterStalePastWeeks(
        lessons: List<ScheduleLesson>,
        referenceMillis: Long = System.currentTimeMillis(),
        dropPastWeeks: Boolean = true
    ): List<ScheduleLesson> {
        if (!dropPastWeeks || lessons.isEmpty()) return lessons
        val datedWithMillis = lessons.mapNotNull { lesson ->
            val ms = DateTimeUtils.parseIsoDateMillis(lesson.specificDate)
            if (ms != null) lesson to ms else null
        }
        if (datedWithMillis.isEmpty()) return lessons

        val currentWeekStart = DateTimeUtils.startOfWeekMillis(referenceMillis)
        val hasCurrentOrFuture = datedWithMillis.any { (_, ms) -> ms >= currentWeekStart }
        val hasPastWeek = datedWithMillis.any { (_, ms) -> ms < currentWeekStart }

        if (hasCurrentOrFuture && hasPastWeek) {
            return lessons.filter { lesson ->
                val ms = DateTimeUtils.parseIsoDateMillis(lesson.specificDate)
                ms == null || ms >= currentWeekStart
            }
        }

        if (!hasCurrentOrFuture) {
            // All lessons are from past dates: check if they span multiple distinct weeks
            val distinctWeekStarts = datedWithMillis.map { (_, ms) -> DateTimeUtils.startOfWeekMillis(ms) }.distinct()
            if (distinctWeekStarts.size > 1) {
                val latestWeekStart = distinctWeekStarts.max()
                return lessons.filter { lesson ->
                    val ms = DateTimeUtils.parseIsoDateMillis(lesson.specificDate)
                    ms == null || ms >= latestWeekStart
                }
            }
        }

        return lessons
    }

    /**
     * Combines multiple MAX captures (e.g. "Текущая неделя" + "Следующая неделя" or SVG + HTML + JSON)
     * into a single deduplicated, chronologically sorted result while keeping stale past weeks excluded.
     */
    fun mergeMaxParseResults(
        results: List<MaxParseResult>,
        referenceMillis: Long = System.currentTimeMillis(),
        dropPastWeeks: Boolean = true
    ): MaxParseResult {
        if (results.isEmpty()) return MaxParseResult(emptyList(), null)
        val merged = mutableListOf<ScheduleLesson>()
        val seen = mutableSetOf<String>()
        var detectedGroup: String? = null

        for (res in results) {
            if (detectedGroup == null && !res.detectedGroup.isNullOrBlank()) {
                detectedGroup = res.detectedGroup
            }
            for (lesson in res.lessons) {
                val bucket = lesson.specificDate.ifBlank { "dow_${lesson.dayOfWeek}" }
                val key = "${bucket}_${lesson.weekParity}_${lesson.startTime}_${lesson.endTime}_${lesson.title.trim().lowercase(Locale("ru", "RU"))}"
                if (seen.add(key)) {
                    merged.add(lesson)
                }
            }
        }

        val cleaned = filterStalePastWeeks(
            lessons = merged,
            referenceMillis = referenceMillis,
            dropPastWeeks = dropPastWeeks
        ).sortedWith(
            compareBy<ScheduleLesson> { it.specificDate.ifBlank { "9999-99-99" } }
                .thenBy { it.dayOfWeek }
                .thenBy { DateTimeUtils.parseMinutesOfDay(it.startTime) }
        )
        return MaxParseResult(lessons = cleaned, detectedGroup = detectedGroup)
    }

    /**
     * Parses concrete calendar dates from MAX headings such as:
     * - "ПЯТНИЦА, 20 НОЯБРЯ" / "20 ноября" / "20 нояб. 2026"
     * - "20.11.2026" / "2026-11-20"
     * Returns (YYYY-MM-DD, isoDayOfWeek 1..7) or null if the line has no concrete calendar date.
     */
    fun parseRussianDateToIso(
        lowerLine: String,
        referenceMillis: Long = System.currentTimeMillis()
    ): Pair<String, Int>? {
        val isoMatch = Regex("\\b(20\\d{2})-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])\\b").find(lowerLine)
        if (isoMatch != null) {
            val ms = DateTimeUtils.parseIsoDateMillis(isoMatch.value)
            if (ms != null) return isoMatch.value to DateTimeUtils.isoDayOfWeek(ms)
        }

        val dotMatch = Regex("\\b(0?[1-9]|[12]\\d|3[01])\\.(0?[1-9]|1[0-2])\\.(20\\d{2})\\b").find(lowerLine)
        if (dotMatch != null) {
            val d = dotMatch.groupValues[1].toIntOrNull() ?: return null
            val m = dotMatch.groupValues[2].toIntOrNull() ?: return null
            val y = dotMatch.groupValues[3].toIntOrNull() ?: return null
            val cal = Calendar.getInstance().apply {
                set(y, m - 1, d, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }
            return DateTimeUtils.formatIsoDate(cal.timeInMillis) to DateTimeUtils.isoDayOfWeek(cal.timeInMillis)
        }

        val monthMatch = Regex(
            "(?iu)(?<!\\d)(0?[1-9]|[12]\\d|3[01])\\s+(январ[яь]?|янв\\.?|феврал[яь]?|фев\\.?|март[а]?|мар\\.?|апрел[яь]?|апр\\.?|ма[йя]|июн[яь]?|июл[яь]?|август[а]?|авг\\.?|сентябр[яь]?|сен\\.?|октябр[яь]?|окт\\.?|ноябр[яь]?|нояб?\\.?|декабр[яь]?|дек\\.?)(?:\\s+(20\\d{2}))?(?![\\p{L}\\d])"
        ).find(lowerLine) ?: return null

        val day = monthMatch.groupValues[1].toIntOrNull() ?: return null
        val monthToken = monthMatch.groupValues[2].lowercase(Locale("ru", "RU"))
        val monthIdx = when {
            monthToken.startsWith("янв") -> 0
            monthToken.startsWith("фев") -> 1
            monthToken.startsWith("мар") -> 2
            monthToken.startsWith("апр") -> 3
            monthToken.startsWith("ма") -> 4
            monthToken.startsWith("июн") -> 5
            monthToken.startsWith("июл") -> 6
            monthToken.startsWith("авг") -> 7
            monthToken.startsWith("сен") -> 8
            monthToken.startsWith("окт") -> 9
            monthToken.startsWith("ноя") -> 10
            monthToken.startsWith("дек") -> 11
            else -> return null
        }

        val explicitYear = monthMatch.groupValues.getOrNull(3)?.toIntOrNull()
        val chosenCal = if (explicitYear != null) {
            Calendar.getInstance().apply {
                set(explicitYear, monthIdx, day, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }
        } else {
            val refCal = Calendar.getInstance().apply { timeInMillis = referenceMillis }
            val refYear = refCal.get(Calendar.YEAR)
            listOf(refYear - 1, refYear, refYear + 1).map { yr ->
                Calendar.getInstance().apply {
                    set(yr, monthIdx, day, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
            }.minBy { kotlin.math.abs(it.timeInMillis - referenceMillis) }
        }

        val millis = chosenCal.timeInMillis
        return DateTimeUtils.formatIsoDate(millis) to DateTimeUtils.isoDayOfWeek(millis)
    }

    /**
     * Normalizes building + room strings from MAX Mini App widgets into a clear uniform label
     * without the word "Корп.", keeping only the building number.
     * Examples:
     *  - rawBuilding="3", rawRoom="6а (УДЦ)" -> "3 • ауд. 6а (УДЦ)"
     *  - rawBuilding="", rawRoom="2-26"       -> "2 • ауд. 26"
     *  - rawBuilding="", rawRoom="3-6а (УДЦ)" -> "3 • ауд. 6а (УДЦ)"
     *  - rawBuilding="", rawRoom="Ауд. 214"   -> "Ауд. 214"
     */
    fun formatBuildingAndRoom(rawBuilding: String, rawRoom: String): String {
        val bldg = rawBuilding.trim()
            .replace(Regex("(?iu)^(?:корпус|корп\\.?|здание|зд\\.?)\\s*№?\\s*"), "")
            .trim()
        val roomClean = rawRoom.trim()

        if (bldg.isNotEmpty() && roomClean.isNotEmpty()) {
            val strippedRoom = roomClean
                .replace(Regex("(?iu)^(?:аудитория|ауд\\.?|каб\\.?)\\s*№?\\s*"), "")
                .trim()
            return "$bldg • ауд. $strippedRoom".take(100)
        }
        if (bldg.isNotEmpty()) {
            return bldg.take(100)
        }
        if (roomClean.isEmpty()) return ""

        // Match MAX widget "building-room" format (e.g. "3-6а (УДЦ)", "2-2", "2-26")
        val dashMatch = Regex(
            "^([0-9]{1,2}[А-Яа-яЁёA-Za-z]?)\\s*[-–—]\\s*([0-9]{1,4}[А-Яа-яЁёA-Za-z]?(?:\\s*[/,][\\s0-9А-Яа-яЁёA-Za-z]+)?(?:\\s*\\([^)]{1,40}\\))?)$"
        ).matchEntire(roomClean)
        if (dashMatch != null) {
            return "${dashMatch.groupValues[1]} • ауд. ${dashMatch.groupValues[2].trim()}".take(100)
        }
        return roomClean.replace(Regex("(?iu)корп\\.?\\s*"), "").trim().take(100)
    }

    private fun stripLeadingDecorations(line: String): String {
        var idx = 0
        while (idx < line.length) {
            val cp = line.codePointAt(idx)
            val isLetterOrDigit = Character.isLetterOrDigit(cp)
            if (isLetterOrDigit) break
            idx += Character.charCount(cp)
        }
        return line.substring(idx)
    }

    private fun detectDayHeading(lowerLine: String): Int? = when {
        lowerLine.contains("понедельник") || lowerLine == "пн" || lowerLine.startsWith("пн,") || lowerLine.startsWith("пн ") -> 1
        lowerLine.contains("вторник") || lowerLine == "вт" || lowerLine.startsWith("вт,") || lowerLine.startsWith("вт ") -> 2
        lowerLine.contains("среда") || lowerLine.contains("среду") || lowerLine == "ср" || lowerLine.startsWith("ср,") || lowerLine.startsWith("ср ") -> 3
        lowerLine.contains("четверг") || lowerLine == "чт" || lowerLine.startsWith("чт,") || lowerLine.startsWith("чт ") -> 4
        lowerLine.contains("пятниц") || lowerLine == "пт" || lowerLine.startsWith("пт,") || lowerLine.startsWith("пт ") -> 5
        lowerLine.contains("суббот") || lowerLine == "сб" || lowerLine.startsWith("сб,") || lowerLine.startsWith("сб ") -> 6
        lowerLine.contains("воскресен") || lowerLine == "вс" || lowerLine.startsWith("вс,") || lowerLine.startsWith("вс ") -> 7
        else -> null
    }

    private fun detectEnglishDayHeading(lowerKey: String): Int? = when (lowerKey) {
        "monday", "mon" -> 1
        "tuesday", "tue" -> 2
        "wednesday", "wed" -> 3
        "thursday", "thu" -> 4
        "friday", "fri" -> 5
        "saturday", "sat" -> 6
        "sunday", "sun" -> 7
        else -> null
    }

    private fun detectDateHeadingDow(lowerLine: String): Int? {
        if (lowerLine == "сегодня" || lowerLine.startsWith("сегодня,") || lowerLine.startsWith("сегодня ")) {
            return DateTimeUtils.isoDayOfWeek(System.currentTimeMillis())
        }
        if (lowerLine == "завтра" || lowerLine.startsWith("завтра,") || lowerLine.startsWith("завтра ")) {
            return DateTimeUtils.isoDayOfWeek(DateTimeUtils.shiftDays(DateTimeUtils.startOfDayMillis(), 1))
        }
        val ddmmyyyy = Regex("\\b(\\d{2})\\.(\\d{2})\\.(\\d{4})\\b").find(lowerLine)
        if (ddmmyyyy != null) {
            val parsed = try {
                SimpleDateFormat("dd.MM.yyyy", Locale.US).parse(ddmmyyyy.value)?.time
            } catch (_: Exception) {
                null
            }
            if (parsed != null) return DateTimeUtils.isoDayOfWeek(parsed)
        }
        return null
    }

    private fun detectLessonType(hint: String): LessonType {
        val lower = hint.lowercase(Locale("ru", "RU"))
        return when {
            lower.contains("экз") || lower.contains("зач") || lower.contains("exam") || lower.contains("конс") ->
                LessonType.EXAM
            lower.contains("лаб") || lower.contains("лр") || lower.contains("lab") ->
                LessonType.LAB
            lower.contains("сем") || lower.contains("seminar") ->
                LessonType.SEMINAR
            lower.contains("практ") || lower.contains("пз") || lower.contains("пр.") || lower.contains("practice") ->
                LessonType.PRACTICE
            lower.contains("лекц") || lower.contains("лк") || lower.contains("lecture") ->
                LessonType.LECTURE
            else -> LessonType.OTHER
        }
    }
}
