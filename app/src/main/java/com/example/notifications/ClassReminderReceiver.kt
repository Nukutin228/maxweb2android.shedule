package com.example.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class ClassReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(ClassReminderManager.EXTRA_TITLE) ?: return
        val room = intent.getStringExtra(ClassReminderManager.EXTRA_ROOM).orEmpty()
        val teacher = intent.getStringExtra(ClassReminderManager.EXTRA_TEACHER).orEmpty()
        val startTime = intent.getStringExtra(ClassReminderManager.EXTRA_START_TIME).orEmpty()
        val minutesBefore = intent.getIntExtra(ClassReminderManager.EXTRA_MINUTES_BEFORE, 15)
        val notifId = intent.getIntExtra(ClassReminderManager.EXTRA_NOTIF_ID, title.hashCode())

        ClassReminderManager.showClassNotification(
            context = context,
            notifId = notifId,
            title = title,
            room = room,
            teacher = teacher,
            startTime = startTime,
            minutesBefore = minutesBefore
        )
    }
}

class BootRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            ClassReminderManager.restoreFromCacheAfterBoot(context)
        }
    }
}
