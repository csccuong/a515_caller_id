package com.numberlocator.callerid.blockspam.ui.sms

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.ads.AdListRow
import com.numberlocator.callerid.blockspam.ads.AdsManager
import com.numberlocator.callerid.blockspam.ads.NativeAdListHelper
import com.numberlocator.callerid.blockspam.ads.RemoteConfigs
import com.numberlocator.callerid.blockspam.databinding.ActivitySmsInboxBinding
import com.numberlocator.callerid.blockspam.domain.usecase.ClassifiedSmsMessage
import com.numberlocator.callerid.blockspam.domain.usecase.SmsSpamClassifier
import com.numberlocator.callerid.blockspam.domain.usecase.SmsTabFilter
import com.numberlocator.callerid.blockspam.ui.detail.CallerDetailActivity
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.numberlocator.callerid.blockspam.util.LocaleHelper
import com.numberlocator.callerid.blockspam.util.PermissionHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SmsInboxActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySmsInboxBinding
    private lateinit var adapter: SmsAdapter

    private var threadSummaries: List<ClassifiedSmsMessage> = emptyList()
    private var activeTab = SmsTabFilter.ALL
    private var currentQuery = ""
    private var isLeavingWithAd = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    private val smsPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        CallerIdApplication.get().syncManager.refreshRegistrations()
        reloadMessages()
    }

    private val smsRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        CallerIdApplication.get().syncManager.refreshRegistrations()
        reloadMessages()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySmsInboxBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnSmsBack.setOnClickListener { navigateBackWithAd() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                navigateBackWithAd()
            }
        })
        AdsManager.showNativeAllFixed(this, binding.frAdsNativeAll, "sms")
        binding.btnSmsGrantPerm.setOnClickListener {
            if (!PermissionHelper.hasSmsPermission(this)) {
                smsPermLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_SMS,
                        Manifest.permission.SEND_SMS,
                        Manifest.permission.RECEIVE_SMS
                    )
                )
            } else {
                val roleIntent = PermissionHelper.createSmsRoleIntent(this)
                if (roleIntent != null) smsRoleLauncher.launch(roleIntent)
            }
        }
        binding.fabComposeSms.setOnClickListener {
            promptComposeSms()
        }

        setupSearch()
        setupTabs()

        adapter = SmsAdapter { msg -> showConversationSheet(msg) }
        binding.rvSmsMessages.layoutManager = LinearLayoutManager(this)
        binding.rvSmsMessages.adapter = adapter

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                CallerIdApplication.get().syncManager.smsSyncTick.collect { tick ->
                    if (tick > 0L) reloadMessages()
                }
            }
        }

        handleInboundSmsIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleInboundSmsIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        CallerIdApplication.get().syncManager.refreshRegistrations()
        reloadMessages()
    }

    private fun navigateBackWithAd() {
        if (isLeavingWithAd) return
        isLeavingWithAd = true
        AdsManager.showInterBack(this) {
            finish()
        }
    }

    private fun handleInboundSmsIntent(intent: Intent?) {
        val data = intent?.data ?: return
        val scheme = data.scheme?.lowercase(Locale.ROOT)
        if (scheme == "sms" || scheme == "smsto" || scheme == "mms" || scheme == "mmsto") {
            val number = data.schemeSpecificPart.orEmpty().substringBefore("?").trim()
            val presetBody = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            if (number.isNotBlank()) {
                promptComposeSms(prefillRecipient = number, prefillBody = presetBody)
            }
        }
    }

    private fun setupSearch() {
        binding.etSmsSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                currentQuery = s?.toString().orEmpty()
                binding.btnSmsClearSearch.visibility = if (currentQuery.isNotEmpty()) View.VISIBLE else View.GONE
                applyFilters()
            }
        })
        binding.btnSmsClearSearch.setOnClickListener {
            binding.etSmsSearch.setText("")
        }
    }

    private fun setupTabs() {
        binding.smsTabs.tabIconTint = binding.smsTabs.tabTextColors
        val tAll = binding.smsTabs.newTab().setText(R.string.sms_tab_all).setIcon(R.drawable.ic_sms_outline_24)
        val tImp = binding.smsTabs.newTab().setText(R.string.sms_tab_important).setIcon(R.drawable.ic_star_outline_24)
        val tSpam = binding.smsTabs.newTab().setText(R.string.sms_tab_spam).setIcon(R.drawable.ic_spam_24)
        binding.smsTabs.addTab(tAll, true)
        binding.smsTabs.addTab(tImp)
        binding.smsTabs.addTab(tSpam)

        binding.smsTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                activeTab = when (tab.position) {
                    1 -> SmsTabFilter.IMPORTANT
                    2 -> SmsTabFilter.SPAM
                    else -> SmsTabFilter.ALL
                }
                applyFilters()
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
    }

    private fun reloadMessages() {
        val hasPerm = PermissionHelper.hasSmsPermission(this)
        val isDefaultSms = PermissionHelper.isSmsRoleHeld(this)

        if (!hasPerm) {
            binding.cardSmsPermission.visibility = View.VISIBLE
            binding.btnSmsGrantPerm.setText(R.string.action_allow)
            threadSummaries = emptyList()
            applyFilters()
            return
        }

        binding.cardSmsPermission.visibility = View.GONE
        val app = CallerIdApplication.get()
        lifecycleScope.launch {
            val grouped = withContext(Dispatchers.IO) {
                val s = app.repository.settings.value
                app.contactsDataSource.loadAllContacts(s.defaultCountryCode, s.defaultRegionCode)
                val rawList = app.smsDataSource.loadRecentSmsMessages(limit = 250)
                val identityBySender = HashMap<String, com.numberlocator.callerid.blockspam.domain.model.CallerIdentity>()
                val classified = rawList.map { sms ->
                    val identity = identityBySender.getOrPut(sms.sender) {
                        app.repository.lookupCaller(sms.sender)
                    }
                    SmsSpamClassifier.classify(sms, identity)
                }
                SmsSpamClassifier.groupByThread(classified)
            }
            if (isFinishing || isDestroyed) return@launch
            threadSummaries = grouped

            val labelSuffix = if (isDefaultSms) getString(R.string.sms_default_suffix) else ""
            binding.smsTabs.getTabAt(2)?.let { spamTab ->
                val spamCount = threadSummaries.count { it.isSpam }
                spamTab.text = if (spamCount > 0) getString(R.string.sms_tab_spam_count, spamCount) else getString(R.string.sms_tab_spam)
            }
            applyFilters(labelSuffix)
        }
    }

    private fun applyFilters(statusSuffix: String = if (PermissionHelper.isSmsRoleHeld(this)) getString(R.string.sms_default_suffix) else "") {
        val filtered = SmsSpamClassifier.filterMessages(threadSummaries, activeTab, currentQuery)
        adapter.submit(filtered)

        binding.tvSmsSectionLabel.text = when (activeTab) {
            SmsTabFilter.ALL -> getString(R.string.sms_header_all, filtered.size, statusSuffix)
            SmsTabFilter.IMPORTANT -> getString(R.string.sms_header_important, filtered.size)
            SmsTabFilter.SPAM -> getString(R.string.sms_header_spam, filtered.size)
        }

        val hasPerm = PermissionHelper.hasSmsPermission(this)
        val showEmpty = hasPerm && filtered.isEmpty()
        binding.smsEmptyContainer.visibility = if (showEmpty) View.VISIBLE else View.GONE
        binding.rvSmsMessages.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
        binding.tvSmsEmpty.text = when {
            activeTab == SmsTabFilter.SPAM -> getString(R.string.sms_empty_spam)
            currentQuery.isNotBlank() -> getString(R.string.sms_empty_search, currentQuery)
            else -> getString(R.string.sms_empty_inbox)
        }
    }

    private fun showConversationSheet(summary: ClassifiedSmsMessage) {
        val app = CallerIdApplication.get()
        app.smsDataSource.markThreadRead(summary.raw.threadId)

        val threadMsgs = app.smsDataSource.loadThreadMessages(summary.raw.threadId, summary.raw.sender)
        val timeFmt = SimpleDateFormat("HH:mm dd/MM", Locale.getDefault())

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val subtitleTv = TextView(this).apply {
            text = summary.subtitle
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@SmsInboxActivity, R.color.callapp_muted_text))
        }
        container.addView(subtitleTv)

        val historyText = buildString {
            val msgs = if (threadMsgs.isNotEmpty()) threadMsgs.takeLast(12) else listOf(summary.raw)
            msgs.forEach { m ->
                val who = if (m.isIncoming) summary.resolvedName else getString(R.string.label_you)
                val ts = if (m.timestampMs > 0L) timeFmt.format(Date(m.timestampMs)) else ""
                appendLine("[$ts] $who:")
                appendLine(m.body)
                appendLine()
            }
        }.trim()

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (180 * resources.displayMetrics.density).toInt()
            ).apply { topMargin = 16 }
        }
        val tvHistory = TextView(this).apply {
            text = historyText
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@SmsInboxActivity, R.color.callapp_dark_slate))
        }
        scroll.addView(tvHistory)
        container.addView(scroll)

        val replyInput = EditText(this).apply {
            hint = getString(R.string.sms_reply_hint)
            setPadding(16, 24, 16, 24)
        }
        container.addView(replyInput)

        MaterialAlertDialogBuilder(this)
            .setTitle(summary.resolvedName)
            .setView(container)
            .setPositiveButton(R.string.action_send) { _, _ ->
                val text = replyInput.text?.toString()?.trim().orEmpty()
                if (text.isBlank()) {
                    CallActionHelper.openSmsComposer(this, summary.raw.sender, "")
                    return@setPositiveButton
                }
                sendSmsWithFallback(summary.raw.sender, text)
            }
            .setNeutralButton(R.string.sms_btn_view_caller_id) { _, _ ->
                startActivity(CallerDetailActivity.createIntent(this, summary.raw.sender))
            }
            .setNegativeButton(R.string.action_more) { _, _ ->
                showThreadMoreActions(summary)
            }
            .show()
    }

    private fun showThreadMoreActions(summary: ClassifiedSmsMessage) {
        val isDefaultSms = PermissionHelper.isSmsRoleHeld(this)
        val options = arrayOf(
            getString(R.string.sms_action_call_name, summary.resolvedName),
            getString(if (summary.isSpam) R.string.sms_action_unblock_spam else R.string.sms_action_block_spam),
            getString(if (isDefaultSms) R.string.sms_action_delete_thread else R.string.sms_action_set_default_delete),
            getString(R.string.sms_action_open_system)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(summary.raw.sender)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> CallActionHelper.placeCall(this, summary.raw.sender)
                    1 -> {
                        val repo = CallerIdApplication.get().repository
                        if (summary.isSpam) {
                            repo.unblockNumber(summary.raw.sender)
                            repo.clearUserSpamReport(summary.raw.sender)
                            Toast.makeText(this, getString(R.string.sms_toast_unblocked, summary.raw.sender), Toast.LENGTH_SHORT).show()
                        } else {
                            repo.blockNumber(summary.raw.sender, summary.resolvedName)
                            repo.reportSpam(summary.raw.sender, summary.resolvedName, getString(R.string.sms_report_category))
                            Toast.makeText(this, getString(R.string.sms_toast_blocked_spam, summary.raw.sender), Toast.LENGTH_SHORT).show()
                        }
                        reloadMessages()
                    }
                    2 -> {
                        if (isDefaultSms) {
                            val deleted = CallerIdApplication.get().smsDataSource.deleteThreadFromSystem(summary.raw.threadId)
                            Toast.makeText(
                                this,
                                if (deleted) R.string.sms_toast_deleted else R.string.sms_toast_delete_failed,
                                Toast.LENGTH_SHORT
                            ).show()
                            reloadMessages()
                        } else {
                            val intent = PermissionHelper.createSmsRoleIntent(this)
                            if (intent != null) smsRoleLauncher.launch(intent)
                        }
                    }
                    3 -> CallActionHelper.openSmsComposer(this, summary.raw.sender, "")
                }
            }
            .show()
    }

    private fun promptComposeSms(prefillRecipient: String = "", prefillBody: String = "") {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etRecipient = EditText(this).apply {
            hint = getString(R.string.sms_compose_recipient_hint)
            setText(prefillRecipient)
        }
        val etBody = EditText(this).apply {
            hint = getString(R.string.sms_compose_body_hint)
            setText(prefillBody)
        }
        container.addView(etRecipient)
        container.addView(etBody)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.sms_compose_title)
            .setView(container)
            .setPositiveButton(R.string.action_send) { _, _ ->
                val to = etRecipient.text?.toString()?.trim().orEmpty()
                val body = etBody.text?.toString()?.trim().orEmpty()
                if (to.isBlank()) {
                    Toast.makeText(this, R.string.sms_compose_need_recipient, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (body.isBlank()) {
                    CallActionHelper.openSmsComposer(this, to, "")
                } else {
                    sendSmsWithFallback(to, body)
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun sendSmsWithFallback(recipient: String, body: String) {
        val res = CallerIdApplication.get().smsDataSource.sendSmsDirect(recipient, body)
        res.onSuccess { sentDirect ->
            if (sentDirect) {
                Toast.makeText(this, getString(R.string.sms_sent_toast, recipient), Toast.LENGTH_SHORT).show()
                reloadMessages()
            } else {
                CallActionHelper.openSmsComposer(this, recipient, body)
            }
        }.onFailure { err ->
            Toast.makeText(this, getString(R.string.sms_send_fallback_toast, err.message.orEmpty()), Toast.LENGTH_SHORT).show()
            CallActionHelper.openSmsComposer(this, recipient, body)
        }
    }

    private class SmsAdapter(
        private val onClick: (ClassifiedSmsMessage) -> Unit
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private var rows: List<AdListRow<ClassifiedSmsMessage>> = emptyList()
        private val dateFmt = SimpleDateFormat("dd/MM/yy", Locale.getDefault())

        fun submit(list: List<ClassifiedSmsMessage>) {
            rows = NativeAdListHelper.injectNativeAds(
                items = list,
                listPrefix = "sms",
                enabled = RemoteConfigs.native_item && AdsManager.isFullAdsEnabled()
            )
            notifyDataSetChanged()
        }

        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is AdListRow.Data -> VIEW_TYPE_DATA
            is AdListRow.NativeAd -> VIEW_TYPE_AD
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == VIEW_TYPE_AD) {
                val adSlot = inflater.inflate(R.layout.item_native_ad_slot, parent, false) as FrameLayout
                AdHolder(adSlot)
            } else {
                val view = inflater.inflate(R.layout.item_sms_message, parent, false)
                Holder(view, dateFmt, onClick)
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is AdListRow.Data -> (holder as Holder).bind(row.item)
                is AdListRow.NativeAd -> (holder as AdHolder).bind(row.slotKey)
            }
        }

        override fun getItemCount(): Int = rows.size

        class AdHolder(private val adContainer: FrameLayout) : RecyclerView.ViewHolder(adContainer) {
            fun bind(slotKey: String) {
                AdsManager.bindNativeListItem(adContainer, slotKey)
            }
        }

        companion object {
            private const val VIEW_TYPE_DATA = 0
            private const val VIEW_TYPE_AD = 1
        }

        class Holder(
            itemView: View,
            private val dateFmt: SimpleDateFormat,
            private val onClick: (ClassifiedSmsMessage) -> Unit
        ) : RecyclerView.ViewHolder(itemView) {
            private val tvAvatar: TextView = itemView.findViewById(R.id.tvSmsAvatar)
            private val tvSender: TextView = itemView.findViewById(R.id.tvSmsSender)
            private val tvDate: TextView = itemView.findViewById(R.id.tvSmsDate)
            private val tvBody: TextView = itemView.findViewById(R.id.tvSmsBody)
            private val tvTag: TextView = itemView.findViewById(R.id.tvSmsTag)

            fun bind(item: ClassifiedSmsMessage) {
                val ctx = itemView.context
                tvAvatar.text = item.resolvedName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
                val countBadge = if (item.unreadCount > 0) " (${item.unreadCount})" else ""
                tvSender.text = "${item.resolvedName}$countBadge"
                tvDate.text = if (item.raw.timestampMs > 0L) dateFmt.format(Date(item.raw.timestampMs)) else ""
                val prefix = if (!item.raw.isIncoming) ctx.getString(R.string.sms_sender_you_prefix) else ""
                tvBody.text = "$prefix${item.raw.body}"

                when {
                    item.isSpam -> {
                        tvAvatar.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.callapp_spam_red))
                        tvSender.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_spam_red))
                        tvTag.visibility = View.VISIBLE
                        tvTag.text = item.spamReason ?: ctx.getString(R.string.sms_suspected_spam)
                        tvTag.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.callapp_spam_soft))
                        tvTag.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_spam_red))
                    }
                    item.isImportant -> {
                        tvAvatar.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.callapp_primary_blue))
                        tvSender.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_dark_slate))
                        tvTag.visibility = View.VISIBLE
                        tvTag.text = item.subtitle
                        tvTag.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.callapp_primary_soft))
                        tvTag.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_primary_blue))
                    }
                    else -> {
                        tvAvatar.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.callapp_primary_blue))
                        tvSender.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_dark_slate))
                        tvTag.visibility = View.GONE
                    }
                }
                itemView.setOnClickListener { onClick(item) }
            }
        }
    }
}
