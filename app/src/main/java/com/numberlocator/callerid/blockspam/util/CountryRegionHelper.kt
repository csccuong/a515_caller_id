package com.numberlocator.callerid.blockspam.util

import android.content.Context
import android.telephony.TelephonyManager
import com.google.i18n.phonenumbers.PhoneNumberUtil
import java.util.Locale

data class CountryOption(
    val regionCode: String,
    val callingCode: String,
    val displayName: String
) {
    fun formattedLabel(): String = "$displayName (+$callingCode) [$regionCode]"
}

object CountryRegionHelper {

    private val phoneUtil: PhoneNumberUtil by lazy { PhoneNumberUtil.getInstance() }

    /**
     * Auto-detects the user's current country ISO code using cellular network -> SIM -> system Locale.
     */
    fun detectDeviceRegion(context: Context): CountryOption {
        val supported = phoneUtil.supportedRegions
        val tm = context.getSystemService(TelephonyManager::class.java)

        val candidates = listOf(
            tm?.networkCountryIso?.trim()?.uppercase(Locale.US),
            tm?.simCountryIso?.trim()?.uppercase(Locale.US),
            Locale.getDefault().country.trim().uppercase(Locale.US)
        )

        val matchedRegion = candidates.firstOrNull { !it.isNullOrBlank() && it in supported } ?: "US"
        return optionForRegion(matchedRegion)
    }

    fun optionForRegion(regionCode: String): CountryOption {
        val upper = regionCode.trim().uppercase(Locale.US)
        val validRegion = if (upper in phoneUtil.supportedRegions) upper else "US"
        val callingCode = phoneUtil.getCountryCodeForRegion(validRegion).toString()
        val display = Locale("", validRegion).getDisplayCountry(Locale.getDefault())
            .ifBlank { validRegion }
        return CountryOption(
            regionCode = validRegion,
            callingCode = callingCode,
            displayName = display
        )
    }

    fun optionForCallingCode(countryCode: String): CountryOption {
        val codeInt = countryCode.toIntOrNull()
        val region = if (codeInt != null) {
            phoneUtil.getRegionCodeForCountryCode(codeInt)?.takeUnless { it == "ZZ" }
        } else null
        return optionForRegion(region ?: Locale.getDefault().country)
    }

    fun getAllCountries(): List<CountryOption> {
        val displayLocale = Locale.getDefault()
        return phoneUtil.supportedRegions
            .asSequence()
            .filter { it != "ZZ" && it != "001" }
            .map { region ->
                val code = phoneUtil.getCountryCodeForRegion(region).toString()
                val name = Locale("", region).getDisplayCountry(displayLocale).ifBlank { region }
                CountryOption(
                    regionCode = region,
                    callingCode = code,
                    displayName = name
                )
            }
            .sortedBy { it.displayName }
            .toList()
    }
}
