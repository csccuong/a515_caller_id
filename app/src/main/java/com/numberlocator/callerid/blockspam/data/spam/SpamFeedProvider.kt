package com.numberlocator.callerid.blockspam.data.spam

import com.numberlocator.callerid.blockspam.domain.screening.CommunitySpamIndex

/**
 * Abstraction for community spam intelligence feeds.
 * Currently backed by local JSON assets; swap or compose with a remote API provider later.
 */
interface SpamFeedProvider {
    val sourceName: String
    fun loadSnapshot(): CommunitySpamIndex
}
