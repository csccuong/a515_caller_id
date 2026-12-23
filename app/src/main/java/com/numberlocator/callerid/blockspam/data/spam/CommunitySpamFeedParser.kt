package com.numberlocator.callerid.blockspam.data.spam

import com.numberlocator.callerid.blockspam.domain.screening.CommunitySpamIndex
import com.numberlocator.callerid.blockspam.domain.screening.CommunitySpamNumber
import com.numberlocator.callerid.blockspam.domain.screening.CommunitySpamPrefix
import com.numberlocator.callerid.blockspam.domain.screening.CommunityWatchEntry
import com.numberlocator.callerid.blockspam.domain.screening.HotCampaignRange
import java.io.BufferedReader
import java.io.Reader

/**
 * Pure Kotlin streaming JSON parser for CallShield-compatible local/remote spam feeds.
 * Supports both compact asset keys (n/t/r/c/d/p) and full CallShield schema keys.
 */
object CommunitySpamFeedParser {

    data class ParsedDatabase(
        val version: Int,
        val updated: String,
        val numbers: List<CommunitySpamNumber>,
        val prefixes: List<CommunitySpamPrefix>
    )

    data class ParsedHotCampaigns(
        val hotNumbers: List<CommunitySpamNumber>,
        val hotRanges: List<HotCampaignRange>
    )

    fun parseDatabase(reader: Reader): ParsedDatabase {
        val scanner = JsonScanner(reader)
        var version = 0
        var updated = ""
        val numbers = ArrayList<CommunitySpamNumber>(1024)
        val prefixes = ArrayList<CommunitySpamPrefix>(256)

        if (scanner.nextToken() != Token.BEGIN_OBJECT) {
            return ParsedDatabase(version, updated, numbers, prefixes)
        }
        while (scanner.hasNextInObject()) {
            when (scanner.nextName()) {
                "version" -> version = scanner.nextInt(0)
                "updated" -> updated = scanner.nextString("")
                "numbers" -> parseNumbersArray(scanner, numbers)
                "prefixes" -> parsePrefixesArray(scanner, prefixes)
                else -> scanner.skipValue()
            }
        }
        scanner.endObject()
        return ParsedDatabase(version, updated, numbers, prefixes)
    }

    fun parseWatchList(reader: Reader): List<CommunityWatchEntry> {
        val scanner = JsonScanner(reader)
        val result = mutableListOf<CommunityWatchEntry>()
        if (scanner.nextToken() != Token.BEGIN_OBJECT) return result

        while (scanner.hasNextInObject()) {
            when (scanner.nextName()) {
                "numbers" -> {
                    if (scanner.nextToken() == Token.BEGIN_ARRAY) {
                        while (scanner.hasNextInArray()) {
                            if (scanner.nextToken() == Token.BEGIN_OBJECT) {
                                var num = ""
                                var reporters = 2
                                while (scanner.hasNextInObject()) {
                                    when (scanner.nextName()) {
                                        "number", "n" -> num = scanner.nextString("")
                                        "reporter_count", "reports", "r" -> reporters = scanner.nextInt(2)
                                        else -> scanner.skipValue()
                                    }
                                }
                                scanner.endObject()
                                if (num.isNotEmpty()) {
                                    result.add(CommunityWatchEntry(num, reporters))
                                }
                            } else {
                                scanner.skipValue()
                            }
                        }
                        scanner.endArray()
                    } else {
                        scanner.skipValue()
                    }
                }
                else -> scanner.skipValue()
            }
        }
        scanner.endObject()
        return result
    }

    fun parseHotCampaigns(reader: Reader): ParsedHotCampaigns {
        val scanner = JsonScanner(reader)
        val hotNumbers = mutableListOf<CommunitySpamNumber>()
        val hotRanges = mutableListOf<HotCampaignRange>()
        if (scanner.nextToken() != Token.BEGIN_OBJECT) {
            return ParsedHotCampaigns(hotNumbers, hotRanges)
        }

        while (scanner.hasNextInObject()) {
            when (scanner.nextName()) {
                "hot_numbers", "numbers" -> parseNumbersArray(scanner, hotNumbers)
                "hot_ranges", "ranges" -> {
                    if (scanner.nextToken() == Token.BEGIN_ARRAY) {
                        while (scanner.hasNextInArray()) {
                            if (scanner.nextToken() == Token.BEGIN_OBJECT) {
                                var prefix = ""
                                var label = "Chiến dịch Spam đang bùng phát"
                                var reports = 5
                                while (scanner.hasNextInObject()) {
                                    when (scanner.nextName()) {
                                        "prefix", "p", "range" -> prefix = scanner.nextString("")
                                        "label", "description", "d" -> label = scanner.nextString(label)
                                        "reports", "report_count", "r" -> reports = scanner.nextInt(5)
                                        else -> scanner.skipValue()
                                    }
                                }
                                scanner.endObject()
                                if (prefix.isNotEmpty()) {
                                    hotRanges.add(HotCampaignRange(prefix, label, reports))
                                }
                            } else {
                                scanner.skipValue()
                            }
                        }
                        scanner.endArray()
                    } else {
                        scanner.skipValue()
                    }
                }
                else -> scanner.skipValue()
            }
        }
        scanner.endObject()
        return ParsedHotCampaigns(hotNumbers, hotRanges)
    }

