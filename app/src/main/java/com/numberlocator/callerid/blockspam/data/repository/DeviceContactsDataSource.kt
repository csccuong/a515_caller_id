package com.numberlocator.callerid.blockspam.data.repository

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.BlockedNumberContract
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.CallRecordType
import com.numberlocator.callerid.blockspam.domain.model.ContactBirthday
import com.numberlocator.callerid.blockspam.domain.model.DeviceContact
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer
import com.numberlocator.callerid.blockspam.util.PermissionHelper
import java.util.Calendar

class DeviceContactsDataSource(private val context: Context) {

    @Volatile
    private var cachedContacts: List<DeviceContact>? = null

    @Volatile
    private var cachedLookupIndex: Map<String, DeviceContact>? = null

    @Volatile
    private var cachedContactsKey: Pair<String, String>? = null

    @Volatile
    private var cachedBirthdays: List<ContactBirthday>? = null

    fun invalidateCache() {
        cachedContacts = null
        cachedLookupIndex = null
        cachedContactsKey = null
        cachedBirthdays = null
    }

    fun hasContactsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasCallLogPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALL_LOG
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasWriteContactsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasWriteCallLogPermission(): Boolean = PermissionHelper.hasWriteCallLogPermission(context)

    fun canSyncSystemBlocklist(): Boolean {
        return (PermissionHelper.isDialerRoleHeld(context) || PermissionHelper.isSmsRoleHeld(context)) &&
            runCatching { BlockedNumberContract.canCurrentUserBlockNumbers(context) }.getOrDefault(false)
    }

