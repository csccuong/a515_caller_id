package com.numberlocator.callerid.blockspam.data.repository

import android.content.Context
import com.numberlocator.callerid.blockspam.data.backup.BackupCodec
import com.numberlocator.callerid.blockspam.data.backup.CallNoteBackup
import com.numberlocator.callerid.blockspam.data.backup.CallerBackupPayload
import com.numberlocator.callerid.blockspam.data.spam.LocalAssetSpamFeedProvider
import com.numberlocator.callerid.blockspam.data.spam.SpamFeedProvider
import com.numberlocator.callerid.blockspam.domain.lookup.CallerLookupEngine
import com.numberlocator.callerid.blockspam.domain.model.BackupImportSummary
import com.numberlocator.callerid.blockspam.domain.model.BlockRuleType
import com.numberlocator.callerid.blockspam.domain.model.BlockedNumber
import com.numberlocator.callerid.blockspam.domain.model.BlockedRule
import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.CallRecordType
import com.numberlocator.callerid.blockspam.domain.model.CallerIdentity
import com.numberlocator.callerid.blockspam.domain.model.CallerSettings
import com.numberlocator.callerid.blockspam.domain.model.CallerVerificationStatus
import com.numberlocator.callerid.blockspam.domain.model.OfflineDirectoryEntry
import com.numberlocator.callerid.blockspam.domain.model.SpamEntry
import com.numberlocator.callerid.blockspam.domain.model.SpeedDialEntry
import com.numberlocator.callerid.blockspam.domain.model.ThemeMode
import com.numberlocator.callerid.blockspam.domain.phone.PhoneMetadataAnalyzer
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer
import com.numberlocator.callerid.blockspam.domain.screening.CallScreeningEvaluator
import com.numberlocator.callerid.blockspam.domain.screening.CommunitySpamIndex
import com.numberlocator.callerid.blockspam.domain.screening.CommunitySpamStats
import com.numberlocator.callerid.blockspam.domain.screening.ScreeningDecision
import com.numberlocator.callerid.blockspam.domain.usecase.CallHistoryHelper
import com.numberlocator.callerid.blockspam.util.CountryRegionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

interface CallerDataRepository {
    val settings: StateFlow<CallerSettings>
    val blockedNumbers: StateFlow<List<BlockedNumber>>
    val blockedRules: StateFlow<List<BlockedRule>>
    val spamEntries: StateFlow<List<SpamEntry>>
    val callHistory: StateFlow<List<CallRecord>>
    val favoriteNumbers: StateFlow<Set<String>>
    val speedDialMap: StateFlow<Map<Int, SpeedDialEntry>>
    val incognitoNumbers: StateFlow<Set<String>>
    val safeNumbers: StateFlow<Set<String>>
    val communitySpamStats: StateFlow<CommunitySpamStats>
    val offlineDirectory: List<OfflineDirectoryEntry>

    fun updateSettings(transform: (CallerSettings) -> CallerSettings)
    fun blockNumber(rawNumber: String, displayName: String = "")
    fun editBlockedNumber(id: String, newDisplayName: String)
    fun unblockNumber(rawNumber: String)
    fun addBlockedRule(pattern: String, ruleType: BlockRuleType, label: String = "")
    fun editBlockedRule(ruleId: String, pattern: String, ruleType: BlockRuleType, label: String)
    fun removeBlockedRule(ruleId: String)
    fun reportSpam(rawNumber: String, label: String, category: String)
    fun clearUserSpamReport(rawNumber: String)
    fun recordCallEvent(record: CallRecord)
    fun deleteCallRecord(recordId: String)
    fun deleteCallRecords(recordIds: Collection<String>)
    fun clearCallHistory(includeSystemLogs: Boolean = false)
    fun syncDeviceCallLogs(): Int
    fun syncBlockedNumbersFromSystem(): Int
    fun updateCallNote(recordId: String, note: String, reminderAtMs: Long? = null)
    fun saveOrAddCallerNote(rawNumber: String, note: String)
    fun getCallerNote(rawNumber: String): String
    fun toggleFavorite(rawNumber: String): Boolean
    fun isFavorite(rawNumber: String?): Boolean
    fun assignSpeedDial(digit: Int, rawNumber: String, displayName: String)
    fun removeSpeedDial(digit: Int)
    fun getSpeedDial(digit: Int): SpeedDialEntry?
    fun toggleIncognito(rawNumber: String): Boolean
    fun isIncognito(rawNumber: String?): Boolean
    fun reloadCommunityFeed(provider: SpamFeedProvider? = null)
    fun exportBackupJson(): String
    fun importBackupJson(json: String): Result<BackupImportSummary>
    fun lookupCaller(
        rawNumber: String?,
        cnapDisplayName: String? = null,
        verificationStatus: CallerVerificationStatus = CallerVerificationStatus.UNKNOWN
    ): CallerIdentity
    fun evaluateIncomingCall(
        rawNumber: String?,
        cnapDisplayName: String? = null,
        verificationStatus: CallerVerificationStatus = CallerVerificationStatus.UNKNOWN
    ): ScreeningDecision
}

