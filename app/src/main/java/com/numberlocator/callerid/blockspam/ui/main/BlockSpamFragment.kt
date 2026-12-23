package com.numberlocator.callerid.blockspam.ui.main

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.ads.AdsManager
import com.numberlocator.callerid.blockspam.databinding.FragmentBlockSpamBinding
import com.numberlocator.callerid.blockspam.domain.model.BlockRuleType
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer
import com.numberlocator.callerid.blockspam.ui.detail.CallerDetailActivity
import com.numberlocator.callerid.blockspam.util.CountryRegionHelper
import com.numberlocator.callerid.blockspam.util.LocalizedLabels.localizedLabel
import com.numberlocator.callerid.blockspam.util.PermissionHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class BlockSpamFragment : Fragment() {

    private enum class Segment { SMART, RULES, LIST }

    private var _binding: FragmentBlockSpamBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: BlockedEntriesAdapter
    private var updatingSwitches = false
    private var activeSegment = Segment.SMART

    private val roleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshRoleBanner()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentBlockSpamBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val repo = CallerIdApplication.get().repository

        adapter = BlockedEntriesAdapter(
            onRemove = { item ->
                when (item) {
                    is BlockScreenListItem.NumberItem -> repo.unblockNumber(item.number)
                    is BlockScreenListItem.RuleItem -> repo.removeBlockedRule(item.ruleId)
                    is BlockScreenListItem.SpamItem -> repo.clearUserSpamReport(item.number)
                    is BlockScreenListItem.IncognitoItem -> repo.toggleIncognito(item.number)
                }
                Toast.makeText(requireContext(), R.string.block_toast_updated, Toast.LENGTH_SHORT).show()
            },
            onEdit = { item ->
                when (item) {
                    is BlockScreenListItem.NumberItem -> showEditBlockedNumberDialog(item)
                    is BlockScreenListItem.RuleItem -> showEditRuleDialog(item)
                    is BlockScreenListItem.SpamItem -> startActivity(CallerDetailActivity.createIntent(requireContext(), item.number))
                    is BlockScreenListItem.IncognitoItem -> startActivity(CallerDetailActivity.createIntent(requireContext(), item.number))
                }
            }
        )

        binding.rvBlockedEntries.layoutManager = LinearLayoutManager(requireContext())
        binding.rvBlockedEntries.adapter = adapter

        setupSegments()
        setupRuleSpinner()
        setupToggles()
        setupAddActions()
        setupRoleBanner()
        observeState()
        AdsManager.showNativeAllFixed(requireActivity(), binding.frAdsNativeAll, "spam")
    }

    override fun onResume() {
        super.onResume()
        refreshRoleBanner()
    }

    private fun setupSegments() {
        binding.blockSpamTabs.tabIconTint = binding.blockSpamTabs.tabTextColors
        val tList = binding.blockSpamTabs.newTab().setText(R.string.block_tab_blocked).setIcon(R.drawable.ic_block_24)
        val tRules = binding.blockSpamTabs.newTab().setText(R.string.block_tab_add).setIcon(R.drawable.ic_spam_24)
        val tSmart = binding.blockSpamTabs.newTab().setText(R.string.block_tab_filters).setIcon(R.drawable.ic_caller_shield)
        val initialSegment = if (arguments?.getBoolean(ARG_OPEN_BLOCK_SETTINGS, false) == true) {
            Segment.SMART
        } else {
            Segment.LIST
        }
        binding.blockSpamTabs.addTab(tList, initialSegment == Segment.LIST)
        binding.blockSpamTabs.addTab(tRules, initialSegment == Segment.RULES)
        binding.blockSpamTabs.addTab(tSmart, initialSegment == Segment.SMART)

        binding.blockSpamTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                val seg = when (tab.position) {
                    1 -> Segment.RULES
                    2 -> Segment.SMART
                    else -> Segment.LIST
                }
                applySegmentViews(seg)
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        switchSegment(initialSegment)
    }

    fun openBlockSettingsTab() {
        if (_binding != null) {
            switchSegment(Segment.SMART)
        }
    }

    private fun switchSegment(segment: Segment) {
        val targetPos = when (segment) {
            Segment.LIST -> 0
            Segment.RULES -> 1
            Segment.SMART -> 2
        }
        binding.blockSpamTabs.getTabAt(targetPos)?.select()
        applySegmentViews(segment)
    }

    private fun applySegmentViews(segment: Segment) {
        activeSegment = segment
        binding.cardBlockedEntriesSection.visibility = if (segment == Segment.LIST) View.VISIBLE else View.GONE
        binding.cardBlockRuleEditor.visibility = if (segment == Segment.RULES) View.VISIBLE else View.GONE
        binding.cardBlockSmartFilters.visibility = if (segment == Segment.SMART) View.VISIBLE else View.GONE
    }

    private fun setupRoleBanner() {
        binding.btnEnableScreeningFromTab.setOnClickListener {
            val intent = PermissionHelper.createCallScreeningRoleIntent(requireContext())
            if (intent != null) {
                roleLauncher.launch(intent)
            } else {
                Toast.makeText(requireContext(), R.string.err_no_screening_role, Toast.LENGTH_SHORT).show()
            }
        }
        refreshRoleBanner()
    }

    private fun refreshRoleBanner() {
        val held = PermissionHelper.isCallScreeningRoleHeld(requireContext())
        binding.screeningRoleWarningCard.visibility = if (held) View.GONE else View.VISIBLE
        binding.bannerProtectionActive.visibility = if (held) View.VISIBLE else View.GONE
    }

    private fun setupRuleSpinner() {
        val ctx = requireContext()
        val labels = BlockRuleType.entries.map { it.localizedLabel(ctx) }
        val spinnerAdapter = ArrayAdapter(
            ctx,
            android.R.layout.simple_spinner_dropdown_item,
            labels
        )
        binding.spRuleType.adapter = spinnerAdapter
        binding.spRuleType.setSelection(BlockRuleType.STARTS_WITH.ordinal)
    }

    private fun setupToggles() {
        val repo = CallerIdApplication.get().repository
        binding.swAutoBlockSpam.setOnCheckedChangeListener { _, checked ->
            if (!updatingSwitches) repo.updateSettings { it.copy(autoBlockSpam = checked) }
        }
        binding.sliderSpamThreshold.addOnChangeListener { _, value, fromUser ->
            val threshold = value.toInt().coerceIn(40, 95)
            updateThresholdLabels(threshold)
            if (fromUser) {
                repo.updateSettings { it.copy(spamScoreThreshold = threshold) }
            }
        }
        binding.swBlockSilenceOnly.setOnCheckedChangeListener { _, checked ->
            if (!updatingSwitches) repo.updateSettings { it.copy(blockSilenceOnly = checked) }
        }
        binding.swHeuristicSpam.setOnCheckedChangeListener { _, checked ->
            if (!updatingSwitches) repo.updateSettings { it.copy(heuristicSpamDetection = checked) }
        }
        binding.swBlockStirShaken.setOnCheckedChangeListener { _, checked ->
            if (!updatingSwitches) repo.updateSettings { it.copy(blockFailedStirShaken = checked) }
        }
        binding.swAutoBlockVoip.setOnCheckedChangeListener { _, checked ->
            if (!updatingSwitches) repo.updateSettings { it.copy(autoBlockVoip = checked) }
        }
        binding.swBlockPrivate.setOnCheckedChangeListener { _, checked ->
            if (!updatingSwitches) repo.updateSettings { it.copy(blockPrivateNumbers = checked) }
        }
        binding.swBlockInternational.setOnCheckedChangeListener { _, checked ->
            if (!updatingSwitches) repo.updateSettings { it.copy(blockInternationalNonContacts = checked) }
        }
        binding.swBlockNonContacts.setOnCheckedChangeListener { _, checked ->
            if (updatingSwitches) return@setOnCheckedChangeListener
            if (checked) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.block_non_contacts_dialog_title)
                    .setMessage(R.string.block_non_contacts_dialog_msg)
                    .setPositiveButton(R.string.block_non_contacts_confirm) { _, _ ->
                        repo.updateSettings { it.copy(blockNonContacts = true) }
                    }
                    .setNegativeButton(R.string.action_cancel) { _, _ ->
                        updatingSwitches = true
                        binding.swBlockNonContacts.isChecked = false
                        updatingSwitches = false
                    }
                    .setCancelable(false)
                    .show()
            } else {
                repo.updateSettings { it.copy(blockNonContacts = false) }
            }
        }
    }

    private fun updateThresholdLabels(threshold: Int) {
        val mode = getString(
            when {
                threshold <= 50 -> R.string.block_mode_high
                threshold <= 70 -> R.string.block_mode_balanced
                else -> R.string.block_mode_strict
            }
        )
        binding.swAutoBlockSpam.text = getString(R.string.block_sw_auto_spam, threshold)
        binding.tvSpamThresholdLabel.text = getString(R.string.block_threshold_label, threshold, mode)
    }

    private fun setupAddActions() {
        val repo = CallerIdApplication.get().repository

        binding.btnAddBlockedNumber.setOnClickListener {
            val raw = binding.etBlockInput.text?.toString()?.trim().orEmpty()
            if (PhoneNormalizer.digitsOnly(raw).isEmpty()) {
                Toast.makeText(requireContext(), R.string.block_toast_invalid_number, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (PhoneNormalizer.isEmergencyNumber(
                    raw,
                    repo.settings.value.defaultCountryCode,
                    repo.settings.value.defaultRegionCode
                )
            ) {
                Toast.makeText(requireContext(), R.string.block_toast_emergency, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            repo.blockNumber(raw)
            binding.etBlockInput.setText("")
            Toast.makeText(requireContext(), getString(R.string.block_toast_blocked_number, raw), Toast.LENGTH_SHORT).show()
            switchSegment(Segment.LIST)
        }

        binding.btnAddBlockRule.setOnClickListener {
            val pattern = binding.etBlockInput.text?.toString()?.trim().orEmpty()
            if (pattern.isEmpty()) {
                Toast.makeText(requireContext(), R.string.block_toast_enter_pattern, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val selectedIndex = binding.spRuleType.selectedItemPosition.coerceIn(0, BlockRuleType.entries.lastIndex)
            val ruleType = BlockRuleType.entries[selectedIndex]
            if (ruleType == BlockRuleType.REGEX && runCatching { Regex(pattern) }.isFailure) {
                Toast.makeText(requireContext(), R.string.block_toast_invalid_regex, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (ruleType != BlockRuleType.REGEX && PhoneNormalizer.digitsOnly(pattern).isEmpty()) {
                Toast.makeText(requireContext(), R.string.block_toast_need_digits, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            repo.addBlockedRule(pattern, ruleType)
            binding.etBlockInput.setText("")
            Toast.makeText(
                requireContext(),
                getString(R.string.block_toast_rule_added, ruleType.localizedLabel(requireContext()), pattern),
                Toast.LENGTH_SHORT
            ).show()
            switchSegment(Segment.LIST)
        }
    }

    private fun showEditBlockedNumberDialog(item: BlockScreenListItem.NumberItem) {
        val repo = CallerIdApplication.get().repository
        val input = EditText(requireContext()).apply {
            setText(item.displayName)
            hint = getString(R.string.block_edit_number_hint)
            setPadding(48, 32, 48, 24)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.block_edit_number_title, item.number))
            .setView(input)
            .setPositiveButton(R.string.action_save) { _, _ ->
                repo.editBlockedNumber(item.blockId, input.text?.toString().orEmpty())
                Toast.makeText(requireContext(), R.string.block_edit_number_saved, Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton(R.string.block_view_details) { _, _ ->
                startActivity(CallerDetailActivity.createIntent(requireContext(), item.number))
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showEditRuleDialog(item: BlockScreenListItem.RuleItem) {
        val repo = CallerIdApplication.get().repository
        val ctx = requireContext()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val spinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, BlockRuleType.entries.map { it.localizedLabel(ctx) })
            setSelection(item.ruleType.ordinal)
        }
        val etPattern = EditText(ctx).apply {
            hint = getString(R.string.block_edit_rule_pattern_hint)
            setText(item.pattern)
        }
        val etLabel = EditText(ctx).apply {
            hint = getString(R.string.block_edit_rule_label_hint)
            setText(item.label)
        }
        container.addView(spinner)
        container.addView(etPattern)
        container.addView(etLabel)

        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.block_edit_rule_title)
            .setView(container)
            .setPositiveButton(R.string.action_update) { _, _ ->
                val newType = BlockRuleType.entries[spinner.selectedItemPosition]
                val newPattern = etPattern.text?.toString()?.trim().orEmpty()
                val newLabel = etLabel.text?.toString()?.trim().orEmpty()
                if (newPattern.isEmpty()) return@setPositiveButton
                if (newType == BlockRuleType.REGEX && runCatching { Regex(newPattern) }.isFailure) {
                    Toast.makeText(ctx, R.string.block_invalid_regex_short, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                repo.editBlockedRule(item.ruleId, newPattern, newType, newLabel)
                Toast.makeText(ctx, R.string.block_edit_rule_saved, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun observeState() {
        val repo = CallerIdApplication.get().repository
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    repo.settings.collect { s ->
                        updatingSwitches = true
                        binding.swAutoBlockSpam.isChecked = s.autoBlockSpam
                        val threshold = s.spamScoreThreshold.coerceIn(40, 95)
                        binding.sliderSpamThreshold.value = (threshold - (threshold % 5)).toFloat().coerceIn(40f, 95f)
                        updateThresholdLabels(threshold)
                        binding.swBlockSilenceOnly.isChecked = s.blockSilenceOnly
                        binding.swHeuristicSpam.isChecked = s.heuristicSpamDetection
                        binding.swBlockStirShaken.isChecked = s.blockFailedStirShaken
                        binding.swAutoBlockVoip.isChecked = s.autoBlockVoip
                        binding.swBlockPrivate.isChecked = s.blockPrivateNumbers
                        binding.swBlockInternational.isChecked = s.blockInternationalNonContacts
                        binding.swBlockNonContacts.isChecked = s.blockNonContacts
                        updatingSwitches = false

                        val region = PhoneNormalizer.resolveRegion(s.defaultCountryCode, s.defaultRegionCode)
                        val countryName = CountryRegionHelper.optionForRegion(region).formattedLabel()
                        binding.tvRuleRegionHint.text = getString(R.string.block_rule_region_hint, countryName)
                    }
                }
                launch {
                    repo.communitySpamStats.collect { st ->
                        binding.tvCommunityDbStatus.text = if (st.numberCount > 0 || st.prefixCount > 0) {
                            getString(
                                R.string.block_db_status_full,
                                st.sourceLabel,
                                st.version,
                                st.updated,
                                st.numberCount,
                                st.prefixCount
                            )
                        } else {
                            getString(R.string.block_db_status_simple, st.sourceLabel)
                        }
                    }
                }
                launch {
                    combine(
                        repo.blockedNumbers,
                        repo.blockedRules,
                        repo.spamEntries,
                        repo.incognitoNumbers
                    ) { numbers, rules, spams, incognitos ->
                        val ctx = requireContext()
                        buildList {
                            numbers.forEach { b ->
                                add(
                                    BlockScreenListItem.NumberItem(
                                        blockId = b.id,
                                        number = b.rawNumber,
                                        displayName = b.displayName,
                                        title = "${b.displayName} (${b.rawNumber})",
                                        subtitle = ctx.getString(R.string.block_sub_number)
                                    )
                                )
                            }
                            rules.forEach { r ->
                                add(
                                    BlockScreenListItem.RuleItem(
                                        ruleId = r.id,
                                        pattern = r.pattern,
                                        ruleType = r.ruleType,
                                        label = r.label,
                                        title = r.label,
                                        subtitle = ctx.getString(R.string.block_sub_rule, r.ruleType.localizedLabel(ctx))
                                    )
                                )
                            }
                            spams.forEach { sp ->
                                add(
                                    BlockScreenListItem.SpamItem(
                                        number = sp.rawNumber,
                                        userReported = sp.userReported,
                                        title = "${sp.label} (${sp.rawNumber})",
                                        subtitle = ctx.getString(R.string.block_sub_spam, sp.spamScore, sp.category, sp.reportCount)
                                    )
                                )
                            }
                            incognitos.forEach { inc ->
                                add(
                                    BlockScreenListItem.IncognitoItem(
                                        number = inc,
                                        title = inc,
                                        subtitle = ctx.getString(R.string.block_sub_incognito)
                                    )
                                )
                            }
                        }
                    }.collect { items ->
                        adapter.submitList(items)
                        binding.blockSpamTabs.getTabAt(0)?.text =
                            if (items.isEmpty()) getString(R.string.block_tab_blocked)
                            else getString(R.string.block_tab_blocked_count, items.size)
                        binding.tvBlockedEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_OPEN_BLOCK_SETTINGS = "arg_open_block_settings"

        fun newInstance(openBlockSettings: Boolean = false): BlockSpamFragment {
            return BlockSpamFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(ARG_OPEN_BLOCK_SETTINGS, openBlockSettings)
                }
            }
        }
    }
}
