package com.numberlocator.callerid.blockspam.domain.screening

import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer

data class CommunitySpamNumber(
    val number: String,
    val type: String,
    val reports: Int,
    val confidenceTier: String = "unverified",
    val description: String = ""
) {
    val typeDisplayLabel: String
        get() = CommunitySpamIndex.mapSpamTypeLabel(type)

    val computedSpamScore: Int
        get() = when {
            confidenceTier.equals("curated", ignoreCase = true) -> 95
            reports >= 20 -> 92
            reports >= 5 -> 82
            reports >= 2 -> 72
            else -> 62
        }
}

data class CommunitySpamPrefix(
    val prefix: String,
    val type: String,
    val description: String = ""
) {
    val typeDisplayLabel: String
        get() = CommunitySpamIndex.mapSpamTypeLabel(type)

    val computedSpamScore: Int
        get() = if (type.equals("wangiri", ignoreCase = true)) 85 else 75
}

data class CommunityWatchEntry(
    val number: String,
    val reporterCount: Int
)

data class HotCampaignRange(
    val prefix: String,
    val label: String,
    val reportCount: Int
)

data class CommunitySpamStats(
    val version: Int = 0,
    val updated: String = "",
    val numberCount: Int = 0,
    val prefixCount: Int = 0,
    val watchCount: Int = 0,
    val hotNumberCount: Int = 0,
    val hotRangeCount: Int = 0,
    val sourceLabel: String = "Chưa tải"
)

/**
 * In-memory O(1) indexed community spam, prefix, watch-list, and hot-campaign store.
 * Populated from local JSON assets now and designed to accept remote API feeds later.
 */
class CommunitySpamIndex(
    val version: Int = 0,
    val updated: String = "",
    val sourceLabel: String = "Local JSON",
    numbers: List<CommunitySpamNumber> = emptyList(),
    prefixes: List<CommunitySpamPrefix> = emptyList(),
    watchEntries: List<CommunityWatchEntry> = emptyList(),
    hotNumbers: List<CommunitySpamNumber> = emptyList(),
    hotRanges: List<HotCampaignRange> = emptyList()
) {
    private val numbersByDigits: Map<String, CommunitySpamNumber> = buildMap(numbers.size) {
        for (item in numbers) {
            val key = PhoneNormalizer.digitsOnly(item.number)
            if (key.isNotEmpty()) put(key, item)
        }
    }

    private val prefixBuckets: Map<String, List<CommunitySpamPrefix>> = buildPrefixBuckets(prefixes)

    private val watchByDigits: Map<String, CommunityWatchEntry> = buildMap(watchEntries.size) {
        for (item in watchEntries) {
            val key = PhoneNormalizer.digitsOnly(item.number)
            if (key.isNotEmpty()) put(key, item)
        }
    }

    private val hotNumbersByDigits: Map<String, CommunitySpamNumber> = buildMap(hotNumbers.size) {
        for (item in hotNumbers) {
            val key = PhoneNormalizer.digitsOnly(item.number)
            if (key.isNotEmpty()) put(key, item)
        }
    }

    private val hotRangeBuckets: Map<String, List<HotCampaignRange>> = buildHotRangeBuckets(hotRanges)

    val stats: CommunitySpamStats = CommunitySpamStats(
        version = version,
        updated = updated,
        numberCount = numbersByDigits.size,
        prefixCount = prefixes.size,
        watchCount = watchByDigits.size,
        hotNumberCount = hotNumbersByDigits.size,
        hotRangeCount = hotRanges.size,
        sourceLabel = sourceLabel
    )

    fun findNumber(e164OrRaw: String?): CommunitySpamNumber? {
        val digits = PhoneNormalizer.digitsOnly(e164OrRaw)
        if (digits.isEmpty()) return null
        return numbersByDigits[digits]
    }

    fun findPrefix(e164OrRaw: String?): CommunitySpamPrefix? {
        val digits = PhoneNormalizer.digitsOnly(e164OrRaw)
        if (digits.length < 2) return null
        val bucket = prefixBuckets[digits.substring(0, 2)] ?: return null
        for (entry in bucket) {
            val prefixDigits = PhoneNormalizer.digitsOnly(entry.prefix)
            if (prefixDigits.isNotEmpty() && digits.startsWith(prefixDigits)) {
                return entry
            }
        }
        return null
    }

    fun findWatch(e164OrRaw: String?): CommunityWatchEntry? {
        val digits = PhoneNormalizer.digitsOnly(e164OrRaw)
        if (digits.isEmpty()) return null
        return watchByDigits[digits]
    }

    fun findHotNumber(e164OrRaw: String?): CommunitySpamNumber? {
        val digits = PhoneNormalizer.digitsOnly(e164OrRaw)
        if (digits.isEmpty()) return null
        return hotNumbersByDigits[digits]
    }

    fun findHotRange(e164OrRaw: String?): HotCampaignRange? {
        val digits = PhoneNormalizer.digitsOnly(e164OrRaw)
        if (digits.length < 2) return null
        val bucket = hotRangeBuckets[digits.substring(0, 2)] ?: return null
        for (range in bucket) {
            val prefixDigits = PhoneNormalizer.digitsOnly(range.prefix)
            if (prefixDigits.isNotEmpty() && digits.startsWith(prefixDigits)) {
                return range
            }
        }
        return null
    }

    private fun buildPrefixBuckets(prefixes: List<CommunitySpamPrefix>): Map<String, List<CommunitySpamPrefix>> {
        if (prefixes.isEmpty()) return emptyMap()
        val grouped = HashMap<String, MutableList<CommunitySpamPrefix>>()
        for (p in prefixes) {
            val digits = PhoneNormalizer.digitsOnly(p.prefix)
            if (digits.length < 2) continue
            val key = digits.substring(0, 2)
            grouped.getOrPut(key) { mutableListOf() }.add(p)
        }
        for ((_, list) in grouped) {
            list.sortByDescending { PhoneNormalizer.digitsOnly(it.prefix).length }
        }
        return grouped
    }

    private fun buildHotRangeBuckets(ranges: List<HotCampaignRange>): Map<String, List<HotCampaignRange>> {
        if (ranges.isEmpty()) return emptyMap()
        val grouped = HashMap<String, MutableList<HotCampaignRange>>()
        for (r in ranges) {
            val digits = PhoneNormalizer.digitsOnly(r.prefix)
            if (digits.length < 2) continue
            val key = digits.substring(0, 2)
            grouped.getOrPut(key) { mutableListOf() }.add(r)
        }
        for ((_, list) in grouped) {
            list.sortByDescending { PhoneNormalizer.digitsOnly(it.prefix).length }
        }
        return grouped
    }

    companion object {
        val EMPTY = CommunitySpamIndex(sourceLabel = "Trống")

        fun mapSpamTypeLabel(type: String): String = when (type.lowercase()) {
            "robocall" -> "Cuộc gọi tự động (Robocall)"
            "telemarketer" -> "Tiếp thị / Quảng cáo"
            "wangiri" -> "Nháy máy lừa đảo (Wangiri)"
            "sms_spam" -> "Spam tin nhắn / Lừa đảo"
            else -> "Cảnh báo Spam cộng đồng"
        }
    }
}
