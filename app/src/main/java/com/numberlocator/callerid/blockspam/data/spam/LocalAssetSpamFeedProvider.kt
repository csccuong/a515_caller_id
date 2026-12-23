package com.numberlocator.callerid.blockspam.data.spam

import android.content.Context
import com.numberlocator.callerid.blockspam.domain.screening.CommunitySpamIndex
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * Loads bundled offline community spam, watch-list, and hot-campaign JSON assets.
 */
class LocalAssetSpamFeedProvider(
    private val context: Context
) : SpamFeedProvider {

    override val sourceName: String = "Local JSON (CallShield)"

    override fun loadSnapshot(): CommunitySpamIndex {
        return runCatching {
            context.assets.open(DB_ASSET).use { dbStream ->
                val watchStream = runCatching { context.assets.open(WATCH_ASSET) }.getOrNull()
                val hotStream = runCatching { context.assets.open(HOT_CAMPAIGNS_ASSET) }.getOrNull()
                try {
                    CommunitySpamFeedParser.buildIndex(
                        dbReader = InputStreamReader(dbStream, StandardCharsets.UTF_8),
                        watchReader = watchStream?.let { InputStreamReader(it, StandardCharsets.UTF_8) },
                        hotReader = hotStream?.let { InputStreamReader(it, StandardCharsets.UTF_8) },
                        sourceLabel = sourceName
                    )
                } finally {
                    watchStream?.close()
                    hotStream?.close()
                }
            }
        }.getOrDefault(CommunitySpamIndex.EMPTY)
    }

    companion object {
        const val DB_ASSET = "community_spam_db.json"
        const val WATCH_ASSET = "community_watch.json"
        const val HOT_CAMPAIGNS_ASSET = "hot_campaigns.json"
    }
}
