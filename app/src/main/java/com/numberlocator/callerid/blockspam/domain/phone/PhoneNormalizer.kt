package com.numberlocator.callerid.blockspam.domain.phone

import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.ShortNumberInfo
import java.util.Locale

/**
 * Global phone number normalizer & matcher powered by Google libphonenumber across 200+ regions.
 */
object PhoneNormalizer {

    private val phoneUtil: PhoneNumberUtil by lazy { PhoneNumberUtil.getInstance() }
    private val shortNumberInfo: ShortNumberInfo by lazy { ShortNumberInfo.getInstance() }
    private val fallbackEmergencyNumbers = setOf("112", "911", "999", "000", "113", "114", "115")

    private val privateTokens = setOf(
        "",
        "private",
        "unknown",
        "anonymous",
        "restricted",
        "withheld",
        "-1",
        "-2"
    )

    fun isPrivateOrHidden(rawNumber: String?): Boolean {
        val cleaned = rawNumber?.trim()?.lowercase(Locale.US).orEmpty()
        return cleaned in privateTokens
    }

    fun resolveRegion(defaultCountryCode: String = "", defaultRegionCode: String = ""): String {
        val supported = phoneUtil.supportedRegions
        val explicitRegion = defaultRegionCode.trim().uppercase(Locale.US)
        if (explicitRegion.isNotEmpty() && explicitRegion in supported) {
            return explicitRegion
        }

        val codeInt = defaultCountryCode.trim().toIntOrNull()
        if (codeInt != null) {
            val fromCode = phoneUtil.getRegionCodeForCountryCode(codeInt)
            if (!fromCode.isNullOrBlank() && fromCode != "ZZ" && fromCode in supported) {
                return fromCode
            }
        }

        val localeRegion = Locale.getDefault().country.trim().uppercase(Locale.US)
        if (localeRegion.isNotEmpty() && localeRegion in supported) {
            return localeRegion
        }
        return "US"
    }

    fun resolveCallingCode(defaultCountryCode: String = "", defaultRegionCode: String = ""): String {
        val explicitCode = defaultCountryCode.trim().toIntOrNull()
        if (explicitCode != null && explicitCode > 0 && defaultRegionCode.isBlank()) {
            return explicitCode.toString()
        }
        val region = resolveRegion(defaultCountryCode, defaultRegionCode)
        return phoneUtil.getCountryCodeForRegion(region).toString()
    }

