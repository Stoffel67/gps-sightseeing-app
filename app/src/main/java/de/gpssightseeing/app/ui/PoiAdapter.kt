package de.gpssightseeing.app.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import de.gpssightseeing.app.data.GeoUtils
import de.gpssightseeing.app.data.PoiItem
import de.gpssightseeing.app.databinding.ItemPoiBinding

class PoiAdapter(
    private val onItemClick: (PoiItem) -> Unit,
    private val onRouteClick: (PoiItem) -> Unit
) : RecyclerView.Adapter<PoiAdapter.PoiViewHolder>() {

    private val items = mutableListOf<PoiItem>()

    fun submitList(newItems: List<PoiItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PoiViewHolder {
        val binding = ItemPoiBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return PoiViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PoiViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class PoiViewHolder(private val binding: ItemPoiBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: PoiItem) {
            binding.tvCategoryBadge.text = item.category.glyph
            binding.tvCategoryBadge.backgroundTintList = ColorStateList.valueOf(item.category.colorInt)
            binding.tvPoiName.text = item.name
            binding.tvPoiMeta.text = "${item.category.singularName} · ${GeoUtils.formatWalkingSummary(item)}"

            val extraParts = buildList {
                if (!item.startDate.isNullOrBlank()) add("Erbaut ${item.startDate}")
                if (!item.cuisine.isNullOrBlank()) add(item.cuisine)
                if (!item.address.isNullOrBlank()) add(item.address)
                else if (!item.openingHours.isNullOrBlank()) add(item.openingHours)
                if (!item.wikipediaUrl.isNullOrBlank()) add("Wikipedia")
            }

            if (extraParts.isNotEmpty()) {
                binding.tvPoiExtra.text = extraParts.joinToString(" · ")
                binding.tvPoiExtra.visibility = View.VISIBLE
            } else {
                binding.tvPoiExtra.visibility = View.GONE
            }

            binding.root.setOnClickListener { onItemClick(item) }
            binding.btnQuickRoute.setOnClickListener { onRouteClick(item) }
        }
    }
}
