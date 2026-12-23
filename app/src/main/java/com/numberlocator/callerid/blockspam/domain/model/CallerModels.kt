package com.numberlocator.callerid.blockspam.domain.model

enum class BlockRuleType(val label: String) {
    EXACT("Khớp chính xác"),
    STARTS_WITH("Bắt đầu bằng"),
    CONTAINS("Chứa chuỗi"),
    ENDS_WITH("Kết thúc bằng"),
    REGEX("Biểu thức Regex")
}

enum class LookupSource(val displayLabel: String) {
    DEVICE_CONTACT("Danh bạ thiết bị"),
    CARRIER_CNAP("Nhà mạng (CNAP)"),
    OFFLINE_DIRECTORY("Tổng đài Offline"),
    BLOCK_LIST("Danh sách chặn"),
    COMMUNITY_SPAM("Cảnh báo Spam"),
    CARRIER_HEURISTIC("Nhận diện Offline"),
    UNKNOWN("Số chưa xác định")
}

enum class CallerVerificationStatus(val displayLabel: String) {
    VERIFIED_PASS("Số đã xác thực (STIR/SHAKEN)"),
    VERIFIED_FAIL("Nghi giả mạo (STIR/SHAKEN lỗi)"),
    NOT_VERIFIED("Chưa có xác thực nhà mạng"),
    UNKNOWN("Không hỗ trợ xác thực")
}

enum class PhoneNumberTypeKind(val displayLabel: String) {
    MOBILE("Di động"),
    FIXED_LINE("Cố định"),
    VOIP("Số VoIP"),
    TOLL_FREE("Tổng đài miễn cước"),
    PREMIUM_RATE("Đầu số dịch vụ / cước cao"),
    SHORT_CODE("Đầu số ngắn"),
    UNKNOWN("Chưa phân loại")
}

enum class CallRecordType(val displayLabel: String) {
    INCOMING("Cuộc gọi đến"),
    OUTGOING("Cuộc gọi đi"),
    MISSED("Cuộc gọi nhỡ"),
    REJECTED("Đã từ chối"),
    BLOCKED("Đã chặn tự động")
}

enum class ActiveCallState {
    RINGING,
    DIALING,
    CONNECTING,
    ACTIVE,
    HOLDING,
    DISCONNECTED
}

enum class ThemeMode(val label: String) {
    SYSTEM("Theo hệ thống"),
    LIGHT("Luôn sáng"),
    DARK("Luôn tối")
}

enum class AudioRouteOption(val label: String) {
    EARPIECE("Tai nghe"),
    SPEAKER("Loa ngoài"),
    BLUETOOTH("Bluetooth"),
    WIRED_HEADSET("Tai nghe dây")
}

data class SpeedDialEntry(
    val digit: Int,
    val rawNumber: String,
    val displayName: String
)

data class ContactBirthday(
    val contactId: Long,
    val name: String,
    val phoneNumber: String,
    val month: Int,
    val dayOfMonth: Int,
    val daysUntil: Int
)

data class BackupImportSummary(
    val blockedNumbersImported: Int,
    val blockedRulesImported: Int,
    val spamEntriesImported: Int,
    val favoritesImported: Int,
    val speedDialsImported: Int
)

data class BlockedNumber(
    val id: String,
    val displayName: String,
    val rawNumber: String,
    val normalizedNumber: String,
    val createdAtMs: Long
)

data class BlockedRule(
    val id: String,
    val pattern: String,
    val ruleType: BlockRuleType,
    val label: String,
    val createdAtMs: Long
)

data class SpamEntry(
    val normalizedNumber: String,
    val rawNumber: String,
    val label: String,
    val category: String,
    val spamScore: Int,
    val reportCount: Int,
    val userReported: Boolean = false
)

data class OfflineDirectoryEntry(
    val number: String,
    val name: String,
    val category: String,
    val region: String = "GLOBAL",
    val isSpam: Boolean = false
)

