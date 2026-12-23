package com.numberlocator.callerid.blockspam.data.repository

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import com.numberlocator.callerid.blockspam.domain.usecase.RawSmsMessage
import com.numberlocator.callerid.blockspam.util.PermissionHelper

/**
 * 2-way Android Telephony.Sms provider helper:
 * - Reads real Inbox + Sent conversations when READ_SMS is granted.
 * - Sends SMS directly and writes to Telephony.Sms.Sent when Default SMS Role or SEND_SMS is active.
 * - Marks read / deletes threads cleanly when Default SMS Role is held.
 */
class DeviceSmsDataSource(private val context: Context) {

    fun loadRecentSmsMessages(limit: Int = 250): List<RawSmsMessage> {
        if (!PermissionHelper.hasSmsPermission(context)) return emptyList()

        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.READ,
            Telephony.Sms.TYPE
        )

        val result = mutableListOf<RawSmsMessage>()
        runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                "${Telephony.Sms.TYPE} IN (?, ?)",
                arrayOf(
                    Telephony.Sms.MESSAGE_TYPE_INBOX.toString(),
                    Telephony.Sms.MESSAGE_TYPE_SENT.toString()
                ),
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idxId = cursor.getColumnIndex(Telephony.Sms._ID)
                val idxThread = cursor.getColumnIndex(Telephony.Sms.THREAD_ID)
                val idxAddr = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val idxBody = cursor.getColumnIndex(Telephony.Sms.BODY)
                val idxDate = cursor.getColumnIndex(Telephony.Sms.DATE)
                val idxRead = cursor.getColumnIndex(Telephony.Sms.READ)
                val idxType = cursor.getColumnIndex(Telephony.Sms.TYPE)

                while (cursor.moveToNext() && result.size < limit) {
                    val sender = if (idxAddr >= 0) cursor.getString(idxAddr).orEmpty().trim() else ""
                    val body = if (idxBody >= 0) cursor.getString(idxBody).orEmpty() else ""
                    if (sender.isEmpty() && body.isEmpty()) continue
                    val msgType = if (idxType >= 0) cursor.getInt(idxType) else Telephony.Sms.MESSAGE_TYPE_INBOX
                    result.add(
                        RawSmsMessage(
                            id = if (idxId >= 0) cursor.getLong(idxId) else result.size.toLong(),
                            threadId = if (idxThread >= 0) cursor.getLong(idxThread) else 0L,
                            sender = sender,
                            body = body,
                            timestampMs = if (idxDate >= 0) cursor.getLong(idxDate) else 0L,
                            isRead = if (idxRead >= 0) cursor.getInt(idxRead) == 1 else true,
                            isIncoming = msgType != Telephony.Sms.MESSAGE_TYPE_SENT
                        )
                    )
                }
            }
        }
        return result
    }

    fun loadThreadMessages(threadId: Long, fallbackAddress: String): List<RawSmsMessage> {
        if (!PermissionHelper.hasSmsPermission(context)) return emptyList()
        return loadRecentSmsMessages(limit = 350)
            .filter {
                if (threadId > 0L) it.threadId == threadId
                else it.sender.equals(fallbackAddress, ignoreCase = true)
            }
            .sortedBy { it.timestampMs }
    }

    fun sendSmsDirect(recipient: String, body: String): Result<Boolean> {
        val cleanRecipient = recipient.trim()
        val cleanBody = body.trim()
        if (cleanRecipient.isEmpty() || cleanBody.isEmpty()) {
            return Result.failure(IllegalArgumentException("Số nhận hoặc nội dung trống"))
        }
        if (!PermissionHelper.hasSendSmsPermission(context) && !PermissionHelper.isSmsRoleHeld(context)) {
            return Result.success(false)
        }
        return runCatching {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            } ?: error("Thiết bị không hỗ trợ SmsManager")

            val parts = smsManager.divideMessage(cleanBody)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(cleanRecipient, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(cleanRecipient, null, cleanBody, null, null)
            }

            if (PermissionHelper.isSmsRoleHeld(context)) {
                val values = ContentValues().apply {
                    put(Telephony.Sms.ADDRESS, cleanRecipient)
                    put(Telephony.Sms.BODY, cleanBody)
                    put(Telephony.Sms.DATE, System.currentTimeMillis())
                    put(Telephony.Sms.READ, 1)
                    put(Telephony.Sms.SEEN, 1)
                }
                runCatching {
                    context.contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
                }
            }
            true
        }
    }

    fun markThreadRead(threadId: Long) {
        if (threadId <= 0L || !PermissionHelper.isSmsRoleHeld(context)) return
        runCatching {
            val values = ContentValues().apply {
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
            }
            context.contentResolver.update(
                Telephony.Sms.Inbox.CONTENT_URI,
                values,
                "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.READ} = 0",
                arrayOf(threadId.toString())
            )
        }
    }

    fun deleteThreadFromSystem(threadId: Long): Boolean {
        if (threadId <= 0L || !PermissionHelper.isSmsRoleHeld(context)) return false
        return runCatching {
            val rows = context.contentResolver.delete(
                Telephony.Sms.CONTENT_URI,
                "${Telephony.Sms.THREAD_ID} = ?",
                arrayOf(threadId.toString())
            )
            rows > 0
        }.getOrDefault(false)
    }
}