class SharedPrefsCallerDataRepository(
    private val context: Context,
    private val contactsDataSource: DeviceContactsDataSource,
    private val metadataAnalyzer: PhoneMetadataAnalyzer = PhoneMetadataAnalyzer(),
    private val lookupEngine: CallerLookupEngine = CallerLookupEngine(metadataAnalyzer),
    private val screeningEvaluator: CallScreeningEvaluator = CallScreeningEvaluator(metadataAnalyzer, lookupEngine),
    private var spamFeedProvider: SpamFeedProvider = LocalAssetSpamFeedProvider(context)
) : CallerDataRepository {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val communityLoadLock = Any()

    @Volatile
    private var communitySpamIndex: CommunitySpamIndex = CommunitySpamIndex.EMPTY

    @Volatile
    private var communityLoaded: Boolean = false

    override val offlineDirectory: List<OfflineDirectoryEntry> by lazy { loadOfflineDirectory() }

    private val _settings = MutableStateFlow(loadSettings())
    override val settings: StateFlow<CallerSettings> = _settings.asStateFlow()

    private val _blockedNumbers = MutableStateFlow(loadBlockedNumbers())
    override val blockedNumbers: StateFlow<List<BlockedNumber>> = _blockedNumbers.asStateFlow()

    private val _blockedRules = MutableStateFlow(loadBlockedRules())
    override val blockedRules: StateFlow<List<BlockedRule>> = _blockedRules.asStateFlow()

    private val _spamEntries = MutableStateFlow(loadSpamEntries())
    override val spamEntries: StateFlow<List<SpamEntry>> = _spamEntries.asStateFlow()

    private val _callHistory = MutableStateFlow(loadCallHistory())
    override val callHistory: StateFlow<List<CallRecord>> = _callHistory.asStateFlow()

    private val _favoriteNumbers = MutableStateFlow(loadStringSet(KEY_FAVORITES))
    override val favoriteNumbers: StateFlow<Set<String>> = _favoriteNumbers.asStateFlow()

    private val _speedDialMap = MutableStateFlow(loadSpeedDialMap())
    override val speedDialMap: StateFlow<Map<Int, SpeedDialEntry>> = _speedDialMap.asStateFlow()

    private val _incognitoNumbers = MutableStateFlow(loadStringSet(KEY_INCOGNITO))
    override val incognitoNumbers: StateFlow<Set<String>> = _incognitoNumbers.asStateFlow()

    private val _safeNumbers = MutableStateFlow(loadStringSet(KEY_SAFE_NUMBERS))
    override val safeNumbers: StateFlow<Set<String>> = _safeNumbers.asStateFlow()

    private val _communitySpamStats = MutableStateFlow(CommunitySpamStats(sourceLabel = "Đang tải dữ liệu..."))
    override val communitySpamStats: StateFlow<CommunitySpamStats> = _communitySpamStats.asStateFlow()

    init {
        repoScope.launch {
            ensureCommunityIndexLoaded()
        }
    }

    override fun reloadCommunityFeed(provider: SpamFeedProvider?) {
        if (provider != null) {
            spamFeedProvider = provider
        }
        repoScope.launch {
            synchronized(communityLoadLock) {
                val loaded = spamFeedProvider.loadSnapshot()
                communitySpamIndex = loaded
                communityLoaded = true
                _communitySpamStats.value = loaded.stats
            }
        }
    }

    private fun ensureCommunityIndexLoaded(): CommunitySpamIndex {
        if (communityLoaded) return communitySpamIndex
        synchronized(communityLoadLock) {
            if (!communityLoaded) {
                val loaded = spamFeedProvider.loadSnapshot()
                communitySpamIndex = loaded
                communityLoaded = true
                _communitySpamStats.value = loaded.stats
            }
            return communitySpamIndex
        }
    }

    override fun updateSettings(transform: (CallerSettings) -> CallerSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        saveSettings(updated)
    }

    override fun blockNumber(rawNumber: String, displayName: String) {
        if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) return
        val currentSettings = _settings.value
        val normalized = PhoneNormalizer.normalize(
            rawNumber,
            currentSettings.defaultCountryCode,
            currentSettings.defaultRegionCode
        )
        val current = _blockedNumbers.value
        if (current.any {
                PhoneNormalizer.isSameNumber(
                    it.rawNumber,
                    rawNumber,
                    currentSettings.defaultCountryCode,
                    currentSettings.defaultRegionCode
                )
            }
        ) {
            return
        }
        val resolvedName = displayName.ifBlank { lookupCaller(rawNumber).displayName }
        val entry = BlockedNumber(
            id = UUID.randomUUID().toString(),
            displayName = resolvedName,
            rawNumber = rawNumber.trim(),
            normalizedNumber = normalized,
            createdAtMs = System.currentTimeMillis()
        )
        val updated = listOf(entry) + current
        _blockedNumbers.value = updated
        saveBlockedNumbers(updated)
        contactsDataSource.blockNumberInSystem(rawNumber)
    }

    override fun editBlockedNumber(id: String, newDisplayName: String) {
        val trimmed = newDisplayName.trim()
        val updated = _blockedNumbers.value.map {
            if (it.id == id) it.copy(displayName = trimmed.ifBlank { it.rawNumber }) else it
        }
        _blockedNumbers.value = updated
        saveBlockedNumbers(updated)
    }

    override fun unblockNumber(rawNumber: String) {
        val currentSettings = _settings.value
        val updated = _blockedNumbers.value.filterNot {
            PhoneNormalizer.isSameNumber(
                it.rawNumber,
                rawNumber,
                currentSettings.defaultCountryCode,
                currentSettings.defaultRegionCode
            )
        }
        _blockedNumbers.value = updated
        saveBlockedNumbers(updated)
        contactsDataSource.unblockNumberInSystem(rawNumber)
    }

    override fun addBlockedRule(pattern: String, ruleType: BlockRuleType, label: String) {
        val cleaned = pattern.trim()
        if (cleaned.isEmpty()) return
        val rule = BlockedRule(
            id = UUID.randomUUID().toString(),
            pattern = cleaned,
            ruleType = ruleType,
            label = label.ifBlank { "${ruleType.label}: $cleaned" },
            createdAtMs = System.currentTimeMillis()
        )
        val updated = listOf(rule) + _blockedRules.value
        _blockedRules.value = updated
        saveBlockedRules(updated)
    }

    override fun editBlockedRule(ruleId: String, pattern: String, ruleType: BlockRuleType, label: String) {
        val cleaned = pattern.trim()
        if (cleaned.isEmpty()) return
        val updated = _blockedRules.value.map {
            if (it.id == ruleId) {
                it.copy(
                    pattern = cleaned,
                    ruleType = ruleType,
                    label = label.trim().ifBlank { "${ruleType.label}: $cleaned" }
                )
            } else {
                it
            }
        }
        _blockedRules.value = updated
        saveBlockedRules(updated)
    }

    override fun removeBlockedRule(ruleId: String) {
        val updated = _blockedRules.value.filterNot { it.id == ruleId }
        _blockedRules.value = updated
        saveBlockedRules(updated)
    }

    override fun reportSpam(rawNumber: String, label: String, category: String) {
        if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) return
        val currentSettings = _settings.value
        val normalized = PhoneNormalizer.normalize(
            rawNumber,
            currentSettings.defaultCountryCode,
            currentSettings.defaultRegionCode
        )
        val current = _spamEntries.value.toMutableList()
        val existingIdx = current.indexOfFirst {
            PhoneNormalizer.isSameNumber(
                it.rawNumber,
                rawNumber,
                currentSettings.defaultCountryCode,
                currentSettings.defaultRegionCode
            )
        }
        if (existingIdx >= 0) {
            val existing = current[existingIdx]
            current[existingIdx] = existing.copy(
                label = label.ifBlank { existing.label },
                category = category.ifBlank { existing.category },
                spamScore = maxOf(existing.spamScore, 85),
                reportCount = existing.reportCount + 1,
                userReported = true
            )
        } else {
            current.add(
                0,
                SpamEntry(
                    normalizedNumber = normalized,
                    rawNumber = rawNumber.trim(),
                    label = label.ifBlank { "Số bị báo cáo Spam" },
                    category = category.ifBlank { "Làm phiền / Spam" },
                    spamScore = 85,
                    reportCount = 1,
                    userReported = true
                )
            )
        }
        _spamEntries.value = current
        saveSpamEntries(current)

        val currentSafe = _safeNumbers.value.toMutableSet()
        if (containsSameNumber(currentSafe, rawNumber)) {
            removeSameNumber(currentSafe, rawNumber)
            _safeNumbers.value = currentSafe
            saveStringSet(KEY_SAFE_NUMBERS, currentSafe)
        }
    }

    override fun clearUserSpamReport(rawNumber: String) {
        val currentSettings = _settings.value
        val updated = _spamEntries.value.filterNot {
            PhoneNormalizer.isSameNumber(
                it.rawNumber,
                rawNumber,
                currentSettings.defaultCountryCode,
                currentSettings.defaultRegionCode
            ) && it.userReported
        }
        _spamEntries.value = updated
        saveSpamEntries(updated)

        val key = normalizeStorageKey(rawNumber)
        if (key.isNotEmpty()) {
            val currentSafe = _safeNumbers.value.toMutableSet()
            if (!containsSameNumber(currentSafe, rawNumber)) {
                currentSafe.add(key)
                _safeNumbers.value = currentSafe
                saveStringSet(KEY_SAFE_NUMBERS, currentSafe)
            }
        }
    }

    override fun recordCallEvent(record: CallRecord) {
        if (record.callType != CallRecordType.BLOCKED && isIncognito(record.rawNumber)) {
            return
        }
        val updated = (listOf(record) + _callHistory.value).take(MAX_CALL_HISTORY)
        _callHistory.value = updated
        saveCallHistory(updated)
    }

    override fun deleteCallRecord(recordId: String) {
        deleteCallRecords(listOf(recordId))
    }

    override fun deleteCallRecords(recordIds: Collection<String>) {
        if (recordIds.isEmpty()) return
        val idSet = recordIds.toHashSet()
        val toDelete = _callHistory.value.filter { it.id in idSet }
        val updated = _callHistory.value.filterNot { it.id in idSet }
        _callHistory.value = updated
        saveCallHistory(updated)
        contactsDataSource.deleteDeviceCallLogs(toDelete)
    }

    override fun clearCallHistory(includeSystemLogs: Boolean) {
        _callHistory.value = emptyList()
        saveCallHistory(emptyList())
        if (includeSystemLogs) {
            contactsDataSource.clearDeviceCallLogs()
        }
    }

    override fun syncDeviceCallLogs(): Int {
        if (!contactsDataSource.hasCallLogPermission()) return 0
        val fetchLimit = 100
        val deviceLogs = contactsDataSource.loadRecentDeviceCallLogs(limit = fetchLimit)

        val current = _callHistory.value
        val s = _settings.value
        val nonIncognitoLogs = deviceLogs.filterNot { isIncognito(it.rawNumber) }
        val (reconciled, changed) = CallHistoryHelper.reconcileWithDeviceLogs(
            existing = current,
            deviceLogs = nonIncognitoLogs,
            fetchedLimit = fetchLimit,
            defaultCountryCode = s.defaultCountryCode,
            defaultRegionCode = s.defaultRegionCode,
            maxHistory = MAX_CALL_HISTORY
        )
        if (!changed) return 0

        _callHistory.value = reconciled
        saveCallHistory(reconciled)
        return (reconciled.size - current.size).coerceAtLeast(0)
    }

    override fun syncBlockedNumbersFromSystem(): Int {
        val sysNumbers = contactsDataSource.loadSystemBlockedNumbers()
        if (sysNumbers.isEmpty()) return 0
        val s = _settings.value
        val existing = _blockedNumbers.value.toMutableList()
        var added = 0
        for (raw in sysNumbers) {
            val exists = existing.any {
                PhoneNormalizer.isSameNumber(it.rawNumber, raw, s.defaultCountryCode, s.defaultRegionCode)
            }
            if (!exists) {
                val normalized = PhoneNormalizer.normalize(raw, s.defaultCountryCode, s.defaultRegionCode)
                existing.add(
                    0,
                    BlockedNumber(
                        id = UUID.randomUUID().toString(),
                        displayName = raw,
                        rawNumber = raw,
                        normalizedNumber = normalized,
                        createdAtMs = System.currentTimeMillis()
                    )
                )
                added++
            }
        }
        if (added > 0) {
            _blockedNumbers.value = existing
            saveBlockedNumbers(existing)
        }
        return added
    }

    override fun updateCallNote(recordId: String, note: String, reminderAtMs: Long?) {
        val updated = _callHistory.value.map {
            if (it.id == recordId) it.copy(note = note, reminderAtMs = reminderAtMs) else it
        }
        _callHistory.value = updated
        saveCallHistory(updated)
    }

    override fun getCallerNote(rawNumber: String): String {
        val s = _settings.value
        return _callHistory.value.firstOrNull { r ->
            r.note.isNotBlank() && PhoneNormalizer.isSameNumber(
                r.rawNumber,
                rawNumber,
                s.defaultCountryCode,
                s.defaultRegionCode
            )
        }?.note.orEmpty()
    }

    override fun saveOrAddCallerNote(rawNumber: String, note: String) {
        val trimmed = note.trim()
        val s = _settings.value
        val existing = _callHistory.value.firstOrNull { r ->
            PhoneNormalizer.isSameNumber(r.rawNumber, rawNumber, s.defaultCountryCode, s.defaultRegionCode)
        }
        if (existing != null) {
            updateCallNote(existing.id, trimmed, existing.reminderAtMs)
            return
        }
        if (trimmed.isEmpty()) return
        val identity = lookupCaller(rawNumber)
        recordCallEvent(
            CallRecord(
                id = UUID.randomUUID().toString(),
                rawNumber = rawNumber.trim(),
                displayName = identity.displayName,
                callType = CallRecordType.INCOMING,
                timestampMs = System.currentTimeMillis(),
                durationSeconds = 0,
                isSpam = identity.isSpam,
                note = trimmed
            )
        )
    }

    override fun toggleFavorite(rawNumber: String): Boolean {
        if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) return false
        val key = normalizeStorageKey(rawNumber)
        if (key.isEmpty()) return false
        val current = _favoriteNumbers.value.toMutableSet()
        val nowFav = if (key in current || containsSameNumber(current, rawNumber)) {
            removeSameNumber(current, rawNumber)
            false
        } else {
            current.add(key)
            true
        }
        _favoriteNumbers.value = current
        saveStringSet(KEY_FAVORITES, current)
        contactsDataSource.setContactStarred(rawNumber, nowFav)
        return nowFav
    }

    override fun isFavorite(rawNumber: String?): Boolean {
        if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) return false
        if (containsSameNumber(_favoriteNumbers.value, rawNumber.orEmpty())) return true
        val s = _settings.value
        return contactsDataSource.findContactByNumber(rawNumber, s.defaultCountryCode, s.defaultRegionCode)?.isFavorite == true
    }

    override fun assignSpeedDial(digit: Int, rawNumber: String, displayName: String) {
        if (digit !in 2..9 || PhoneNormalizer.isPrivateOrHidden(rawNumber)) return
        val cleaned = rawNumber.trim()
        val resolvedName = displayName.trim().ifBlank { cleaned }
        val updated = _speedDialMap.value.toMutableMap()
        updated[digit] = SpeedDialEntry(digit = digit, rawNumber = cleaned, displayName = resolvedName)
        _speedDialMap.value = updated
        saveSpeedDialMap(updated)
    }

    override fun removeSpeedDial(digit: Int) {
        val updated = _speedDialMap.value.toMutableMap()
        if (updated.remove(digit) != null) {
            _speedDialMap.value = updated
            saveSpeedDialMap(updated)
        }
    }

    override fun getSpeedDial(digit: Int): SpeedDialEntry? = _speedDialMap.value[digit]

    override fun toggleIncognito(rawNumber: String): Boolean {
        if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) return false
        val key = normalizeStorageKey(rawNumber)
        if (key.isEmpty()) return false
        val current = _incognitoNumbers.value.toMutableSet()
        val enabled = if (key in current || containsSameNumber(current, rawNumber)) {
            removeSameNumber(current, rawNumber)
            false
        } else {
            current.add(key)
            true
        }
        _incognitoNumbers.value = current
        saveStringSet(KEY_INCOGNITO, current)
        return enabled
    }

    override fun isIncognito(rawNumber: String?): Boolean {
        if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) return false
        return containsSameNumber(_incognitoNumbers.value, rawNumber.orEmpty())
    }

    override fun exportBackupJson(): String {
        val notes = _callHistory.value
            .filter { it.note.isNotBlank() || it.reminderAtMs != null }
            .map {
                CallNoteBackup(
                    recordId = it.id,
                    rawNumber = it.rawNumber,
                    note = it.note,
                    reminderAtMs = it.reminderAtMs
                )
            }
        val payload = CallerBackupPayload(
            schemaVersion = 1,
            exportedAtMs = System.currentTimeMillis(),
            settings = _settings.value,
            blockedNumbers = _blockedNumbers.value,
            blockedRules = _blockedRules.value,
            userSpamEntries = _spamEntries.value.filter { it.userReported },
            favoriteNumbers = _favoriteNumbers.value.toList(),
            speedDialEntries = _speedDialMap.value.values.sortedBy { it.digit },
            incognitoNumbers = _incognitoNumbers.value.toList(),
            callNotes = notes
        )
        return BackupCodec.encode(payload)
    }

    override fun importBackupJson(json: String): Result<BackupImportSummary> {
        val decoded = BackupCodec.decode(json)
        val payload = decoded.getOrElse { return Result.failure(it) }

        val currentSettings = _settings.value
        val restoredSettings = payload.settings.copy(
            onboardingCompleted = currentSettings.onboardingCompleted || payload.settings.onboardingCompleted,
            consentAccepted = currentSettings.consentAccepted || payload.settings.consentAccepted
        )
        _settings.value = restoredSettings
        saveSettings(restoredSettings)

        val mergedBlocked = (_blockedNumbers.value + payload.blockedNumbers)
            .distinctBy { normalizeStorageKey(it.rawNumber).ifBlank { it.id } }
        _blockedNumbers.value = mergedBlocked
        saveBlockedNumbers(mergedBlocked)

        val mergedRules = (_blockedRules.value + payload.blockedRules)
            .distinctBy { "${it.ruleType.name}:${it.pattern}" }
        _blockedRules.value = mergedRules
        saveBlockedRules(mergedRules)

        val existingSpam = _spamEntries.value.associateBy {
            normalizeStorageKey(it.rawNumber).ifBlank { it.rawNumber }
        }.toMutableMap()
        payload.userSpamEntries.forEach { entry ->
            val key = normalizeStorageKey(entry.rawNumber).ifBlank { entry.rawNumber }
            existingSpam[key] = entry.copy(userReported = true)
        }
        val mergedSpam = existingSpam.values.toList()
        _spamEntries.value = mergedSpam
        saveSpamEntries(mergedSpam)

        val mergedFavs = (_favoriteNumbers.value + payload.favoriteNumbers).filter { it.isNotBlank() }.toSet()
        _favoriteNumbers.value = mergedFavs
        saveStringSet(KEY_FAVORITES, mergedFavs)

        val mergedSpeedDial = _speedDialMap.value.toMutableMap()
        payload.speedDialEntries.forEach { entry ->
            if (entry.digit in 2..9) mergedSpeedDial[entry.digit] = entry
        }
        _speedDialMap.value = mergedSpeedDial
        saveSpeedDialMap(mergedSpeedDial)

        val mergedIncognito = (_incognitoNumbers.value + payload.incognitoNumbers).filter { it.isNotBlank() }.toSet()
        _incognitoNumbers.value = mergedIncognito
        saveStringSet(KEY_INCOGNITO, mergedIncognito)

        if (payload.callNotes.isNotEmpty()) {
            val notesById = payload.callNotes.associateBy { it.recordId }
            val updatedHistory = _callHistory.value.map { record ->
                val matched = notesById[record.id]
                if (matched != null) {
                    record.copy(note = matched.note, reminderAtMs = matched.reminderAtMs)
                } else {
                    record
                }
            }
            _callHistory.value = updatedHistory
            saveCallHistory(updatedHistory)
        }

        return Result.success(
            BackupImportSummary(
                blockedNumbersImported = payload.blockedNumbers.size,
                blockedRulesImported = payload.blockedRules.size,
                spamEntriesImported = payload.userSpamEntries.size,
                favoritesImported = payload.favoriteNumbers.size,
                speedDialsImported = payload.speedDialEntries.size
            )
        )
    }

    private fun normalizeStorageKey(rawNumber: String): String {
        val s = _settings.value
        val norm = PhoneNormalizer.normalize(rawNumber, s.defaultCountryCode, s.defaultRegionCode)
        return norm.ifBlank { rawNumber.trim() }
    }

    private fun containsSameNumber(set: Set<String>, rawNumber: String): Boolean {
        val s = _settings.value
        return set.any {
            PhoneNormalizer.isSameNumber(it, rawNumber, s.defaultCountryCode, s.defaultRegionCode)
        }
    }

    private fun removeSameNumber(set: MutableSet<String>, rawNumber: String) {
        val s = _settings.value
        val toRemove = set.filter {
            PhoneNormalizer.isSameNumber(it, rawNumber, s.defaultCountryCode, s.defaultRegionCode)
        }
        set.removeAll(toRemove.toSet())
    }

    override fun lookupCaller(
        rawNumber: String?,
        cnapDisplayName: String?,
        verificationStatus: CallerVerificationStatus
    ): CallerIdentity {
        val currentSettings = _settings.value
        val contact = contactsDataSource.findContactByNumber(
            rawNumber,
            currentSettings.defaultCountryCode,
            currentSettings.defaultRegionCode
        )
        return lookupEngine.resolve(
            rawNumber = rawNumber,
            defaultCountryCode = currentSettings.defaultCountryCode,
            defaultRegionCode = currentSettings.defaultRegionCode,
            deviceContact = contact,
            blockedNumbers = _blockedNumbers.value,
            spamEntries = _spamEntries.value,
            offlineDirectory = offlineDirectory,
            recentHistory = _callHistory.value,
            cnapDisplayName = cnapDisplayName,
            verificationStatus = verificationStatus,
            heuristicSpamEnabled = currentSettings.heuristicSpamDetection,
            communitySpamIndex = ensureCommunityIndexLoaded(),
            safeNumbers = _safeNumbers.value
        )
    }

    override fun evaluateIncomingCall(
        rawNumber: String?,
        cnapDisplayName: String?,
        verificationStatus: CallerVerificationStatus
    ): ScreeningDecision {
        val currentSettings = _settings.value
        val contact = contactsDataSource.findContactByNumber(
            rawNumber,
            currentSettings.defaultCountryCode,
            currentSettings.defaultRegionCode
        )
        return screeningEvaluator.evaluate(
            rawNumber = rawNumber,
            settings = currentSettings,
            deviceContact = contact,
            blockedNumbers = _blockedNumbers.value,
            blockedRules = _blockedRules.value,
            spamEntries = _spamEntries.value,
            offlineDirectory = offlineDirectory,
            recentHistory = _callHistory.value,
            cnapDisplayName = cnapDisplayName,
            verificationStatus = verificationStatus,
            communitySpamIndex = ensureCommunityIndexLoaded(),
            safeNumbers = _safeNumbers.value
        )
    }

    private fun loadOfflineDirectory(): List<OfflineDirectoryEntry> {
        return runCatching {
            val raw = context.assets.open("offline_directory.json").bufferedReader().use { it.readText() }
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        OfflineDirectoryEntry(
                            number = obj.getString("number"),
                            name = obj.getString("name"),
                            category = obj.optString("category", "Tổng đài"),
                            region = obj.optString("region", "GLOBAL"),
                            isSpam = obj.optBoolean("isSpam", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun defaultDetectedSettings(): CallerSettings {
        val detected = CountryRegionHelper.detectDeviceRegion(context)
        return CallerSettings(
            defaultCountryCode = detected.callingCode,
            defaultRegionCode = detected.regionCode
        )
    }

    private fun loadSettings(): CallerSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return defaultDetectedSettings()
        return runCatching {
            val obj = JSONObject(raw)
            val savedCountryCode = obj.optString("defaultCountryCode", "").trim()
            val savedRegionCode = obj.optString("defaultRegionCode", "").trim().uppercase(Locale.US)
            val resolvedCountry = when {
                savedRegionCode.isNotEmpty() -> CountryRegionHelper.optionForRegion(savedRegionCode)
                savedCountryCode.isNotEmpty() -> CountryRegionHelper.optionForCallingCode(savedCountryCode)
                else -> CountryRegionHelper.detectDeviceRegion(context)
            }
            val themeName = obj.optString("themeMode", ThemeMode.SYSTEM.name)
            val themeMode = runCatching { ThemeMode.valueOf(themeName) }.getOrDefault(ThemeMode.SYSTEM)
            val smsArr = obj.optJSONArray("quickSmsTemplates")
            val quickSms = if (smsArr != null && smsArr.length() > 0) {
                buildList {
                    for (i in 0 until smsArr.length()) {
                        val s = smsArr.optString(i).trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }.take(4).ifEmpty { CallerSettings.DEFAULT_QUICK_SMS_TEMPLATES }
            } else {
                CallerSettings.DEFAULT_QUICK_SMS_TEMPLATES
            }

            CallerSettings(
                onboardingCompleted = obj.optBoolean("onboardingCompleted", false),
                consentAccepted = obj.optBoolean("consentAccepted", false),
                overlayEnabled = obj.optBoolean("overlayEnabled", true),
                postCallEnabled = obj.optBoolean("postCallEnabled", true),
                postCallForContacts = obj.optBoolean("postCallForContacts", true),
                postCallForNonContacts = obj.optBoolean("postCallForNonContacts", true),
                blockPrivateNumbers = obj.optBoolean("blockPrivateNumbers", false),
                blockNonContacts = obj.optBoolean("blockNonContacts", false),
                blockInternationalNonContacts = obj.optBoolean("blockInternationalNonContacts", false),
                autoBlockSpam = obj.optBoolean("autoBlockSpam", true),
                blockFailedStirShaken = obj.optBoolean("blockFailedStirShaken", true),
                heuristicSpamDetection = obj.optBoolean("heuristicSpamDetection", true),
                autoBlockVoip = obj.optBoolean("autoBlockVoip", false),
                spamScoreThreshold = obj.optInt("spamScoreThreshold", 60).coerceIn(40, 95),
                blockSilenceOnly = obj.optBoolean("blockSilenceOnly", false),
                notifyBlockedCalls = obj.optBoolean("notifyBlockedCalls", true),
                notifyMissedCalls = obj.optBoolean("notifyMissedCalls", true),
                dialPadTones = obj.optBoolean("dialPadTones", true),
                dialPadVibrate = obj.optBoolean("dialPadVibrate", true),
                speakCallerName = obj.optBoolean("speakCallerName", false),
                mergeCallLogs = obj.optBoolean("mergeCallLogs", false),
                privateModeEnabled = obj.optBoolean("privateModeEnabled", false),
                popupOverlayWhenUnlocked = obj.optBoolean("popupOverlayWhenUnlocked", true),
                clipboardLookupEnabled = obj.optBoolean("clipboardLookupEnabled", true),
                themeMode = themeMode,
                quickSmsTemplates = quickSms,
                defaultCountryCode = savedCountryCode.ifBlank { resolvedCountry.callingCode },
                defaultRegionCode = savedRegionCode.ifBlank { resolvedCountry.regionCode }
            )
        }.getOrElse { defaultDetectedSettings() }
    }

    private fun saveSettings(settings: CallerSettings) {
        val smsArr = JSONArray().apply {
            settings.quickSmsTemplates.forEach { put(it) }
        }
        val obj = JSONObject().apply {
            put("onboardingCompleted", settings.onboardingCompleted)
            put("consentAccepted", settings.consentAccepted)
            put("overlayEnabled", settings.overlayEnabled)
            put("postCallEnabled", settings.postCallEnabled)
            put("postCallForContacts", settings.postCallForContacts)
            put("postCallForNonContacts", settings.postCallForNonContacts)
            put("blockPrivateNumbers", settings.blockPrivateNumbers)
            put("blockNonContacts", settings.blockNonContacts)
            put("blockInternationalNonContacts", settings.blockInternationalNonContacts)
            put("autoBlockSpam", settings.autoBlockSpam)
            put("blockFailedStirShaken", settings.blockFailedStirShaken)
            put("heuristicSpamDetection", settings.heuristicSpamDetection)
            put("autoBlockVoip", settings.autoBlockVoip)
            put("spamScoreThreshold", settings.spamScoreThreshold)
            put("blockSilenceOnly", settings.blockSilenceOnly)
            put("notifyBlockedCalls", settings.notifyBlockedCalls)
            put("notifyMissedCalls", settings.notifyMissedCalls)
            put("dialPadTones", settings.dialPadTones)
            put("dialPadVibrate", settings.dialPadVibrate)
            put("speakCallerName", settings.speakCallerName)
            put("mergeCallLogs", settings.mergeCallLogs)
            put("privateModeEnabled", settings.privateModeEnabled)
            put("popupOverlayWhenUnlocked", settings.popupOverlayWhenUnlocked)
            put("clipboardLookupEnabled", settings.clipboardLookupEnabled)
            put("themeMode", settings.themeMode.name)
            put("quickSmsTemplates", smsArr)
            put("defaultCountryCode", settings.defaultCountryCode)
            put("defaultRegionCode", settings.defaultRegionCode)
        }
        prefs.edit().putString(KEY_SETTINGS, obj.toString()).apply()
    }

    private fun loadBlockedNumbers(): List<BlockedNumber> {
        val raw = prefs.getString(KEY_BLOCKED_NUMBERS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        BlockedNumber(
                            id = obj.getString("id"),
                            displayName = obj.optString("displayName", ""),
                            rawNumber = obj.getString("rawNumber"),
                            normalizedNumber = obj.optString("normalizedNumber", ""),
                            createdAtMs = obj.optLong("createdAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveBlockedNumbers(list: List<BlockedNumber>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("displayName", item.displayName)
                put("rawNumber", item.rawNumber)
                put("normalizedNumber", item.normalizedNumber)
                put("createdAtMs", item.createdAtMs)
            })
        }
        prefs.edit().putString(KEY_BLOCKED_NUMBERS, arr.toString()).apply()
    }

    private fun loadBlockedRules(): List<BlockedRule> {
        val raw = prefs.getString(KEY_BLOCKED_RULES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val typeName = obj.optString("ruleType", BlockRuleType.STARTS_WITH.name)
                    val type = runCatching { BlockRuleType.valueOf(typeName) }
                        .getOrDefault(BlockRuleType.STARTS_WITH)
                    add(
                        BlockedRule(
                            id = obj.getString("id"),
                            pattern = obj.getString("pattern"),
                            ruleType = type,
                            label = obj.optString("label", ""),
                            createdAtMs = obj.optLong("createdAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveBlockedRules(list: List<BlockedRule>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("pattern", item.pattern)
                put("ruleType", item.ruleType.name)
                put("label", item.label)
                put("createdAtMs", item.createdAtMs)
            })
        }
        prefs.edit().putString(KEY_BLOCKED_RULES, arr.toString()).apply()
    }

    private fun loadSpamEntries(): List<SpamEntry> {
        val raw = prefs.getString(KEY_SPAM_ENTRIES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        SpamEntry(
                            normalizedNumber = obj.getString("normalizedNumber"),
                            rawNumber = obj.getString("rawNumber"),
                            label = obj.getString("label"),
                            category = obj.getString("category"),
                            spamScore = obj.optInt("spamScore", 70),
                            reportCount = obj.optInt("reportCount", 1),
                            userReported = obj.optBoolean("userReported", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList()).let { loaded ->
            if (!prefs.getBoolean(KEY_LEGACY_SPAM_CLEANED, false)) {
                val cleaned = loaded.filterNot { isLegacySeededSpamEntry(it) }
                prefs.edit().putBoolean(KEY_LEGACY_SPAM_CLEANED, true).apply()
                if (cleaned.size != loaded.size) saveSpamEntries(cleaned)
                cleaned
            } else {
                loaded
            }
        }
    }

    private fun isLegacySeededSpamEntry(entry: SpamEntry): Boolean {
        if (entry.userReported) return false
        return entry.rawNumber in LEGACY_DEMO_SPAM_NUMBERS ||
            entry.label in LEGACY_DEMO_SPAM_LABELS
    }

    private fun saveSpamEntries(list: List<SpamEntry>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(JSONObject().apply {
                put("normalizedNumber", item.normalizedNumber)
                put("rawNumber", item.rawNumber)
                put("label", item.label)
                put("category", item.category)
                put("spamScore", item.spamScore)
                put("reportCount", item.reportCount)
                put("userReported", item.userReported)
            })
        }
        prefs.edit().putString(KEY_SPAM_ENTRIES, arr.toString()).apply()
    }

    private fun loadCallHistory(): List<CallRecord> {
        val raw = prefs.getString(KEY_CALL_HISTORY, null)
        if (raw == null) {
            return if (contactsDataSource.hasCallLogPermission()) {
                contactsDataSource.loadRecentDeviceCallLogs(limit = 50)
            } else {
                emptyList()
            }
        }
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val typeName = obj.optString("callType", CallRecordType.INCOMING.name)
                    val type = runCatching { CallRecordType.valueOf(typeName) }
                        .getOrDefault(CallRecordType.INCOMING)
                    val reminder = if (obj.has("reminderAtMs") && !obj.isNull("reminderAtMs")) {
                        obj.getLong("reminderAtMs")
                    } else null
                    add(
                        CallRecord(
                            id = obj.getString("id"),
                            rawNumber = obj.getString("rawNumber"),
                            displayName = obj.getString("displayName"),
                            callType = type,
                            timestampMs = obj.getLong("timestampMs"),
                            durationSeconds = obj.optInt("durationSeconds", 0),
                            isSpam = obj.optBoolean("isSpam", false),
                            note = obj.optString("note", ""),
                            reminderAtMs = reminder
                        )
                    )
                }
            }.let { loaded ->
                if (!prefs.getBoolean(KEY_LEGACY_DEMO_CLEANED, false)) {
                    val cleaned = loaded.filterNot { isLegacySeededDemoRecord(it) }
                    prefs.edit().putBoolean(KEY_LEGACY_DEMO_CLEANED, true).apply()
                    if (cleaned.size != loaded.size) saveCallHistory(cleaned)
                    cleaned
                } else {
                    loaded
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun isLegacySeededDemoRecord(record: CallRecord): Boolean {
        if (record.id.startsWith("demo_") || record.id.startsWith("seed_")) return true
        return record.displayName == "Nguyễn Minh Anh" ||
            record.displayName == "Quảng cáo vay tín chấp" ||
            record.displayName == "Chưa lưu trong danh bạ" ||
            record.rawNumber == "02499990001" ||
            record.rawNumber == "0249990001" ||
            record.rawNumber == "0912345678"
    }

    private fun saveCallHistory(list: List<CallRecord>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("rawNumber", item.rawNumber)
                put("displayName", item.displayName)
                put("callType", item.callType.name)
                put("timestampMs", item.timestampMs)
                put("durationSeconds", item.durationSeconds)
                put("isSpam", item.isSpam)
                put("note", item.note)
                put("reminderAtMs", item.reminderAtMs ?: JSONObject.NULL)
            })
        }
        prefs.edit().putString(KEY_CALL_HISTORY, arr.toString()).apply()
    }

    private fun loadStringSet(key: String): Set<String> {
        val raw = prefs.getString(key, null) ?: return emptySet()
        return runCatching {
            val arr = JSONArray(raw)
            buildSet {
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        }.getOrDefault(emptySet())
    }

    private fun saveStringSet(key: String, values: Set<String>) {
        val arr = JSONArray().apply { values.forEach { put(it) } }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun loadSpeedDialMap(): Map<Int, SpeedDialEntry> {
        val raw = prefs.getString(KEY_SPEED_DIAL, null) ?: return emptyMap()
        return runCatching {
            val arr = JSONArray(raw)
            buildMap {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val digit = obj.optInt("digit", -1)
                    val num = obj.optString("rawNumber", "").trim()
                    if (digit in 2..9 && num.isNotEmpty()) {
                        put(
                            digit,
                            SpeedDialEntry(
                                digit = digit,
                                rawNumber = num,
                                displayName = obj.optString("displayName", num).ifBlank { num }
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun saveSpeedDialMap(map: Map<Int, SpeedDialEntry>) {
        val arr = JSONArray()
        map.values.sortedBy { it.digit }.forEach { entry ->
            arr.put(JSONObject().apply {
                put("digit", entry.digit)
                put("rawNumber", entry.rawNumber)
                put("displayName", entry.displayName)
            })
        }
        prefs.edit().putString(KEY_SPEED_DIAL, arr.toString()).apply()
    }

    companion object {
        private const val MAX_CALL_HISTORY = 500
        private const val PREFS_NAME = "caller_id_storage"
        private const val KEY_SETTINGS = "settings"
        private const val KEY_BLOCKED_NUMBERS = "blocked_numbers"
        private const val KEY_BLOCKED_RULES = "blocked_rules"
        private const val KEY_SPAM_ENTRIES = "spam_entries"
        private const val KEY_CALL_HISTORY = "call_history"
        private const val KEY_FAVORITES = "favorite_numbers"
        private const val KEY_SPEED_DIAL = "speed_dial_map"
        private const val KEY_INCOGNITO = "incognito_numbers"
        private const val KEY_SAFE_NUMBERS = "safe_numbers"
        private const val KEY_LEGACY_DEMO_CLEANED = "legacy_demo_cleaned_v2"
        private const val KEY_LEGACY_SPAM_CLEANED = "legacy_spam_cleaned_v2"
        private val LEGACY_DEMO_SPAM_NUMBERS = setOf("02499990001", "0249990001", "02877778888", "0901234567")
        private val LEGACY_DEMO_SPAM_LABELS = setOf(
            "Quảng cáo vay tín chấp",
            "Mời đầu tư chứng khoán",
            "Nghi ngờ giả danh giao hàng"
        )
    }
}