data class PhoneAnalysisResult(
    val e164: String,
    val nationalNumberDigits: String,
    val regionCode: String,
    val countryCallingCode: Int?,
    val isValid: Boolean,
    val numberType: PhoneNumberTypeKind,
    val numberTypeLabel: String,
    val carrierName: String?,
    val locationName: String?
)

data class CallerSettings(
    val onboardingCompleted: Boolean = false,
    val consentAccepted: Boolean = false,
    val overlayEnabled: Boolean = true,
    val postCallEnabled: Boolean = true,
    val postCallForContacts: Boolean = true,
    val postCallForNonContacts: Boolean = true,
    val blockPrivateNumbers: Boolean = false,
    val blockNonContacts: Boolean = false,
    val blockInternationalNonContacts: Boolean = false,
    val autoBlockSpam: Boolean = true,
    val blockFailedStirShaken: Boolean = true,
    val heuristicSpamDetection: Boolean = true,
    val autoBlockVoip: Boolean = false,
    val spamScoreThreshold: Int = 60,
    val blockSilenceOnly: Boolean = false,
    val notifyBlockedCalls: Boolean = true,
    val notifyMissedCalls: Boolean = true,
    val dialPadTones: Boolean = true,
    val dialPadVibrate: Boolean = true,
    val speakCallerName: Boolean = false,
    val mergeCallLogs: Boolean = false,
    val privateModeEnabled: Boolean = false,
    val popupOverlayWhenUnlocked: Boolean = true,
    val clipboardLookupEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val quickSmsTemplates: List<String> = DEFAULT_QUICK_SMS_TEMPLATES,
    val defaultCountryCode: String = "",
    val defaultRegionCode: String = ""
) {
    companion object {
        val DEFAULT_QUICK_SMS_TEMPLATES = listOf(
            "Tôi đang bận, sẽ gọi lại cho bạn sau.",
            "Tôi đang họp, vui lòng nhắn tin nhé.",
            "Tôi đang lái xe, sẽ liên hệ lại ngay khi rảnh.",
            "Xin lỗi, hiện tại tôi không thể nghe máy."
        )
    }
}

data class CallerIdentity(
    val rawNumber: String,
    val normalizedNumber: String,
    val displayName: String,
    val subtitle: String,
    val category: String?,
    val spamScore: Int,
    val isSpam: Boolean,
    val isBlocked: Boolean,
    val blockReason: String?,
    val isSavedContact: Boolean,
    val lookupSource: LookupSource,
    val carrierName: String? = null,
    val regionName: String? = null,
    val numberTypeLabel: String? = null,
    val verificationStatus: CallerVerificationStatus = CallerVerificationStatus.UNKNOWN,
    val heuristicSignals: List<String> = emptyList()
)

data class CallRecord(
    val id: String,
    val rawNumber: String,
    val displayName: String,
    val callType: CallRecordType,
    val timestampMs: Long,
    val durationSeconds: Int,
    val isSpam: Boolean = false,
    val note: String = "",
    val reminderAtMs: Long? = null
)

data class DeviceContact(
    val id: Long,
    val name: String,
    val phoneNumber: String,
    val normalizedNumber: String,
    val isFavorite: Boolean = false
)

data class ActiveCallSnapshot(
    val state: ActiveCallState,
    val rawNumber: String,
    val isIncoming: Boolean,
    val callerIdentity: CallerIdentity,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val isHolding: Boolean = false,
    val audioRoute: AudioRouteOption = AudioRouteOption.EARPIECE,
    val availableAudioRoutes: List<AudioRouteOption> = listOf(
        AudioRouteOption.EARPIECE,
        AudioRouteOption.SPEAKER
    ),
    val secondaryCallLabel: String? = null,
    val canSwapCalls: Boolean = false,
    val canMergeCalls: Boolean = false,
    val simSlotLabel: String? = null,
    val startedAtMs: Long = System.currentTimeMillis(),
    val connectedAtMs: Long? = null
)
