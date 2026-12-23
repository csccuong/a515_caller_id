package com.numberlocator.callerid.blockspam.domain.screening

import com.numberlocator.callerid.blockspam.domain.lookup.CallerLookupEngine
import com.numberlocator.callerid.blockspam.domain.model.BlockRuleType
import com.numberlocator.callerid.blockspam.domain.model.BlockedNumber
import com.numberlocator.callerid.blockspam.domain.model.BlockedRule
import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.CallerIdentity
import com.numberlocator.callerid.blockspam.domain.model.CallerSettings
import com.numberlocator.callerid.blockspam.domain.model.CallerVerificationStatus
import com.numberlocator.callerid.blockspam.domain.model.DeviceContact
import com.numberlocator.callerid.blockspam.domain.model.OfflineDirectoryEntry
import com.numberlocator.callerid.blockspam.domain.model.PhoneNumberTypeKind
import com.numberlocator.callerid.blockspam.domain.model.SpamEntry
import com.numberlocator.callerid.blockspam.domain.phone.PhoneMetadataAnalyzer
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer

data class ScreeningDecision(
    val shouldBlock: Boolean,
    val reason: String?,
    val identity: CallerIdentity
)

/**
 * Pure global offline Call Screening evaluator combining:
 * 1. Private/hidden number filter
 * 2. STIR/SHAKEN failed verification filter
 * 3. International non-contact filter (aware of active home region)
 * 4. All non-contacts filter
 * 5. Explicit blocked numbers
 * 6. Pattern + Regex rules matching E.164 & country-specific NATIONAL format
 * 7. VoIP / Heuristic / Local spam score threshold
 */
