package com.numberlocator.callerid.blockspam.service

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.numberlocator.callerid.blockspam.util.LocaleHelper

class CallReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val rawNumber = intent.getStringExtra(EXTRA_NUMBER).orEmpty()
        val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)

        when (intent.action) {
            ACTION_SHOW_REMINDER -> {
                val recordId = intent.getStringExtra(EXTRA_RECORD_ID).orEmpty()
                val displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME).orEmpty()
                val note = intent.getStringExtra(EXTRA_NOTE).orEmpty()
                CallNotificationHelper.showReminderNotification(
                    context = context,
                    recordId = recordId,
                    rawNumber = rawNumber,
                    displayName = displayName,
                    note = note
                )
                if (recordId.isNotBlank()) {
                    val repo = CallerIdApplication.get().repository
                    val existing = repo.callHistory.value.firstOrNull { it.id == recordId }
                    if (existing != null && existing.reminderAtMs != null) {
                        repo.updateCallNote(recordId, existing.note, null)
                    }
                }
            }

            ACTION_UNBLOCK_NUMBER -> {
                if (rawNumber.isNotBlank()) {
                    CallerIdApplication.get().repository.unblockNumber(rawNumber)
                    val locCtx = LocaleHelper.wrapContext(context)
                    Toast.makeText(context, locCtx.getString(R.string.detail_toast_unblocked, rawNumber), Toast.LENGTH_SHORT).show()
                }
                dismissNotification(context, notifId)
            }

            ACTION_CALL_BACK -> {
                dismissNotification(context, notifId)
                if (rawNumber.isNotBlank()) {
                    CallActionHelper.placeCall(context, rawNumber)
                }
            }

            ACTION_SEND_SMS -> {
                dismissNotification(context, notifId)
                if (rawNumber.isNotBlank()) {
                    CallActionHelper.openSmsComposer(context, rawNumber)
                }
            }

            ACTION_DISMISS_NOTIF -> {
                dismissNotification(context, notifId)
            }
        }
    }

    private fun dismissNotification(context: Context, notificationId: Int) {
        if (notificationId != 0) {
            context.getSystemService(NotificationManager::class.java)?.cancel(notificationId)
        }
    }

    companion object {
        const val ACTION_SHOW_REMINDER = "com.numberlocator.callerid.blockspam.action.SHOW_REMINDER"
        const val ACTION_UNBLOCK_NUMBER = "com.numberlocator.callerid.blockspam.action.UNBLOCK_NUMBER"
        const val ACTION_CALL_BACK = "com.numberlocator.callerid.blockspam.action.CALL_BACK"
        const val ACTION_SEND_SMS = "com.numberlocator.callerid.blockspam.action.SEND_SMS"
        const val ACTION_DISMISS_NOTIF = "com.numberlocator.callerid.blockspam.action.DISMISS_NOTIF"

        const val EXTRA_RECORD_ID = "extra_record_id"
        const val EXTRA_NUMBER = "extra_number"
        const val EXTRA_DISPLAY_NAME = "extra_display_name"
        const val EXTRA_NOTE = "extra_note"
        const val EXTRA_NOTIFICATION_ID = "extra_notif_id"

        fun scheduleReminder(
            context: Context,
            recordId: String,
            rawNumber: String,
            displayName: String,
            note: String,
            triggerAtMs: Long
        ) {
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
            val pi = createReminderPendingIntent(context, recordId, rawNumber, displayName, note)
            val safeTime = triggerAtMs.coerceAtLeast(System.currentTimeMillis() + 5_000L)

            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
            if (canExact) {
                runCatching {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTime, pi)
                }.onFailure {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTime, pi)
                }
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTime, pi)
            }
        }

        fun cancelReminder(context: Context, recordId: String) {
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
            val pi = createReminderPendingIntent(context, recordId, "", "", "")
            alarmManager.cancel(pi)
        }

        private fun createReminderPendingIntent(
            context: Context,
            recordId: String,
            rawNumber: String,
            displayName: String,
            note: String
        ): PendingIntent {
            val intent = Intent(context, CallReminderReceiver::class.java).apply {
                action = ACTION_SHOW_REMINDER
                putExtra(EXTRA_RECORD_ID, recordId)
                putExtra(EXTRA_NUMBER, rawNumber)
                putExtra(EXTRA_DISPLAY_NAME, displayName)
                putExtra(EXTRA_NOTE, note)
            }
            return PendingIntent.getBroadcast(
                context,
                ("alarm:$recordId").hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun createActionPendingIntent(
            context: Context,
            action: String,
            notificationId: Int,
            rawNumber: String,
            requestCode: Int
        ): PendingIntent {
            val intent = Intent(context, CallReminderReceiver::class.java).apply {
                this.action = action
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(EXTRA_NUMBER, rawNumber)
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
