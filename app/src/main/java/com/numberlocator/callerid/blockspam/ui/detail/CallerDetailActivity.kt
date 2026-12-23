package com.numberlocator.callerid.blockspam.ui.detail

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.ads.AdsManager
import com.numberlocator.callerid.blockspam.databinding.ActivityCallerDetailBinding
import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.CallRecordType
import com.numberlocator.callerid.blockspam.domain.model.CallerVerificationStatus
import com.numberlocator.callerid.blockspam.domain.model.LookupSource
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer
import com.numberlocator.callerid.blockspam.service.CallReminderReceiver
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.numberlocator.callerid.blockspam.util.LocaleHelper
import com.numberlocator.callerid.blockspam.util.LocalizedLabels.localizedLabel
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Full-Screen Contact/Caller Profile matching CallApp's ContactDetailsActivity UX.
 */
class CallerDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCallerDetailBinding
    private var isLeavingWithAd = false
    private val rawNumber: String
        get() = intent.getStringExtra(EXTRA_RAW_NUMBER).orEmpty()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCallerDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                navigateBackWithAd()
            }
        })

        setupClicks()
        render()
        AdsManager.showBannerAll(this, binding.frAdsBannerAll)
    }

    override fun onDestroy() {
        AdsManager.destroyBanner(this)
        super.onDestroy()
    }

    private fun navigateBackWithAd() {
        if (isLeavingWithAd) return
        isLeavingWithAd = true
        AdsManager.showInterBack(this) {
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val repo = CallerIdApplication.get().repository
        val settings = repo.settings.value
        val decision = repo.evaluateIncomingCall(rawNumber)
        val id = decision.identity

        val isDanger = id.isSpam || id.isBlocked || decision.shouldBlock
        val isTrusted = !isDanger && (
            id.isSavedContact ||
                id.lookupSource == LookupSource.OFFLINE_DIRECTORY ||
                id.verificationStatus == CallerVerificationStatus.VERIFIED_PASS
            )

        val accentColor = when {
            isDanger -> ContextCompat.getColor(this, R.color.callapp_spam_red)
            isTrusted -> ContextCompat.getColor(this, R.color.callapp_safe_green)
            else -> ContextCompat.getColor(this, R.color.callapp_primary_blue)
        }

        binding.viewProfileTopBg.setBackgroundResource(
            if (isDanger) R.drawable.bg_caller_detail_header_spam else R.drawable.bg_caller_detail_header
        )
        window.statusBarColor = Color.parseColor(if (isDanger) "#D52814" else "#0376BD")
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        binding.tvProfileAvatar.text = id.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        binding.tvProfileAvatar.backgroundTintList = ColorStateList.valueOf(accentColor)
        binding.tvProfileName.text = id.displayName

        if (id.isBlocked || id.isSpam) {
            binding.tvProfileStatusBadge.visibility = View.VISIBLE
            binding.tvProfileStatusBadge.backgroundTintList = ColorStateList.valueOf(accentColor)
            binding.tvProfileStatusBadge.text = if (id.isBlocked) {
                getString(R.string.filter_blocked)
            } else {
                getString(R.string.detail_badge_spam, id.spamScore)
            }
        } else if (id.lookupSource == LookupSource.OFFLINE_DIRECTORY) {
            binding.tvProfileStatusBadge.visibility = View.VISIBLE
            binding.tvProfileStatusBadge.backgroundTintList = ColorStateList.valueOf(accentColor)
            binding.tvProfileStatusBadge.text = getString(R.string.detail_badge_verified)
        } else {
            binding.tvProfileStatusBadge.visibility = View.GONE
        }

        val numLine = if (id.normalizedNumber.isNotBlank() && id.normalizedNumber != id.rawNumber) {
            "${id.rawNumber.ifBlank { getString(R.string.private_number) }}  (${id.normalizedNumber})"
        } else {
            id.rawNumber.ifBlank { getString(R.string.private_number) }
        }
        binding.tvProfileNumber.text = numLine

        val metaParts = buildList {
            if (!id.numberTypeLabel.isNullOrBlank()) add(id.numberTypeLabel)
            if (!id.carrierName.isNullOrBlank()) add(id.carrierName)
            if (!id.regionName.isNullOrBlank()) add(id.regionName)
            if (id.verificationStatus != CallerVerificationStatus.UNKNOWN) {
                add(id.verificationStatus.localizedLabel(this@CallerDetailActivity))
            }
            val redundantCarrierLine = listOfNotNull(id.carrierName, id.regionName, id.numberTypeLabel)
                .joinToString(" • ")
            val altLine = listOfNotNull(id.numberTypeLabel, id.carrierName, id.regionName)
                .joinToString(" • ")
            if (id.subtitle.isNotBlank() &&
                id.subtitle != redundantCarrierLine &&
                id.subtitle != altLine
            ) {
                add(id.subtitle)
            }
        }
        binding.tvProfileMetadata.text = metaParts.distinct().joinToString(" • ")

        val score = id.spamScore.coerceIn(0, 100)
        val showRiskBar = decision.shouldBlock || isDanger || score >= 30
        if (showRiskBar) {
            binding.progressProfileRisk.visibility = View.VISIBLE
            binding.tvProfileScreeningStatus.visibility = View.VISIBLE
            binding.progressProfileRisk.setProgress(score, true)
            binding.progressProfileRisk.setIndicatorColor(accentColor)
            if (decision.shouldBlock) {
                binding.tvProfileScreeningStatus.text = getString(R.string.detail_auto_block_reason, decision.reason)
                binding.tvProfileScreeningStatus.setTextColor(ContextCompat.getColor(this, R.color.callapp_spam_red))
            } else {
                binding.tvProfileScreeningStatus.text = getString(R.string.detail_risk_warning, score)
                binding.tvProfileScreeningStatus.setTextColor(ContextCompat.getColor(this, R.color.caller_warn_amber))
            }
        } else {
            binding.progressProfileRisk.visibility = View.GONE
            binding.tvProfileScreeningStatus.visibility = View.GONE
        }

        if (id.heuristicSignals.isNotEmpty()) {
            binding.tvProfileSignals.visibility = View.VISIBLE
            binding.tvProfileSignals.text = getString(R.string.detail_signals_prefix, id.heuristicSignals.joinToString(" • "))
        } else {
            binding.tvProfileSignals.visibility = View.GONE
        }

        val isFav = repo.isFavorite(rawNumber)
        binding.btnProfileSaveOrFav.setImageResource(
            if (isFav) R.drawable.ic_star_filled_24 else R.drawable.ic_star_outline_24
        )
        binding.btnProfileSaveOrFav.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(
                this,
                if (isFav) R.color.caller_warn_amber else R.color.callapp_primary_blue
            )
        )
        binding.tvProfileFavLabel.text = getString(if (isFav) R.string.action_favorited else R.string.action_favorite)

        if (id.isBlocked) {
            binding.tvProfileBlockLabel.text = getString(R.string.action_unblock)
            binding.tvProfileBlockLabel.setTextColor(ContextCompat.getColor(this, R.color.callapp_safe_green))
            binding.btnProfileBlock.imageTintList = ContextCompat.getColorStateList(this, R.color.callapp_safe_green)
        } else {
            binding.tvProfileBlockLabel.text = getString(R.string.action_block)
            binding.tvProfileBlockLabel.setTextColor(ContextCompat.getColor(this, R.color.callapp_spam_red))
            binding.btnProfileBlock.imageTintList = ContextCompat.getColorStateList(this, R.color.callapp_spam_red)
        }

        val isUserSpam = repo.spamEntries.value.any {
            it.userReported && PhoneNormalizer.isSameNumber(
                it.rawNumber,
                rawNumber,
                settings.defaultCountryCode,
                settings.defaultRegionCode
            )
        }
        binding.btnProfileSpamToggle.text = getString(if (isUserSpam) R.string.action_remove_spam else R.string.action_report_spam)

        val isPrivateNum = PhoneNormalizer.isPrivateOrHidden(rawNumber)
        binding.cardProfileNotesAndTools.visibility = if (isPrivateNum) View.GONE else View.VISIBLE
        if (!isPrivateNum) {
            binding.etProfileNote.setText(repo.getCallerNote(rawNumber))
            binding.chipProfileIncognito.isChecked = repo.isIncognito(rawNumber)
            val assignedSlot = repo.speedDialMap.value.entries.firstOrNull {
                PhoneNormalizer.isSameNumber(
                    it.value.rawNumber,
                    rawNumber,
                    settings.defaultCountryCode,
                    settings.defaultRegionCode
                )
            }?.key
            binding.chipProfileSpeedDial.text = if (assignedSlot != null) {
                getString(R.string.detail_chip_speed_dial_slot, assignedSlot)
            } else {
                getString(R.string.detail_chip_speed_dial)
            }
        }

        renderMessagingApps(id.normalizedNumber)
        renderHistory()
    }

    private fun renderMessagingApps(normalizedE164: String) {
        if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) {
            binding.cardProfileMessaging.visibility = View.GONE
            return
        }
        val apps = CallActionHelper.getInstalledMessagingApps(this)
        if (apps.isEmpty()) {
            binding.cardProfileMessaging.visibility = View.GONE
            return
        }
        binding.cardProfileMessaging.visibility = View.VISIBLE
        binding.profileMessagingButtonsRow.removeAllViews()
        apps.forEach { target ->
            val btn = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = target.label
                textSize = 12f
                cornerRadius = (10 * resources.displayMetrics.density).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (8 * resources.displayMetrics.density).toInt()
                }
                setOnClickListener {
                    CallActionHelper.openMessagingApp(this@CallerDetailActivity, target, rawNumber, normalizedE164)
                }
            }
            binding.profileMessagingButtonsRow.addView(btn)
        }
    }

    private fun renderHistory() {
        val repo = CallerIdApplication.get().repository
        val s = repo.settings.value
        val matching = repo.callHistory.value.filter { record ->
            if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) {
                PhoneNormalizer.isPrivateOrHidden(record.rawNumber)
            } else {
                PhoneNormalizer.isSameNumber(record.rawNumber, rawNumber, s.defaultCountryCode, s.defaultRegionCode)
            }
        }.take(10)

        if (matching.isEmpty()) {
            binding.cardProfileHistory.visibility = View.GONE
            return
        }

        binding.cardProfileHistory.visibility = View.VISIBLE
        val fmt = SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.getDefault())
        binding.tvProfileHistoryLines.text = matching.joinToString("\n") { r ->
            val dur = if (r.durationSeconds > 0) " (${getString(R.string.duration_secs, r.durationSeconds)})" else ""
            val noteText = if (r.note.isNotBlank()) " — \"${r.note}\"" else ""
            "• ${fmt.format(Date(r.timestampMs))} • ${r.callType.localizedLabel(this)}$dur$noteText"
        }
    }

    private fun setupClicks() {
        val repo = CallerIdApplication.get().repository

        binding.btnProfileBack.setOnClickListener { navigateBackWithAd() }

        binding.btnProfileOverflow.setOnClickListener {
            val id = repo.lookupCaller(rawNumber)
            val items = arrayOf(
                getString(R.string.action_copy_number),
                getString(R.string.action_share_number),
                getString(R.string.action_save_edit_contact)
            )
            MaterialAlertDialogBuilder(this)
                .setItems(items) { _, which ->
                    when (which) {
                        0 -> CallActionHelper.copyToClipboard(this, getString(R.string.label_phone), rawNumber)
                        1 -> CallActionHelper.shareContactNumber(this, id.displayName, rawNumber)
                        2 -> CallActionHelper.openCreateOrEditContact(this, rawNumber, id.displayName)
                    }
                }
                .show()
        }

        binding.btnProfileCall.setOnClickListener {
            if (rawNumber.isNotBlank()) {
                CallActionHelper.placeCall(this, rawNumber)
            }
        }

        binding.btnProfileSms.setOnClickListener {
            if (rawNumber.isNotBlank()) {
                CallActionHelper.openSmsComposer(this, rawNumber)
            }
        }

        binding.btnProfileSaveOrFav.setOnClickListener {
            if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) return@setOnClickListener
            val fav = repo.toggleFavorite(rawNumber)
            Toast.makeText(
                this,
                if (fav) R.string.contacts_fav_added else R.string.contacts_fav_removed,
                Toast.LENGTH_SHORT
            ).show()
            render()
        }

        binding.btnProfileBlock.setOnClickListener {
            if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) {
                Toast.makeText(this, R.string.detail_err_block_private, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val currentId = repo.lookupCaller(rawNumber)
            if (currentId.isBlocked) {
                repo.unblockNumber(rawNumber)
                Toast.makeText(this, getString(R.string.detail_toast_unblocked, rawNumber), Toast.LENGTH_SHORT).show()
            } else {
                repo.blockNumber(rawNumber, currentId.displayName)
                Toast.makeText(this, getString(R.string.detail_toast_blocked, rawNumber), Toast.LENGTH_SHORT).show()
            }
            render()
        }

        binding.btnProfileSpamToggle.setOnClickListener {
            if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) return@setOnClickListener
            val settings = repo.settings.value
            val isUserSpam = repo.spamEntries.value.any {
                it.userReported && PhoneNormalizer.isSameNumber(
                    it.rawNumber,
                    rawNumber,
                    settings.defaultCountryCode,
                    settings.defaultRegionCode
                )
            }
            if (isUserSpam) {
                repo.clearUserSpamReport(rawNumber)
                Toast.makeText(this, R.string.detail_toast_spam_removed, Toast.LENGTH_SHORT).show()
            } else {
                val id = repo.lookupCaller(rawNumber)
                repo.reportSpam(rawNumber, id.displayName, id.category ?: getString(R.string.detail_report_category))
                Toast.makeText(this, getString(R.string.detail_toast_spam_reported, rawNumber), Toast.LENGTH_SHORT).show()
            }
            render()
        }

        binding.btnProfileSaveNote.setOnClickListener {
            val noteText = binding.etProfileNote.text?.toString().orEmpty()
            repo.saveOrAddCallerNote(rawNumber, noteText)
            Toast.makeText(this, R.string.detail_toast_note_saved, Toast.LENGTH_SHORT).show()
            renderHistory()
        }

        binding.chipProfileSaveContact.setOnClickListener {
            val id = repo.lookupCaller(rawNumber)
            CallActionHelper.openCreateOrEditContact(this, rawNumber, id.displayName)
        }

        binding.chipProfileIncognito.setOnClickListener {
            val priv = repo.toggleIncognito(rawNumber)
            Toast.makeText(
                this,
                if (priv) R.string.detail_toast_incognito_on else R.string.detail_toast_incognito_off,
                Toast.LENGTH_SHORT
            ).show()
            render()
        }

        binding.chipProfileRemind.setOnClickListener { showReminderPicker() }
        binding.chipProfileSpeedDial.setOnClickListener { showSpeedDialPicker() }
    }

    private fun showReminderPicker() {
        val repo = CallerIdApplication.get().repository
        val identity = repo.lookupCaller(rawNumber)
        val options = arrayOf(
            getString(R.string.detail_remind_15m),
            getString(R.string.detail_remind_1h),
            getString(R.string.detail_remind_3h),
            getString(R.string.detail_remind_tomorrow)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.detail_remind_title, identity.displayName))
            .setItems(options) { _, which ->
                val triggerAt = when (which) {
                    0 -> System.currentTimeMillis() + 15 * 60_000L
                    1 -> System.currentTimeMillis() + 60 * 60_000L
                    2 -> System.currentTimeMillis() + 3 * 60 * 60_000L
                    else -> Calendar.getInstance().apply {
                        add(Calendar.DAY_OF_YEAR, 1)
                        set(Calendar.HOUR_OF_DAY, 9)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                    }.timeInMillis
                }
                val s = repo.settings.value
                val latest = repo.callHistory.value.firstOrNull {
                    PhoneNormalizer.isSameNumber(it.rawNumber, rawNumber, s.defaultCountryCode, s.defaultRegionCode)
                }
                val targetId = latest?.id ?: UUID.randomUUID().toString()
                if (latest != null) {
                    repo.updateCallNote(targetId, latest.note, triggerAt)
                } else {
                    repo.recordCallEvent(
                        CallRecord(
                            id = targetId,
                            rawNumber = rawNumber,
                            displayName = identity.displayName,
                            callType = CallRecordType.MISSED,
                            timestampMs = System.currentTimeMillis(),
                            durationSeconds = 0,
                            isSpam = identity.isSpam,
                            note = getString(R.string.detail_remind_default_note),
                            reminderAtMs = triggerAt
                        )
                    )
                }
                CallReminderReceiver.scheduleReminder(
                    context = this,
                    recordId = targetId,
                    rawNumber = rawNumber,
                    displayName = identity.displayName,
                    note = latest?.note.orEmpty(),
                    triggerAtMs = triggerAt
                )
                Toast.makeText(this, R.string.detail_remind_set_toast, Toast.LENGTH_SHORT).show()
                renderHistory()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showSpeedDialPicker() {
        val repo = CallerIdApplication.get().repository
        val slots = (2..9).toList()
        val currentMap = repo.speedDialMap.value
        val items = slots.map { d ->
            val existing = currentMap[d]
            if (existing != null) getString(R.string.detail_speed_dial_slot_used, d, existing.displayName)
            else getString(R.string.detail_speed_dial_slot_free, d)
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.detail_speed_dial_picker_title, rawNumber))
            .setItems(items) { _, which ->
                val digit = slots[which]
                val name = repo.lookupCaller(rawNumber).displayName
                repo.assignSpeedDial(digit, rawNumber, name)
                Toast.makeText(this, getString(R.string.main_speed_dial_assigned_toast, digit, name), Toast.LENGTH_SHORT).show()
                render()
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    companion object {
        private const val EXTRA_RAW_NUMBER = "extra_raw_number"

        fun createIntent(context: Context, rawNumber: String): Intent {
            return Intent(context, CallerDetailActivity::class.java).apply {
                putExtra(EXTRA_RAW_NUMBER, rawNumber)
            }
        }
    }
}
