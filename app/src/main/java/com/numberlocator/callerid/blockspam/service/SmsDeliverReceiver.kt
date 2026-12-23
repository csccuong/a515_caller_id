package com.numberlocator.callerid.blockspam.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.domain.usecase.RawSmsMessage
import com.numberlocator.callerid.blockspam.domain.usecase.SmsSpamClassifier
import com.numberlocator.callerid.blockspam.ui.sms.SmsInboxActivity
import com.numberlocator.callerid.blockspam.util.LocaleHelper

/**
 * Handles SMS_DELIVER when Caller ID holds ROLE_SMS (Default SMS App),
 * persisting incoming messages directly into Android's shared Telephony.Sms.Inbox
 * and posting Caller ID / Spam notifications.
 */
class SmsDeliverReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val sender = messages.firstOrNull()?.displayOriginatingAddress.orEmpty().trim()
        val body = messages.joinToString(separator = "") { it.displayMessageBody.orEmpty() }
        val timestampMs = messages.firstOrNull()?.timestampMillis ?: System.currentTimeMillis()
        if (sender.isBlank() && body.isBlank()) return

        val app = CallerIdApplication.get()
        val identity = app.repository.lookupCaller(sender)
        val classified = SmsSpamClassifier.classify(
            RawSmsMessage(
                id = -timestampMs,
                threadId = 0L,
                sender = sender,
                body = body,
                timestampMs = timestampMs,
                isRead = false,
                isIncoming = true
            ),
            identity
        )

        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, sender)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, timestampMs)
            put(Telephony.Sms.READ, if (classified.isSpam) 1 else 0)
            put(Telephony.Sms.SEEN, if (classified.isSpam) 1 else 0)
        }
        runCatching {
            context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
        }

        if (!classified.isSpam || app.repository.settings.value.notifyBlockedCalls) {
            postSmsNotification(context, classified.resolvedName, body, classified.isSpam)
        }
    }

    private fun postSmsNotification(context: Context, title: String, body: String, isSpam: Boolean) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val openIntent = Intent(context, SmsInboxActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pi = PendingIntent.getActivity(
            context,
            title.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val locCtx = LocaleHelper.wrapContext(context)
        val prefix = if (isSpam) locCtx.getString(R.string.notif_sms_spam_prefix) else ""
        val notif = NotificationCompat.Builder(context, CallerIdApplication.CHANNEL_CALL_ALERTS)
            .setSmallIcon(if (isSpam) R.drawable.ic_spam_24 else R.drawable.ic_sms_outline_24)
            .setContentTitle("$prefix$title")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        manager.notify(NOTIFICATION_BASE_ID + (title.hashCode() and 0x0FFF), notif)
    }

    companion object {
        private const val NOTIFICATION_BASE_ID = 6400
    }
}
