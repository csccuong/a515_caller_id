package com.numberlocator.callerid.blockspam.util

import android.content.Context
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.domain.model.AudioRouteOption
import com.numberlocator.callerid.blockspam.domain.model.BlockRuleType
import com.numberlocator.callerid.blockspam.domain.model.CallRecordType
import com.numberlocator.callerid.blockspam.domain.model.CallerVerificationStatus
import com.numberlocator.callerid.blockspam.domain.model.LookupSource
import com.numberlocator.callerid.blockspam.domain.model.ThemeMode

object LocalizedLabels {

    fun BlockRuleType.localizedLabel(context: Context): String = context.getString(
        when (this) {
            BlockRuleType.EXACT -> R.string.rule_exact
            BlockRuleType.STARTS_WITH -> R.string.rule_starts_with
            BlockRuleType.CONTAINS -> R.string.rule_contains
            BlockRuleType.ENDS_WITH -> R.string.rule_ends_with
            BlockRuleType.REGEX -> R.string.rule_regex
        }
    )

    fun LookupSource.localizedLabel(context: Context): String = context.getString(
        when (this) {
            LookupSource.DEVICE_CONTACT -> R.string.source_device_contact
            LookupSource.CARRIER_CNAP -> R.string.source_carrier_cnap
            LookupSource.OFFLINE_DIRECTORY -> R.string.source_offline_directory
            LookupSource.BLOCK_LIST -> R.string.source_block_list
            LookupSource.COMMUNITY_SPAM -> R.string.source_community_spam
            LookupSource.CARRIER_HEURISTIC -> R.string.source_carrier_heuristic
            LookupSource.UNKNOWN -> R.string.source_unknown
        }
    )

    fun CallerVerificationStatus.localizedLabel(context: Context): String = context.getString(
        when (this) {
            CallerVerificationStatus.VERIFIED_PASS -> R.string.verify_pass
            CallerVerificationStatus.VERIFIED_FAIL -> R.string.verify_fail
            CallerVerificationStatus.NOT_VERIFIED -> R.string.verify_not_verified
            CallerVerificationStatus.UNKNOWN -> R.string.verify_unknown
        }
    )

    fun CallRecordType.localizedLabel(context: Context): String = context.getString(
        when (this) {
            CallRecordType.INCOMING -> R.string.call_type_incoming
            CallRecordType.OUTGOING -> R.string.call_type_outgoing
            CallRecordType.MISSED -> R.string.call_type_missed
            CallRecordType.REJECTED -> R.string.call_type_rejected
            CallRecordType.BLOCKED -> R.string.call_type_blocked
        }
    )

    fun ThemeMode.localizedLabel(context: Context): String = context.getString(
        when (this) {
            ThemeMode.SYSTEM -> R.string.theme_system
            ThemeMode.LIGHT -> R.string.theme_light
            ThemeMode.DARK -> R.string.theme_dark
        }
    )

    fun AudioRouteOption.localizedLabel(context: Context): String = context.getString(
        when (this) {
            AudioRouteOption.EARPIECE -> R.string.audio_earpiece
            AudioRouteOption.SPEAKER -> R.string.audio_speaker
            AudioRouteOption.BLUETOOTH -> R.string.audio_bluetooth
            AudioRouteOption.WIRED_HEADSET -> R.string.audio_wired_headset
        }
    )

    fun formatDurationSummary(context: Context, totalSeconds: Long): String {
        if (totalSeconds <= 0) return context.getString(R.string.duration_zero)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return when {
            hours > 0 -> context.getString(R.string.duration_hours_mins, hours, minutes)
            minutes > 0 -> context.getString(R.string.duration_mins_secs, minutes, seconds)
            else -> context.getString(R.string.duration_secs, seconds)
        }
    }
}
