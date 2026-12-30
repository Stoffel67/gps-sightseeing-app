package de.campingfinder.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import de.campingfinder.app.data.GeocodingResult
import de.campingfinder.app.databinding.ItemGeocodingBinding

class GeocodingAdapter(
    private val onSelect: (GeocodingResult) -> Unit
) : RecyclerView.Adapter<GeocodingAdapter.GeoViewHolder>() {

    private val items = mutableListOf<GeocodingResult>()

    fun submitList(newItems: List<GeocodingResult>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GeoViewHolder {
        val binding = ItemGeocodingBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return GeoViewHolder(binding)
    }

    override fun onBindViewHolder(holder: GeoViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class GeoViewHolder(private val binding: ItemGeocodingBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: GeocodingResult) {
            binding.tvGeoName.text = item.name
            if (item.subtitle.isNotBlank()) {
                binding.tvGeoSubtitle.text = item.subtitle
                binding.tvGeoSubtitle.visibility = View.VISIBLE
            } else {
                binding.tvGeoSubtitle.visibility = View.GONE
            }
            binding.root.setOnClickListener { onSelect(item) }
        }
    }
}
