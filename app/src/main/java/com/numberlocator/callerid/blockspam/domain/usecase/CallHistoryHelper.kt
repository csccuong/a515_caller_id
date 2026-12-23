package com.numberlocator.callerid.blockspam.domain.usecase

import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.CallRecordType
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer

data class CallStatsSummary(
    val totalCalls: Int,
    val incomingCount: Int,
    val outgoingCount: Int,
    val missedCount: Int,
    val blockedCount: Int,
    val spamCount: Int,
    val totalTalkSeconds: Long
)

data class MergedCallGroup(
    val primary: CallRecord,
    val count: Int = 1,
    val groupedIds: List<String> = listOf(primary.id)
)

object CallHistoryHelper {

    fun computeStats(records: List<CallRecord>): CallStatsSummary {
        var incoming = 0
        var outgoing = 0
        var missed = 0
        var blocked = 0
        var spam = 0
        var talkSec = 0L

        for (r in records) {
            when (r.callType) {
                CallRecordType.INCOMING -> incoming++
                CallRecordType.OUTGOING -> outgoing++
                CallRecordType.MISSED -> missed++
                CallRecordType.REJECTED -> missed++
                CallRecordType.BLOCKED -> blocked++
            }
            if (r.isSpam || r.callType == CallRecordType.BLOCKED) {
                spam++
            }
            if (r.durationSeconds > 0) {
                talkSec += r.durationSeconds
            }
        }

        return CallStatsSummary(
            totalCalls = records.size,
            incomingCount = incoming,
            outgoingCount = outgoing,
            missedCount = missed,
            blockedCount = blocked,
            spamCount = spam,
            totalTalkSeconds = talkSec
        )
    }

    fun groupCalls(
        records: List<CallRecord>,
        mergeConsecutive: Boolean,
        defaultCountryCode: String = "",
        defaultRegionCode: String = ""
    ): List<MergedCallGroup> {
        if (!mergeConsecutive || records.isEmpty()) {
            return records.map { MergedCallGroup(primary = it, count = 1, groupedIds = listOf(it.id)) }
        }

        val result = mutableListOf<MergedCallGroup>()
        var currentPrimary = records.first()
        val currentIds = mutableListOf(currentPrimary.id)

        for (i in 1 until records.size) {
            val next = records[i]
            val sameType = next.callType == currentPrimary.callType
            val bothPrivate = PhoneNormalizer.isPrivateOrHidden(currentPrimary.rawNumber) &&
                PhoneNormalizer.isPrivateOrHidden(next.rawNumber)
            val sameNum = bothPrivate || PhoneNormalizer.isSameNumber(
                currentPrimary.rawNumber,
                next.rawNumber,
                defaultCountryCode,
                defaultRegionCode
            )
            if (sameType && sameNum) {
                currentIds.add(next.id)
            } else {
                result.add(
                    MergedCallGroup(
                        primary = currentPrimary,
                        count = currentIds.size,
                        groupedIds = currentIds.toList()
                    )
                )
                currentPrimary = next
                currentIds.clear()
                currentIds.add(next.id)
            }
        }

        result.add(
            MergedCallGroup(
                primary = currentPrimary,
                count = currentIds.size,
                groupedIds = currentIds.toList()
            )
        )
        return result
    }

    fun filterNewDeviceLogs(
        existing: List<CallRecord>,
        deviceLogs: List<CallRecord>,
        defaultCountryCode: String = "",
        defaultRegionCode: String = ""
    ): List<CallRecord> {
        val existingIds = existing.mapTo(HashSet()) { it.id }
        return deviceLogs.filter { dev ->
            if (dev.id in existingIds) return@filter false
            val matchesRecentInAppRecord = existing.any { cur ->
                cur.callType == dev.callType &&
                    kotlin.math.abs(cur.timestampMs - dev.timestampMs) <= 15_000L &&
                    numbersMatch(cur.rawNumber, dev.rawNumber, defaultCountryCode, defaultRegionCode)
            }
            !matchesRecentInAppRecord
        }
    }

    /**
     * 2-way CallLog reconciliation:
     * - Updates cached name/duration on matching `sys_*` records while preserving notes & reminders.
     * - Removes `sys_*` records deleted from Android CallLog inside the observed window.
     * - Merges newly created device CallLog entries (excluding already-recorded in-app calls within 15s).
     */
    fun reconcileWithDeviceLogs(
        existing: List<CallRecord>,
        deviceLogs: List<CallRecord>,
        fetchedLimit: Int,
        defaultCountryCode: String = "",
        defaultRegionCode: String = "",
        maxHistory: Int = 500
    ): Pair<List<CallRecord>, Boolean> {
        val deviceById = deviceLogs.associateBy { it.id }
        val reachedWindowCap = deviceLogs.size >= fetchedLimit
        val oldestFetchedTs = deviceLogs.minOfOrNull { it.timestampMs } ?: Long.MAX_VALUE

        val retained = mutableListOf<CallRecord>()
        for (cur in existing) {
            if (!cur.id.startsWith("sys_")) {
                retained.add(cur)
                continue
            }
            val updatedFromDevice = deviceById[cur.id]
            if (updatedFromDevice != null) {
                retained.add(
                    cur.copy(
                        displayName = updatedFromDevice.displayName,
                        durationSeconds = updatedFromDevice.durationSeconds,
                        callType = updatedFromDevice.callType
                    )
                )
            } else {
                val outsideFetchedWindow = reachedWindowCap && cur.timestampMs < oldestFetchedTs
                if (outsideFetchedWindow) {
                    retained.add(cur)
                }
            }
        }

        val newEntries = filterNewDeviceLogs(
            existing = retained,
            deviceLogs = deviceLogs,
            defaultCountryCode = defaultCountryCode,
            defaultRegionCode = defaultRegionCode
        )

        val merged = (retained + newEntries)
            .sortedByDescending { it.timestampMs }
            .take(maxHistory)

        return merged to (merged != existing)
    }

    private fun numbersMatch(
        a: String,
        b: String,
        defaultCountryCode: String,
        defaultRegionCode: String
    ): Boolean {
        val privA = PhoneNormalizer.isPrivateOrHidden(a)
        val privB = PhoneNormalizer.isPrivateOrHidden(b)
        if (privA && privB) return true
        if (privA || privB) return false
        return PhoneNormalizer.isSameNumber(a, b, defaultCountryCode, defaultRegionCode)
    }

    fun formatDurationSummary(totalSeconds: Long): String {
        if (totalSeconds <= 0) return "0 phút"
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return when {
            hours > 0 -> "${hours}g ${minutes}p"
            minutes > 0 -> "${minutes}p ${seconds}s"
            else -> "${seconds}s"
        }
    }
}
