package com.numberlocator.callerid.blockspam.ui.postcall

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.databinding.ActivityPostCallBinding
import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.CallRecordType
import com.numberlocator.callerid.blockspam.service.CallReminderReceiver
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.numberlocator.callerid.blockspam.util.LocaleHelper
import com.numberlocator.callerid.blockspam.util.LocalizedLabels.localizedLabel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Post-Call Summary Bottom Sheet styled after CallApp's activity_post_call.xml & post_call_duration_bar.xml.
 */
class PostCallActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPostCallBinding
    private var scheduledReminderAtMs: Long? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPostCallBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val recordId = intent.getStringExtra(EXTRA_CALL_RECORD_ID)
        val repo = CallerIdApplication.get().repository
        val record = repo.callHistory.value.firstOrNull { it.id == recordId }
            ?: repo.callHistory.value.firstOrNull()

        if (record == null) {
            finish()
            return
        }
        scheduledReminderAtMs = record.reminderAtMs
        bindRecord(record)
        setupActions(record)
    }

    private fun bindRecord(record: CallRecord) {
        val repo = CallerIdApplication.get().repository
        val identity = repo.lookupCaller(record.rawNumber)
        val isWarning = identity.isSpam || identity.isBlocked

        binding.tvPostCallName.text = identity.displayName
        binding.tvPostCallNumber.text = record.rawNumber.ifBlank { getString(R.string.private_number) }
        binding.tvPostCallAvatar.text = identity.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        binding.tvPostCallTag.text = "${identity.lookupSource.localizedLabel(this)} • ${identity.subtitle}"
        binding.etPostCallNote.setText(record.note)

        val durationFormatted = "%02d:%02d".format(record.durationSeconds / 60, record.durationSeconds % 60)
        binding.tvPostCallSummary.text = getString(
            R.string.postcall_summary_duration,
            record.callType.localizedLabel(this),
            durationFormatted
        )

        val typeIcon = when (record.callType) {
            CallRecordType.INCOMING -> R.drawable.ic_incoming_dark
            CallRecordType.OUTGOING -> R.drawable.ic_outgoing
            CallRecordType.MISSED -> R.drawable.ic_incoming_missed
            CallRecordType.REJECTED -> R.drawable.ic_incoming_rejected
            CallRecordType.BLOCKED -> R.drawable.ic_incoming_blocked
        }
        binding.ivPostCallTypeIcon.setImageResource(typeIcon)

        binding.postCallHeader.setBackgroundResource(
            if (isWarning) R.drawable.bg_callapp_overlay_header_spam else R.drawable.bg_callapp_overlay_header
        )
        binding.tvPostCallAvatar.backgroundTintList = ContextCompat.getColorStateList(
            this,
            if (isWarning) R.color.callapp_spam_red else R.color.callapp_primary_blue
        )

        if (identity.isBlocked) {
            binding.ivPostBlockIcon.setImageResource(R.drawable.ic_postcall_unspam)
            binding.tvPostBlockLabel.setText(R.string.action_unblock)
            binding.tvPostBlockLabel.setTextColor(ContextCompat.getColor(this, R.color.callapp_safe_green))
        } else {
            binding.ivPostBlockIcon.setImageResource(R.drawable.ic_postcall_block)
            binding.tvPostBlockLabel.setText(R.string.postcall_block_spam)
            binding.tvPostBlockLabel.setTextColor(ContextCompat.getColor(this, R.color.callapp_spam_red))
        }

        binding.chipToggleFavoritePost.isChecked = repo.isFavorite(record.rawNumber)
        renderReminderBanner()
    }

    private fun renderReminderBanner() {
        val ts = scheduledReminderAtMs
        if (ts != null && ts > System.currentTimeMillis()) {
            val formatted = SimpleDateFormat("HH:mm dd/MM", Locale.getDefault()).format(Date(ts))
            binding.tvPostCallReminderInfo.visibility = View.VISIBLE
            binding.tvPostCallReminderInfo.text = getString(R.string.postcall_reminder_scheduled, formatted)
            binding.chipCancelReminder.visibility = View.VISIBLE
        } else {
            binding.tvPostCallReminderInfo.visibility = View.GONE
            binding.chipCancelReminder.visibility = View.GONE
        }
    }

    private fun setupActions(record: CallRecord) {
        val repo = CallerIdApplication.get().repository

        binding.postCallBackdrop.setOnClickListener { finish() }
        binding.btnPostCallClose.setOnClickListener { finish() }

        binding.actionPostCallBack.setOnClickListener {
            if (record.rawNumber.isNotBlank()) {
                CallActionHelper.placeCall(this, record.rawNumber)
            }
            finish()
        }

        binding.actionPostCallSms.setOnClickListener {
            if (record.rawNumber.isNotBlank()) {
                CallActionHelper.openSmsComposer(this, record.rawNumber)
            }
            finish()
        }

        val openContactEditor = View.OnClickListener {
            CallActionHelper.openCreateOrEditContact(this, record.rawNumber, record.displayName)
        }
        binding.actionPostSaveContact.setOnClickListener(openContactEditor)
        binding.ivPostCallEditName.setOnClickListener(openContactEditor)

        binding.actionPostFocusNote.setOnClickListener {
            binding.etPostCallNote.requestFocus()
        }

        binding.actionPostBlockSpam.setOnClickListener {
            val identity = repo.lookupCaller(record.rawNumber)
            if (identity.isBlocked) {
                repo.unblockNumber(record.rawNumber)
                Toast.makeText(this, getString(R.string.detail_toast_unblocked, record.rawNumber), Toast.LENGTH_SHORT).show()
            } else {
                repo.blockNumber(record.rawNumber, identity.displayName)
                repo.reportSpam(record.rawNumber, identity.displayName, getString(R.string.postcall_report_category))
                Toast.makeText(this, R.string.blocked_and_reported_toast, Toast.LENGTH_SHORT).show()
            }
            bindRecord(record)
        }

        binding.chipToggleFavoritePost.setOnClickListener {
            val fav = repo.toggleFavorite(record.rawNumber)
            Toast.makeText(
                this,
                if (fav) R.string.contacts_fav_added else R.string.contacts_fav_removed,
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.chipRemind15m.setOnClickListener {
            scheduleQuickReminder(record, System.currentTimeMillis() + 15 * 60_000L)
        }
        binding.chipRemind1h.setOnClickListener {
            scheduleQuickReminder(record, System.currentTimeMillis() + 60 * 60_000L)
        }
        binding.chipRemindTomorrow.setOnClickListener {
            val cal = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, 9)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
            }
            scheduleQuickReminder(record, cal.timeInMillis)
        }
        binding.chipCancelReminder.setOnClickListener {
            val noteText = binding.etPostCallNote.text?.toString()?.trim().orEmpty()
            scheduledReminderAtMs = null
            CallReminderReceiver.cancelReminder(this, record.id)
            repo.updateCallNote(record.id, noteText, null)
            renderReminderBanner()
            Toast.makeText(this, R.string.calls_reminder_cancelled, Toast.LENGTH_SHORT).show()
        }

        binding.btnSaveNote.setOnClickListener {
            val noteText = binding.etPostCallNote.text?.toString()?.trim().orEmpty()
            repo.updateCallNote(record.id, noteText, scheduledReminderAtMs)
            Toast.makeText(this, R.string.postcall_note_saved, Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun scheduleQuickReminder(record: CallRecord, triggerAtMs: Long) {
        val repo = CallerIdApplication.get().repository
        val noteText = binding.etPostCallNote.text?.toString()?.trim().orEmpty()
        scheduledReminderAtMs = triggerAtMs
        repo.updateCallNote(record.id, noteText, triggerAtMs)
        CallReminderReceiver.scheduleReminder(
            context = this,
            recordId = record.id,
            rawNumber = record.rawNumber,
            displayName = record.displayName,
            note = noteText,
            triggerAtMs = triggerAtMs
        )
        renderReminderBanner()
        Toast.makeText(this, R.string.postcall_reminder_set, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_CALL_RECORD_ID = "extra_call_record_id"
    }
}
