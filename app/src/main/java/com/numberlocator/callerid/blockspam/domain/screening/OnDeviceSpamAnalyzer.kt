package com.numberlocator.callerid.blockspam.domain.screening

import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.CallRecordType
import com.numberlocator.callerid.blockspam.domain.model.CallerVerificationStatus
import com.numberlocator.callerid.blockspam.domain.model.PhoneAnalysisResult
import com.numberlocator.callerid.blockspam.domain.model.PhoneNumberTypeKind
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer

data class HeuristicSpamResult(
    val score: Int,
    val signals: List<String>
)

/**
 * Pure on-device spam scoring engine requiring zero network or backend server.
 */
class OnDeviceSpamAnalyzer {

    fun analyze(
        rawNumber: String,
        analysis: PhoneAnalysisResult,
        verificationStatus: CallerVerificationStatus,
        recentHistory: List<CallRecord>,
        defaultCountryCode: String = "",
        defaultRegionCode: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): HeuristicSpamResult {
        var score = 0
        val signals = mutableListOf<String>()

        if (verificationStatus == CallerVerificationStatus.VERIFIED_FAIL) {
            score += 70
            signals.add("Xác thực STIR/SHAKEN thất bại (nghi giả mạo)")
        }

        if (analysis.numberType == PhoneNumberTypeKind.VOIP ||
            analysis.numberType == PhoneNumberTypeKind.PREMIUM_RATE
        ) {
            score += 30
            signals.add("Thuộc nhóm ${analysis.numberTypeLabel}")
        }

        val digits = PhoneNormalizer.digitsOnly(rawNumber)
        if (hasSuspiciousDigitPattern(digits)) {
            score += 25
            signals.add("Dãy số lặp hoặc tuần tự bất thường")
        }

        val oneDayAgo = nowMs - DAY_MILLIS
        val oneHourAgo = nowMs - HOUR_MILLIS
        val shortPingCount = recentHistory.count { record ->
            record.timestampMs >= oneDayAgo &&
                record.durationSeconds <= 3 &&
                (record.callType == CallRecordType.MISSED || record.callType == CallRecordType.REJECTED) &&
                PhoneNormalizer.isSameNumber(record.rawNumber, rawNumber, defaultCountryCode, defaultRegionCode)
        }
        if (shortPingCount >= 2) {
            score += 40
            signals.add("Nháy máy lặp lại ($shortPingCount lần trong 24h)")
        }

        // Mechanism 4: Behavior Detection — rapid redial burst & international Wangiri callback trap
        val oneHourBurstCount = recentHistory.count { record ->
            record.timestampMs >= oneHourAgo &&
                (record.callType == CallRecordType.MISSED ||
                    record.callType == CallRecordType.REJECTED ||
                    record.callType == CallRecordType.BLOCKED) &&
                PhoneNormalizer.isSameNumber(record.rawNumber, rawNumber, defaultCountryCode, defaultRegionCode)
        }
        if (oneHourBurstCount >= 4) {
            score += 35
            signals.add("Gọi dồn dập bất thường ($oneHourBurstCount lần trong 1 giờ)")
        }

        if (PhoneNormalizer.isInternational(rawNumber, defaultCountryCode, defaultRegionCode)) {
            val wangiriPing = recentHistory.any { record ->
                record.timestampMs >= oneDayAgo &&
                    record.durationSeconds <= 2 &&
                    (record.callType == CallRecordType.MISSED || record.callType == CallRecordType.REJECTED) &&
                    PhoneNormalizer.isSameNumber(record.rawNumber, rawNumber, defaultCountryCode, defaultRegionCode)
            }
            if (wangiriPing) {
                score += 20
                signals.add("Nghi nháy máy quốc tế (Wangiri)")
            }
        }

        // Mechanism 5: Pattern / Campaign Detection — multiple distinct numbers sharing the same prefix in 24h
        val campaignCount = countSamePrefixCampaignNumbers(
            rawNumber = rawNumber,
            e164 = analysis.e164,
            recentHistory = recentHistory,
            defaultCountryCode = defaultCountryCode,
            defaultRegionCode = defaultRegionCode,
            cutoffMs = oneDayAgo
        )
        if (campaignCount >= 3) {
            score += 35
            signals.add("Chiến dịch spam cùng đầu số ($campaignCount số khác nhau trong 24h)")
        }

        return HeuristicSpamResult(
            score = score.coerceIn(0, 100),
            signals = signals
        )
    }

    private fun countSamePrefixCampaignNumbers(
        rawNumber: String,
        e164: String,
        recentHistory: List<CallRecord>,
        defaultCountryCode: String,
        defaultRegionCode: String,
        cutoffMs: Long
    ): Int {
        val targetNorm = e164.ifBlank {
            PhoneNormalizer.normalize(rawNumber, defaultCountryCode, defaultRegionCode)
        }
        val targetPrefix = extractCampaignPrefix(targetNorm.ifBlank { rawNumber }) ?: return 0

        val distinctNumbers = HashSet<String>()
        val selfDigits = PhoneNormalizer.digitsOnly(targetNorm.ifBlank { rawNumber })
        if (selfDigits.isNotEmpty()) distinctNumbers.add(selfDigits)

        for (record in recentHistory) {
            if (record.timestampMs < cutoffMs) continue
            val isSuspiciousOutcome = record.isSpam ||
                record.callType == CallRecordType.MISSED ||
                record.callType == CallRecordType.REJECTED ||
                record.callType == CallRecordType.BLOCKED
            if (!isSuspiciousOutcome || PhoneNormalizer.isPrivateOrHidden(record.rawNumber)) continue

            val recNorm = PhoneNormalizer.normalize(record.rawNumber, defaultCountryCode, defaultRegionCode)
            val recPrefix = extractCampaignPrefix(recNorm.ifBlank { record.rawNumber }) ?: continue
            if (recPrefix == targetPrefix) {
                val recDigits = PhoneNormalizer.digitsOnly(recNorm.ifBlank { record.rawNumber })
                if (recDigits.isNotEmpty()) {
                    distinctNumbers.add(recDigits)
                }
            }
        }
        return distinctNumbers.size
    }

    private fun extractCampaignPrefix(number: String): String? {
        val digits = PhoneNormalizer.digitsOnly(number)
        return when {
            digits.length >= 10 -> digits.substring(0, digits.length - 4)
            digits.length in 8..9 -> digits.substring(0, digits.length - 3)
            else -> null
        }
    }

    private fun hasSuspiciousDigitPattern(digits: String): Boolean {
        if (digits.length < 8) return false
        val tail = digits.takeLast(8)

        var runLength = 1
        for (i in 1 until tail.length) {
            if (tail[i] == tail[i - 1]) {
                runLength++
                if (runLength >= 5) return true
            } else {
                runLength = 1
            }
        }

        var ascRun = 1
        var descRun = 1
        for (i in 1 until tail.length) {
            val diff = tail[i] - tail[i - 1]
            ascRun = if (diff == 1) ascRun + 1 else 1
            descRun = if (diff == -1) descRun + 1 else 1
            if (ascRun >= 6 || descRun >= 6) return true
        }

        return false
    }

    companion object {
        private const val HOUR_MILLIS = 60 * 60 * 1000L
        private const val DAY_MILLIS = 24 * 60 * 60 * 1000L
    }
}
