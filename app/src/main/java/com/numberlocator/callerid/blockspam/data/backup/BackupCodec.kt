package com.numberlocator.callerid.blockspam.data.backup

import com.numberlocator.callerid.blockspam.domain.model.BlockRuleType
import com.numberlocator.callerid.blockspam.domain.model.BlockedNumber
import com.numberlocator.callerid.blockspam.domain.model.BlockedRule
import com.numberlocator.callerid.blockspam.domain.model.CallerSettings
import com.numberlocator.callerid.blockspam.domain.model.SpamEntry
import com.numberlocator.callerid.blockspam.domain.model.SpeedDialEntry
import com.numberlocator.callerid.blockspam.domain.model.ThemeMode

data class CallNoteBackup(
    val recordId: String,
    val rawNumber: String,
    val note: String,
    val reminderAtMs: Long?
)

data class CallerBackupPayload(
    val schemaVersion: Int = 1,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val settings: CallerSettings,
    val blockedNumbers: List<BlockedNumber>,
    val blockedRules: List<BlockedRule>,
    val userSpamEntries: List<SpamEntry>,
    val favoriteNumbers: List<String>,
    val speedDialEntries: List<SpeedDialEntry>,
    val incognitoNumbers: List<String>,
    val callNotes: List<CallNoteBackup>
)

/**
 * Pure Kotlin JSON serializer/parser for local SAF backups with zero external/platform JSON dependencies.
 */
object BackupCodec {

    fun encode(payload: CallerBackupPayload): String {
        val root = linkedMapOf<String, Any?>(
            "schemaVersion" to payload.schemaVersion,
            "exportedAtMs" to payload.exportedAtMs,
            "settings" to encodeSettings(payload.settings),
            "blockedNumbers" to payload.blockedNumbers.map {
                linkedMapOf(
                    "id" to it.id,
                    "displayName" to it.displayName,
                    "rawNumber" to it.rawNumber,
                    "normalizedNumber" to it.normalizedNumber,
                    "createdAtMs" to it.createdAtMs
                )
            },
            "blockedRules" to payload.blockedRules.map {
                linkedMapOf(
                    "id" to it.id,
                    "pattern" to it.pattern,
                    "ruleType" to it.ruleType.name,
                    "label" to it.label,
                    "createdAtMs" to it.createdAtMs
                )
            },
            "userSpamEntries" to payload.userSpamEntries.map {
                linkedMapOf(
                    "normalizedNumber" to it.normalizedNumber,
                    "rawNumber" to it.rawNumber,
                    "label" to it.label,
                    "category" to it.category,
                    "spamScore" to it.spamScore,
                    "reportCount" to it.reportCount,
                    "userReported" to it.userReported
                )
            },
            "favoriteNumbers" to payload.favoriteNumbers,
            "speedDialEntries" to payload.speedDialEntries.map {
                linkedMapOf(
                    "digit" to it.digit,
                    "rawNumber" to it.rawNumber,
                    "displayName" to it.displayName
                )
            },
            "incognitoNumbers" to payload.incognitoNumbers,
            "callNotes" to payload.callNotes.map {
                linkedMapOf(
                    "recordId" to it.recordId,
                    "rawNumber" to it.rawNumber,
                    "note" to it.note,
                    "reminderAtMs" to it.reminderAtMs
                )
            }
        )
        return toJsonString(root)
    }

    @Suppress("UNCHECKED_CAST")
    fun decode(json: String): Result<CallerBackupPayload> = runCatching {
        val parsed = JsonParser(json).parseValue() as? Map<String, Any?>
            ?: throw IllegalArgumentException("Tệp sao lưu không phải định dạng JSON hợp lệ")

        val schemaVersion = (parsed["schemaVersion"] as? Number)?.toInt()
            ?: throw IllegalArgumentException("Thiếu schemaVersion trong tệp sao lưu")
        val exportedAtMs = (parsed["exportedAtMs"] as? Number)?.toLong() ?: System.currentTimeMillis()
        val settingsMap = parsed["settings"] as? Map<String, Any?> ?: emptyMap()
        val settings = decodeSettings(settingsMap)

        val blockedNumbers = (parsed["blockedNumbers"] as? List<Any?>).orEmpty().mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val rawNum = m["rawNumber"] as? String ?: return@mapNotNull null
            BlockedNumber(
                id = (m["id"] as? String).orEmpty().ifBlank { java.util.UUID.randomUUID().toString() },
                displayName = (m["displayName"] as? String).orEmpty(),
                rawNumber = rawNum,
                normalizedNumber = (m["normalizedNumber"] as? String).orEmpty(),
                createdAtMs = (m["createdAtMs"] as? Number)?.toLong() ?: 0L
            )
        }

