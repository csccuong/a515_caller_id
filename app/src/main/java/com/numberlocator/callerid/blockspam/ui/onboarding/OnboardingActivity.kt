package com.numberlocator.callerid.blockspam.ui.onboarding

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.databinding.ActivityOnboardingBinding
import com.numberlocator.callerid.blockspam.ui.main.MainActivity
import com.numberlocator.callerid.blockspam.util.CountryRegionHelper
import com.numberlocator.callerid.blockspam.util.LocaleHelper
import com.numberlocator.callerid.blockspam.util.PermissionHelper

class OnboardingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnboardingBinding
    private var currentStep = STEP_WELCOME

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    private val runtimePermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissionStatuses()
    }

    private val roleAndOverlayLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshPermissionStatuses()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupClicks()
        renderStep()
    }

    override fun onResume() {
        super.onResume()
        CallerIdApplication.get().syncManager.triggerImmediateSystemSync()
        if (currentStep == STEP_PERMISSIONS) {
            refreshPermissionStatuses()
        }
    }

    private fun setupClicks() {
        binding.btnGrantScreeningRole.setOnClickListener {
            val intent = PermissionHelper.createCallScreeningRoleIntent(this)
            if (intent != null) {
                roleAndOverlayLauncher.launch(intent)
            } else {
                Toast.makeText(this, R.string.err_no_screening_role, Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnGrantRuntimePerms.setOnClickListener {
            runtimePermLauncher.launch(PermissionHelper.requiredRuntimePermissions())
        }

        binding.btnGrantOverlayPerm.setOnClickListener {
            roleAndOverlayLauncher.launch(PermissionHelper.createOverlaySettingsIntent(this))
        }

        binding.btnGrantDialerRole.setOnClickListener {
            val intent = PermissionHelper.createDialerRoleIntent(this)
            if (intent != null) {
                roleAndOverlayLauncher.launch(intent)
            } else {
                Toast.makeText(this, R.string.err_no_dialer_role, Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnGrantSmsRole.setOnClickListener {
            val intent = PermissionHelper.createSmsRoleIntent(this)
            if (intent != null) {
                roleAndOverlayLauncher.launch(intent)
            } else {
                Toast.makeText(this, R.string.err_no_sms_role, Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnOnboardingPrimary.setOnClickListener {
            when (currentStep) {
                STEP_WELCOME -> {
                    currentStep = STEP_CONSENT
                    renderStep()
                }
                STEP_CONSENT -> {
                    if (!binding.cbConsentAccept.isChecked) {
                        Toast.makeText(this, R.string.ob_consent_required_toast, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    CallerIdApplication.get().repository.updateSettings {
                        it.copy(consentAccepted = true)
                    }
                    currentStep = STEP_PERMISSIONS
                    renderStep()
                }
                STEP_PERMISSIONS -> completeOnboarding()
            }
        }

        binding.btnOnboardingSecondary.setOnClickListener {
            completeOnboarding()
        }
    }

    private fun renderStep() {
        binding.stepWelcomeContainer.visibility = if (currentStep == STEP_WELCOME) View.VISIBLE else View.GONE
        binding.stepConsentContainer.visibility = if (currentStep == STEP_CONSENT) View.VISIBLE else View.GONE
        binding.stepPermissionsContainer.visibility = if (currentStep == STEP_PERMISSIONS) View.VISIBLE else View.GONE
        binding.headerStandard.visibility = if (currentStep == STEP_PERMISSIONS) View.GONE else View.VISIBLE
        binding.headerPermissionsWave.visibility = if (currentStep == STEP_PERMISSIONS) View.VISIBLE else View.GONE

        when (currentStep) {
            STEP_WELCOME -> {
                binding.tvStepIndicator.text = getString(R.string.ob_step_indicator, 1)
                binding.tvOnboardingTitle.text = getString(R.string.ob_title_welcome)
                binding.btnOnboardingPrimary.text = getString(R.string.onboarding_continue)
                binding.btnOnboardingSecondary.visibility = View.GONE
            }
            STEP_CONSENT -> {
                binding.tvStepIndicator.text = getString(R.string.ob_step_indicator, 2)
                binding.tvOnboardingTitle.text = getString(R.string.ob_title_consent)
                binding.btnOnboardingPrimary.text = getString(R.string.onboarding_continue)
                binding.btnOnboardingSecondary.visibility = View.GONE
            }
            STEP_PERMISSIONS -> {
                binding.tvStepIndicator.text = getString(R.string.ob_step_indicator, 3)
                binding.tvOnboardingTitle.text = getString(R.string.ob_title_permissions)
                binding.btnOnboardingPrimary.text = getString(R.string.onboarding_finish)
                binding.btnOnboardingSecondary.visibility = View.VISIBLE
                refreshPermissionStatuses()
            }
        }
    }

    private fun refreshPermissionStatuses() {
        val currentSettings = CallerIdApplication.get().repository.settings.value
        val activeCountry = when {
            currentSettings.defaultRegionCode.isNotBlank() ->
                CountryRegionHelper.optionForRegion(currentSettings.defaultRegionCode)
            else -> CountryRegionHelper.detectDeviceRegion(this)
        }
        binding.tvOnboardingDetectedRegion.text = getString(R.string.ob_region_detected, activeCountry.formattedLabel())

        val screeningGranted = PermissionHelper.isCallScreeningRoleHeld(this)
        binding.tvRoleScreeningStatus.text = getString(
            if (screeningGranted) R.string.ob_perm_screening_active else R.string.ob_perm_screening_rec
        )
        binding.btnGrantScreeningRole.isEnabled = !screeningGranted
        binding.btnGrantScreeningRole.text = getString(
            if (screeningGranted) R.string.ob_perm_enabled else R.string.action_activate
        )

        val runtimeGranted = PermissionHelper.hasAllRuntimePermissions(this)
        binding.tvRuntimePermsStatus.text = getString(
            if (runtimeGranted) R.string.ob_perm_runtime_active else R.string.ob_perm_runtime_need
        )
        binding.btnGrantRuntimePerms.isEnabled = !runtimeGranted
        binding.btnGrantRuntimePerms.text = getString(
            if (runtimeGranted) R.string.ob_perm_granted else R.string.action_grant
        )

        val overlayGranted = PermissionHelper.hasOverlayPermission(this)
        binding.tvOverlayPermStatus.text = getString(
            if (overlayGranted) R.string.ob_perm_overlay_active else R.string.ob_perm_overlay_inactive
        )
        binding.btnGrantOverlayPerm.isEnabled = !overlayGranted
        binding.btnGrantOverlayPerm.text = getString(
            if (overlayGranted) R.string.ob_perm_enabled else R.string.action_enable_overlay
        )

        val dialerGranted = PermissionHelper.isDialerRoleHeld(this)
        binding.tvRoleDialerStatus.text = getString(
            if (dialerGranted) R.string.ob_perm_dialer_active else R.string.ob_perm_dialer_inactive
        )
        binding.btnGrantDialerRole.isEnabled = !dialerGranted
        binding.btnGrantDialerRole.text = getString(
            if (dialerGranted) R.string.ob_perm_set else R.string.action_set_default
        )

        val smsGranted = PermissionHelper.isSmsRoleHeld(this)
        binding.tvRoleSmsStatus.text = getString(
            if (smsGranted) R.string.ob_perm_sms_active else R.string.ob_perm_sms_inactive
        )
        binding.btnGrantSmsRole.isEnabled = !smsGranted
        binding.btnGrantSmsRole.text = getString(
            if (smsGranted) R.string.ob_perm_set else R.string.action_set_default
        )
    }

    private fun completeOnboarding() {
        CallerIdApplication.get().repository.updateSettings {
            it.copy(onboardingCompleted = true)
        }
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        )
        finish()
    }

    companion object {
        private const val STEP_WELCOME = 0
        private const val STEP_CONSENT = 1
        private const val STEP_PERMISSIONS = 2
    }
}
