package com.numberlocator.callerid.blockspam.data.sync

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.BlockedNumberContract
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import com.numberlocator.callerid.blockspam.data.repository.CallerDataRepository
import com.numberlocator.callerid.blockspam.data.repository.DeviceContactsDataSource
import com.numberlocator.callerid.blockspam.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Mirrors CallApp's ContentObserver architecture (CallLog, Contacts, SMS, System BlockedNumbers)
 * so changes made inside Android/Samsung's stock Phone, Contacts, or Messages apps sync automatically
 * in real time into Caller ID.
 */
class SystemSyncManager(
    private val context: Context,
    private val contactsDataSource: DeviceContactsDataSource,
    private val repository: CallerDataRepository
) {

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _contactsSyncTick = MutableStateFlow(0L)
    val contactsSyncTick: StateFlow<Long> = _contactsSyncTick.asStateFlow()

    private val _smsSyncTick = MutableStateFlow(0L)
    val smsSyncTick: StateFlow<Long> = _smsSyncTick.asStateFlow()

    private var callLogRegistered = false
    private var contactsRegistered = false
    private var smsRegistered = false
    private var blockedRegistered = false

    private val callLogSyncRunnable = Runnable {
        scope.launch {
            repository.syncDeviceCallLogs()
        }
    }

    private val contactsSyncRunnable = Runnable {
        contactsDataSource.invalidateCache()
        _contactsSyncTick.value = System.currentTimeMillis()
        scope.launch {
            repository.syncDeviceCallLogs()
        }
    }

    private val smsSyncRunnable = Runnable {
        _smsSyncTick.value = System.currentTimeMillis()
    }

    private val blockedSyncRunnable = Runnable {
        scope.launch {
            repository.syncBlockedNumbersFromSystem()
        }
    }

    private val callLogObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            handler.removeCallbacks(callLogSyncRunnable)
            handler.postDelayed(callLogSyncRunnable, DEBOUNCE_MS)
        }
    }

    private val contactsObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            handler.removeCallbacks(contactsSyncRunnable)
            handler.postDelayed(contactsSyncRunnable, DEBOUNCE_MS)
        }
    }

    private val smsObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            handler.removeCallbacks(smsSyncRunnable)
            handler.postDelayed(smsSyncRunnable, DEBOUNCE_MS)
        }
    }

    private val blockedObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            handler.removeCallbacks(blockedSyncRunnable)
            handler.postDelayed(blockedSyncRunnable, DEBOUNCE_MS)
        }
    }

    @Synchronized
    fun refreshRegistrations() {
        val resolver = context.contentResolver

        val canCallLog = contactsDataSource.hasCallLogPermission()
        if (canCallLog && !callLogRegistered) {
            runCatching {
                resolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, callLogObserver)
                callLogRegistered = true
            }
        } else if (!canCallLog && callLogRegistered) {
            runCatching { resolver.unregisterContentObserver(callLogObserver) }
            callLogRegistered = false
        }

        val canContacts = contactsDataSource.hasContactsPermission()
        if (canContacts && !contactsRegistered) {
            runCatching {
                resolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, contactsObserver)
                contactsRegistered = true
            }
        } else if (!canContacts && contactsRegistered) {
            runCatching { resolver.unregisterContentObserver(contactsObserver) }
            contactsRegistered = false
        }

        val canSms = PermissionHelper.hasSmsPermission(context)
        if (canSms && !smsRegistered) {
            runCatching {
                resolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, smsObserver)
                smsRegistered = true
            }
        } else if (!canSms && smsRegistered) {
            runCatching { resolver.unregisterContentObserver(smsObserver) }
            smsRegistered = false
        }

        val canBlocked = PermissionHelper.isDialerRoleHeld(context) || PermissionHelper.isSmsRoleHeld(context)
        if (canBlocked && !blockedRegistered) {
            runCatching {
                resolver.registerContentObserver(BlockedNumberContract.BlockedNumbers.CONTENT_URI, true, blockedObserver)
                blockedRegistered = true
            }
        } else if (!canBlocked && blockedRegistered) {
            runCatching { resolver.unregisterContentObserver(blockedObserver) }
            blockedRegistered = false
        }
    }

    fun triggerImmediateSystemSync() {
        refreshRegistrations()
        scope.launch {
            val s = repository.settings.value
            // Pre-warm offline directory, libphonenumber metadata, and in-memory Contacts index off UI thread
            contactsDataSource.loadAllContacts(s.defaultCountryCode, s.defaultRegionCode)
            repository.offlineDirectory
            repository.lookupCaller("0901234567")
            repository.syncDeviceCallLogs()
            repository.syncBlockedNumbersFromSystem()
        }
    }

    companion object {
        private const val DEBOUNCE_MS = 450L
    }
}