class CallScreeningEvaluator(
    private val metadataAnalyzer: PhoneMetadataAnalyzer = PhoneMetadataAnalyzer(),
    private val lookupEngine: CallerLookupEngine = CallerLookupEngine(metadataAnalyzer)
) {

    fun evaluate(
        rawNumber: String?,
        settings: CallerSettings,
        deviceContact: DeviceContact?,
        blockedNumbers: List<BlockedNumber>,
        blockedRules: List<BlockedRule>,
        spamEntries: List<SpamEntry>,
        offlineDirectory: List<OfflineDirectoryEntry> = emptyList(),
        recentHistory: List<CallRecord> = emptyList(),
        cnapDisplayName: String? = null,
        verificationStatus: CallerVerificationStatus = CallerVerificationStatus.UNKNOWN,
        nowMs: Long = System.currentTimeMillis(),
        communitySpamIndex: CommunitySpamIndex = CommunitySpamIndex.EMPTY,
        safeNumbers: Set<String> = emptySet()
    ): ScreeningDecision {
        val homeRegion = PhoneNormalizer.resolveRegion(settings.defaultCountryCode, settings.defaultRegionCode)
        val homeCallingCode = PhoneNormalizer.resolveCallingCode(settings.defaultCountryCode, homeRegion)

        val identity = lookupEngine.resolve(
            rawNumber = rawNumber,
            defaultCountryCode = homeCallingCode,
            defaultRegionCode = homeRegion,
            deviceContact = deviceContact,
            blockedNumbers = blockedNumbers,
            spamEntries = spamEntries,
            offlineDirectory = offlineDirectory,
            recentHistory = recentHistory,
            cnapDisplayName = cnapDisplayName,
            verificationStatus = verificationStatus,
            heuristicSpamEnabled = settings.heuristicSpamDetection,
            nowMs = nowMs,
            communitySpamIndex = communitySpamIndex,
            safeNumbers = safeNumbers
        )

        val isPrivate = PhoneNormalizer.isPrivateOrHidden(rawNumber)
        if (isPrivate) {
            return if (settings.blockPrivateNumbers) {
                ScreeningDecision(
                    shouldBlock = true,
                    reason = "Chặn số ẩn danh / riêng tư",
                    identity = identity.copy(isBlocked = true, blockReason = "Chặn số ẩn danh")
                )
            } else {
                ScreeningDecision(shouldBlock = false, reason = null, identity = identity)
            }
        }

        // Never block standard or regional emergency services even under strict block rules.
        if (PhoneNormalizer.isEmergencyNumber(rawNumber, homeCallingCode, homeRegion)) {
            return ScreeningDecision(
                shouldBlock = false,
                reason = null,
                identity = identity.copy(isBlocked = false, blockReason = null)
            )
        }

        val isSavedContact = deviceContact != null
        val number = rawNumber.orEmpty().trim()

        if (!isSavedContact && settings.blockFailedStirShaken &&
            verificationStatus == CallerVerificationStatus.VERIFIED_FAIL
        ) {
            return blockWith(identity, "Chặn số giả mạo (STIR/SHAKEN thất bại)")
        }

        if (!isSavedContact && settings.blockInternationalNonContacts &&
            PhoneNormalizer.isInternational(number, homeCallingCode, homeRegion)
        ) {
            return blockWith(identity, "Chặn số quốc tế ngoài danh bạ")
        }

        if (!isSavedContact && settings.blockNonContacts) {
            return blockWith(identity, "Chặn tất cả số ngoài danh bạ")
        }

        if (identity.isBlocked) {
            return blockWith(identity, identity.blockReason ?: "Số nằm trong danh sách chặn")
        }

        if (!isSavedContact) {
            val matchedRule = findMatchingRule(number, homeCallingCode, homeRegion, blockedRules)
            if (matchedRule != null) {
                return blockWith(identity, "Khớp quy tắc: ${matchedRule.ruleType.label} '${matchedRule.pattern}'")
            }
        }

        if (!isSavedContact && settings.autoBlockVoip) {
            val analysis = metadataAnalyzer.analyze(number, homeCallingCode, homeRegion)
            if (analysis.numberType == PhoneNumberTypeKind.VOIP) {
                return blockWith(identity, "Chặn đầu số VoIP ngoài danh bạ")
            }
        }

        if (!isSavedContact && settings.autoBlockSpam &&
            identity.spamScore >= settings.spamScoreThreshold
        ) {
            val signalText = identity.heuristicSignals.firstOrNull() ?: identity.category ?: "Spam"
            return blockWith(
                identity,
                "Tự động chặn Spam (${identity.spamScore}% • $signalText)"
            )
        }

        return ScreeningDecision(shouldBlock = false, reason = null, identity = identity)
    }

    private fun findMatchingRule(
        rawNumber: String,
        homeCallingCode: String,
        homeRegion: String,
        rules: List<BlockedRule>
    ): BlockedRule? {
        val rawDigits = PhoneNormalizer.digitsOnly(rawNumber)
        val analysis = metadataAnalyzer.analyze(rawNumber, homeCallingCode, homeRegion)
        val norm = analysis.e164
        val normDigits = PhoneNormalizer.digitsOnly(norm)
        val nationalDigits = analysis.nationalNumberDigits

        val digitCandidates = listOf(rawDigits, normDigits, nationalDigits)
            .filter { it.isNotEmpty() }
            .distinct()
        val textCandidates = listOf(rawNumber, norm, nationalDigits)
            .filter { it.isNotEmpty() }
            .distinct()

        val nddPrefix = metadataAnalyzer.getNationalPrefix(homeRegion)

        return rules.firstOrNull { rule ->
            when (rule.ruleType) {
                BlockRuleType.REGEX -> runCatching {
                    val regex = Regex(rule.pattern)
                    textCandidates.any { regex.containsMatchIn(it) } ||
                        digitCandidates.any { regex.containsMatchIn(it) }
                }.getOrDefault(false)
                else -> {
                    val patternDigits = PhoneNormalizer.digitsOnly(rule.pattern)
                    if (patternDigits.isEmpty()) return@firstOrNull false
                    val patternVariants = buildList {
                        add(patternDigits)
                        if (!nddPrefix.isNullOrEmpty() &&
                            patternDigits.startsWith(nddPrefix) &&
                            patternDigits.length > nddPrefix.length
                        ) {
                            add("$homeCallingCode${patternDigits.removePrefix(nddPrefix)}")
                        }
                    }
                    when (rule.ruleType) {
                        BlockRuleType.EXACT ->
                            PhoneNormalizer.isSameNumber(rawNumber, rule.pattern, homeCallingCode, homeRegion)
                        BlockRuleType.STARTS_WITH ->
                            digitCandidates.any { d -> patternVariants.any { p -> d.startsWith(p) } }
                        BlockRuleType.CONTAINS ->
                            digitCandidates.any { d -> patternVariants.any { p -> d.contains(p) } }
                        BlockRuleType.ENDS_WITH ->
                            digitCandidates.any { d -> patternVariants.any { p -> d.endsWith(p) } }
                        BlockRuleType.REGEX -> false
                    }
                }
            }
        }
    }

    private fun blockWith(identity: CallerIdentity, reason: String): ScreeningDecision {
        return ScreeningDecision(
            shouldBlock = true,
            reason = reason,
            identity = identity.copy(isBlocked = true, blockReason = reason)
        )
    }
}
