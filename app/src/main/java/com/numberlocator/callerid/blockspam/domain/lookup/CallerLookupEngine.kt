package com.numberlocator.callerid.blockspam.domain.lookup

import com.numberlocator.callerid.blockspam.domain.model.BlockedNumber
import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.CallerIdentity
import com.numberlocator.callerid.blockspam.domain.model.CallerVerificationStatus
import com.numberlocator.callerid.blockspam.domain.model.DeviceContact
import com.numberlocator.callerid.blockspam.domain.model.LookupSource
import com.numberlocator.callerid.blockspam.domain.model.OfflineDirectoryEntry
import com.numberlocator.callerid.blockspam.domain.model.PhoneAnalysisResult
import com.numberlocator.callerid.blockspam.domain.model.SpamEntry
import com.numberlocator.callerid.blockspam.domain.phone.PhoneMetadataAnalyzer
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer
import com.numberlocator.callerid.blockspam.domain.screening.CommunitySpamIndex
import com.numberlocator.callerid.blockspam.domain.screening.OnDeviceSpamAnalyzer

/**
 * Global 100% offline caller resolver combining:
 * 1) Device Contact -> 2) Carrier/System CNAP -> 3) User & Community Spam DB (Instant/Prefix/Campaign/Watch)
 * -> 4) Region-scoped Offline Directory -> 5) Blocked List
 * -> 6) Google libphonenumber (Carrier + OfflineGeocoder + NumberType) + Behavior/Campaign Heuristics.
 */
