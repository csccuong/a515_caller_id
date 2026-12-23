package com.numberlocator.callerid.blockspam.ui.main

import android.Manifest
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.databinding.FragmentCallsBinding
import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.CallRecordType
import com.numberlocator.callerid.blockspam.domain.usecase.CallHistoryHelper
import com.numberlocator.callerid.blockspam.domain.usecase.MergedCallGroup
import com.numberlocator.callerid.blockspam.service.CallReminderReceiver
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CallsFragment : Fragment() {

    private enum class CallFilter { ALL, MISSED, BLOCKED, SPAM, REMINDERS }

    private var _binding: FragmentCallsBinding? = null
    private val binding get() = _binding!!

    private val sharedViewModel: MainSearchViewModel by activityViewModels()
    private lateinit var adapter: CallRecordAdapter
    private var latestHistory: List<CallRecord> = emptyList()
    private var currentFilter = CallFilter.ALL
    private var currentQuery: String = ""
    private var suppressNextFilterInter = false

    private val requestCallLogLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        syncAndRefreshPermissionCard()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCallsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        adapter = CallRecordAdapter(
            onClick = { group ->
                (activity as? MainActivity)?.showLookupDialog(group.primary.rawNumber)
            },
            onLongClick = { group ->
                showCallRowActions(group)
            }
        )
        binding.rvCallHistory.layoutManager = LinearLayoutManager(requireContext())
        binding.rvCallHistory.adapter = adapter

        binding.chipGroupCallFilters.setOnCheckedStateChangeListener { _, checkedIds ->
            val nextFilter = when (checkedIds.firstOrNull()) {
                R.id.chipFilterMissed -> CallFilter.MISSED
                R.id.chipFilterBlocked -> CallFilter.BLOCKED
                R.id.chipFilterSpam -> CallFilter.SPAM
                R.id.chipFilterReminders -> CallFilter.REMINDERS
                else -> CallFilter.ALL
            }
            if (nextFilter == currentFilter) return@setOnCheckedStateChangeListener
            val applyAction = {
                if (isAdded && _binding != null) {
                    currentFilter = nextFilter
                    applyFilter()
                }
            }
            if (suppressNextFilterInter) {
                suppressNextFilterInter = false
                applyAction()
            } else {
                (activity as? MainActivity)?.runWithInterHome(applyAction) ?: applyAction()
            }
        }

        binding.cardCallInsights.setOnClickListener {
            MainDialogsHelper.showInsightsDialog(requireContext())
        }

        binding.btnToggleMergeCalls.setOnClickListener {
            val repo = CallerIdApplication.get().repository
            repo.updateSettings { it.copy(mergeCallLogs = !it.mergeCallLogs) }
        }

        binding.btnRequestCallLogPerm.setOnClickListener {
            requestCallLogLauncher.launch(Manifest.permission.READ_CALL_LOG)
        }

        binding.btnImportDeviceCallLog.setOnClickListener {
            val app = CallerIdApplication.get()
            if (!app.contactsDataSource.hasCallLogPermission()) {
                requestCallLogLauncher.launch(Manifest.permission.READ_CALL_LOG)
                return@setOnClickListener
            }
            viewLifecycleOwner.lifecycleScope.launch {
                val addedCount = withContext(Dispatchers.IO) {
                    app.repository.syncDeviceCallLogs()
                }
                if (!isAdded) return@launch
                val msg = if (addedCount > 0) {
                    getString(R.string.calls_sync_added, addedCount)
                } else {
                    getString(R.string.calls_sync_up_to_date)
                }
                Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
            }
        }

        observeHistoryAndSettings()
    }

    override fun onResume() {
        super.onResume()
        syncAndRefreshPermissionCard()
    }

    private fun syncAndRefreshPermissionCard() {
        val app = CallerIdApplication.get()
        val hasPerm = app.contactsDataSource.hasCallLogPermission()
        binding.callLogPermissionCard.visibility = if (hasPerm) View.GONE else View.VISIBLE
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            app.syncManager.refreshRegistrations()
            if (hasPerm) {
                app.repository.syncDeviceCallLogs()
                app.contactsDataSource.markMissedCallsSeen()
            }
        }
    }

    private fun observeHistoryAndSettings() {
        val app = CallerIdApplication.get()
        val repo = app.repository
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    app.syncManager.contactsSyncTick.collect { tick ->
                        if (tick > 0L) {
                            withContext(Dispatchers.IO) {
                                repo.syncDeviceCallLogs()
                            }
                        }
                    }
                }
                launch {
                    repo.callHistory.collect { records ->
                        latestHistory = records
                        applyFilter()
                    }
                }
                launch {
                    repo.settings.collect { settings ->
                        binding.btnToggleMergeCalls.text = getString(
                            if (settings.mergeCallLogs) R.string.calls_merge_on else R.string.calls_merge_off
                        )
                        applyFilter()
                    }
                }
                launch {
                    sharedViewModel.searchQuery.collect { q ->
                        if (currentQuery != q) {
                            currentQuery = q
                            applyFilter()
                        }
                    }
                }
                launch {
                    sharedViewModel.callsFilterTrigger.collect { count ->
                        if (count > 0) {
                            suppressNextFilterInter = true
                            binding.chipFilterReminders.isChecked = true
                        }
                    }
                }
            }
        }
    }

    private fun applyFilter() {
        val repo = CallerIdApplication.get().repository
        val settings = repo.settings.value
        binding.cardCallInsights.visibility = View.GONE

        val now = System.currentTimeMillis()
        val byCategory = when (currentFilter) {
            CallFilter.ALL -> latestHistory
            CallFilter.MISSED -> latestHistory.filter {
                it.callType == CallRecordType.MISSED || it.callType == CallRecordType.REJECTED
            }
            CallFilter.BLOCKED -> latestHistory.filter { it.callType == CallRecordType.BLOCKED }
            CallFilter.SPAM -> latestHistory.filter { it.isSpam || it.callType == CallRecordType.BLOCKED }
            CallFilter.REMINDERS -> latestHistory.filter { it.reminderAtMs != null && it.reminderAtMs > now - 3_600_000L }
        }

        val q = currentQuery.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            byCategory
        } else {
            byCategory.filter {
                it.displayName.lowercase().contains(q) ||
                    it.rawNumber.lowercase().contains(q) ||
                    it.note.lowercase().contains(q)
            }
        }

        val grouped = CallHistoryHelper.groupCalls(
            records = filtered,
            mergeConsecutive = settings.mergeCallLogs,
            defaultCountryCode = settings.defaultCountryCode,
            defaultRegionCode = settings.defaultRegionCode
        )
        adapter.submitCalls(grouped)

        binding.tvCallsEmpty.visibility = if (grouped.isEmpty()) View.VISIBLE else View.GONE
        binding.tvCallsEmpty.text = when {
            latestHistory.isEmpty() -> getString(R.string.calls_empty_no_history)
            currentFilter == CallFilter.REMINDERS -> getString(R.string.calls_empty_no_reminders)
            q.isNotEmpty() -> getString(R.string.calls_empty_search, currentQuery)
            else -> getString(R.string.calls_empty_filter)
        }
    }

    private fun showCallRowActions(group: MergedCallGroup) {
        val primary = group.primary
        val repo = CallerIdApplication.get().repository
        val hasReminder = primary.reminderAtMs != null && primary.reminderAtMs > System.currentTimeMillis()
        val reminderAction = getString(
            if (hasReminder) R.string.calls_action_cancel_reminder else R.string.calls_action_remind_1h
        )
        val items = arrayOf(
            getString(R.string.calls_action_profile),
            getString(R.string.calls_action_call_number, primary.rawNumber),
            getString(R.string.action_copy_number),
            reminderAction,
            if (group.count > 1) {
                getString(R.string.calls_action_delete_multi, group.count)
            } else {
                getString(R.string.calls_action_delete_single)
            }
        )

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(primary.displayName.ifBlank { primary.rawNumber })
            .setItems(items) { _, which ->
                when (which) {
                    0 -> (activity as? MainActivity)?.showLookupDialog(primary.rawNumber)
                    1 -> CallActionHelper.placeCall(requireActivity(), primary.rawNumber)
                    2 -> CallActionHelper.copyToClipboard(requireContext(), getString(R.string.label_phone), primary.rawNumber)
                    3 -> {
                        if (hasReminder) {
                            CallReminderReceiver.cancelReminder(requireContext(), primary.id)
                            repo.updateCallNote(primary.id, primary.note, null)
                            Toast.makeText(requireContext(), R.string.calls_reminder_cancelled, Toast.LENGTH_SHORT).show()
                        } else {
                            val trigger = System.currentTimeMillis() + 60 * 60_000L
                            repo.updateCallNote(primary.id, primary.note, trigger)
                            CallReminderReceiver.scheduleReminder(
                                requireContext(),
                                primary.id,
                                primary.rawNumber,
                                primary.displayName,
                                primary.note,
                                trigger
                            )
                            Toast.makeText(requireContext(), R.string.calls_reminder_set_1h, Toast.LENGTH_SHORT).show()
                        }
                    }
                    4 -> {
                        val hasWriteLog = CallerIdApplication.get().contactsDataSource.hasWriteCallLogPermission()
                        repo.deleteCallRecords(group.groupedIds)
                        Toast.makeText(
                            requireContext(),
                            if (hasWriteLog) R.string.calls_deleted_both else R.string.calls_deleted_app,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