    fun normalize(
        rawNumber: String?,
        defaultCountryCode: String = "",
        defaultRegionCode: String = ""
    ): String {
        if (isPrivateOrHidden(rawNumber)) return ""
        val trimmed = rawNumber!!.trim()
        val region = resolveRegion(defaultCountryCode, defaultRegionCode)

        val parsed = runCatching { phoneUtil.parse(trimmed, region) }.getOrNull()
        if (parsed != null && (phoneUtil.isValidNumber(parsed) || phoneUtil.isPossibleNumber(parsed))) {
            return phoneUtil.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164)
        }
        return normalizeFallback(trimmed, region)
    }

    internal fun normalizeFallback(trimmed: String, region: String): String {
        val hasPlus = trimmed.startsWith("+")
        val digits = digitsOnly(trimmed)
        if (digits.isEmpty()) return ""

        val callingCode = phoneUtil.getCountryCodeForRegion(region).toString()
        val nddPrefix = phoneUtil.getNddPrefixForRegion(region, true)

        return when {
            hasPlus -> "+$digits"
            digits.startsWith("00") && digits.length > 4 -> "+${digits.substring(2)}"
            !nddPrefix.isNullOrEmpty() && digits.startsWith(nddPrefix) && digits.length >= 7 ->
                "+$callingCode${digits.removePrefix(nddPrefix)}"
            digits.startsWith(callingCode) && digits.length >= callingCode.length + 7 -> "+$digits"
            else -> digits
        }
    }

    fun digitsOnly(rawNumber: String?): String {
        if (rawNumber.isNullOrBlank()) return ""
        return buildString {
            for (ch in rawNumber) {
                if (ch.isDigit()) append(ch)
            }
        }
    }

    fun isSameNumber(
        a: String?,
        b: String?,
        defaultCountryCode: String = "",
        defaultRegionCode: String = ""
    ): Boolean {
        if (isPrivateOrHidden(a) || isPrivateOrHidden(b)) return false
        val region = resolveRegion(defaultCountryCode, defaultRegionCode)
        val parsedA = runCatching { phoneUtil.parse(a!!.trim(), region) }.getOrNull()
        val parsedB = runCatching { phoneUtil.parse(b!!.trim(), region) }.getOrNull()

        if (parsedA != null && parsedB != null) {
            val match = phoneUtil.isNumberMatch(parsedA, parsedB)
            if (match == PhoneNumberUtil.MatchType.EXACT_MATCH ||
                match == PhoneNumberUtil.MatchType.NSN_MATCH ||
                match == PhoneNumberUtil.MatchType.SHORT_NSN_MATCH
            ) {
                return true
            }
            if (match == PhoneNumberUtil.MatchType.NO_MATCH) {
                return false
            }
        }

        val normA = normalize(a, defaultCountryCode, defaultRegionCode)
        val normB = normalize(b, defaultCountryCode, defaultRegionCode)
        if (normA.isEmpty() || normB.isEmpty()) return false
        return normA == normB
    }

    fun isInternational(
        rawNumber: String?,
        defaultCountryCode: String = "",
        defaultRegionCode: String = ""
    ): Boolean {
        if (isPrivateOrHidden(rawNumber)) return false
        val homeRegion = resolveRegion(defaultCountryCode, defaultRegionCode)
        val homeCallingCode = phoneUtil.getCountryCodeForRegion(homeRegion)

        val parsed = runCatching { phoneUtil.parse(rawNumber!!.trim(), homeRegion) }.getOrNull()
        if (parsed != null) {
            val numberRegion = phoneUtil.getRegionCodeForNumber(parsed)
            if (!numberRegion.isNullOrBlank() && numberRegion != "ZZ" && numberRegion != "001") {
                return !numberRegion.equals(homeRegion, ignoreCase = true)
            }
            return parsed.countryCode != homeCallingCode
        }

        val normalized = normalize(rawNumber, defaultCountryCode, defaultRegionCode)
        if (!normalized.startsWith("+")) return false
        return !normalized.startsWith("+$homeCallingCode")
    }

    fun isEmergencyNumber(
        rawNumber: String?,
        defaultCountryCode: String = "",
        defaultRegionCode: String = ""
    ): Boolean {
        if (isPrivateOrHidden(rawNumber)) return false
        val trimmed = rawNumber!!.trim()
        val digits = digitsOnly(trimmed)
        if (digits.isEmpty() || digits.length > 5) return false

        val region = resolveRegion(defaultCountryCode, defaultRegionCode)
        val libraryEmergency = runCatching {
            shortNumberInfo.isEmergencyNumber(trimmed, region) ||
                shortNumberInfo.isEmergencyNumber(digits, region)
        }.getOrDefault(false)
        if (libraryEmergency) return true
        return digits in fallbackEmergencyNumbers
    }

    fun formatForDisplay(rawNumber: String?): String {
        if (isPrivateOrHidden(rawNumber)) return "Số ẩn danh"
        return rawNumber!!.trim()
    }

    /**
     * Extracts a clean phone number candidate from clipboard text, ignoring URLs or long paragraphs.
     */
    fun extractClipboardPhone(rawText: String?): String? {
        val trimmed = rawText?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > 36) return null
        if (trimmed.contains("://") || trimmed.contains("@")) return null
        if (trimmed.any { it.isLetter() }) return null
        val allowed = trimmed.all { it.isDigit() || it in "+()-.\u00A0 " }
        if (!allowed) return null
        val digits = digitsOnly(trimmed)
        if (digits.length !in 7..15) return null
        return trimmed
    }
}
