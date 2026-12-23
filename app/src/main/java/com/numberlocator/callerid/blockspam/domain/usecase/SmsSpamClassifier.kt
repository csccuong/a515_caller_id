package com.numberlocator.callerid.blockspam.domain.usecase

import com.numberlocator.callerid.blockspam.domain.model.CallerIdentity
import java.util.Locale

enum class SmsTabFilter {
    ALL,
    IMPORTANT,
    SPAM
}

data class RawSmsMessage(
    val id: Long,
    val threadId: Long,
    val sender: String,
    val body: String,
    val timestampMs: Long,
    val isRead: Boolean,
    val isIncoming: Boolean = true
)

data class ClassifiedSmsMessage(
    val raw: RawSmsMessage,
    val resolvedName: String,
    val subtitle: String,
    val isSavedContact: Boolean,
    val isSpam: Boolean,
    val isImportant: Boolean,
    val spamReason: String?,
    val unreadCount: Int = 0,
    val messageCount: Int = 1
)

/**
 * Pure on-device SMS classification using local CallerIdentity and multilingual spam/OTP heuristics.
 */
object SmsSpamClassifier {

    private val SPAM_PHRASES = listOf(
        "trúng thưởng", "nhận quà", "vay nhanh", "vay tín chấp", "giải ngân",
        "tài xỉu", "cá cược", "nổ hũ", "lãi suất 0%", "mở thẻ miễn phí",
        "việc nhẹ lương cao", "nâng hạn mức", "link nhận thưởng", "bit.ly/", "tinyurl.com/"
    )

    private val TRANSACTIONAL_KEYWORDS = listOf(
        "otp", "mã xác nhận", "mã xác thực", "verification code", "số dư",
        "gd:", "vnd", "tk ", "chuyển khoản", "techcombank", "vietcombank",
        "bidv", "vietinbank", "tpbank", "mb bank", "vpbank", "acb", "momo", "zalopay"
    )

    fun classify(raw: RawSmsMessage, identity: CallerIdentity?): ClassifiedSmsMessage {
        val bodyLower = raw.body.lowercase(Locale.ROOT)
        val senderLower = raw.sender.lowercase(Locale.ROOT)

        val matchedSpamKeyword = SPAM_PHRASES.firstOrNull { bodyLower.contains(it) }
        val identitySpam = identity?.isSpam == true || identity?.isBlocked == true
        val isSaved = identity?.isSavedContact == true

        val isSpam = when {
            !raw.isIncoming -> false
            isSaved -> false
            identitySpam -> true
            matchedSpamKeyword != null -> true
            else -> false
        }

        val spamReason = when {
            identity?.isBlocked == true -> "Số nằm trong danh sách chặn"
            identity?.isSpam == true -> "Cảnh báo Spam (${identity.spamScore}%)"
            matchedSpamKeyword != null -> "Phát hiện nội dung quảng cáo/rác ('$matchedSpamKeyword')"
            else -> null
        }

        val looksTransactional = TRANSACTIONAL_KEYWORDS.any {
            bodyLower.contains(it) || senderLower.contains(it)
        }
        val isImportant = !isSpam && (isSaved || looksTransactional)

        val resolvedName = when {
            identity != null && identity.displayName.isNotBlank() && identity.displayName != raw.sender -> identity.displayName
            else -> raw.sender.ifBlank { "Không rõ người gửi" }
        }
        val subtitle = when {
            spamReason != null -> spamReason
            identity?.isSavedContact == true -> "Danh bạ thiết bị • ${raw.sender}"
            !identity?.carrierName.isNullOrBlank() -> "${identity!!.carrierName} • ${raw.sender}"
            looksTransactional -> "Thông báo tài chính / OTP"
            else -> raw.sender
        }

        return ClassifiedSmsMessage(
            raw = raw,
            resolvedName = resolvedName,
            subtitle = subtitle,
            isSavedContact = isSaved,
            isSpam = isSpam,
            isImportant = isImportant,
            spamReason = spamReason
        )
    }

    fun filterMessages(
        items: List<ClassifiedSmsMessage>,
        tab: SmsTabFilter,
        query: String
    ): List<ClassifiedSmsMessage> {
        val q = query.trim().lowercase(Locale.ROOT)
        return items.filter { msg ->
            val tabMatches = when (tab) {
                SmsTabFilter.ALL -> true
                SmsTabFilter.IMPORTANT -> msg.isImportant
                SmsTabFilter.SPAM -> msg.isSpam
            }
            val queryMatches = q.isEmpty() ||
                msg.resolvedName.lowercase(Locale.ROOT).contains(q) ||
                msg.raw.sender.lowercase(Locale.ROOT).contains(q) ||
                msg.raw.body.lowercase(Locale.ROOT).contains(q)
            tabMatches && queryMatches
        }
    }

    fun groupByThread(items: List<ClassifiedSmsMessage>): List<ClassifiedSmsMessage> {
        if (items.isEmpty()) return emptyList()
        val byThread = LinkedHashMap<String, MutableList<ClassifiedSmsMessage>>()
        for (item in items) {
            val key = if (item.raw.threadId > 0L) "t_${item.raw.threadId}" else "s_${item.raw.sender}"
            byThread.getOrPut(key) { mutableListOf() }.add(item)
        }
        return byThread.values
            .map { group ->
                val latest = group.maxByOrNull { it.raw.timestampMs } ?: group.first()
                val anySpam = group.any { it.isSpam }
                val anyImportant = !anySpam && group.any { it.isImportant }
                val unread = group.count { it.raw.isIncoming && !it.raw.isRead }
                latest.copy(
                    isSpam = anySpam,
                    isImportant = anyImportant,
                    spamReason = group.firstOrNull { it.spamReason != null }?.spamReason,
                    unreadCount = unread,
                    messageCount = group.size
                )
            }
            .sortedByDescending { it.raw.timestampMs }
    }
}
