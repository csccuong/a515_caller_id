package com.numberlocator.callerid.blockspam.domain.usecase

import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.DeviceContact
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer

data class FrequentCallerStat(
    val rawNumber: String,
    val displayName: String,
    val callCount: Int,
    val totalDurationSeconds: Long
)

data class DetailedCallInsights(
    val baseStats: CallStatsSummary,
    val savedContactCalls: Int,
    val unknownNumberCalls: Int,
    val uniqueNumbersCount: Int,
    val topCallers: List<FrequentCallerStat>
)

/**
 * Computes extended call analytics purely from local CallRecord history and device contacts.
 */
object CallInsightsCalculator {

    fun compute(
        records: List<CallRecord>,
        contacts: List<DeviceContact>,
        defaultCountryCode: String = "",
        defaultRegionCode: String = "",
        topLimit: Int = 5
    ): DetailedCallInsights {
        val base = CallHistoryHelper.computeStats(records)
        if (records.isEmpty()) {
            return DetailedCallInsights(
                baseStats = base,
                savedContactCalls = 0,
                unknownNumberCalls = 0,
                uniqueNumbersCount = 0,
                topCallers = emptyList()
            )
        }

        val knownKeys = contacts.flatMapTo(HashSet()) { c ->
            listOf(
                c.normalizedNumber,
                PhoneNormalizer.normalize(c.phoneNumber, defaultCountryCode, defaultRegionCode)
            ).filter { it.isNotBlank() }
        }

        var savedCount = 0
        var unknownCount = 0
        val buckets = LinkedHashMap<String, MutableList<CallRecord>>()

        for (rec in records) {
            if (PhoneNormalizer.isPrivateOrHidden(rec.rawNumber)) {
                unknownCount++
                continue
            }
            val norm = PhoneNormalizer.normalize(rec.rawNumber, defaultCountryCode, defaultRegionCode)
                .ifBlank { rec.rawNumber.trim() }
            if (knownKeys.contains(norm)) {
                savedCount++
            } else {
                unknownCount++
            }
            buckets.getOrPut(norm) { mutableListOf() }.add(rec)
        }

        val top = buckets.values
            .map { group ->
                val latest = group.maxByOrNull { it.timestampMs } ?: group.first()
                val preferredName = group.firstOrNull {
                    it.displayName.isNotBlank() && it.displayName != it.rawNumber
                }?.displayName ?: latest.displayName.ifBlank { latest.rawNumber }
                FrequentCallerStat(
                    rawNumber = latest.rawNumber,
                    displayName = preferredName,
                    callCount = group.size,
                    totalDurationSeconds = group.sumOf { it.durationSeconds.coerceAtLeast(0).toLong() }
                )
            }
            .sortedWith(compareByDescending<FrequentCallerStat> { it.callCount }.thenByDescending { it.totalDurationSeconds })
            .take(topLimit)

        return DetailedCallInsights(
            baseStats = base,
            savedContactCalls = savedCount,
            unknownNumberCalls = unknownCount,
            uniqueNumbersCount = buckets.size,
            topCallers = top
        )
    }
}
