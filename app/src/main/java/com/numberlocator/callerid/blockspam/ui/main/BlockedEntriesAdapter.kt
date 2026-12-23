package com.numberlocator.callerid.blockspam.ui.main

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.numberlocator.callerid.blockspam.databinding.ItemBlockedEntryBinding
import com.numberlocator.callerid.blockspam.domain.model.BlockRuleType

sealed class BlockScreenListItem {
    abstract val itemId: String
    abstract val title: String
    abstract val subtitle: String
    abstract val canRemove: Boolean

    data class NumberItem(
        val blockId: String,
        val number: String,
        val displayName: String,
        override val title: String,
        override val subtitle: String
    ) : BlockScreenListItem() {
        override val itemId: String = "num:$blockId"
        override val canRemove: Boolean = true
    }

    data class RuleItem(
        val ruleId: String,
        val pattern: String,
        val ruleType: BlockRuleType,
        val label: String,
        override val title: String,
        override val subtitle: String
    ) : BlockScreenListItem() {
        override val itemId: String = "rule:$ruleId"
        override val canRemove: Boolean = true
    }

    data class SpamItem(
        val number: String,
        val userReported: Boolean,
        override val title: String,
        override val subtitle: String
    ) : BlockScreenListItem() {
        override val itemId: String = "spam:$number"
        override val canRemove: Boolean = userReported
    }

    data class IncognitoItem(
        val number: String,
        override val title: String,
        override val subtitle: String
    ) : BlockScreenListItem() {
        override val itemId: String = "incog:$number"
        override val canRemove: Boolean = true
    }
}

class BlockedEntriesAdapter(
    private val onRemove: (BlockScreenListItem) -> Unit,
    private val onEdit: (BlockScreenListItem) -> Unit = {}
) : ListAdapter<BlockScreenListItem, BlockedEntriesAdapter.Holder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemBlockedEntryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding, onRemove, onEdit)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    class Holder(
        private val binding: ItemBlockedEntryBinding,
        private val onRemove: (BlockScreenListItem) -> Unit,
        private val onEdit: (BlockScreenListItem) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: BlockScreenListItem) {
            binding.tvBlockedTitle.text = item.title
            binding.tvBlockedSubtitle.text = item.subtitle
            binding.btnBlockedRemove.visibility = if (item.canRemove) View.VISIBLE else View.GONE
            binding.btnBlockedRemove.setOnClickListener { onRemove(item) }
            binding.root.setOnClickListener { onEdit(item) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<BlockScreenListItem>() {
        override fun areItemsTheSame(oldItem: BlockScreenListItem, newItem: BlockScreenListItem): Boolean =
            oldItem.itemId == newItem.itemId

        override fun areContentsTheSame(oldItem: BlockScreenListItem, newItem: BlockScreenListItem): Boolean =
            oldItem == newItem
    }
}
