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
import com.numberlocator.callerid.blockspam.databinding.ItemCallRecordBinding
import com.numberlocator.callerid.blockspam.domain.model.CallRecordType
import com.numberlocator.callerid.blockspam.domain.usecase.MergedCallGroup
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.numberlocator.callerid.blockspam.util.LocalizedLabels.localizedLabel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CallRecordAdapter(
    private val onClick: (MergedCallGroup) -> Unit,
    private val onLongClick: (MergedCallGroup) -> Unit
) : ListAdapter<AdListRow<MergedCallGroup>, RecyclerView.ViewHolder>(DiffCallback) {

    fun submitCalls(groups: List<MergedCallGroup>) {
        val rows = NativeAdListHelper.injectNativeAds(
            items = groups,
            listPrefix = "calls",
            enabled = RemoteConfigs.native_item && AdsManager.isFullAdsEnabled()
        )
        submitList(rows)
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
            val binding = ItemCallRecordBinding.inflate(inflater, parent, false)
            Holder(binding, onClick, onLongClick)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is AdListRow.Data -> (holder as Holder).bind(row.item)
            is AdListRow.NativeAd -> (holder as AdHolder).bind(row.slotKey)
        }
    }

    class AdHolder(private val adContainer: FrameLayout) : RecyclerView.ViewHolder(adContainer) {
        fun bind(slotKey: String) {
            AdsManager.bindNativeListItem(adContainer, slotKey)
        }
    }

    class Holder(
        private val binding: ItemCallRecordBinding,
        private val onClick: (MergedCallGroup) -> Unit,
        private val onLongClick: (MergedCallGroup) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        private val timeFormat = SimpleDateFormat("HH:mm dd/MM", Locale.getDefault())

        fun bind(group: MergedCallGroup) {
            val item = group.primary
            val ctx = binding.root.context
            val baseName = item.displayName.ifBlank { item.rawNumber }
            binding.tvItemName.text = if (group.count > 1) "$baseName (${group.count})" else baseName
            binding.tvItemAvatar.text = item.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"

            val isWarning = item.isSpam || item.callType == CallRecordType.BLOCKED
            binding.tvItemAvatar.backgroundTintList = ContextCompat.getColorStateList(
                ctx,
                if (isWarning) R.color.callapp_spam_red else R.color.callapp_primary_blue
            )
            binding.tvItemName.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isWarning) R.color.callapp_spam_red else R.color.callapp_dark_slate
                )
            )

            val callTypeIcon = when (item.callType) {
                CallRecordType.INCOMING -> R.drawable.ic_incoming_dark
                CallRecordType.OUTGOING -> R.drawable.ic_outgoing
                CallRecordType.MISSED -> R.drawable.ic_incoming_missed
                CallRecordType.REJECTED -> R.drawable.ic_incoming_rejected
                CallRecordType.BLOCKED -> R.drawable.ic_incoming_blocked
            }
            binding.ivItemCallType.setImageResource(callTypeIcon)

            val durationText = if (item.durationSeconds > 0) " • ${ctx.getString(R.string.duration_secs, item.durationSeconds)}" else ""
            val reminderText = if (item.reminderAtMs != null && item.reminderAtMs > System.currentTimeMillis()) {
                ctx.getString(R.string.call_item_reminder_suffix)
            } else ""
            val typeLabel = item.callType.localizedLabel(ctx)
            binding.tvItemNumber.text = if (baseName != item.rawNumber && item.rawNumber.isNotBlank()) {
                "${item.rawNumber} • $typeLabel$durationText$reminderText"
            } else {
                "$typeLabel$durationText$reminderText"
            }
            binding.tvItemTime.text = timeFormat.format(Date(item.timestampMs))

            when {
                item.callType == CallRecordType.BLOCKED -> {
                    binding.tvItemStatusPill.visibility = View.VISIBLE
                    binding.tvItemStatusPill.text = ctx.getString(R.string.call_item_status_blocked)
                    binding.tvItemStatusPill.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_spam_red))
                    binding.tvItemStatusPill.backgroundTintList = ContextCompat.getColorStateList(ctx, R.color.callapp_spam_soft)
                }
                item.isSpam -> {
                    binding.tvItemStatusPill.visibility = View.VISIBLE
                    binding.tvItemStatusPill.text = ctx.getString(R.string.call_item_status_spam)
                    binding.tvItemStatusPill.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_spam_red))
                    binding.tvItemStatusPill.backgroundTintList = ContextCompat.getColorStateList(ctx, R.color.callapp_spam_soft)
                }
                item.reminderAtMs != null -> {
                    binding.tvItemStatusPill.visibility = View.VISIBLE
                    binding.tvItemStatusPill.text = ctx.getString(R.string.call_item_status_reminder)
                    binding.tvItemStatusPill.setTextColor(ContextCompat.getColor(ctx, R.color.callapp_primary_blue))
                    binding.tvItemStatusPill.backgroundTintList = ContextCompat.getColorStateList(ctx, R.color.callapp_primary_soft)
                }
                else -> {
                    binding.tvItemStatusPill.visibility = View.GONE
                }
            }

            if (item.note.isNotBlank()) {
                binding.tvItemNote.visibility = View.VISIBLE
                binding.tvItemNote.text = ctx.getString(R.string.call_item_note_prefix, item.note)
            } else {
                binding.tvItemNote.visibility = View.GONE
            }

            binding.btnItemDial.setOnClickListener {
                if (item.rawNumber.isNotBlank()) {
                    CallActionHelper.placeCall(ctx, item.rawNumber)
                }
            }
            binding.root.setOnClickListener { onClick(group) }
            binding.root.setOnLongClickListener {
                onLongClick(group)
                true
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<AdListRow<MergedCallGroup>>() {
        override fun areItemsTheSame(
            oldItem: AdListRow<MergedCallGroup>,
            newItem: AdListRow<MergedCallGroup>
        ): Boolean = when {
            oldItem is AdListRow.Data && newItem is AdListRow.Data ->
                oldItem.item.primary.id == newItem.item.primary.id && oldItem.item.count == newItem.item.count
            oldItem is AdListRow.NativeAd && newItem is AdListRow.NativeAd ->
                oldItem.slotKey == newItem.slotKey
            else -> false
        }

        override fun areContentsTheSame(
            oldItem: AdListRow<MergedCallGroup>,
            newItem: AdListRow<MergedCallGroup>
        ): Boolean = oldItem == newItem
    }

    companion object {
        private const val VIEW_TYPE_DATA = 0
        private const val VIEW_TYPE_AD = 1
    }
}
