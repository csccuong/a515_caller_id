package com.numberlocator.callerid.blockspam.ui.main

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.databinding.SheetDialpadBinding
import com.numberlocator.callerid.blockspam.domain.model.DeviceContact
import com.numberlocator.callerid.blockspam.domain.usecase.T9SearchHelper
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Interactive T9 multi-match, International (+), DTMF Feedback & Speed Dial (2–9) Dialpad BottomSheet.
 */
class DialpadBottomSheet : BottomSheetDialogFragment() {

    private var _binding: SheetDialpadBinding? = null
    private val binding get() = _binding!!

    private var searchableEntries: List<DeviceContact> = emptyList()
    private lateinit var t9Adapter: T9MatchAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = SheetDialpadBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.etDialDisplay.showSoftInputOnFocus = false

        val app = CallerIdApplication.get()
        val settings = app.repository.settings.value
        val contacts = app.contactsDataSource.loadAllContacts(
            defaultCountryCode = settings.defaultCountryCode,
            defaultRegionCode = settings.defaultRegionCode
        )
        searchableEntries = T9SearchHelper.buildSearchableEntries(
            contacts = contacts,
            history = app.repository.callHistory.value,
            defaultCountryCode = settings.defaultCountryCode,
            defaultRegionCode = settings.defaultRegionCode
        )

        t9Adapter = T9MatchAdapter(
            onRowClick = { entry ->
                dismiss()
                (activity as? MainActivity)?.showLookupDialog(entry.phoneNumber)
            },
            onDialClick = { entry ->
                CallActionHelper.placeCall(requireActivity(), entry.phoneNumber)
                dismiss()
            }
        )
        binding.rvT9Matches.layoutManager = LinearLayoutManager(requireContext())
        binding.rvT9Matches.adapter = t9Adapter

        val initialDigits = arguments?.getString(ARG_INITIAL_NUMBER).orEmpty()
        if (initialDigits.isNotEmpty()) {
            binding.etDialDisplay.setText(initialDigits)
            binding.etDialDisplay.setSelection(initialDigits.length)
            updateT9Match()
        }

        setupKeypad()
        setupActions()
    }

    private fun setupKeypad() {
        val keys = listOf(
            binding.dialKey1 to "1",
            binding.dialKey2 to "2",
            binding.dialKey3 to "3",
            binding.dialKey4 to "4",
            binding.dialKey5 to "5",
            binding.dialKey6 to "6",
            binding.dialKey7 to "7",
            binding.dialKey8 to "8",
            binding.dialKey9 to "9",
            binding.dialKeyStar to "*",
            binding.dialKey0 to "0",
            binding.dialKeyHash to "#"
        )
        keys.forEach { (keyView, token) ->
            keyView.setOnClickListener {
                val s = CallerIdApplication.get().repository.settings.value
                CallActionHelper.playKeyFeedback(requireContext(), token[0], s.dialPadTones, s.dialPadVibrate)
                appendToken(token)
            }
        }

        binding.dialKey0.setOnLongClickListener {
            val s = CallerIdApplication.get().repository.settings.value
            CallActionHelper.playKeyFeedback(requireContext(), '0', false, s.dialPadVibrate)
            appendToken("+")
            true
        }

        val speedDialKeys = listOf(
            binding.dialKey2 to 2,
            binding.dialKey3 to 3,
            binding.dialKey4 to 4,
            binding.dialKey5 to 5,
            binding.dialKey6 to 6,
            binding.dialKey7 to 7,
            binding.dialKey8 to 8,
            binding.dialKey9 to 9
        )
        speedDialKeys.forEach { (keyView, digit) ->
            keyView.setOnLongClickListener {
                handleSpeedDialLongPress(digit)
                true
            }
        }

        binding.btnDialBackspace.setOnClickListener {
            val current = binding.etDialDisplay.text?.toString().orEmpty()
            if (current.isNotEmpty()) {
                val updated = current.dropLast(1)
                binding.etDialDisplay.setText(updated)
                binding.etDialDisplay.setSelection(updated.length)
                updateT9Match()
            }
        }
        binding.btnDialBackspace.setOnLongClickListener {
            binding.etDialDisplay.setText("")
            updateT9Match()
            true
        }
    }

    private fun handleSpeedDialLongPress(digit: Int) {
        val repo = CallerIdApplication.get().repository
        val s = repo.settings.value
        CallActionHelper.playKeyFeedback(requireContext(), '0' + digit, false, s.dialPadVibrate)

        val currentInput = binding.etDialDisplay.text?.toString()?.trim().orEmpty()
        if (currentInput.isNotEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Gán phím nhanh $digit?")
                .setMessage("Lưu số '$currentInput' vào phím quay số nhanh $digit?")
                .setPositiveButton("Gán phím $digit") { _, _ ->
                    val resolvedName = repo.lookupCaller(currentInput).displayName
                    repo.assignSpeedDial(digit, currentInput, resolvedName)
                    Toast.makeText(requireContext(), "Đã gán phím $digit cho $resolvedName", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Hủy", null)
                .show()
            return
        }

        val entry = repo.getSpeedDial(digit)
        if (entry != null) {
            Toast.makeText(requireContext(), "Quay số nhanh $digit: ${entry.displayName}", Toast.LENGTH_SHORT).show()
            CallActionHelper.placeCall(requireActivity(), entry.rawNumber)
            dismiss()
        } else {
            Toast.makeText(
                requireContext(),
                "Phím $digit chưa gán quay số nhanh (vào Danh bạ → Quay số nhanh để cài đặt)",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun appendToken(token: String) {
        val updated = binding.etDialDisplay.text?.toString().orEmpty() + token
        binding.etDialDisplay.setText(updated)
        binding.etDialDisplay.setSelection(updated.length)
        updateT9Match()
    }

    private fun updateT9Match() {
        val rawQuery = binding.etDialDisplay.text?.toString()?.trim().orEmpty()
        val matches = T9SearchHelper.filterMatches(searchableEntries, rawQuery, limit = 3)
        t9Adapter.submit(matches)
        binding.rvT9Matches.visibility = if (matches.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun setupActions() {
        binding.btnDialCallNow.setOnClickListener {
            val number = binding.etDialDisplay.text?.toString()?.trim().orEmpty()
            if (number.isBlank()) {
                Toast.makeText(requireContext(), "Vui lòng nhập số điện thoại", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            CallActionHelper.placeCall(requireActivity(), number)
            dismiss()
        }

        binding.btnDialLookup.setOnClickListener {
            val number = binding.etDialDisplay.text?.toString()?.trim().orEmpty()
            if (number.isBlank()) {
                Toast.makeText(requireContext(), "Nhập số cần tra cứu Caller ID", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            dismiss()
            (activity as? MainActivity)?.showLookupDialog(number)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_INITIAL_NUMBER = "initial_number"

        fun newInstance(initialNumber: String = ""): DialpadBottomSheet {
            return DialpadBottomSheet().apply {
                arguments = Bundle().apply { putString(ARG_INITIAL_NUMBER, initialNumber) }
            }
        }
    }
}
