package com.gujiu.pdf.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.gujiu.pdf.R
import com.gujiu.pdf.BuildConfig
import com.gujiu.pdf.databinding.FragmentLibraryBinding
import com.gujiu.pdf.gujiuApp
import kotlinx.coroutines.launch
import java.io.File

class LibraryFragment : Fragment() {
    private var _binding: FragmentLibraryBinding? = null
    private val binding get() = requireNotNull(_binding)
    private lateinit var adapter: LocalFileAdapter
    private val selectPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) upload(uri)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        _binding = FragmentLibraryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        adapter = LocalFileAdapter(::open, ::showMenu)
        binding.recycler.layoutManager = LinearLayoutManager(requireContext())
        binding.recycler.adapter = adapter
        binding.refreshButton.setOnClickListener { load() }
        val canUpload = BuildConfig.APP_UPLOAD_TOKEN.isNotBlank()
        binding.uploadButton.isEnabled = canUpload
        binding.uploadHint.visibility = if (canUpload) View.GONE else View.VISIBLE
        binding.uploadButton.setOnClickListener { selectPdf.launch(arrayOf("application/pdf")) }
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) load()
    }

    private fun load() {
        viewLifecycleOwner.lifecycleScope.launch {
            val files = requireContext().gujiuApp.localLibrary.list()
            adapter.submit(files)
            if (binding.uploadButton.isEnabled || BuildConfig.APP_UPLOAD_TOKEN.isBlank()) {
                binding.statusText.setText(R.string.empty_library)
                binding.statusText.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun open(file: File) {
        startActivity(Intent(requireContext(), PdfReaderActivity::class.java).putExtra(PdfReaderActivity.EXTRA_FILE, file.absolutePath))
    }

    private fun upload(uri: Uri) {
        val app = requireContext().gujiuApp
        binding.uploadButton.isEnabled = false
        binding.statusText.visibility = View.VISIBLE
        binding.statusText.text = getString(R.string.upload_progress, 0)
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                app.uploadRepository.upload(uri) { percent ->
                    activity?.runOnUiThread {
                        _binding?.statusText?.text = getString(R.string.upload_progress, percent)
                    }
                }
            }.onSuccess { result ->
                AppToast.show(requireContext(), getString(R.string.upload_complete, result.path), long = true)
                binding.statusText.text = getString(R.string.upload_complete, result.path)
            }.onFailure { error ->
                binding.statusText.text = getString(
                    R.string.upload_failed,
                    error.message ?: getString(R.string.unknown_error),
                )
                AppToast.show(requireContext(), binding.statusText.text, long = true)
            }
            binding.uploadButton.isEnabled = true
        }
    }

    private fun showMenu(file: File, anchor: View) {
        PopupMenu(requireContext(), anchor).apply {
            menu.add(0, ACTION_RENAME, 0, R.string.rename)
            menu.add(0, ACTION_SHARE, 1, R.string.share)
            menu.add(0, ACTION_DELETE, 2, R.string.delete)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    ACTION_RENAME -> rename(file)
                    ACTION_SHARE -> share(file)
                    ACTION_DELETE -> confirmDelete(file)
                }
                true
            }
            show()
        }
    }

    private fun rename(file: File) {
        val input = TextInputEditText(requireContext()).apply {
            setText(file.nameWithoutExtension)
            selectAll()
            setPadding(32, 8, 32, 8)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.rename_title)
            .setView(input)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.rename) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    runCatching {
                        requireContext().gujiuApp.localLibrary.rename(file, input.text?.toString().orEmpty())
                    }.onSuccess { load() }.onFailure(::showFileError)
                }
            }
            .show()
    }

    private fun share(file: File) {
        runCatching {
            val intent = requireContext().gujiuApp.localLibrary.shareIntent(file)
            startActivity(Intent.createChooser(intent, getString(R.string.share)))
        }.onFailure(::showFileError)
    }

    private fun confirmDelete(file: File) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.delete)
            .setMessage(getString(R.string.delete_confirm, file.name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    runCatching { requireContext().gujiuApp.localLibrary.delete(file) }
                        .onSuccess { load() }
                        .onFailure(::showFileError)
                }
            }
            .show()
    }

    private fun showFileError(error: Throwable) {
        AppToast.show(
            requireContext(),
            getString(R.string.file_operation_failed, error.message ?: getString(R.string.unknown_error)),
            long = true,
        )
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        const val ACTION_RENAME = 1
        const val ACTION_SHARE = 2
        const val ACTION_DELETE = 3
    }
}
