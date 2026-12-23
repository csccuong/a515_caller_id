package com.numberlocator.callerid.blockspam.ui.main

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.ads.AdListRow
import com.numberlocator.callerid.blockspam.ads.AdsManager
import com.numberlocator.callerid.blockspam.ads.NativeAdListHelper
import com.numberlocator.callerid.blockspam.ads.RemoteConfigs
import com.numberlocator.callerid.blockspam.databinding.ItemContactBinding
import com.numberlocator.callerid.blockspam.domain.model.DeviceContact
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer

class ContactAdapter(
    private val onClick: (DeviceContact) -> Unit,
    private val onDial: (DeviceContact) -> Unit,
    private val onToggleFavorite: (DeviceContact) -> Unit = {}
) : ListAdapter<AdListRow<DeviceContact>, RecyclerView.ViewHolder>(DiffCallback) {

    private var homeCountryCode: String = ""
    private var homeRegionCode: String = ""

    fun submitContacts(contacts: List<DeviceContact>) {
        val rows = NativeAdListHelper.injectNativeAds(
            items = contacts,
            listPrefix = "contacts",
            enabled = RemoteConfigs.native_item && AdsManager.isFullAdsEnabled()
        )
        submitList(rows)
    }

    fun updateRegion(countryCode: String, regionCode: String) {
        if (homeCountryCode != countryCode || homeRegionCode != regionCode) {
            homeCountryCode = countryCode
            homeRegionCode = regionCode
            notifyDataSetChanged()
        }
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is AdListRow.Data -> VIEW_TYPE_DATA
        is AdListRow.NativeAd -> VIEW_TYPE_AD
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_AD) {
            val view = inflater.inflate(R.layout.item_native_ad_slot, parent, false) as FrameLayout
            AdHolder(view)
        } else {
            val binding = ItemContactBinding.inflate(inflater, parent, false)
            Holder(binding, onClick, onDial, onToggleFavorite)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is AdListRow.Data -> (holder as Holder).bind(row.item, homeCountryCode, homeRegionCode)
            is AdListRow.NativeAd -> (holder as AdHolder).bind(row.slotKey)
        }
    }

    class AdHolder(private val adContainer: FrameLayout) : RecyclerView.ViewHolder(adContainer) {
        fun bind(slotKey: String) {
            AdsManager.bindNativeListItem(adContainer, slotKey)
        }
    }

    class Holder(
        private val binding: ItemContactBinding,
        private val onClick: (DeviceContact) -> Unit,
        private val onDial: (DeviceContact) -> Unit,
        private val onToggleFavorite: (DeviceContact) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DeviceContact, homeCountryCode: String, homeRegionCode: String) {
            binding.tvContactName.text = item.name
            val numberLabel = if (item.normalizedNumber.isNotBlank() && item.normalizedNumber != item.phoneNumber) {
                "${item.phoneNumber} • ${item.normalizedNumber}"
            } else {
                item.phoneNumber
            }
            binding.tvContactNumber.text = numberLabel
            binding.tvContactAvatar.text = item.name.firstOrNull()?.uppercaseChar()?.toString() ?: "?"

            val isIntl = PhoneNormalizer.isInternational(
                item.phoneNumber,
                homeCountryCode,
                homeRegionCode
            )
            binding.tvContactIntlBadge.visibility = if (isIntl) View.VISIBLE else View.GONE

            binding.btnContactFavorite.visibility = if (item.id < 0L) View.GONE else View.VISIBLE
            binding.btnContactFavorite.setImageResource(
                if (item.isFavorite) R.drawable.ic_star_filled_24
                else R.drawable.ic_star_outline_24
            )
            binding.btnContactFavorite.imageTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(
                    binding.root.context,
                    if (item.isFavorite) R.color.caller_warn_amber else R.color.callapp_muted_text
                )
            )
            binding.btnContactFavorite.setOnClickListener { onToggleFavorite(item) }
            binding.root.setOnClickListener { onClick(item) }
            binding.btnContactDial.setOnClickListener { onDial(item) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<AdListRow<DeviceContact>>() {
        override fun areItemsTheSame(
            oldItem: AdListRow<DeviceContact>,
            newItem: AdListRow<DeviceContact>
        ): Boolean = when {
            oldItem is AdListRow.Data && newItem is AdListRow.Data ->
                oldItem.item.id == newItem.item.id && oldItem.item.normalizedNumber == newItem.item.normalizedNumber
            oldItem is AdListRow.NativeAd && newItem is AdListRow.NativeAd ->
                oldItem.slotKey == newItem.slotKey
            else -> false
        }

        override fun areContentsTheSame(
            oldItem: AdListRow<DeviceContact>,
            newItem: AdListRow<DeviceContact>
        ): Boolean = oldItem == newItem
    }

    companion object {
        private const val VIEW_TYPE_DATA = 0
        private const val VIEW_TYPE_AD = 1
    }
}
