package com.numberlocator.callerid.blockspam.ui.idplus

import android.Manifest
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ImageButton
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.ads.AdsManager
import com.numberlocator.callerid.blockspam.databinding.ActivityIdPlusBinding
import com.numberlocator.callerid.blockspam.domain.model.CallerIdentity
import com.numberlocator.callerid.blockspam.domain.model.LookupSource
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer
import com.numberlocator.callerid.blockspam.ui.detail.CallerDetailActivity
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.numberlocator.callerid.blockspam.util.LocaleHelper
import com.numberlocator.callerid.blockspam.util.PermissionHelper

class IdPlusActivity : AppCompatActivity() {

    private lateinit var binding: ActivityIdPlusBinding
    private lateinit var adapter: IdentifiedNumberAdapter
    private var updatingSwitch = false
    private var isLeavingWithAd = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    private val smsPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        loadIdentifiedNumbers()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityIdPlusBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.idPlusToolbar.setNavigationOnClickListener { navigateBackWithAd() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                navigateBackWithAd()
            }
        })
        AdsManager.showNativeAllFixed(this, binding.frAdsNativeAll, "id_plus")

        binding.btnIdPlusGrantSms.setOnClickListener {
            smsPermLauncher.launch(Manifest.permission.READ_SMS)
        }

        binding.btnIdPlusSearch.setOnClickListener { triggerLookup() }
        binding.etIdPlusLookup.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                triggerLookup()
                true
            } else {
                false
            }
        }

        binding.swIdPlusClipboard.setOnCheckedChangeListener { _, checked ->
            if (!updatingSwitch) {
                CallerIdApplication.get().repository.updateSettings {
                    it.copy(clipboardLookupEnabled = checked)
                }
            }
        }

        adapter = IdentifiedNumberAdapter(
            onRowClick = { id -> startActivity(CallerDetailActivity.createIntent(this, id.rawNumber)) },
            onDialClick = { id -> CallActionHelper.placeCall(this, id.rawNumber) }
        )
        binding.rvIdPlusUnknowns.layoutManager = LinearLayoutManager(this)
        binding.rvIdPlusUnknowns.adapter = adapter

        val app = CallerIdApplication.get()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    app.syncManager.smsSyncTick.collect { tick ->
                        if (tick > 0L) loadIdentifiedNumbers()
                    }
                }
                launch {
                    app.syncManager.contactsSyncTick.collect { tick ->
                        if (tick > 0L) loadIdentifiedNumbers()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        CallerIdApplication.get().syncManager.refreshRegistrations()
        loadIdentifiedNumbers()
    }

    private fun navigateBackWithAd() {
        if (isLeavingWithAd) return
        isLeavingWithAd = true
        AdsManager.showInterBack(this) {
            finish()
        }
    }

    private fun triggerLookup() {
        val number = binding.etIdPlusLookup.text?.toString()?.trim().orEmpty()
        if (number.isBlank()) {
            Toast.makeText(this, R.string.idplus_enter_number, Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(CallerDetailActivity.createIntent(this, number))
    }

    private fun loadIdentifiedNumbers() {
        val app = CallerIdApplication.get()
        val settings = app.repository.settings.value
        updatingSwitch = true
        binding.swIdPlusClipboard.isChecked = settings.clipboardLookupEnabled
        updatingSwitch = false

        val hasSms = PermissionHelper.hasSmsPermission(this)
        binding.cardIdPlusSmsPerm.visibility = if (hasSms) View.GONE else View.VISIBLE

        lifecycleScope.launch {
            val identified = withContext(Dispatchers.IO) {
                // Ensure cached contact map is warm before lookups
                app.contactsDataSource.loadAllContacts(settings.defaultCountryCode, settings.defaultRegionCode)

                val seenKeys = HashSet<String>()
                val list = mutableListOf<CallerIdentity>()

                if (hasSms) {
                    app.smsDataSource.loadRecentSmsMessages(limit = 120)
                        .filter { it.isIncoming }
                        .forEach { sms ->
                            val raw = sms.sender
                            if (raw.isNotBlank() && !PhoneNormalizer.isPrivateOrHidden(raw)) {
                                val norm = PhoneNormalizer.normalize(
                                    raw,
                                    settings.defaultCountryCode,
                                    settings.defaultRegionCode
                                ).ifBlank { raw }
                                if (seenKeys.add(norm)) {
                                    val id = app.repository.lookupCaller(raw)
                                    if (!id.isSavedContact) list.add(id)
                                }
                            }
                        }
                }

                app.repository.callHistory.value.forEach { rec ->
                    val raw = rec.rawNumber
                    if (raw.isNotBlank() && !PhoneNormalizer.isPrivateOrHidden(raw)) {
                        val norm = PhoneNormalizer.normalize(
                            raw,
                            settings.defaultCountryCode,
                            settings.defaultRegionCode
                        ).ifBlank { raw }
                        if (seenKeys.add(norm)) {
                            val id = app.repository.lookupCaller(raw)
                            if (!id.isSavedContact) list.add(id)
                        }
                    }
                }
                list
            }

            if (isFinishing || isDestroyed) return@launch
            adapter.submit(identified)
            val isEmpty = identified.isEmpty()
            binding.idPlusEmptyContainer.visibility = if (isEmpty) View.VISIBLE else View.GONE
            binding.rvIdPlusUnknowns.visibility = if (isEmpty) View.GONE else View.VISIBLE
        }
    }

    private class IdentifiedNumberAdapter(
        private val onRowClick: (CallerIdentity) -> Unit,
        private val onDialClick: (CallerIdentity) -> Unit
    ) : RecyclerView.Adapter<IdentifiedNumberAdapter.Holder>() {

        private var items: List<CallerIdentity> = emptyList()

        fun submit(list: List<CallerIdentity>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_contact, parent, false)
            return Holder(view, onRowClick, onDialClick)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount(): Int = items.size

        class Holder(
            itemView: View,
            private val onRowClick: (CallerIdentity) -> Unit,
            private val onDialClick: (CallerIdentity) -> Unit
        ) : RecyclerView.ViewHolder(itemView) {
            private val tvAvatar: TextView = itemView.findViewById(R.id.tvContactAvatar)
            private val tvName: TextView = itemView.findViewById(R.id.tvContactName)
            private val tvNumber: TextView = itemView.findViewById(R.id.tvContactNumber)
            private val tvBadge: TextView = itemView.findViewById(R.id.tvContactIntlBadge)
            private val btnFav: ImageButton = itemView.findViewById(R.id.btnContactFavorite)
            private val btnDial: ImageButton = itemView.findViewById(R.id.btnContactDial)

            fun bind(item: CallerIdentity) {
                val ctx = itemView.context
                tvAvatar.text = item.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
                tvName.text = item.displayName
                tvNumber.text = listOfNotNull(
                    item.rawNumber.takeIf { it != item.displayName },
                    item.subtitle.takeIf { it.isNotBlank() }
                ).joinToString(" • ").ifBlank { ctx.getString(R.string.idplus_unsaved_number) }

                btnFav.visibility = View.GONE
                if (item.isSpam || item.isBlocked) {
                    tvBadge.visibility = View.VISIBLE
                    tvBadge.text = if (item.isBlocked) ctx.getString(R.string.filter_blocked) else ctx.getString(R.string.idplus_badge_spam, item.spamScore)
                    tvBadge.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_spam_red))
                    tvName.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_spam_red))
                } else if (item.lookupSource == LookupSource.OFFLINE_DIRECTORY) {
                    tvBadge.visibility = View.VISIBLE
                    tvBadge.text = ctx.getString(R.string.idplus_badge_directory)
                    tvBadge.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_primary_blue))
                    tvName.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_dark_slate))
                } else {
                    tvBadge.visibility = View.GONE
                    tvName.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_dark_slate))
                }

                itemView.setOnClickListener { onRowClick(item) }
                btnDial.setOnClickListener { onDialClick(item) }
            }
        }
    }
}
