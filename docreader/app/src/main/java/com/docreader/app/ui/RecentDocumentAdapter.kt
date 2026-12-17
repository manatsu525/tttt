package com.docreader.app.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.docreader.app.databinding.ItemRecentDocumentBinding
import com.docreader.app.model.RecentDocument
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecentDocumentAdapter(
    private val onOpen: (RecentDocument) -> Unit,
    private val onRemove: (RecentDocument) -> Unit
) : RecyclerView.Adapter<RecentDocumentAdapter.ViewHolder>() {

    private val items = ArrayList<RecentDocument>()
    private val dateFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

    fun submitList(list: List<RecentDocument>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemRecentDocumentBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(
        private val binding: ItemRecentDocumentBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(doc: RecentDocument) {
            binding.tvBadge.text = doc.type.badge
            val bg = binding.tvBadge.background?.mutate() as? GradientDrawable
            bg?.setColor(Color.parseColor(doc.type.badgeColorHex))
            binding.tvDocName.text = doc.displayName

            val sizeText = if (doc.sizeBytes > 0) {
                Formatter.formatShortFileSize(binding.root.context, doc.sizeBytes)
            } else {
                doc.type.displayName
            }
            val timeText = if (doc.lastOpenedAt > 0) {
                dateFormat.format(Date(doc.lastOpenedAt))
            } else {
                ""
            }
            binding.tvDocMeta.text = listOf(doc.type.displayName, sizeText, timeText)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" · ")

            binding.root.setOnClickListener { onOpen(doc) }
            binding.btnRemove.setOnClickListener { onRemove(doc) }
        }
    }
}
