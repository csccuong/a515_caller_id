package com.numberlocator.callerid.blockspam.ui.main

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.domain.model.DeviceContact

class T9MatchAdapter(
    private val onRowClick: (DeviceContact) -> Unit,
    private val onDialClick: (DeviceContact) -> Unit
) : RecyclerView.Adapter<T9MatchAdapter.Holder>() {

    private var items: List<DeviceContact> = emptyList()

    fun submit(list: List<DeviceContact>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_contact, parent, false)
        return Holder(v, onRowClick, onDialClick)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    class Holder(
        itemView: View,
        private val onRowClick: (DeviceContact) -> Unit,
        private val onDialClick: (DeviceContact) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {
        private val tvAvatar: TextView = itemView.findViewById(R.id.tvContactAvatar)
        private val tvName: TextView = itemView.findViewById(R.id.tvContactName)
        private val tvNumber: TextView = itemView.findViewById(R.id.tvContactNumber)
        private val btnFav: ImageButton = itemView.findViewById(R.id.btnContactFavorite)
        private val btnDial: ImageButton = itemView.findViewById(R.id.btnContactDial)

        fun bind(entry: DeviceContact) {
            tvAvatar.text = entry.name.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
            tvName.text = entry.name
            tvNumber.text = entry.phoneNumber
            btnFav.visibility = View.GONE
            itemView.setOnClickListener { onRowClick(entry) }
            btnDial.setOnClickListener { onDialClick(entry) }
        }
    }
}
