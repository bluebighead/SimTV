package com.simtv.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.simtv.app.databinding.ItemChannelBinding
import com.simtv.app.model.Channel

class ChannelListAdapter(
    private val onClick: (Channel) -> Unit
) : RecyclerView.Adapter<ChannelListAdapter.VH>() {

    private var items: List<Channel> = emptyList()
    var playingNumber: Int = -1

    fun setItems(newItems: List<Channel>) {
        items = newItems
        notifyDataSetChanged()
    }

    class VH(val binding: ItemChannelBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemChannelBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ch = items[position]
        val b = holder.binding
        b.itemNumber.text = "%03d".format(ch.number)
        b.itemName.text = ch.name
        b.itemSub.text = if (ch.urls.size > 1) "${ch.group} · ${ch.urls.size} 条线路" else ch.group
        val playing = ch.number == playingNumber
        b.itemLive.visibility = if (playing) View.VISIBLE else View.GONE
        b.root.isSelected = playing
        b.root.setOnClickListener { onClick(ch) }
    }
}
