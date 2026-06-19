package com.gujiu.pdf.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.gujiu.pdf.R
import com.gujiu.pdf.data.files.PathFileUtils
import com.gujiu.pdf.data.model.RemoteFileItem
import com.gujiu.pdf.databinding.ItemFileBinding

class RemoteFileAdapter(
    private val onOpen: (RemoteFileItem) -> Unit,
    private val onDownload: (RemoteFileItem) -> Unit,
) : RecyclerView.Adapter<RemoteFileAdapter.Holder>() {
    private var items: List<RemoteFileItem> = emptyList()

    fun submit(newItems: List<RemoteFileItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        return Holder(ItemFileBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])
    override fun getItemCount(): Int = items.size

    inner class Holder(private val binding: ItemFileBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: RemoteFileItem) {
            binding.nameText.text = item.name
            binding.fileIcon.setImageResource(if (item.isDirectory) R.drawable.ic_folder else R.drawable.ic_pdf)
            binding.metaText.text = if (item.isDirectory) {
                binding.root.context.getString(R.string.folder)
            } else {
                item.size?.let(PathFileUtils::formatBytes) ?: binding.root.context.getString(R.string.pdf_file)
            }
            binding.actionButton.setImageResource(
                if (item.isDirectory) android.R.drawable.ic_media_next else android.R.drawable.stat_sys_download,
            )
            binding.actionButton.contentDescription = binding.root.context.getString(
                if (item.isDirectory) R.string.open else R.string.download,
            )
            binding.root.setOnClickListener { onOpen(item) }
            binding.actionButton.setOnClickListener {
                if (item.isDirectory) onOpen(item) else onDownload(item)
            }
        }
    }
}