class CallerLookupEngine(
    private val metadataAnalyzer: PhoneMetadataAnalyzer = PhoneMetadataAnalyzer(),
    private val spamAnalyzer: OnDeviceSpamAnalyzer = OnDeviceSpamAnalyzer()
) {

    fun resolve(
        rawNumber: String?,
        defaultCountryCode: String = "",
        defaultRegionCode: String = "",
        deviceContact: DeviceContact?,
        blockedNumbers: List<BlockedNumber>,
        spamEntries: List<SpamEntry>,
        offlineDirectory: List<OfflineDirectoryEntry> = emptyList(),
        recentHistory: List<CallRecord> = emptyList(),
        cnapDisplayName: String? = null,
        verificationStatus: CallerVerificationStatus = CallerVerificationStatus.UNKNOWN,
        heuristicSpamEnabled: Boolean = true,
        nowMs: Long = System.currentTimeMillis(),
        communitySpamIndex: CommunitySpamIndex = CommunitySpamIndex.EMPTY,
        safeNumbers: Set<String> = emptySet()
    ): CallerIdentity {
        if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) {
            return CallerIdentity(
                rawNumber = rawNumber.orEmpty(),
                normalizedNumber = "",
                displayName = "Số ẩn danh / Riêng tư",
                subtitle = "Người gọi đã ẩn số điện thoại",
                category = "Số ẩn",
                spamScore = 0,
                isSpam = false,
                isBlocked = false,
                blockReason = null,
                isSavedContact = false,
                lookupSource = LookupSource.UNKNOWN,
                verificationStatus = verificationStatus
            )
        }

        val raw = rawNumber!!.trim()
        val homeRegion = PhoneNormalizer.resolveRegion(defaultCountryCode, defaultRegionCode)
        val analysis = metadataAnalyzer.analyze(raw, defaultCountryCode, homeRegion)
        val normalized = analysis.e164.ifBlank {
            PhoneNormalizer.normalize(raw, defaultCountryCode, homeRegion)
        }
        val phoneSummary = buildPhoneSummary(analysis)

        val blockedMatch = blockedNumbers.firstOrNull {
            PhoneNormalizer.isSameNumber(it.rawNumber, raw, defaultCountryCode, homeRegion)
        }
        val spamMatch = spamEntries.firstOrNull {
            PhoneNormalizer.isSameNumber(it.rawNumber, raw, defaultCountryCode, homeRegion)
        }
        val directoryMatch = offlineDirectory.firstOrNull { entry ->
            val regionAllowed = entry.region.equals("GLOBAL", ignoreCase = true) ||
                entry.region.equals(homeRegion, ignoreCase = true) ||
                entry.region.equals(analysis.regionCode, ignoreCase = true)
            regionAllowed && (
                PhoneNormalizer.isSameNumber(entry.number, raw, defaultCountryCode, homeRegion) ||
                    PhoneNormalizer.digitsOnly(entry.number) == PhoneNormalizer.digitsOnly(raw)
                )
        }

        if (deviceContact != null) {
            return CallerIdentity(
                rawNumber = raw,
                normalizedNumber = normalized,
                displayName = deviceContact.name,
                subtitle = phoneSummary.ifBlank { PhoneNormalizer.formatForDisplay(raw) },
                category = "Đã lưu trong danh bạ",
                spamScore = 0,
                isSpam = false,
                isBlocked = blockedMatch != null,
                blockReason = if (blockedMatch != null) "Số nằm trong danh sách chặn" else null,
                isSavedContact = true,
                lookupSource = LookupSource.DEVICE_CONTACT,
                carrierName = analysis.carrierName,
                regionName = analysis.locationName,
                numberTypeLabel = analysis.numberTypeLabel,
                verificationStatus = verificationStatus
            )
        }

        val heuristic = if (heuristicSpamEnabled) {
            spamAnalyzer.analyze(
                rawNumber = raw,
                analysis = analysis,
                verificationStatus = verificationStatus,
                recentHistory = recentHistory,
                defaultCountryCode = defaultCountryCode,
                defaultRegionCode = homeRegion,
                nowMs = nowMs
            )
        } else null

        val heuristicScore = heuristic?.score ?: 0
        val heuristicSignals = heuristic?.signals.orEmpty()

        val isUserMarkedSafe = safeNumbers.any {
            PhoneNormalizer.isSameNumber(it, raw, defaultCountryCode, homeRegion)
        }
        val lookupKey = normalized.ifBlank { raw }
        val hotNumberMatch = if (!isUserMarkedSafe) communitySpamIndex.findHotNumber(lookupKey) else null
        val communityNumberMatch = if (!isUserMarkedSafe) communitySpamIndex.findNumber(lookupKey) else null
        val hotRangeMatch = if (!isUserMarkedSafe) communitySpamIndex.findHotRange(lookupKey) else null
        val communityPrefixMatch = if (!isUserMarkedSafe) communitySpamIndex.findPrefix(lookupKey) else null
        val watchMatch = if (!isUserMarkedSafe) communitySpamIndex.findWatch(lookupKey) else null

        val hasCommunityFlag = spamMatch != null ||
            hotNumberMatch != null ||
            communityNumberMatch != null ||
            hotRangeMatch != null ||
            communityPrefixMatch != null

        val cleanCnap = cnapDisplayName?.trim()?.takeIf {
            it.isNotEmpty() && !PhoneNormalizer.isSameNumber(it, raw, defaultCountryCode, homeRegion)
        }
        if (cleanCnap != null && !hasCommunityFlag) {
            return CallerIdentity(
                rawNumber = raw,
                normalizedNumber = normalized,
                displayName = cleanCnap,
                subtitle = phoneSummary.ifBlank { "Tên hiển thị từ nhà mạng" },
                category = "CNAP",
                spamScore = heuristicScore,
                isSpam = heuristicScore >= 60,
                isBlocked = blockedMatch != null,
                blockReason = if (blockedMatch != null) "Số nằm trong danh sách chặn" else null,
                isSavedContact = false,
                lookupSource = LookupSource.CARRIER_CNAP,
                carrierName = analysis.carrierName,
                regionName = analysis.locationName,
                numberTypeLabel = analysis.numberTypeLabel,
                verificationStatus = verificationStatus,
                heuristicSignals = heuristicSignals
            )
        }

        if (spamMatch != null) {
            val combinedScore = maxOf(spamMatch.spamScore, heuristicScore)
            return CallerIdentity(
                rawNumber = raw,
                normalizedNumber = normalized,
                displayName = spamMatch.label,
                subtitle = "${spamMatch.category} • ${spamMatch.reportCount} lượt báo cáo",
                category = spamMatch.category,
                spamScore = combinedScore,
                isSpam = true,
                isBlocked = blockedMatch != null,
                blockReason = if (blockedMatch != null) "Số nằm trong danh sách chặn" else null,
                isSavedContact = false,
                lookupSource = LookupSource.COMMUNITY_SPAM,
                carrierName = analysis.carrierName,
                regionName = analysis.locationName,
                numberTypeLabel = analysis.numberTypeLabel,
                verificationStatus = verificationStatus,
                heuristicSignals = heuristicSignals
            )
        }

        val resolvedCommunityNum = hotNumberMatch ?: communityNumberMatch
        if (resolvedCommunityNum != null) {
            val baseScore = if (hotNumberMatch != null) maxOf(resolvedCommunityNum.computedSpamScore, 85) else resolvedCommunityNum.computedSpamScore
            val combinedScore = maxOf(baseScore, heuristicScore)
            val shortDesc = resolvedCommunityNum.description.substringBefore(";").trim()
            val label = shortDesc.ifBlank { resolvedCommunityNum.typeDisplayLabel }
            val sourceTag = if (hotNumberMatch != null) "Đang bùng phát" else "${resolvedCommunityNum.reports} báo cáo cộng đồng"
            return CallerIdentity(
                rawNumber = raw,
                normalizedNumber = normalized,
                displayName = label,
                subtitle = "${resolvedCommunityNum.typeDisplayLabel} • $sourceTag",
                category = resolvedCommunityNum.typeDisplayLabel,
                spamScore = combinedScore,
                isSpam = true,
                isBlocked = blockedMatch != null,
                blockReason = if (blockedMatch != null) "Số nằm trong danh sách chặn" else null,
                isSavedContact = false,
                lookupSource = LookupSource.COMMUNITY_SPAM,
                carrierName = analysis.carrierName,
                regionName = analysis.locationName,
                numberTypeLabel = analysis.numberTypeLabel,
                verificationStatus = verificationStatus,
                heuristicSignals = heuristicSignals
            )
        }

        if (hotRangeMatch != null) {
            val combinedScore = maxOf(80, heuristicScore)
            return CallerIdentity(
                rawNumber = raw,
                normalizedNumber = normalized,
                displayName = hotRangeMatch.label.ifBlank { "Chiến dịch Spam đang bùng phát" },
                subtitle = "Chiến dịch đầu số ${hotRangeMatch.prefix} • ${hotRangeMatch.reportCount} báo cáo",
                category = "Chiến dịch Spam",
                spamScore = combinedScore,
                isSpam = true,
                isBlocked = blockedMatch != null,
                blockReason = if (blockedMatch != null) "Số nằm trong danh sách chặn" else null,
                isSavedContact = false,
                lookupSource = LookupSource.COMMUNITY_SPAM,
                carrierName = analysis.carrierName,
                regionName = analysis.locationName,
                numberTypeLabel = analysis.numberTypeLabel,
                verificationStatus = verificationStatus,
                heuristicSignals = heuristicSignals
            )
        }

        if (communityPrefixMatch != null) {
            val combinedScore = maxOf(communityPrefixMatch.computedSpamScore, heuristicScore)
            val label = communityPrefixMatch.description.ifBlank { communityPrefixMatch.typeDisplayLabel }
            return CallerIdentity(
                rawNumber = raw,
                normalizedNumber = normalized,
                displayName = label,
                subtitle = "${communityPrefixMatch.typeDisplayLabel} • Đầu số ${communityPrefixMatch.prefix}",
                category = communityPrefixMatch.typeDisplayLabel,
                spamScore = combinedScore,
                isSpam = true,
                isBlocked = blockedMatch != null,
                blockReason = if (blockedMatch != null) "Số nằm trong danh sách chặn" else null,
                isSavedContact = false,
                lookupSource = LookupSource.COMMUNITY_SPAM,
                carrierName = analysis.carrierName,
                regionName = analysis.locationName,
                numberTypeLabel = analysis.numberTypeLabel,
                verificationStatus = verificationStatus,
                heuristicSignals = heuristicSignals
            )
        }

        if (directoryMatch != null) {
            return CallerIdentity(
                rawNumber = raw,
                normalizedNumber = normalized,
                displayName = directoryMatch.name,
                subtitle = listOfNotNull(directoryMatch.category, phoneSummary.takeIf { it.isNotBlank() })
                    .joinToString(" • "),
                category = directoryMatch.category,
                spamScore = if (directoryMatch.isSpam) maxOf(75, heuristicScore) else heuristicScore,
                isSpam = directoryMatch.isSpam || heuristicScore >= 60,
                isBlocked = blockedMatch != null,
                blockReason = if (blockedMatch != null) "Số nằm trong danh sách chặn" else null,
                isSavedContact = false,
                lookupSource = LookupSource.OFFLINE_DIRECTORY,
                carrierName = analysis.carrierName,
                regionName = analysis.locationName,
                numberTypeLabel = analysis.numberTypeLabel,
                verificationStatus = verificationStatus,
                heuristicSignals = heuristicSignals
            )
        }

        if (blockedMatch != null) {
            return CallerIdentity(
                rawNumber = raw,
                normalizedNumber = normalized,
                displayName = blockedMatch.displayName.ifBlank { PhoneNormalizer.formatForDisplay(raw) },
                subtitle = phoneSummary.ifBlank { "Số thuộc danh sách chặn của bạn" },
                category = "Đã chặn",
                spamScore = maxOf(80, heuristicScore),
                isSpam = true,
                isBlocked = true,
                blockReason = "Số nằm trong danh sách chặn",
                isSavedContact = false,
                lookupSource = LookupSource.BLOCK_LIST,
                carrierName = analysis.carrierName,
                regionName = analysis.locationName,
                numberTypeLabel = analysis.numberTypeLabel,
                verificationStatus = verificationStatus,
                heuristicSignals = heuristicSignals
            )
        }

        val watchScore = if (watchMatch != null) maxOf(45, heuristicScore) else heuristicScore
        val combinedSignals = if (watchMatch != null) {
            listOf("Theo dõi cộng đồng (${watchMatch.reporterCount} báo cáo • chưa xác nhận)") + heuristicSignals
        } else {
            heuristicSignals
        }
        val isHeuristicSpam = watchScore >= 50
        val displayTitle = when {
            verificationStatus == CallerVerificationStatus.VERIFIED_FAIL -> "Nghi giả mạo: ${PhoneNormalizer.formatForDisplay(raw)}"
            isHeuristicSpam -> "Nghi ngờ Spam: ${PhoneNormalizer.formatForDisplay(raw)}"
            watchMatch != null -> "Cảnh báo nhẹ: ${PhoneNormalizer.formatForDisplay(raw)}"
            else -> PhoneNormalizer.formatForDisplay(raw)
        }
        val subtitleText = when {
            combinedSignals.isNotEmpty() && phoneSummary.isNotBlank() ->
                "$phoneSummary • ${combinedSignals.first()}"
            combinedSignals.isNotEmpty() -> combinedSignals.first()
            phoneSummary.isNotBlank() -> phoneSummary
            else -> "Số lạ ngoài danh bạ"
        }

        return CallerIdentity(
            rawNumber = raw,
            normalizedNumber = normalized,
            displayName = displayTitle,
            subtitle = subtitleText,
            category = if (watchMatch != null) "Theo dõi cộng đồng" else (analysis.carrierName ?: analysis.locationName ?: analysis.numberTypeLabel),
            spamScore = watchScore,
            isSpam = isHeuristicSpam,
            isBlocked = false,
            blockReason = null,
            isSavedContact = false,
            lookupSource = if (watchMatch != null) LookupSource.COMMUNITY_SPAM else if (phoneSummary.isNotBlank()) LookupSource.CARRIER_HEURISTIC else LookupSource.UNKNOWN,
            carrierName = analysis.carrierName,
            regionName = analysis.locationName,
            numberTypeLabel = analysis.numberTypeLabel,
            verificationStatus = verificationStatus,
            heuristicSignals = combinedSignals
        )
    }

    private fun buildPhoneSummary(analysis: PhoneAnalysisResult): String {
        val parts = listOfNotNull(
            analysis.carrierName?.takeIf { it.isNotBlank() },
            analysis.locationName?.takeIf { it.isNotBlank() },
            analysis.numberTypeLabel.takeIf { it.isNotBlank() && it != "Chưa phân loại" }
        ).distinct()
        return parts.joinToString(" • ")
    }
}
