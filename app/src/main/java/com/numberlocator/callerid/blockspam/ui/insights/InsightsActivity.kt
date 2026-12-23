package com.numberlocator.callerid.blockspam.ui.insights

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.ads.AdsManager
import com.numberlocator.callerid.blockspam.databinding.ActivityInsightsBinding
import com.numberlocator.callerid.blockspam.domain.usecase.CallInsightsCalculator
import com.numberlocator.callerid.blockspam.ui.detail.CallerDetailActivity
import com.numberlocator.callerid.blockspam.util.LocaleHelper
import com.numberlocator.callerid.blockspam.util.LocalizedLabels
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class InsightsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityInsightsBinding
    private var isLeavingWithAd = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityInsightsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.insightsToolbar.setNavigationOnClickListener {
            navigateBackWithAd()
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                navigateBackWithAd()
            }
        })
        AdsManager.showNativeAllFixed(this, binding.frAdsNativeAll, "insights")

        binding.btnInsightsClearHistory.setOnClickListener {
            val canClearSystem = CallerIdApplication.get().contactsDataSource.hasWriteCallLogPermission()
            if (canClearSystem) {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.insights_clear_title)
                    .setItems(
                        arrayOf(
                            getString(R.string.insights_clear_app_only),
                            getString(R.string.insights_clear_both)
                        )
                    ) { _, which ->
                        val clearSys = (which == 1)
                        CallerIdApplication.get().repository.clearCallHistory(includeSystemLogs = clearSys)
                        Toast.makeText(
                            this,
                            if (clearSys) R.string.insights_cleared_both else R.string.dialog_clear_history_done,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    .setNegativeButton(R.string.action_cancel, null)
                    .show()
            } else {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.dialog_clear_history_title)
                    .setMessage(R.string.dialog_clear_history_msg)
                    .setPositiveButton(R.string.action_delete) { _, _ ->
                        CallerIdApplication.get().repository.clearCallHistory(includeSystemLogs = false)
                        Toast.makeText(this, R.string.dialog_clear_history_done, Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton(R.string.action_cancel, null)
                    .show()
            }
        }

        observeInsights()
    }

    private fun navigateBackWithAd() {
        if (isLeavingWithAd) return
        isLeavingWithAd = true
        AdsManager.showInterBack(this) {
            finish()
        }
    }

    private fun observeInsights() {
        val app = CallerIdApplication.get()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.repository.callHistory.collect { records ->
                    val insights = withContext(Dispatchers.IO) {
                        val settings = app.repository.settings.value
                        val contacts = app.contactsDataSource.loadAllContacts(
                            settings.defaultCountryCode,
                            settings.defaultRegionCode
                        )
                        CallInsightsCalculator.compute(
                            records = records,
                            contacts = contacts,
                            defaultCountryCode = settings.defaultCountryCode,
                            defaultRegionCode = settings.defaultRegionCode
                        )
                    }
                    if (!isFinishing && !isDestroyed) {
                        render(insights)
                    }
                }
            }
        }
    }

    private fun render(insights: com.numberlocator.callerid.blockspam.domain.usecase.DetailedCallInsights) {
        val s = insights.baseStats
        binding.tvInsightsTotalCalls.text = s.totalCalls.toString()
        binding.tvInsightsUniqueNumbers.text = getString(R.string.insights_unique_contacts, insights.uniqueNumbersCount)
        binding.tvInsightsTalkTime.text = LocalizedLabels.formatDurationSummary(this, s.totalTalkSeconds)
        binding.tvInsightsIncoming.text = s.incomingCount.toString()
        binding.tvInsightsOutgoing.text = s.outgoingCount.toString()
        binding.tvInsightsMissed.text = s.missedCount.toString()
        binding.tvInsightsBlockedSpam.text = "${s.blockedCount} / ${s.spamCount}"

        val totalCategorized = (insights.savedContactCalls + insights.unknownNumberCalls).coerceAtLeast(1)
        val pctKnown = ((insights.savedContactCalls * 100f) / totalCategorized).toInt().coerceIn(0, 100)
        binding.progressKnownRatio.setProgress(pctKnown, true)
        binding.tvKnownVsUnknown.text = getString(
            R.string.insights_known_unknown_fmt,
            insights.savedContactCalls,
            pctKnown,
            insights.unknownNumberCalls
        )

        binding.containerTopCallers.removeAllViews()
        if (insights.topCallers.isEmpty()) {
            binding.tvInsightsTopEmpty.visibility = View.VISIBLE
            return
        }
        binding.tvInsightsTopEmpty.visibility = View.GONE

        val inflater = LayoutInflater.from(this)
        insights.topCallers.forEach { stat ->
            val row = inflater.inflate(R.layout.item_contact, binding.containerTopCallers, false)
            row.findViewById<TextView>(R.id.tvContactAvatar).text =
                stat.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
            row.findViewById<TextView>(R.id.tvContactName).text = stat.displayName
            val durText = LocalizedLabels.formatDurationSummary(this, stat.totalDurationSeconds)
            row.findViewById<TextView>(R.id.tvContactNumber).text = getString(
                R.string.insights_top_caller_meta,
                stat.rawNumber,
                stat.callCount,
                durText
            )
            row.findViewById<View>(R.id.btnContactFavorite).visibility = View.GONE
            row.findViewById<View>(R.id.btnContactDial).setOnClickListener {
                startActivity(CallerDetailActivity.createIntent(this, stat.rawNumber))
            }
            row.setOnClickListener {
                startActivity(CallerDetailActivity.createIntent(this, stat.rawNumber))
            }
            binding.containerTopCallers.addView(row)
        }
    }
}