    fun setContactStarred(rawNumber: String, starred: Boolean) {
        if (!hasContactsPermission() || !hasWriteContactsPermission() || PhoneNormalizer.isPrivateOrHidden(rawNumber)) {
            return
        }
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(rawNumber))
        runCatching {
            val contactIds = mutableListOf<Long>()
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.CONTACT_ID),
                null,
                null,
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val cid = cursor.getLong(0)
                    if (cid > 0) contactIds.add(cid)
                }
            }
            if (contactIds.isEmpty()) return@runCatching
            val values = ContentValues().apply {
                put(ContactsContract.Contacts.STARRED, if (starred) 1 else 0)
            }
            contactIds.distinct().forEach { cid ->
                context.contentResolver.update(
                    ContactsContract.Contacts.CONTENT_URI,
                    values,
                    "${ContactsContract.Contacts._ID} = ?",
                    arrayOf(cid.toString())
                )
            }
            invalidateCache()
        }
    }

    fun deleteDeviceCallLogs(records: List<CallRecord>) {
        if (!hasWriteCallLogPermission() || records.isEmpty()) return
        runCatching {
            val resolver = context.contentResolver
            for (rec in records) {
                if (rec.id.startsWith("sys_")) {
                    val sysId = rec.id.removePrefix("sys_")
                    if (sysId.all { it.isDigit() }) {
                        resolver.delete(
                            CallLog.Calls.CONTENT_URI,
                            "${CallLog.Calls._ID} = ?",
                            arrayOf(sysId)
                        )
                        continue
                    }
                }
                if (rec.timestampMs > 0L) {
                    resolver.delete(
                        CallLog.Calls.CONTENT_URI,
                        "${CallLog.Calls.DATE} BETWEEN ? AND ?",
                        arrayOf((rec.timestampMs - 3000L).toString(), (rec.timestampMs + 3000L).toString())
                    )
                }
            }
        }
    }

    fun clearDeviceCallLogs() {
        if (!hasWriteCallLogPermission()) return
        runCatching {
            context.contentResolver.delete(CallLog.Calls.CONTENT_URI, null, null)
        }
    }

    fun markMissedCallsSeen() {
        if (!hasWriteCallLogPermission()) return
        runCatching {
            val values = ContentValues().apply {
                put(CallLog.Calls.NEW, 0)
                put(CallLog.Calls.IS_READ, 1)
            }
            context.contentResolver.update(
                CallLog.Calls.CONTENT_URI,
                values,
                "${CallLog.Calls.TYPE} = ? AND ${CallLog.Calls.NEW} = 1",
                arrayOf(CallLog.Calls.MISSED_TYPE.toString())
            )
        }
    }

    fun loadSystemBlockedNumbers(): List<String> {
        if (!canSyncSystemBlocklist()) return emptyList()
        val result = mutableListOf<String>()
        runCatching {
            context.contentResolver.query(
                BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                arrayOf(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER),
                null,
                null,
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val num = cursor.getString(0).orEmpty().trim()
                    if (num.isNotEmpty()) result.add(num)
                }
            }
        }
        return result
    }

    fun blockNumberInSystem(rawNumber: String) {
        if (!canSyncSystemBlocklist() || PhoneNormalizer.isPrivateOrHidden(rawNumber)) return
        runCatching {
            if (!BlockedNumberContract.isBlocked(context, rawNumber)) {
                val values = ContentValues().apply {
                    put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, rawNumber.trim())
                }
                context.contentResolver.insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI, values)
            }
        }
    }

    fun unblockNumberInSystem(rawNumber: String) {
        if (!canSyncSystemBlocklist() || PhoneNormalizer.isPrivateOrHidden(rawNumber)) return
        runCatching {
            BlockedNumberContract.unblock(context, rawNumber.trim())
        }
    }

    fun findContactByNumber(
        rawNumber: String?,
        defaultCountryCode: String = "",
        defaultRegionCode: String = ""
    ): DeviceContact? {
        if (!hasContactsPermission() || PhoneNormalizer.isPrivateOrHidden(rawNumber)) {
            return null
        }

        val index = cachedLookupIndex
        val cacheKey = defaultCountryCode to defaultRegionCode
        if (index != null && cachedContactsKey == cacheKey) {
            val normalizedQuery = PhoneNormalizer.normalize(rawNumber!!, defaultCountryCode, defaultRegionCode)
            if (normalizedQuery.isNotBlank()) {
                index[normalizedQuery]?.let { return it }
            }
            val digits = PhoneNormalizer.digitsOnly(rawNumber)
            if (digits.isNotBlank()) {
                index[digits]?.let { return it }
            }
            return null
        }

        val uri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(rawNumber)
        )
        val projection = arrayOf(
            ContactsContract.PhoneLookup._ID,
            ContactsContract.PhoneLookup.DISPLAY_NAME,
            ContactsContract.PhoneLookup.NUMBER,
            ContactsContract.PhoneLookup.STARRED
        )
        return runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val id = cursor.getLong(0)
                val name = cursor.getString(1).orEmpty()
                val number = cursor.getString(2).orEmpty().ifBlank { rawNumber.orEmpty() }
                val starred = cursor.getInt(3) == 1
                DeviceContact(
                    id = id,
                    name = name.ifBlank { number },
                    phoneNumber = number,
                    normalizedNumber = PhoneNormalizer.normalize(number, defaultCountryCode, defaultRegionCode),
                    isFavorite = starred
                )
            }
        }.getOrNull()
    }

    fun loadAllContacts(
        defaultCountryCode: String = "",
        defaultRegionCode: String = "",
        forceRefresh: Boolean = false
    ): List<DeviceContact> {
        if (!hasContactsPermission()) return emptyList()
        val key = defaultCountryCode to defaultRegionCode
        val existing = cachedContacts
        if (!forceRefresh && existing != null && cachedContactsKey == key) {
            return existing
        }

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.STARRED
        )
        val results = mutableListOf<DeviceContact>()
        val seenKeys = HashSet<String>()
        val index = HashMap<String, DeviceContact>()

        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val name = cursor.getString(1).orEmpty()
                    val number = cursor.getString(2).orEmpty()
                    val starred = cursor.getInt(3) == 1
                    if (number.isBlank()) continue
                    val normalized = PhoneNormalizer.normalize(number, defaultCountryCode, defaultRegionCode)
                    val dedupKey = "$id:$normalized"
                    if (seenKeys.add(dedupKey)) {
                        val contact = DeviceContact(
                            id = id,
                            name = name.ifBlank { number },
                            phoneNumber = number,
                            normalizedNumber = normalized,
                            isFavorite = starred
                        )
                        results.add(contact)
                        if (normalized.isNotBlank()) index.putIfAbsent(normalized, contact)
                        val digits = PhoneNormalizer.digitsOnly(number)
                        if (digits.isNotBlank()) index.putIfAbsent(digits, contact)
                    }
                }
            }
        }
        cachedContacts = results
        cachedLookupIndex = index
        cachedContactsKey = key
        return results
    }

    fun loadUpcomingBirthdays(
        contacts: List<DeviceContact>,
        maxDaysAhead: Int = 60,
        limit: Int = 15
    ): List<ContactBirthday> {
        if (!hasContactsPermission()) return emptyList()
        cachedBirthdays?.let { return it }
        val phoneByContactId = contacts.associateBy { it.id }
        val projection = arrayOf(
            ContactsContract.Data.CONTACT_ID,
            ContactsContract.Data.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Event.START_DATE
        )
        val selection = "${ContactsContract.Data.MIMETYPE} = ? AND ${ContactsContract.CommonDataKinds.Event.TYPE} = ?"
        val selectionArgs = arrayOf(
            ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE,
            ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY.toString()
        )
        val results = mutableListOf<ContactBirthday>()
        val seenContactIds = HashSet<Long>()
        val today = Calendar.getInstance()

        runCatching {
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val contactId = cursor.getLong(0)
                    if (!seenContactIds.add(contactId)) continue
                    val name = cursor.getString(1).orEmpty()
                    val rawDate = cursor.getString(2).orEmpty()
                    val monthDay = parseBirthdayMonthDay(rawDate) ?: continue
                    val daysUntil = computeDaysUntilBirthday(monthDay.first, monthDay.second, today)
                    if (daysUntil !in 0..maxDaysAhead) continue
                    val matchedContact = phoneByContactId[contactId]
                    val resolvedName = name.ifBlank { matchedContact?.name.orEmpty() }
                    if (resolvedName.isBlank()) continue
                    results.add(
                        ContactBirthday(
                            contactId = contactId,
                            name = resolvedName,
                            phoneNumber = matchedContact?.phoneNumber.orEmpty(),
                            month = monthDay.first,
                            dayOfMonth = monthDay.second,
                            daysUntil = daysUntil
                        )
                    )
                }
            }
        }
        val sorted = results.sortedBy { it.daysUntil }.take(limit)
        cachedBirthdays = sorted
        return sorted
    }

    companion object {
        internal fun parseBirthdayMonthDay(raw: String): Pair<Int, Int>? {
            val cleaned = raw.trim()
            if (cleaned.isEmpty()) return null
            // Formats encountered in ContactsContract: "--MM-DD", "YYYY-MM-DD", "YYYYMMDD", "MM-DD", "DD/MM/YYYY"
            val noYear = cleaned.removePrefix("--")
            val dashParts = noYear.split('-', '/', '.')
            return when {
                dashParts.size == 2 -> {
                    val m = dashParts[0].toIntOrNull()
                    val d = dashParts[1].toIntOrNull()
                    if (m != null && d != null && m in 1..12 && d in 1..31) m to d else null
                }
                dashParts.size >= 3 -> {
                    if (dashParts[0].length == 4) {
                        val m = dashParts[1].toIntOrNull()
                        val d = dashParts[2].toIntOrNull()
                        if (m != null && d != null && m in 1..12 && d in 1..31) m to d else null
                    } else {
                        val d = dashParts[0].toIntOrNull()
                        val m = dashParts[1].toIntOrNull()
                        if (m != null && d != null && m in 1..12 && d in 1..31) m to d else null
                    }
                }
                cleaned.length == 8 && cleaned.all { it.isDigit() } -> {
                    val m = cleaned.substring(4, 6).toIntOrNull()
                    val d = cleaned.substring(6, 8).toIntOrNull()
                    if (m != null && d != null && m in 1..12 && d in 1..31) m to d else null
                }
                else -> null
            }
        }

        internal fun computeDaysUntilBirthday(month: Int, dayOfMonth: Int, fromCalendar: Calendar): Int {
            val base = (fromCalendar.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val target = (base.clone() as Calendar).apply {
                set(Calendar.MONTH, month - 1)
                set(Calendar.DAY_OF_MONTH, dayOfMonth.coerceAtMost(getActualMaximum(Calendar.DAY_OF_MONTH)))
            }
            if (target.before(base)) {
                target.add(Calendar.YEAR, 1)
            }
            val diffMs = target.timeInMillis - base.timeInMillis
            return (diffMs / (24L * 60L * 60L * 1000L)).toInt()
        }
    }

    fun loadRecentDeviceCallLogs(limit: Int = 40): List<CallRecord> {
        if (!hasCallLogPermission()) return emptyList()
        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION
        )
        val results = mutableListOf<CallRecord>()
        runCatching {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                while (cursor.moveToNext() && results.size < limit) {
                    val id = cursor.getLong(0).toString()
                    val number = cursor.getString(1).orEmpty()
                    val cachedName = cursor.getString(2).orEmpty()
                    val rawType = cursor.getInt(3)
                    val timestamp = cursor.getLong(4)
                    val duration = cursor.getInt(5)

                    val mappedType = when (rawType) {
                        CallLog.Calls.OUTGOING_TYPE -> CallRecordType.OUTGOING
                        CallLog.Calls.MISSED_TYPE -> CallRecordType.MISSED
                        CallLog.Calls.REJECTED_TYPE -> CallRecordType.REJECTED
                        CallLog.Calls.BLOCKED_TYPE -> CallRecordType.BLOCKED
                        else -> CallRecordType.INCOMING
                    }

                    results.add(
                        CallRecord(
                            id = "sys_$id",
                            rawNumber = number,
                            displayName = cachedName.ifBlank { PhoneNormalizer.formatForDisplay(number) },
                            callType = mappedType,
                            timestampMs = timestamp,
                            durationSeconds = duration
                        )
                    )
                }
            }
        }
        return results
    }
}