        val blockedRules = (parsed["blockedRules"] as? List<Any?>).orEmpty().mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val pattern = m["pattern"] as? String ?: return@mapNotNull null
            val ruleType = runCatching {
                BlockRuleType.valueOf((m["ruleType"] as? String).orEmpty())
            }.getOrDefault(BlockRuleType.STARTS_WITH)
            BlockedRule(
                id = (m["id"] as? String).orEmpty().ifBlank { java.util.UUID.randomUUID().toString() },
                pattern = pattern,
                ruleType = ruleType,
                label = (m["label"] as? String).orEmpty(),
                createdAtMs = (m["createdAtMs"] as? Number)?.toLong() ?: 0L
            )
        }

        val userSpamEntries = (parsed["userSpamEntries"] as? List<Any?>).orEmpty().mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val rawNum = m["rawNumber"] as? String ?: return@mapNotNull null
            SpamEntry(
                normalizedNumber = (m["normalizedNumber"] as? String).orEmpty(),
                rawNumber = rawNum,
                label = (m["label"] as? String).orEmpty().ifBlank { "Số bị báo cáo Spam" },
                category = (m["category"] as? String).orEmpty().ifBlank { "Làm phiền / Spam" },
                spamScore = (m["spamScore"] as? Number)?.toInt() ?: 85,
                reportCount = (m["reportCount"] as? Number)?.toInt() ?: 1,
                userReported = (m["userReported"] as? Boolean) ?: true
            )
        }

        val favoriteNumbers = (parsed["favoriteNumbers"] as? List<Any?>).orEmpty()
            .mapNotNull { it as? String }
            .filter { it.isNotBlank() }

        val speedDialEntries = (parsed["speedDialEntries"] as? List<Any?>).orEmpty().mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val digit = (m["digit"] as? Number)?.toInt() ?: return@mapNotNull null
            val rawNum = m["rawNumber"] as? String ?: return@mapNotNull null
            if (digit !in 2..9 || rawNum.isBlank()) return@mapNotNull null
            SpeedDialEntry(
                digit = digit,
                rawNumber = rawNum,
                displayName = (m["displayName"] as? String).orEmpty().ifBlank { rawNum }
            )
        }

        val incognitoNumbers = (parsed["incognitoNumbers"] as? List<Any?>).orEmpty()
            .mapNotNull { it as? String }
            .filter { it.isNotBlank() }

        val callNotes = (parsed["callNotes"] as? List<Any?>).orEmpty().mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val recordId = m["recordId"] as? String ?: return@mapNotNull null
            CallNoteBackup(
                recordId = recordId,
                rawNumber = (m["rawNumber"] as? String).orEmpty(),
                note = (m["note"] as? String).orEmpty(),
                reminderAtMs = (m["reminderAtMs"] as? Number)?.toLong()
            )
        }

        CallerBackupPayload(
            schemaVersion = schemaVersion,
            exportedAtMs = exportedAtMs,
            settings = settings,
            blockedNumbers = blockedNumbers,
            blockedRules = blockedRules,
            userSpamEntries = userSpamEntries,
            favoriteNumbers = favoriteNumbers,
            speedDialEntries = speedDialEntries,
            incognitoNumbers = incognitoNumbers,
            callNotes = callNotes
        )
    }

    private fun encodeSettings(s: CallerSettings): Map<String, Any?> = linkedMapOf(
        "onboardingCompleted" to s.onboardingCompleted,
        "consentAccepted" to s.consentAccepted,
        "overlayEnabled" to s.overlayEnabled,
        "postCallEnabled" to s.postCallEnabled,
        "postCallForContacts" to s.postCallForContacts,
        "postCallForNonContacts" to s.postCallForNonContacts,
        "blockPrivateNumbers" to s.blockPrivateNumbers,
        "blockNonContacts" to s.blockNonContacts,
        "blockInternationalNonContacts" to s.blockInternationalNonContacts,
        "autoBlockSpam" to s.autoBlockSpam,
        "blockFailedStirShaken" to s.blockFailedStirShaken,
        "heuristicSpamDetection" to s.heuristicSpamDetection,
        "autoBlockVoip" to s.autoBlockVoip,
        "spamScoreThreshold" to s.spamScoreThreshold,
        "blockSilenceOnly" to s.blockSilenceOnly,
        "notifyBlockedCalls" to s.notifyBlockedCalls,
        "notifyMissedCalls" to s.notifyMissedCalls,
        "dialPadTones" to s.dialPadTones,
        "dialPadVibrate" to s.dialPadVibrate,
        "speakCallerName" to s.speakCallerName,
        "mergeCallLogs" to s.mergeCallLogs,
        "privateModeEnabled" to s.privateModeEnabled,
        "popupOverlayWhenUnlocked" to s.popupOverlayWhenUnlocked,
        "clipboardLookupEnabled" to s.clipboardLookupEnabled,
        "themeMode" to s.themeMode.name,
        "quickSmsTemplates" to s.quickSmsTemplates,
        "defaultCountryCode" to s.defaultCountryCode,
        "defaultRegionCode" to s.defaultRegionCode
    )

    private fun decodeSettings(m: Map<String, Any?>): CallerSettings {
        val defaults = CallerSettings()
        val theme = runCatching {
            ThemeMode.valueOf((m["themeMode"] as? String).orEmpty())
        }.getOrDefault(defaults.themeMode)
        val templates = (m["quickSmsTemplates"] as? List<Any?>)
            ?.mapNotNull { (it as? String)?.trim() }
            ?.filter { it.isNotEmpty() }
            ?.take(4)
            ?.takeIf { it.isNotEmpty() }
            ?: defaults.quickSmsTemplates

        return CallerSettings(
            onboardingCompleted = (m["onboardingCompleted"] as? Boolean) ?: defaults.onboardingCompleted,
            consentAccepted = (m["consentAccepted"] as? Boolean) ?: defaults.consentAccepted,
            overlayEnabled = (m["overlayEnabled"] as? Boolean) ?: defaults.overlayEnabled,
            postCallEnabled = (m["postCallEnabled"] as? Boolean) ?: defaults.postCallEnabled,
            postCallForContacts = (m["postCallForContacts"] as? Boolean) ?: defaults.postCallForContacts,
            postCallForNonContacts = (m["postCallForNonContacts"] as? Boolean) ?: defaults.postCallForNonContacts,
            blockPrivateNumbers = (m["blockPrivateNumbers"] as? Boolean) ?: defaults.blockPrivateNumbers,
            blockNonContacts = (m["blockNonContacts"] as? Boolean) ?: defaults.blockNonContacts,
            blockInternationalNonContacts = (m["blockInternationalNonContacts"] as? Boolean)
                ?: defaults.blockInternationalNonContacts,
            autoBlockSpam = (m["autoBlockSpam"] as? Boolean) ?: defaults.autoBlockSpam,
            blockFailedStirShaken = (m["blockFailedStirShaken"] as? Boolean) ?: defaults.blockFailedStirShaken,
            heuristicSpamDetection = (m["heuristicSpamDetection"] as? Boolean) ?: defaults.heuristicSpamDetection,
            autoBlockVoip = (m["autoBlockVoip"] as? Boolean) ?: defaults.autoBlockVoip,
            spamScoreThreshold = ((m["spamScoreThreshold"] as? Number)?.toInt() ?: defaults.spamScoreThreshold)
                .coerceIn(40, 95),
            blockSilenceOnly = (m["blockSilenceOnly"] as? Boolean) ?: defaults.blockSilenceOnly,
            notifyBlockedCalls = (m["notifyBlockedCalls"] as? Boolean) ?: defaults.notifyBlockedCalls,
            notifyMissedCalls = (m["notifyMissedCalls"] as? Boolean) ?: defaults.notifyMissedCalls,
            dialPadTones = (m["dialPadTones"] as? Boolean) ?: defaults.dialPadTones,
            dialPadVibrate = (m["dialPadVibrate"] as? Boolean) ?: defaults.dialPadVibrate,
            speakCallerName = (m["speakCallerName"] as? Boolean) ?: defaults.speakCallerName,
            mergeCallLogs = (m["mergeCallLogs"] as? Boolean) ?: defaults.mergeCallLogs,
            privateModeEnabled = (m["privateModeEnabled"] as? Boolean) ?: defaults.privateModeEnabled,
            popupOverlayWhenUnlocked = (m["popupOverlayWhenUnlocked"] as? Boolean) ?: defaults.popupOverlayWhenUnlocked,
            clipboardLookupEnabled = (m["clipboardLookupEnabled"] as? Boolean) ?: defaults.clipboardLookupEnabled,
            themeMode = theme,
            quickSmsTemplates = templates,
            defaultCountryCode = (m["defaultCountryCode"] as? String).orEmpty(),
            defaultRegionCode = (m["defaultRegionCode"] as? String).orEmpty()
        )
    }

    private fun toJsonString(value: Any?): String {
        val sb = StringBuilder()
        writeJson(sb, value, indent = 0)
        return sb.toString()
    }

    private fun writeJson(sb: StringBuilder, value: Any?, indent: Int) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(value)
            is Number -> sb.append(value)
            is String -> writeEscapedString(sb, value)
            is Map<*, *> -> {
                if (value.isEmpty()) {
                    sb.append("{}")
                    return
                }
                sb.append("{\n")
                val entries = value.entries.toList()
                entries.forEachIndexed { idx, (k, v) ->
                    appendIndent(sb, indent + 2)
                    writeEscapedString(sb, k.toString())
                    sb.append(": ")
                    writeJson(sb, v, indent + 2)
                    if (idx < entries.lastIndex) sb.append(",")
                    sb.append("\n")
                }
                appendIndent(sb, indent)
                sb.append("}")
            }
            is Iterable<*> -> {
                val items = value.toList()
                if (items.isEmpty()) {
                    sb.append("[]")
                    return
                }
                sb.append("[\n")
                items.forEachIndexed { idx, item ->
                    appendIndent(sb, indent + 2)
                    writeJson(sb, item, indent + 2)
                    if (idx < items.lastIndex) sb.append(",")
                    sb.append("\n")
                }
                appendIndent(sb, indent)
                sb.append("]")
            }
            else -> writeEscapedString(sb, value.toString())
        }
    }

    private fun appendIndent(sb: StringBuilder, spaces: Int) {
        repeat(spaces) { sb.append(' ') }
    }

    private fun writeEscapedString(sb: StringBuilder, text: String) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format("\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    private class JsonParser(private val src: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val ch = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char '$ch' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = linkedMapOf<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = mutableListOf<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = src.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toInt(16).toChar())
                            }
                            else -> throw IllegalArgumentException("Invalid escape \\$esc")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseBoolean(): Boolean {
            return if (src.startsWith("true", pos)) {
                pos += 4
                true
            } else if (src.startsWith("false", pos)) {
                pos += 5
                false
            } else {
                throw IllegalArgumentException("Invalid boolean at $pos")
            }
        }

        private fun parseNull(): Any? {
            if (src.startsWith("null", pos)) {
                pos += 4
                return null
            }
            throw IllegalArgumentException("Invalid null at $pos")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            var isFloat = false
            while (pos < src.length) {
                val ch = src[pos]
                if (ch.isDigit()) {
                    pos++
                } else if (ch == '.' || ch == 'e' || ch == 'E' || ch == '+' || ch == '-') {
                    if (pos == start) throw IllegalArgumentException("Invalid number at $pos")
                    isFloat = isFloat || ch == '.' || ch == 'e' || ch == 'E'
                    pos++
                } else {
                    break
                }
            }
            val raw = src.substring(start, pos)
            return if (isFloat) raw.toDouble() else raw.toLong()
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun peek(): Char {
            if (pos >= src.length) throw IllegalArgumentException("Unexpected EOF")
            return src[pos]
        }

        private fun expect(expected: Char) {
            if (pos >= src.length || src[pos] != expected) {
                throw IllegalArgumentException("Expected '$expected' at $pos")
            }
            pos++
        }
    }
}