    fun buildIndex(
        dbReader: Reader,
        watchReader: Reader? = null,
        hotReader: Reader? = null,
        sourceLabel: String = "Local JSON (CallShield)"
    ): CommunitySpamIndex {
        val db = parseDatabase(dbReader)
        val watch = watchReader?.let { parseWatchList(it) }.orEmpty()
        val hot = hotReader?.let { parseHotCampaigns(it) } ?: ParsedHotCampaigns(emptyList(), emptyList())
        return CommunitySpamIndex(
            version = db.version,
            updated = db.updated,
            sourceLabel = sourceLabel,
            numbers = db.numbers,
            prefixes = db.prefixes,
            watchEntries = watch,
            hotNumbers = hot.hotNumbers,
            hotRanges = hot.hotRanges
        )
    }

    private fun parseNumbersArray(scanner: JsonScanner, out: MutableList<CommunitySpamNumber>) {
        if (scanner.nextToken() != Token.BEGIN_ARRAY) {
            scanner.skipValue()
            return
        }
        while (scanner.hasNextInArray()) {
            if (scanner.nextToken() == Token.BEGIN_OBJECT) {
                var number = ""
                var type = "spam"
                var reports = 1
                var tier = "unverified"
                var desc = ""
                while (scanner.hasNextInObject()) {
                    when (scanner.nextName()) {
                        "n", "number" -> number = scanner.nextString("")
                        "t", "type" -> type = scanner.nextString("spam")
                        "r", "reports" -> reports = scanner.nextInt(1)
                        "c", "confidence_tier" -> tier = scanner.nextString("unverified")
                        "d", "description" -> desc = scanner.nextString("")
                        else -> scanner.skipValue()
                    }
                }
                scanner.endObject()
                if (number.isNotEmpty()) {
                    out.add(CommunitySpamNumber(number, type, reports, tier, desc))
                }
            } else {
                scanner.skipValue()
            }
        }
        scanner.endArray()
    }

    private fun parsePrefixesArray(scanner: JsonScanner, out: MutableList<CommunitySpamPrefix>) {
        if (scanner.nextToken() != Token.BEGIN_ARRAY) {
            scanner.skipValue()
            return
        }
        while (scanner.hasNextInArray()) {
            if (scanner.nextToken() == Token.BEGIN_OBJECT) {
                var prefix = ""
                var type = "spam"
                var desc = ""
                while (scanner.hasNextInObject()) {
                    when (scanner.nextName()) {
                        "p", "prefix" -> prefix = scanner.nextString("")
                        "t", "type" -> type = scanner.nextString("spam")
                        "d", "description" -> desc = scanner.nextString("")
                        else -> scanner.skipValue()
                    }
                }
                scanner.endObject()
                if (prefix.isNotEmpty()) {
                    out.add(CommunitySpamPrefix(prefix, type, desc))
                }
            } else {
                scanner.skipValue()
            }
        }
        scanner.endArray()
    }

    private enum class Token {
        BEGIN_OBJECT, END_OBJECT, BEGIN_ARRAY, END_ARRAY, STRING, NUMBER, BOOLEAN, NULL, EOF
    }

    /**
     * Minimal streaming JSON reader over BufferedReader with zero external dependencies.
     */
    private class JsonScanner(reader: Reader) {
        private val br = reader as? BufferedReader ?: BufferedReader(reader, 16 * 1024)
        private var pushedChar: Int = -2 // -2 = empty, -1 = EOF

        private fun readChar(): Int {
            if (pushedChar != -2) {
                val c = pushedChar
                pushedChar = -2
                return c
            }
            return br.read()
        }

        private fun unreadChar(c: Int) {
            pushedChar = c
        }

        private fun nextNonWhitespace(): Int {
            while (true) {
                val c = readChar()
                if (c == -1) return -1
                if (c != ' '.code && c != '\t'.code && c != '\r'.code && c != '\n'.code) {
                    return c
                }
            }
        }

