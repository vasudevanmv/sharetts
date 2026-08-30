package com.vasudevanmv.sharetts

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

class ParagraphAdapter(
    private var paragraphs: List<String> = emptyList(),
    private val onParagraphClick: (Int) -> Unit
) : RecyclerView.Adapter<ParagraphAdapter.ViewHolder>() {

    private var activeIndex = -1

    class ViewHolder(val textView: TextView) : RecyclerView.ViewHolder(textView)

    fun submit(newParagraphs: List<String>) {
        paragraphs = newParagraphs
        activeIndex = -1
        notifyDataSetChanged()
    }

    fun setActiveIndex(index: Int) {
        val old = activeIndex
        activeIndex = index
        if (old in paragraphs.indices) notifyItemChanged(old)
        if (activeIndex in paragraphs.indices) notifyItemChanged(activeIndex)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_paragraph, parent, false) as TextView
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.textView.text = paragraphs[position]
        val isActive = position == activeIndex
        holder.textView.setBackgroundColor(
            ContextCompat.getColor(holder.textView.context, if (isActive) R.color.highlight else android.R.color.transparent)
        )
        holder.textView.setOnClickListener { onParagraphClick(position) }
    }

    override fun getItemCount(): Int = paragraphs.size
}
