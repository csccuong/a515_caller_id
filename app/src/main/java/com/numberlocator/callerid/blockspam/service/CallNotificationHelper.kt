package com.numberlocator.callerid.blockspam.service

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.ui.main.MainActivity
import com.numberlocator.callerid.blockspam.util.LocaleHelper

object CallNotificationHelper {

    fun canPostNotifications(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun showBlockedCallNotification(
        context: Context,
        rawNumber: String,
        displayName: String,
        reason: String
    ) {
        if (!canPostNotifications(context)) return
        val notificationId = ("blocked:$rawNumber").hashCode()
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            context,
            notificationId,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val locCtx = LocaleHelper.wrapContext(context)
        val label = displayName.ifBlank { rawNumber.ifBlank { locCtx.getString(R.string.private_number) } }
        val builder = NotificationCompat.Builder(context, CallerIdApplication.CHANNEL_CALL_ALERTS)
            .setSmallIcon(R.drawable.ic_caller_shield)
            .setContentTitle(locCtx.getString(R.string.notif_blocked_title, label))
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$rawNumber • $reason"))
            .setContentIntent(contentPi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)

        if (rawNumber.isNotBlank()) {
            val unblockPi = CallReminderReceiver.createActionPendingIntent(
                context = context,
                action = CallReminderReceiver.ACTION_UNBLOCK_NUMBER,
                notificationId = notificationId,
                rawNumber = rawNumber,
                requestCode = notificationId + 1
            )
            builder.addAction(0, locCtx.getString(R.string.action_unblock), unblockPi)
        }

        context.getSystemService(NotificationManager::class.java)?.notify(notificationId, builder.build())
    }

    fun showMissedCallNotification(context: Context, record: CallRecord) {
        if (!canPostNotifications(context)) return
        val notificationId = ("missed:${record.id}").hashCode()
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            context,
            notificationId,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val locCtx = LocaleHelper.wrapContext(context)
        val titleName = record.displayName.ifBlank { record.rawNumber.ifBlank { locCtx.getString(R.string.private_number) } }
        val builder = NotificationCompat.Builder(context, CallerIdApplication.CHANNEL_CALL_ALERTS)
            .setSmallIcon(R.drawable.ic_incoming_missed)
            .setContentTitle(locCtx.getString(R.string.notif_missed_title, titleName))
            .setContentText(record.rawNumber.ifBlank { locCtx.getString(R.string.notif_no_number) })
            .setContentIntent(contentPi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (record.rawNumber.isNotBlank()) {
            val callPi = CallReminderReceiver.createActionPendingIntent(
                context = context,
                action = CallReminderReceiver.ACTION_CALL_BACK,
                notificationId = notificationId,
                rawNumber = record.rawNumber,
                requestCode = notificationId + 2
            )
            val smsPi = CallReminderReceiver.createActionPendingIntent(
                context = context,
                action = CallReminderReceiver.ACTION_SEND_SMS,
                notificationId = notificationId,
                rawNumber = record.rawNumber,
                requestCode = notificationId + 3
            )
            builder.addAction(0, locCtx.getString(R.string.action_call_back), callPi)
            builder.addAction(0, locCtx.getString(R.string.incall_send_sms), smsPi)
        }

        context.getSystemService(NotificationManager::class.java)?.notify(notificationId, builder.build())
    }

    fun showReminderNotification(
        context: Context,
        recordId: String,
        rawNumber: String,
        displayName: String,
        note: String
    ) {
        if (!canPostNotifications(context)) return
        val notificationId = ("reminder:$recordId").hashCode()
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            context,
            notificationId,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val locCtx = LocaleHelper.wrapContext(context)
        val label = displayName.ifBlank { rawNumber }
        val body = buildString {
            append(rawNumber)
            if (note.isNotBlank()) append(" • $note")
        }

        val builder = NotificationCompat.Builder(context, CallerIdApplication.CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_caller_shield)
            .setContentTitle(locCtx.getString(R.string.notif_reminder_title, label))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentPi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (rawNumber.isNotBlank()) {
            val callPi = CallReminderReceiver.createActionPendingIntent(
                context = context,
                action = CallReminderReceiver.ACTION_CALL_BACK,
                notificationId = notificationId,
                rawNumber = rawNumber,
                requestCode = notificationId + 4
            )
            val smsPi = CallReminderReceiver.createActionPendingIntent(
                context = context,
                action = CallReminderReceiver.ACTION_SEND_SMS,
                notificationId = notificationId,
                rawNumber = rawNumber,
                requestCode = notificationId + 5
            )
            builder.addAction(0, locCtx.getString(R.string.action_call_back), callPi)
            builder.addAction(0, locCtx.getString(R.string.incall_send_sms), smsPi)
        }

        context.getSystemService(NotificationManager::class.java)?.notify(notificationId, builder.build())
    }
}
