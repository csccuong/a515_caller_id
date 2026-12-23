package com.numberlocator.callerid.blockspam.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Required receiver declaration for Default SMS role eligibility (WAP_PUSH_DELIVER).
 */
class MmsWapPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        // Basic MMS push stub for ROLE_SMS compliance; SMS messages handled by SmsDeliverReceiver.
    }
}
