package com.example.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.model.ScheduleLesson
import com.example.util.DateTimeUtils
import org.json.JSONArray
import org.json.JSONObject

data class ScheduledReminder(
    val requestCode: Int,
    val lessonTitle: String,
    val lessonTypeShort: String,
    val room: String,
    val teacher: String,
    val startTime: String,
    val triggerAtMillis: Long,
    val minutesBefore: Int
)

object ClassReminderManager {
    const val CHANNEL_ID = "upcoming_classes"
    const val EXTRA_TITLE = "extra_lesson_title"
    const val EXTRA_ROOM = "extra_lesson_room"
    const val EXTRA_TEACHER = "extra_lesson_teacher"
    const val EXTRA_START_TIME = "extra_start_time"
    const val EXTRA_MINUTES_BEFORE = "extra_minutes_before"
    const val EXTRA_NOTIF_ID = "extra_notif_id"

    private const val PREFS_NAME = "vuz_timeline_reminders"
    private const val KEY_SCHEDULED_JSON = "scheduled_reminders_json"

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notif_channel_desc)
                enableVibration(true)
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun computeUpcomingReminders(
        lessons: List<ScheduleLesson>,
        parityOffset: Int,
        minutesBefore: Int,
        muteWeekends: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): List<ScheduledReminder> {
        val result = mutableListOf<ScheduledReminder>()
        val todayStart = DateTimeUtils.startOfDayMillis(nowMillis)

        for (dayOffset in 0..6) {
            val dayMillis = DateTimeUtils.shiftDays(todayStart, dayOffset)
            val isoDow = DateTimeUtils.isoDayOfWeek(dayMillis)
            if (muteWeekends && (isoDow == 6 || isoDow == 7)) continue

            val dayLessons = DateTimeUtils.lessonsForDate(
                allLessons = lessons,
                dateMillis = dayMillis,
                parityOffset = parityOffset
            )
            for (lesson in dayLessons) {
                val startMillis = DateTimeUtils.combineDateAndTimeMillis(dayMillis, lesson.startTime)
                val triggerMillis = startMillis - minutesBefore * 60_000L
                if (triggerMillis > nowMillis + 15_000L) {
                    val code = ("${lesson.id}_${dayOffset}_${lesson.startTime}").hashCode() and 0x7FFFFFFF
                    result.add(
                        ScheduledReminder(
                            requestCode = code,
                            lessonTitle = lesson.title,
                            lessonTypeShort = lesson.resolvedType().shortRu,
                            room = lesson.formattedLocation(),
                            teacher = lesson.teacher,
                            startTime = lesson.startTime,
                            triggerAtMillis = triggerMillis,
                            minutesBefore = minutesBefore
                        )
                    )
                }
            }
        }
        return result.sortedBy { it.triggerAtMillis }.take(30)
    }

    fun rescheduleAll(
        context: Context,
        lessons: List<ScheduleLesson>,
        enabled: Boolean,
        parityOffset: Int,
        minutesBefore: Int,
        muteWeekends: Boolean
    ): List<ScheduledReminder> {
        ensureNotificationChannel(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        // Cancel previous alarms
        cancelStoredAlarms(context, alarmManager)

        if (!enabled || lessons.isEmpty()) {
            saveReminders(context, emptyList())
            return emptyList()
        }

        val reminders = computeUpcomingReminders(
            lessons = lessons,
            parityOffset = parityOffset,
            minutesBefore = minutesBefore,
            muteWeekends = muteWeekends
        )
        reminders.forEach { reminder ->
            scheduleSingleAlarm(context, alarmManager, reminder)
        }
        saveReminders(context, reminders)
        return reminders
    }

    fun restoreFromCacheAfterBoot(context: Context) {
        ensureNotificationChannel(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val now = System.currentTimeMillis()
        val cached = loadStoredReminders(context).filter { it.triggerAtMillis > now + 15_000L }
        cached.forEach { scheduleSingleAlarm(context, alarmManager, it) }
        saveReminders(context, cached)
    }

    fun sendTestNotification(context: Context): Boolean {
        ensureNotificationChannel(context)
        if (!hasNotificationPermission(context)) return false
        showClassNotification(
            context = context,
            notifId = 9001,
            title = "Алгоритмы и структуры данных",
            room = "Ауд. 345",
            teacher = "Проверка напоминания",
            startTime = DateTimeUtils.formatCurrentClock(System.currentTimeMillis() + 15 * 60_000L),
            minutesBefore = 15
        )
        return true
    }

    fun showClassNotification(
        context: Context,
        notifId: Int,
        title: String,
        room: String,
        teacher: String,
        startTime: String,
        minutesBefore: Int
    ) {
        ensureNotificationChannel(context)
        if (!hasNotificationPermission(context)) return

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val details = buildList {
            add("Начало в $startTime")
            if (room.isNotBlank()) add(room)
            if (teacher.isNotBlank()) add(teacher)
        }.joinToString(" • ")

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Пара через $minutesBefore мин: $title")
            .setContentText(details)
            .setStyle(NotificationCompat.BigTextStyle().bigText(details))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(notifId, notification)
        } catch (_: SecurityException) {
            // Permission revoked at runtime
        }
    }

    private fun scheduleSingleAlarm(
        context: Context,
        alarmManager: AlarmManager,
        reminder: ScheduledReminder
    ) {
        val intent = Intent(context, ClassReminderReceiver::class.java).apply {
            putExtra(EXTRA_TITLE, reminder.lessonTitle)
            putExtra(EXTRA_ROOM, reminder.room)
            putExtra(EXTRA_TEACHER, reminder.teacher)
            putExtra(EXTRA_START_TIME, reminder.startTime)
            putExtra(EXTRA_MINUTES_BEFORE, reminder.minutesBefore)
            putExtra(EXTRA_NOTIF_ID, reminder.requestCode)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            reminder.requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // Uses Play-compliant inexact wake-aware scheduling (does not require USE_EXACT_ALARM)
        alarmManager.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            reminder.triggerAtMillis,
            pendingIntent
        )
    }

    private fun cancelStoredAlarms(context: Context, alarmManager: AlarmManager) {
        for (item in loadStoredReminders(context)) {
            val intent = Intent(context, ClassReminderReceiver::class.java)
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                item.requestCode,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pendingIntent != null) {
                alarmManager.cancel(pendingIntent)
                pendingIntent.cancel()
            }
        }
    }

    private fun saveReminders(context: Context, list: List<ScheduledReminder>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("requestCode", item.requestCode)
                    put("lessonTitle", item.lessonTitle)
                    put("lessonTypeShort", item.lessonTypeShort)
                    put("room", item.room)
                    put("teacher", item.teacher)
                    put("startTime", item.startTime)
                    put("triggerAtMillis", item.triggerAtMillis)
                    put("minutesBefore", item.minutesBefore)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SCHEDULED_JSON, arr.toString())
            .apply()
    }

    private fun loadStoredReminders(context: Context): List<ScheduledReminder> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SCHEDULED_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                ScheduledReminder(
                    requestCode = obj.optInt("requestCode"),
                    lessonTitle = obj.optString("lessonTitle"),
                    lessonTypeShort = obj.optString("lessonTypeShort"),
                    room = obj.optString("room"),
                    teacher = obj.optString("teacher"),
                    startTime = obj.optString("startTime"),
                    triggerAtMillis = obj.optLong("triggerAtMillis"),
                    minutesBefore = obj.optInt("minutesBefore", 15)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
