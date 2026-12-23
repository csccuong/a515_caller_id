package com.numberlocator.callerid.blockspam.ui.main

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import com.cscmobi.libraryads.commons.utils.Constants
import com.cscmobi.libraryads.views.language.CSCLanguageActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.numberlocator.callerid.blockspam.BuildConfig
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.ads.AdsManager
import com.numberlocator.callerid.blockspam.databinding.FragmentSettingsBinding
import com.numberlocator.callerid.blockspam.domain.model.CallerSettings
import com.numberlocator.callerid.blockspam.ui.onboarding.OnboardingActivity
import com.numberlocator.callerid.blockspam.util.BackupFileHelper
import com.numberlocator.callerid.blockspam.util.CountryRegionHelper
import com.numberlocator.callerid.blockspam.util.EnumSelectLanguage
import com.numberlocator.callerid.blockspam.util.LocaleHelper
import com.numberlocator.callerid.blockspam.util.LocalizedLabels.localizedLabel
import com.numberlocator.callerid.blockspam.util.PermissionHelper

class SettingsFragment : Fragment() {

    private enum class SettingsPage {
        OVERVIEW,
        GENERAL,
        CALLER_ID,
        KEYPAD,
        BACKUP
    }

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private var updatingToggles = false
    private var currentPage = SettingsPage.OVERVIEW

