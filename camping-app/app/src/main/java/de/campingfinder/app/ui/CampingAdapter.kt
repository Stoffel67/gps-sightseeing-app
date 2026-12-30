package de.campingfinder.app.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import de.campingfinder.app.data.CampingItem
import de.campingfinder.app.data.GeoUtils
import de.campingfinder.app.databinding.ItemCampingBinding

class CampingAdapter(
    private val onItemClick: (CampingItem) -> Unit,
    private val onRouteClick: (CampingItem) -> Unit
) : RecyclerView.Adapter<CampingAdapter.CampingViewHolder>() {

    private val items = mutableListOf<CampingItem>()

    fun submitList(newItems: List<CampingItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CampingViewHolder {
        val binding = ItemCampingBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return CampingViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CampingViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class CampingViewHolder(private val binding: ItemCampingBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: CampingItem) {
            binding.tvCategoryBadge.text = item.category.glyph
            binding.tvCategoryBadge.backgroundTintList = ColorStateList.valueOf(item.category.colorInt)
            binding.tvItemName.text = item.name
            binding.tvItemMeta.text = "${item.category.singularName} · ${GeoUtils.formatDistanceAndDrive(item)}"

            val extras = buildList {
                if (!item.stars.isNullOrBlank()) add("${item.stars}★")
                addAll(item.amenityBadges())
                if (!item.feeInfo.isNullOrBlank()) add(item.feeInfo)
                if (isEmpty() && !item.address.isNullOrBlank()) add(item.address)
            }
            if (extras.isNotEmpty()) {
                binding.tvItemExtra.text = extras.joinToString(" · ")
                binding.tvItemExtra.visibility = View.VISIBLE
            } else {
                binding.tvItemExtra.visibility = View.GONE
            }

            binding.root.setOnClickListener { onItemClick(item) }
            binding.btnQuickRoute.setOnClickListener { onRouteClick(item) }
        }
    }
}
