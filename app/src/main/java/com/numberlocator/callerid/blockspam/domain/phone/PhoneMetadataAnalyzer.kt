package com.numberlocator.callerid.blockspam.domain.phone

import com.numberlocator.callerid.blockspam.domain.model.PhoneAnalysisResult
import com.numberlocator.callerid.blockspam.domain.model.PhoneNumberTypeKind
import com.google.i18n.phonenumbers.PhoneNumberToCarrierMapper
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.Phonenumber
import com.google.i18n.phonenumbers.geocoding.PhoneNumberOfflineGeocoder
import java.util.Locale

/**
 * Global offline phone intelligence powered by Google's libphonenumber, geocoder, and carrier libraries.
 */
class PhoneMetadataAnalyzer {

    private val phoneUtil: PhoneNumberUtil by lazy { PhoneNumberUtil.getInstance() }
    private val geocoder: PhoneNumberOfflineGeocoder by lazy { PhoneNumberOfflineGeocoder.getInstance() }
    private val carrierMapper: PhoneNumberToCarrierMapper by lazy { PhoneNumberToCarrierMapper.getInstance() }

    fun analyze(
        rawNumber: String?,
        defaultCountryCode: String = "",
        defaultRegionCode: String = ""
    ): PhoneAnalysisResult {
        if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) {
            return PhoneAnalysisResult(
                e164 = "",
                nationalNumberDigits = "",
                regionCode = "",
                countryCallingCode = null,
                isValid = false,
                numberType = PhoneNumberTypeKind.UNKNOWN,
                numberTypeLabel = PhoneNumberTypeKind.UNKNOWN.displayLabel,
                carrierName = null,
                locationName = null
            )
        }

        val trimmed = rawNumber!!.trim()
        val defaultRegion = PhoneNormalizer.resolveRegion(defaultCountryCode, defaultRegionCode)
        val parsed = runCatching { phoneUtil.parse(trimmed, defaultRegion) }.getOrNull()

        if (parsed == null) {
            return fallbackAnalysis(trimmed, defaultRegion)
        }

        val isValid = phoneUtil.isValidNumber(parsed)
        val isPossible = phoneUtil.isPossibleNumber(parsed)
        val e164 = if (isValid || isPossible) {
            phoneUtil.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164)
        } else {
            PhoneNormalizer.digitsOnly(trimmed)
        }
        val nationalFormatted = phoneUtil.format(parsed, PhoneNumberUtil.PhoneNumberFormat.NATIONAL)
        val nationalDigits = PhoneNormalizer.digitsOnly(nationalFormatted)

        val region = phoneUtil.getRegionCodeForNumber(parsed).orEmpty().ifBlank { defaultRegion }
        val libType = phoneUtil.getNumberType(parsed)
        val typeKind = mapNumberType(libType, trimmed)
        val carrier = resolveCarrier(parsed)
        val location = resolveLocation(parsed)

        return PhoneAnalysisResult(
            e164 = e164,
            nationalNumberDigits = nationalDigits,
            regionCode = region,
            countryCallingCode = parsed.countryCode,
            isValid = isValid,
            numberType = typeKind,
            numberTypeLabel = typeKind.displayLabel,
            carrierName = carrier,
            locationName = location
        )
    }

    fun getNationalPrefix(regionCode: String): String? {
        return phoneUtil.getNddPrefixForRegion(regionCode, true)
    }

    fun warmUp(defaultCountryCode: String = "", defaultRegionCode: String = "VN") {
        runCatching {
            analyze("0901234567", defaultCountryCode, defaultRegionCode)
        }
    }

    private fun resolveCarrier(number: Phonenumber.PhoneNumber): String? {
        val currentLocale = Locale.getDefault()
        return runCatching {
            val localized = carrierMapper.getNameForNumber(number, currentLocale)?.trim().orEmpty()
            val name = localized.ifBlank { carrierMapper.getNameForNumber(number, Locale.ENGLISH)?.trim().orEmpty() }
            name.ifBlank { null }
        }.getOrNull()
    }

    private fun resolveLocation(number: Phonenumber.PhoneNumber): String? {
        val currentLocale = Locale.getDefault()
        return runCatching {
            val localized = geocoder.getDescriptionForNumber(number, currentLocale)?.trim().orEmpty()
            val loc = localized.ifBlank { geocoder.getDescriptionForNumber(number, Locale.ENGLISH)?.trim().orEmpty() }
            loc.ifBlank { null }
        }.getOrNull()
    }

    private fun mapNumberType(type: PhoneNumberUtil.PhoneNumberType, raw: String): PhoneNumberTypeKind {
        val digits = PhoneNormalizer.digitsOnly(raw)
        if (digits.length in 3..5) return PhoneNumberTypeKind.SHORT_CODE
        return when (type) {
            PhoneNumberUtil.PhoneNumberType.MOBILE -> PhoneNumberTypeKind.MOBILE
            PhoneNumberUtil.PhoneNumberType.FIXED_LINE,
            PhoneNumberUtil.PhoneNumberType.FIXED_LINE_OR_MOBILE -> PhoneNumberTypeKind.FIXED_LINE
            PhoneNumberUtil.PhoneNumberType.VOIP -> PhoneNumberTypeKind.VOIP
            PhoneNumberUtil.PhoneNumberType.TOLL_FREE -> PhoneNumberTypeKind.TOLL_FREE
            PhoneNumberUtil.PhoneNumberType.PREMIUM_RATE,
            PhoneNumberUtil.PhoneNumberType.SHARED_COST,
            PhoneNumberUtil.PhoneNumberType.UAN -> PhoneNumberTypeKind.PREMIUM_RATE
            else -> PhoneNumberTypeKind.UNKNOWN
        }
    }

    private fun fallbackAnalysis(raw: String, defaultRegion: String): PhoneAnalysisResult {
        val digits = PhoneNormalizer.digitsOnly(raw)
        val typeKind = if (digits.length in 3..5) PhoneNumberTypeKind.SHORT_CODE else PhoneNumberTypeKind.UNKNOWN
        return PhoneAnalysisResult(
            e164 = PhoneNormalizer.normalizeFallback(raw, defaultRegion),
            nationalNumberDigits = digits,
            regionCode = defaultRegion,
            countryCallingCode = null,
            isValid = false,
            numberType = typeKind,
            numberTypeLabel = typeKind.displayLabel,
            carrierName = null,
            locationName = null
        )
    }
}
