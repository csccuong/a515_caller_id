package com.numberlocator.callerid.blockspam.ads

sealed class AdListRow<out T> {
    data class Data<T>(val item: T) : AdListRow<T>()
    data class NativeAd(val slotIndex: Int, val slotKey: String) : AdListRow<Nothing>()
}

/**
 * Interleaves inline native ad slots into list datasets using the 2, 3, 5 item cadence
 * (then repeating every 5 items for longer lists, capped at [maxAds] slots per list).
 */
object NativeAdListHelper {
    private val AD_INTERVALS = intArrayOf(2, 3, 5)
    private const val DEFAULT_MAX_ADS = 10

    fun <T> injectNativeAds(
        items: List<T>,
        listPrefix: String,
        enabled: Boolean,
        maxAds: Int = DEFAULT_MAX_ADS
    ): List<AdListRow<T>> {
        if (items.isEmpty()) return emptyList()
        if (!enabled || maxAds <= 0) {
            return items.map { AdListRow.Data(it) }
        }

        val result = ArrayList<AdListRow<T>>(items.size + maxAds)
        var countSinceLastAd = 0
        var adCount = 0

        for (item in items) {
            result.add(AdListRow.Data(item))
            countSinceLastAd++
            val currentInterval = AD_INTERVALS.getOrElse(adCount) { AD_INTERVALS.last() }
            if (adCount < maxAds && countSinceLastAd == currentInterval) {
                result.add(
                    AdListRow.NativeAd(
                        slotIndex = adCount,
                        slotKey = "native_item_${listPrefix}_$adCount"
                    )
                )
                adCount++
                countSinceLastAd = 0
            }
        }
        return result
    }
}
