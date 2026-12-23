package com.numberlocator.callerid.blockspam.service

import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import com.numberlocator.callerid.blockspam.util.PermissionHelper

/**
 * Required quick-respond service (RESPOND_VIA_MESSAGE) when Caller ID acts as Default SMS App.
 */
class HeadlessSmsSendService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            val number = intent.data?.schemeSpecificPart?.trim().orEmpty()
            val message = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            if (number.isNotBlank() && message.isNotBlank() && PermissionHelper.hasSendSmsPermission(this)) {
                runCatching {
                    val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        getSystemService(SmsManager::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        SmsManager.getDefault()
                    }
                    smsManager?.sendTextMessage(number, null, message, null, null)
                }
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
