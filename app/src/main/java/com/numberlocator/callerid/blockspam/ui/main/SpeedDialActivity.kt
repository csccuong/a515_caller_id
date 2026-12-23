package com.numberlocator.callerid.blockspam.ui.main

import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.ads.AdsManager
import com.numberlocator.callerid.blockspam.databinding.ActivitySpeedDialBinding
import com.numberlocator.callerid.blockspam.domain.model.DeviceContact
import com.numberlocator.callerid.blockspam.domain.model.SpeedDialEntry
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.numberlocator.callerid.blockspam.util.LocaleHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SpeedDialActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySpeedDialBinding
    private var contacts: List<DeviceContact> = emptyList()
    private var isLeavingWithAd = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySpeedDialBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.speedDialToolbar.setNavigationOnClickListener { navigateBackWithAd() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                navigateBackWithAd()
            }
        })
        AdsManager.showBannerAll(this, binding.frAdsBannerAll)

        val app = CallerIdApplication.get()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val s = app.repository.settings.value
                contacts = app.contactsDataSource.loadAllContacts(s.defaultCountryCode, s.defaultRegionCode)
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.repository.speedDialMap.collect { map ->
                    renderSlots(map)
                }
            }
        }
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

    private fun renderSlots(map: Map<Int, SpeedDialEntry>) {
        binding.speedDialSlotsContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)

        for (digit in 2..9) {
            val row = inflater.inflate(R.layout.item_contact, binding.speedDialSlotsContainer, false)
            val tvAvatar = row.findViewById<TextView>(R.id.tvContactAvatar)
            val tvName = row.findViewById<TextView>(R.id.tvContactName)
            val tvNumber = row.findViewById<TextView>(R.id.tvContactNumber)
            val btnEdit = row.findViewById<ImageButton>(R.id.btnContactFavorite)
            val btnDial = row.findViewById<ImageButton>(R.id.btnContactDial)

            tvAvatar.text = digit.toString()
            val entry = map[digit]

            btnEdit.setImageResource(R.drawable.ic_edit_24)
            btnEdit.imageTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.callapp_muted_text)
            )

            if (entry != null) {
                tvName.text = entry.displayName
                tvName.setTextColor(ContextCompat.getColor(this, R.color.callapp_dark_slate))
                tvNumber.text = getString(R.string.speed_dial_key_number, digit, entry.rawNumber)
                btnDial.visibility = View.VISIBLE
                btnDial.setOnClickListener {
                    CallActionHelper.placeCall(this, entry.rawNumber)
                }
            } else {
                tvName.text = getString(R.string.dialog_speed_dial_slot_empty, digit)
                tvName.setTextColor(ContextCompat.getColor(this, R.color.callapp_muted_text))
                tvNumber.text = getString(R.string.speed_dial_tap_assign)
                btnDial.visibility = View.GONE
            }

            btnEdit.setOnClickListener { openSlotOptions(digit, entry) }
            row.setOnClickListener { openSlotOptions(digit, entry) }

            binding.speedDialSlotsContainer.addView(row)
        }
    }

    private fun openSlotOptions(digit: Int, existing: SpeedDialEntry?) {
        val repo = CallerIdApplication.get().repository
        if (existing == null) {
            promptAssign(digit)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.dialog_speed_dial_slot_title, digit, existing.displayName))
            .setItems(
                arrayOf(
                    getString(R.string.dialog_speed_dial_call_now, existing.rawNumber),
                    getString(R.string.dialog_speed_dial_change),
                    getString(R.string.dialog_speed_dial_remove)
                )
            ) { _, which ->
                when (which) {
                    0 -> CallActionHelper.placeCall(this, existing.rawNumber)
                    1 -> promptAssign(digit)
                    2 -> {
                        repo.removeSpeedDial(digit)
                        Toast.makeText(this, getString(R.string.dialog_speed_dial_removed, digit), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun promptAssign(digit: Int) {
        val repo = CallerIdApplication.get().repository
        val top = contacts.take(20)
        if (top.isNotEmpty()) {
            val labels = (top.map { "${it.name} (${it.phoneNumber})" } + getString(R.string.dialog_speed_dial_manual)).toTypedArray()
            MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.speed_dial_assign_contact_title, digit))
                .setItems(labels) { _, which ->
                    if (which < top.size) {
                        val c = top[which]
                        repo.assignSpeedDial(digit, c.phoneNumber, c.name)
                        Toast.makeText(this, getString(R.string.main_speed_dial_assigned_toast, digit, c.name), Toast.LENGTH_SHORT).show()
                    } else {
                        promptManualInput(digit)
                    }
                }
                .show()
        } else {
            promptManualInput(digit)
        }
    }

    private fun promptManualInput(digit: Int) {
        val repo = CallerIdApplication.get().repository
        val input = EditText(this).apply {
            hint = getString(R.string.dialog_speed_dial_manual_hint, digit)
            inputType = InputType.TYPE_CLASS_PHONE
            setPadding(48, 32, 48, 24)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.dialog_speed_dial_manual_title, digit))
            .setView(input)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val raw = input.text?.toString()?.trim().orEmpty()
                if (raw.isNotEmpty()) {
                    val name = repo.lookupCaller(raw).displayName
                    repo.assignSpeedDial(digit, raw, name)
                    Toast.makeText(this, getString(R.string.main_speed_dial_assigned_toast, digit, name), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }
}
