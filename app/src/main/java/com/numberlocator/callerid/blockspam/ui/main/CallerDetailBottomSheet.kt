package com.numberlocator.callerid.blockspam.ui.main

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.databinding.SheetCallerDetailBinding
import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.CallRecordType
import com.numberlocator.callerid.blockspam.domain.model.CallerVerificationStatus
import com.numberlocator.callerid.blockspam.domain.model.LookupSource
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer
import com.numberlocator.callerid.blockspam.service.CallReminderReceiver
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Rich BottomSheet for caller inspection, risk meter, local actions, messaging apps & per-number history.
 */
class CallerDetailBottomSheet : BottomSheetDialogFragment() {

    private var _binding: SheetCallerDetailBinding? = null
    private val binding get() = _binding!!

    private val rawNumber: String
        get() = arguments?.getString(ARG_RAW_NUMBER).orEmpty()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = SheetCallerDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        render()
        setupClicks()
    }

    private fun render() {
        val ctx = requireContext()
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

        binding.tvDetailName.text = id.displayName
        val normalizedSuffix = if (id.normalizedNumber.isNotBlank() && id.normalizedNumber != id.rawNumber) {
            " • ${id.normalizedNumber}"
        } else ""
        binding.tvDetailNumber.text = "${id.rawNumber.ifBlank { getString(R.string.private_number) }}$normalizedSuffix"
        binding.tvDetailAvatar.text = id.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"

        val accentColor = when {
            isDanger -> ContextCompat.getColor(ctx, R.color.callapp_spam_red)
            isTrusted -> ContextCompat.getColor(ctx, R.color.callapp_safe_green)
            else -> ContextCompat.getColor(ctx, R.color.callapp_primary_blue)
        }
        val softBgColor = when {
            isDanger -> ContextCompat.getColor(ctx, R.color.callapp_spam_soft)
            isTrusted -> ContextCompat.getColor(ctx, R.color.callapp_safe_soft)
            else -> ContextCompat.getColor(ctx, R.color.callapp_primary_soft)
        }

        binding.cardDetailHero.backgroundTintList = android.content.res.ColorStateList.valueOf(softBgColor)
        binding.tvDetailAvatar.backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor)
        binding.tvDetailStatusPill.setTextColor(accentColor)
        binding.tvDetailStatusPill.backgroundTintList = ContextCompat.getColorStateList(ctx, R.color.callapp_card_bg)
        binding.tvDetailStatusPill.text = when {
            id.isBlocked -> "Đã chặn"
            id.isSpam -> "Cảnh báo Spam • ${id.spamScore}%"
            id.isSavedContact -> "Liên hệ trong danh bạ"
            id.lookupSource == LookupSource.OFFLINE_DIRECTORY -> "Danh bạ chính thức"
            else -> id.lookupSource.displayLabel
        }

        val score = id.spamScore.coerceIn(0, 100)
        binding.progressDetailRisk.setProgress(score, true)
        binding.progressDetailRisk.setIndicatorColor(accentColor)
        binding.tvDetailRiskScore.text = if (score > 0) "$score%" else "An toàn (0%)"
        binding.tvDetailRiskScore.setTextColor(accentColor)

        val metaLines = buildList {
            add("Nguồn nhận diện: ${id.lookupSource.displayLabel}")
            if (!id.regionName.isNullOrBlank()) add("Khu vực: ${id.regionName}")
            if (!id.carrierName.isNullOrBlank()) add("Nhà mạng gốc: ${id.carrierName}")
            if (!id.numberTypeLabel.isNullOrBlank()) add("Loại số: ${id.numberTypeLabel}")
            if (id.verificationStatus != CallerVerificationStatus.UNKNOWN) {
                add("Xác thực STIR/SHAKEN: ${id.verificationStatus.displayLabel}")
            }
            if (id.subtitle.isNotBlank()) add("Mô tả: ${id.subtitle}")
        }
        binding.tvDetailMetadataLines.text = metaLines.joinToString("\n")

        if (decision.shouldBlock) {
            binding.tvDetailScreeningStatus.text = "Trạng thái lọc: TỰ ĐỘNG CHẶN (${decision.reason})"
            binding.tvDetailScreeningStatus.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_spam_red))
        } else {
            binding.tvDetailScreeningStatus.text = "Trạng thái lọc: Cho phép đổ chuông"
            binding.tvDetailScreeningStatus.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_safe_green))
        }

        if (id.heuristicSignals.isNotEmpty()) {
            binding.tvDetailSignals.visibility = View.VISIBLE
            binding.tvDetailSignals.text = "Tín hiệu phân tích: ${id.heuristicSignals.joinToString(" • ")}"
        } else {
            binding.tvDetailSignals.visibility = View.GONE
        }

        if (id.isBlocked) {
            binding.tvDetailBlockLabel.text = "Bỏ chặn"
            binding.tvDetailBlockLabel.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_safe_green))
            binding.ivDetailBlockIcon.imageTintList = ContextCompat.getColorStateList(ctx, R.color.callapp_safe_green)
        } else {
            binding.tvDetailBlockLabel.text = "Chặn số"
            binding.tvDetailBlockLabel.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_spam_red))
            binding.ivDetailBlockIcon.imageTintList = ContextCompat.getColorStateList(ctx, R.color.callapp_spam_red)
        }

        val isUserReportedSpam = repo.spamEntries.value.any {
            it.userReported && PhoneNormalizer.isSameNumber(
                it.rawNumber,
                rawNumber,
                settings.defaultCountryCode,
                settings.defaultRegionCode
            )
        }
        binding.tvDetailSpamLabel.text = if (isUserReportedSpam) "Gỡ Spam" else "Báo Spam"

        val isPrivateNum = PhoneNormalizer.isPrivateOrHidden(rawNumber)
        binding.chipDetailFavorite.visibility = if (isPrivateNum) View.GONE else View.VISIBLE
        binding.chipDetailIncognito.visibility = if (isPrivateNum) View.GONE else View.VISIBLE
        binding.chipDetailSpeedDial.visibility = if (isPrivateNum) View.GONE else View.VISIBLE
        binding.chipDetailSaveContact.visibility = if (isPrivateNum) View.GONE else View.VISIBLE
        binding.chipDetailFavorite.isChecked = repo.isFavorite(rawNumber)
        binding.chipDetailIncognito.isChecked = repo.isIncognito(rawNumber)

        val assignedSlot = repo.speedDialMap.value.entries.firstOrNull {
            PhoneNormalizer.isSameNumber(
                it.value.rawNumber,
                rawNumber,
                settings.defaultCountryCode,
                settings.defaultRegionCode
            )
        }?.key
        binding.chipDetailSpeedDial.text = if (assignedSlot != null) {
            "Phím nhanh #$assignedSlot"
        } else {
            "Gán phím nhanh"
        }

        renderInstalledMessagingApps(id.normalizedNumber)
        renderNumberHistory()
        val isPriv = PhoneNormalizer.isPrivateOrHidden(rawNumber)
        binding.detailNoteCard.visibility = if (isPriv) View.GONE else View.VISIBLE
        if (!isPriv) {
            binding.etDetailNote.setText(repo.getCallerNote(rawNumber))
        }
    }

    private fun renderInstalledMessagingApps(normalizedNumber: String) {
        val ctx = requireContext()
        val isPrivateNum = PhoneNormalizer.isPrivateOrHidden(rawNumber)
        val apps = if (isPrivateNum) emptyList() else CallActionHelper.getInstalledMessagingApps(ctx)
        if (apps.isEmpty()) {
            binding.detailMessagingSection.visibility = View.GONE
            return
        }
        binding.detailMessagingSection.visibility = View.VISIBLE
        binding.detailMessagingButtonsRow.removeAllViews()
        apps.forEach { target ->
            val btn = MaterialButton(
                ctx,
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
                    CallActionHelper.openMessagingApp(ctx, target, rawNumber, normalizedNumber)
                }
            }
            binding.detailMessagingButtonsRow.addView(btn)
        }
    }

    private fun renderNumberHistory() {
        val repo = CallerIdApplication.get() .repository
        val s = repo.settings.value
        val matching = repo.callHistory.value.filter { record ->
            if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) {
                PhoneNormalizer.isPrivateOrHidden(record.rawNumber)
            } else {
                PhoneNormalizer.isSameNumber(record.rawNumber, rawNumber, s.defaultCountryCode, s.defaultRegionCode)
            }
        }.take(6)

        if (matching.isEmpty()) {
            binding.detailHistoryCard.visibility = View.GONE
            return
        }

        binding.detailHistoryCard.visibility = View.VISIBLE
        val fmt = SimpleDateFormat("HH:mm dd/MM", Locale.getDefault())
        binding.tvDetailHistoryLines.text = matching.joinToString("\n") { r ->
            val dur = if (r.durationSeconds > 0) " (${r.durationSeconds}s)" else ""
            val notePart = if (r.note.isNotBlank()) " — \"${r.note}\"" else ""
            "• ${fmt.format(Date(r.timestampMs))} • ${r.callType.displayLabel}$dur$notePart"
        }
    }

    private fun setupClicks() {
        val repo = CallerIdApplication.get().repository

        binding.btnDetailCall.setOnClickListener {
            if (rawNumber.isNotBlank()) {
                CallActionHelper.placeCall(requireActivity(), rawNumber)
            }
            dismiss()
        }

        binding.btnDetailSms.setOnClickListener {
            if (rawNumber.isNotBlank()) {
                CallActionHelper.openSmsComposer(requireContext(), rawNumber)
            }
            dismiss()
        }

        binding.btnDetailBlock.setOnClickListener {
            if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) {
                Toast.makeText(requireContext(), "Không thể chặn số ẩn danh trực tiếp theo số", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val currentId = repo.lookupCaller(rawNumber)
            if (currentId.isBlocked) {
                repo.unblockNumber(rawNumber)
                Toast.makeText(requireContext(), "Đã bỏ chặn $rawNumber", Toast.LENGTH_SHORT).show()
            } else {
                repo.blockNumber(rawNumber, currentId.displayName)
                Toast.makeText(requireContext(), "Đã thêm $rawNumber vào danh sách chặn", Toast.LENGTH_SHORT).show()
            }
            render()
        }

        binding.btnDetailSpam.setOnClickListener {
            if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) return@setOnClickListener
            val settings = repo.settings.value
            val isUserReported = repo.spamEntries.value.any {
                it.userReported && PhoneNormalizer.isSameNumber(
                    it.rawNumber,
                    rawNumber,
                    settings.defaultCountryCode,
                    settings.defaultRegionCode
                )
            }
            if (isUserReported) {
                repo.clearUserSpamReport(rawNumber)
                Toast.makeText(requireContext(), "Đã gỡ báo cáo Spam cho $rawNumber", Toast.LENGTH_SHORT).show()
            } else {
                val id = repo.lookupCaller(rawNumber)
                repo.reportSpam(rawNumber, id.displayName, id.category ?: "Báo cáo từ người dùng")
                Toast.makeText(requireContext(), "Đã báo cáo $rawNumber là Spam", Toast.LENGTH_SHORT).show()
            }
            render()
        }

        binding.chipDetailCopy.setOnClickListener {
            CallActionHelper.copyToClipboard(requireContext(), "Phone", rawNumber)
        }

        binding.chipDetailShare.setOnClickListener {
            val id = repo.lookupCaller(rawNumber)
            CallActionHelper.shareContactNumber(requireContext(), id.displayName, rawNumber)
        }

        binding.chipDetailSaveContact.setOnClickListener {
            val id = repo.lookupCaller(rawNumber)
            CallActionHelper.openCreateOrEditContact(requireContext(), rawNumber, id.displayName)
        }

        binding.chipDetailFavorite.setOnClickListener {
            val fav = repo.toggleFavorite(rawNumber)
            Toast.makeText(
                requireContext(),
                if (fav) "Đã thêm vào Yêu thích" else "Đã bỏ khỏi Yêu thích",
                Toast.LENGTH_SHORT
            ).show()
            render()
        }

        binding.chipDetailIncognito.setOnClickListener {
            val priv = repo.toggleIncognito(rawNumber)
            Toast.makeText(
                requireContext(),
                if (priv) "Đã bật Riêng tư: không lưu lịch sử với số này" else "Đã tắt Riêng tư",
                Toast.LENGTH_SHORT
            ).show()
            render()
        }

        binding.chipDetailReminder.setOnClickListener {
            showReminderPickerDialog()
        }

        binding.chipDetailSpeedDial.setOnClickListener {
            showAssignSpeedDialPicker()
        }

        binding.btnSaveDetailNote.setOnClickListener {
            val noteText = binding.etDetailNote.text?.toString().orEmpty()
            repo.saveOrAddCallerNote(rawNumber, noteText)
            Toast.makeText(requireContext(), "Đã lưu ghi chú", Toast.LENGTH_SHORT).show()
            renderNumberHistory()
        }
    }

    private fun showReminderPickerDialog() {
        if (PhoneNormalizer.isPrivateOrHidden(rawNumber)) return
        val repo = CallerIdApplication.get().repository
        val identity = repo.lookupCaller(rawNumber)
        val options = arrayOf("Sau 15 phút", "Sau 1 giờ", "Sau 3 giờ", "9:00 sáng mai")
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Hẹn nhắc gọi lại ${identity.displayName}")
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
                val latestRecord = repo.callHistory.value.firstOrNull {
                    PhoneNormalizer.isSameNumber(it.rawNumber, rawNumber, s.defaultCountryCode, s.defaultRegionCode)
                }
                val targetId = latestRecord?.id ?: UUID.randomUUID().toString()
                if (latestRecord != null) {
                    repo.updateCallNote(targetId, latestRecord.note, triggerAt)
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
                            note = "Nhắc gọi lại",
                            reminderAtMs = triggerAt
                        )
                    )
                }
                CallReminderReceiver.scheduleReminder(
                    context = requireContext(),
                    recordId = targetId,
                    rawNumber = rawNumber,
                    displayName = identity.displayName,
                    note = latestRecord?.note.orEmpty(),
                    triggerAtMs = triggerAt
                )
                Toast.makeText(requireContext(), "Đã đặt lịch nhắc gọi lại", Toast.LENGTH_SHORT).show()
                renderNumberHistory()
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showAssignSpeedDialPicker() {
        val repo = CallerIdApplication.get().repository
        val slots = (2..9).toList()
        val currentMap = repo.speedDialMap.value
        val items = slots.map { d ->
            val existing = currentMap[d]
            if (existing != null) "Phím $d (đang gán: ${existing.displayName})" else "Phím $d (Trống)"
        }.toTypedArray()

        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Gán quay số nhanh cho $rawNumber")
            .setItems(items) { _, which ->
                val digit = slots[which]
                val name = repo.lookupCaller(rawNumber).displayName
                repo.assignSpeedDial(digit, rawNumber, name)
                Toast.makeText(requireContext(), "Đã gán phím $digit cho $name", Toast.LENGTH_SHORT).show()
                render()
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_RAW_NUMBER = "raw_number"

        fun newInstance(rawNumber: String): CallerDetailBottomSheet {
            return CallerDetailBottomSheet().apply {
                arguments = Bundle().apply { putString(ARG_RAW_NUMBER, rawNumber) }
            }
        }
    }
}