        fun nextToken(): Token {
            var c = nextNonWhitespace()
            if (c == ','.code || c == ':'.code) {
                c = nextNonWhitespace()
            }
            return when (c) {
                -1 -> Token.EOF
                '{'.code -> Token.BEGIN_OBJECT
                '}'.code -> Token.END_OBJECT
                '['.code -> Token.BEGIN_ARRAY
                ']'.code -> Token.END_ARRAY
                '"'.code -> {
                    unreadChar(c)
                    Token.STRING
                }
                't'.code, 'f'.code -> {
                    unreadChar(c)
                    Token.BOOLEAN
                }
                'n'.code -> {
                    unreadChar(c)
                    Token.NULL
                }
                else -> {
                    unreadChar(c)
                    Token.NUMBER
                }
            }
        }

        fun hasNextInObject(): Boolean {
            var c = nextNonWhitespace()
            if (c == ','.code) c = nextNonWhitespace()
            return if (c == '}'.code || c == -1) {
                unreadChar(c)
                false
            } else {
                unreadChar(c)
                true
            }
        }

        fun endObject() {
            val c = nextNonWhitespace()
            if (c != '}'.code && c != -1) unreadChar(c)
        }

        fun hasNextInArray(): Boolean {
            var c = nextNonWhitespace()
            if (c == ','.code) c = nextNonWhitespace()
            return if (c == ']'.code || c == -1) {
                unreadChar(c)
                false
            } else {
                unreadChar(c)
                true
            }
        }

        fun endArray() {
            val c = nextNonWhitespace()
            if (c != ']'.code && c != -1) unreadChar(c)
        }

        fun nextName(): String {
            val name = readQuotedString()
            val colon = nextNonWhitespace()
            if (colon != ':'.code && colon != -1) unreadChar(colon)
            return name
        }

        fun nextString(fallback: String): String {
            var c = nextNonWhitespace()
            if (c == ':'.code || c == ','.code) c = nextNonWhitespace()
            if (c == '"'.code) {
                unreadChar(c)
                return readQuotedString()
            }
            unreadChar(c)
            skipPrimitive()
            return fallback
        }

        fun nextInt(fallback: Int): Int {
            var c = nextNonWhitespace()
            if (c == ':'.code || c == ','.code) c = nextNonWhitespace()
            if (c == '"'.code) {
                unreadChar(c)
                return readQuotedString().toIntOrNull() ?: fallback
            }
            unreadChar(c)
            val raw = readLiteral()
            return raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt() ?: fallback
        }

        fun skipValue() {
            when (nextToken()) {
                Token.BEGIN_OBJECT -> {
                    while (hasNextInObject()) {
                        nextName()
                        skipValue()
                    }
                    endObject()
                }
                Token.BEGIN_ARRAY -> {
                    while (hasNextInArray()) {
                        skipValue()
                    }
                    endArray()
                }
                Token.STRING -> readQuotedString()
                Token.NUMBER, Token.BOOLEAN, Token.NULL -> skipPrimitive()
                Token.END_OBJECT, Token.END_ARRAY, Token.EOF -> Unit
            }
        }

        private fun readQuotedString(): String {
            val first = nextNonWhitespace()
            if (first != '"'.code) {
                unreadChar(first)
                return ""
            }
            val sb = StringBuilder()
            while (true) {
                val c = readChar()
                if (c == -1 || c == '"'.code) break
                if (c == '\\'.code) {
                    when (val esc = readChar()) {
                        -1 -> break
                        '"'.code -> sb.append('"')
                        '\\'.code -> sb.append('\\')
                        '/'.code -> sb.append('/')
                        'b'.code -> sb.append('\b')
                        'f'.code -> sb.append('\u000C')
                        'n'.code -> sb.append('\n')
                        'r'.code -> sb.append('\r')
                        't'.code -> sb.append('\t')
                        'u'.code -> {
                            val hex = CharArray(4)
                            var ok = true
                            for (i in 0 until 4) {
                                val h = readChar()
                                if (h == -1) { ok = false; break }
                                hex[i] = h.toChar()
                            }
                            if (ok) {
                                String(hex).toIntOrNull(16)?.let { sb.append(it.toChar()) }
                            }
                        }
                        else -> sb.append(esc.toChar())
                    }
                } else {
                    sb.append(c.toChar())
                }
            }
            return sb.toString()
        }

        private fun readLiteral(): String {
            val sb = StringBuilder()
            while (true) {
                val c = readChar()
                if (c == -1 || c == ','.code || c == '}'.code || c == ']'.code ||
                    c == ' '.code || c == '\t'.code || c == '\r'.code || c == '\n'.code
                ) {
                    unreadChar(c)
                    break
                }
                sb.append(c.toChar())
            }
            return sb.toString()
        }

        private fun skipPrimitive() {
            readLiteral()
        }
    }
}