    private val runtimePermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshStatuses()
    }

    private val roleAndOverlayLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshStatuses()
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        BackupFileHelper.exportToUri(requireContext(), uri)
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        BackupFileHelper.importFromUri(requireContext(), uri) {
            refreshStatuses()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val repo = CallerIdApplication.get().repository

        parentFragmentManager.setFragmentResultListener(
            CountryPickerBottomSheet.REQUEST_COUNTRY_SELECTED,
            viewLifecycleOwner
        ) { _, _ ->
            refreshStatuses()
        }

        binding.btnSetScreeningRole.setOnClickListener {
            val intent = PermissionHelper.createCallScreeningRoleIntent(requireContext())
            if (intent != null) roleAndOverlayLauncher.launch(intent)
            else Toast.makeText(requireContext(), R.string.err_no_screening_role, Toast.LENGTH_SHORT).show()
        }

        binding.btnSetDialerRole.setOnClickListener {
            val intent = PermissionHelper.createDialerRoleIntent(requireContext())
            if (intent != null) roleAndOverlayLauncher.launch(intent)
            else Toast.makeText(requireContext(), R.string.err_no_dialer_role, Toast.LENGTH_SHORT).show()
        }

        binding.btnSetSmsRole.setOnClickListener {
            val intent = PermissionHelper.createSmsRoleIntent(requireContext())
            if (intent != null) roleAndOverlayLauncher.launch(intent)
            else Toast.makeText(requireContext(), R.string.err_no_sms_role, Toast.LENGTH_SHORT).show()
        }

        binding.btnSetOverlayPerm.setOnClickListener {
            roleAndOverlayLauncher.launch(PermissionHelper.createOverlaySettingsIntent(requireContext()))
        }

        binding.btnSetRuntimePerms.setOnClickListener {
            runtimePermLauncher.launch(PermissionHelper.requiredRuntimePermissions())
        }

        setupSettingSwitches()
        setupCategoryNavigation()

        binding.btnEditQuickSms.setOnClickListener {
            showEditQuickSmsDialog()
        }

        binding.btnExportBackup.setOnClickListener {
            exportBackupLauncher.launch(BackupFileHelper.suggestedFilename())
        }

        binding.btnImportBackup.setOnClickListener {
            importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }

        binding.btnChooseCountry.setOnClickListener {
            CountryPickerBottomSheet().show(parentFragmentManager, "country_picker_sheet")
        }

        binding.btnAutoDetectCountry.setOnClickListener {
            val detected = CountryRegionHelper.detectDeviceRegion(requireContext())
            repo.updateSettings {
                it.copy(
                    defaultRegionCode = detected.regionCode,
                    defaultCountryCode = detected.callingCode
                )
            }
            refreshStatuses()
            Toast.makeText(
                requireContext(),
                getString(R.string.settings_region_detected_toast, detected.formattedLabel()),
                Toast.LENGTH_SHORT
            ).show()
        }

        showPage(SettingsPage.OVERVIEW)
        refreshStatuses()
    }

    private fun setupCategoryNavigation() {
        binding.rowSettingsGeneral.setOnClickListener { showPage(SettingsPage.GENERAL) }
        binding.rowSettingsCallerId.setOnClickListener { showPage(SettingsPage.CALLER_ID) }
        binding.rowSettingsBlockSpam.setOnClickListener {
            startActivity(Intent(requireContext(), BlockSpamActivity::class.java))
        }
        binding.rowSettingsKeypad.setOnClickListener { showPage(SettingsPage.KEYPAD) }
        binding.rowSettingsLanguage.setOnClickListener {
            val intent = Intent(requireContext(), CSCLanguageActivity::class.java).apply {
                putExtra(Constants.FROM_SETTING, true)
            }
            startActivity(intent)
        }
        binding.rowSettingsTheme.setOnClickListener {
            MainDialogsHelper.showThemePickerDialog(requireContext()) {
                refreshStatuses()
            }
        }
        binding.rowSettingsBackup.setOnClickListener { showPage(SettingsPage.BACKUP) }
        binding.rowSettingsRateApp.setOnClickListener { openPlayStore() }
        binding.rowSettingsPrivacyPolicy.setOnClickListener { openPrivacyPolicy() }
        binding.rowSettingsOnboarding.setOnClickListener {
            startActivity(Intent(requireContext(), OnboardingActivity::class.java))
        }
        binding.rowSettingsVersion.setOnClickListener { showVersionInfoDialog() }
    }

    private fun openPlayStore() {
        val ctx = requireContext()
        val appPackage = ctx.packageName
        AdsManager.disableAOA()
        val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$appPackage")).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NO_HISTORY or
                    Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK
            )
        }
        try {
            startActivity(marketIntent)
        } catch (_: ActivityNotFoundException) {
            runCatching {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=$appPackage")
                    )
                )
            }.onFailure {
                AdsManager.enableAOA()
                Toast.makeText(ctx, R.string.settings_open_link_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openPrivacyPolicy() {
        val ctx = requireContext()
        AdsManager.disableAOA()
        val url = getString(R.string.privacy_policy_url)
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            AdsManager.enableAOA()
            Toast.makeText(ctx, R.string.settings_open_link_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showVersionInfoDialog() {
        val ctx = requireContext()
        val message = getString(
            R.string.settings_version_dialog_msg,
            getString(R.string.app_name),
            BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE,
            BuildConfig.APPLICATION_ID
        )
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.settings_version_dialog_title)
            .setMessage(message)
            .setPositiveButton(R.string.action_ok, null)
            .show()
    }

    fun navigateBackIfInSubSection(): Boolean {
        if (currentPage != SettingsPage.OVERVIEW) {
            showPage(SettingsPage.OVERVIEW)
            return true
        }
        return false
    }

    private fun showPage(page: SettingsPage) {
        currentPage = page
        binding.settingsCategoryOverview.visibility = if (page == SettingsPage.OVERVIEW) View.VISIBLE else View.GONE
        binding.sectionGeneralAndRoles.visibility = if (page == SettingsPage.GENERAL) View.VISIBLE else View.GONE
        binding.sectionCallerIdAndOverlay.visibility = if (page == SettingsPage.CALLER_ID) View.VISIBLE else View.GONE
        binding.sectionKeypadAndPrivacy.visibility = if (page == SettingsPage.KEYPAD) View.VISIBLE else View.GONE
        binding.sectionBackupRestore.visibility = if (page == SettingsPage.BACKUP) View.VISIBLE else View.GONE

        val titleRes = when (page) {
            SettingsPage.OVERVIEW -> R.string.settings_title
            SettingsPage.GENERAL -> R.string.settings_general_title
            SettingsPage.CALLER_ID -> R.string.settings_caller_id_sub_title
            SettingsPage.KEYPAD -> R.string.settings_keypad_sub_title
            SettingsPage.BACKUP -> R.string.settings_backup_sub_title
        }
        (activity as? FragmentHostActivity)?.updateHostTitle(getString(titleRes))
    }

    private fun setupSettingSwitches() {
        val repo = CallerIdApplication.get().repository

        binding.swOverlayEnabled.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) repo.updateSettings { it.copy(overlayEnabled = checked) }
        }
        binding.swPopupOverlayUnlocked.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) repo.updateSettings { it.copy(popupOverlayWhenUnlocked = checked) }
        }
        binding.swClipboardLookup.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) repo.updateSettings { it.copy(clipboardLookupEnabled = checked) }
        }
        binding.swNotifyBlockedCalls.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) repo.updateSettings { it.copy(notifyBlockedCalls = checked) }
        }
        binding.swNotifyMissedCalls.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) repo.updateSettings { it.copy(notifyMissedCalls = checked) }
        }
        binding.swPostCallEnabled.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) {
                repo.updateSettings { it.copy(postCallEnabled = checked) }
                refreshStatuses()
            }
        }
        binding.swPostCallForContacts.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) repo.updateSettings { it.copy(postCallForContacts = checked) }
        }
        binding.swPostCallForNonContacts.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) repo.updateSettings { it.copy(postCallForNonContacts = checked) }
        }
        binding.swDialPadTones.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) repo.updateSettings { it.copy(dialPadTones = checked) }
        }
        binding.swDialPadVibrate.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) repo.updateSettings { it.copy(dialPadVibrate = checked) }
        }
        binding.swSpeakCallerName.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) repo.updateSettings { it.copy(speakCallerName = checked) }
        }
        binding.swMergeCallLogs.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) repo.updateSettings { it.copy(mergeCallLogs = checked) }
        }
        binding.swPrivateModeEnabled.setOnCheckedChangeListener { _, checked ->
            if (!updatingToggles) repo.updateSettings { it.copy(privateModeEnabled = checked) }
        }
    }

    private fun showEditQuickSmsDialog() {
        val repo = CallerIdApplication.get().repository
        val ctx = requireContext()
        val existing = repo.settings.value.quickSmsTemplates
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val fields = (0 until 4).map { idx ->
            EditText(ctx).apply {
                hint = getString(R.string.settings_quick_sms_hint, idx + 1)
                setText(existing.getOrNull(idx).orEmpty())
            }.also { container.addView(it) }
        }

        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.settings_quick_sms_title)
            .setView(container)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val updated = fields.map { it.text?.toString()?.trim().orEmpty() }
                    .filter { it.isNotEmpty() }
                    .ifEmpty { CallerSettings.DEFAULT_QUICK_SMS_TEMPLATES }
                repo.updateSettings { it.copy(quickSmsTemplates = updated) }
                Toast.makeText(ctx, R.string.settings_quick_sms_saved, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        AdsManager.enableAOA()
        CallerIdApplication.get().syncManager.triggerImmediateSystemSync()
        refreshStatuses()
    }

    private fun refreshStatuses() {
        val ctx = requireContext()

        val screening = PermissionHelper.isCallScreeningRoleHeld(ctx)
        binding.tvSetScreeningRole.text = getString(
            if (screening) R.string.settings_role_screening_on else R.string.settings_role_screening_off
        )
        binding.btnSetScreeningRole.isEnabled = !screening

        val dialer = PermissionHelper.isDialerRoleHeld(ctx)
        binding.tvSetDialerRole.text = getString(
            if (dialer) R.string.settings_role_dialer_on else R.string.settings_role_dialer_off
        )
        binding.btnSetDialerRole.isEnabled = !dialer

        val smsRole = PermissionHelper.isSmsRoleHeld(ctx)
        binding.tvSetSmsRole.text = getString(
            if (smsRole) R.string.settings_role_sms_on else R.string.settings_role_sms_off
        )
        binding.btnSetSmsRole.isEnabled = !smsRole

        val overlay = PermissionHelper.hasOverlayPermission(ctx)
        binding.tvSetOverlayPerm.text = getString(
            if (overlay) R.string.settings_perm_overlay_on else R.string.settings_perm_overlay_off
        )
        binding.btnSetOverlayPerm.isEnabled = !overlay

        val runtime = PermissionHelper.hasAllRuntimePermissions(ctx)
        binding.tvSetRuntimePerms.text = getString(
            if (runtime) R.string.settings_perm_runtime_on else R.string.settings_perm_runtime_off
        )
        binding.btnSetRuntimePerms.isEnabled = !runtime

        val currentSettings = CallerIdApplication.get().repository.settings.value
        val activeCountry = when {
            currentSettings.defaultRegionCode.isNotBlank() ->
                CountryRegionHelper.optionForRegion(currentSettings.defaultRegionCode)
            currentSettings.defaultCountryCode.isNotBlank() ->
                CountryRegionHelper.optionForCallingCode(currentSettings.defaultCountryCode)
            else -> CountryRegionHelper.detectDeviceRegion(ctx)
        }
        binding.tvActiveCountry.text = getString(R.string.settings_region_active, activeCountry.formattedLabel())
        binding.tvActiveLanguage.text = EnumSelectLanguage.displayNameForCode(ctx, LocaleHelper.getSavedLanguage(ctx))
        binding.tvActiveThemeMode.text = getString(
            R.string.settings_theme_sub,
            currentSettings.themeMode.localizedLabel(ctx)
        )
        binding.tvAppVersion.text = getString(
            R.string.settings_version_value,
            BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE
        )
        val protectionSummary = getString(
            if (screening && overlay) R.string.settings_summary_protected else R.string.settings_summary_need_perms
        )
        binding.tvCategoryGeneralSummary.text = "${activeCountry.formattedLabel()} • $protectionSummary"
        binding.tvCategoryCallerIdSummary.text = if (currentSettings.overlayEnabled) {
            val postCallState = getString(
                if (currentSettings.postCallEnabled) R.string.settings_status_on else R.string.settings_status_off
            )
            getString(R.string.settings_summary_overlay_on, postCallState)
        } else {
            getString(R.string.settings_summary_overlay_off)
        }

        updatingToggles = true
        binding.swOverlayEnabled.isChecked = currentSettings.overlayEnabled
        binding.swPopupOverlayUnlocked.isChecked = currentSettings.popupOverlayWhenUnlocked
        binding.swClipboardLookup.isChecked = currentSettings.clipboardLookupEnabled
        binding.swNotifyBlockedCalls.isChecked = currentSettings.notifyBlockedCalls
        binding.swNotifyMissedCalls.isChecked = currentSettings.notifyMissedCalls
        binding.swPostCallEnabled.isChecked = currentSettings.postCallEnabled
        binding.swPostCallForContacts.isEnabled = currentSettings.postCallEnabled
        binding.swPostCallForContacts.isChecked = currentSettings.postCallForContacts
        binding.swPostCallForNonContacts.isEnabled = currentSettings.postCallEnabled
        binding.swPostCallForNonContacts.isChecked = currentSettings.postCallForNonContacts
        binding.swDialPadTones.isChecked = currentSettings.dialPadTones
        binding.swDialPadVibrate.isChecked = currentSettings.dialPadVibrate
        binding.swSpeakCallerName.isChecked = currentSettings.speakCallerName
        binding.swMergeCallLogs.isChecked = currentSettings.mergeCallLogs
        binding.swPrivateModeEnabled.isChecked = currentSettings.privateModeEnabled
        updatingToggles = false
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
