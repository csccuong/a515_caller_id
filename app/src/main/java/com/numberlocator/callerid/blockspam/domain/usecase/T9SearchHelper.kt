package com.numberlocator.callerid.blockspam.domain.usecase

import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.DeviceContact
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer
import java.text.Normalizer
import java.util.Locale

/**
 * Shared T9 conversion and live dialpad contact/recent search logic.
 */
object T9SearchHelper {

    fun nameToT9Digits(input: String): String {
        val normalized = Normalizer.normalize(input, Normalizer.Form.NFD)
            .replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
            .replace('đ', 'd')
            .replace('Đ', 'D')
            .uppercase(Locale.US)

        return buildString {
            for (ch in normalized) {
                when (ch) {
                    in 'A'..'C' -> append('2')
                    in 'D'..'F' -> append('3')
                    in 'G'..'I' -> append('4')
                    in 'J'..'L' -> append('5')
                    in 'M'..'O' -> append('6')
                    in 'P'..'S' -> append('7')
                    in 'T'..'V' -> append('8')
                    in 'W'..'Z' -> append('9')
                    in '0'..'9' -> append(ch)
                }
            }
        }
    }

    fun buildSearchableEntries(
        contacts: List<DeviceContact>,
        history: List<CallRecord>,
        defaultCountryCode: String,
        defaultRegionCode: String
    ): List<DeviceContact> {
        val seenNorm = contacts.mapTo(HashSet()) { it.normalizedNumber.ifBlank { it.phoneNumber } }
        val recentExtras = history
            .filter { it.rawNumber.isNotBlank() && !PhoneNormalizer.isPrivateOrHidden(it.rawNumber) }
            .mapNotNull { rec ->
                val norm = PhoneNormalizer.normalize(
                    rec.rawNumber,
                    defaultCountryCode,
                    defaultRegionCode
                ).ifBlank { rec.rawNumber }
                if (seenNorm.add(norm)) {
                    DeviceContact(
                        id = -rec.timestampMs,
                        name = rec.displayName.ifBlank { rec.rawNumber },
                        phoneNumber = rec.rawNumber,
                        normalizedNumber = norm
                    )
                } else {
                    null
                }
            }
        return contacts + recentExtras
    }

    fun filterMatches(
        entries: List<DeviceContact>,
        rawQuery: String,
        limit: Int = 5
    ): List<DeviceContact> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty() || entries.isEmpty()) return emptyList()

        val digitQuery = trimmed.filter { it.isDigit() }
        return entries.filter { contact ->
            contact.phoneNumber.contains(trimmed) ||
                contact.normalizedNumber.contains(trimmed) ||
                (digitQuery.length >= 2 && nameToT9Digits(contact.name).contains(digitQuery))
        }.take(limit)
    }
}
