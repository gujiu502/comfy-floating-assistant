package com.gujiu.pdf.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.gujiu.pdf.R
import com.gujiu.pdf.data.files.PathFileUtils
import com.gujiu.pdf.databinding.ItemFileBinding
import java.io.File

class LocalFileAdapter(
    private val onOpen: (File) -> Unit,
    private val onMenu: (File, android.view.View) -> Unit,
) : RecyclerView.Adapter<LocalFileAdapter.Holder>() {
    private var items: List<File> = emptyList()

    fun submit(newItems: List<File>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        return Holder(ItemFileBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])
    override fun getItemCount(): Int = items.size

    inner class Holder(private val binding: ItemFileBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(file: File) {
            binding.fileIcon.setImageResource(R.drawable.ic_pdf)
            binding.nameText.text = file.name
            binding.metaText.text = PathFileUtils.formatBytes(file.length())
            binding.actionButton.setImageResource(R.drawable.ic_file_more)
            binding.actionButton.contentDescription = binding.root.context.getString(R.string.file_actions, file.name)
            binding.root.setOnClickListener { onOpen(file) }
            binding.actionButton.setOnClickListener { onMenu(file, it) }
        }
    }
}

