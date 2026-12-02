package com.gujiu.pdf.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.gujiu.pdf.R
import com.gujiu.pdf.data.files.PathFileUtils
import com.gujiu.pdf.data.model.RemoteFileItem
import com.gujiu.pdf.databinding.FragmentRemoteBinding
import com.gujiu.pdf.gujiuApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class RemoteFragment : Fragment(), SessionAware {
    private var _binding: FragmentRemoteBinding? = null
    private val binding get() = requireNotNull(_binding)
    private var currentPath = ""
    private var loadJob: Job? = null
    private var downloadJob: Job? = null
    private lateinit var adapter: RemoteFileAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        _binding = FragmentRemoteBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        adapter = RemoteFileAdapter(
            onOpen = { item -> if (item.isDirectory) navigateTo(item.path) else download(item) },
            onDownload = ::download,
        )
        binding.recycler.layoutManager = LinearLayoutManager(requireContext())
        binding.recycler.adapter = adapter
        binding.upButton.setOnClickListener { navigateTo(PathFileUtils.parentRemotePath(currentPath)) }
        binding.refreshButton.setOnClickListener { load() }
        binding.searchInput.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                load()
                true
            } else false
        }
        binding.searchInput.doAfterTextChanged {
            loadJob?.cancel()
            loadJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(350)
                load()
            }
        }
        binding.loginButton.setOnClickListener { (activity as? MainActivity)?.launchLogin() }
        load()
    }

    override fun onSessionChanged() {
        if (_binding != null) load()
    }

    private fun navigateTo(path: String) {
        currentPath = path.trim('/')
        binding.searchInput.text?.clear()
        load()
    }

    private fun load() {
        loadJob?.cancel()
        val app = requireContext().gujiuApp
        binding.pathText.text = if (currentPath.isBlank()) "/" else "/$currentPath"
        binding.upButton.isEnabled = currentPath.isNotBlank()
        if (!app.credentialStore.hasRemoteCredential) {
            adapter.submit(emptyList())
            setLoading(false)
            showStatus(getString(R.string.no_remote_credential))
            binding.loginButton.visibility = View.VISIBLE
            binding.refreshButton.isEnabled = false
            binding.searchInput.isEnabled = false
            return
        }

        binding.loginButton.visibility = View.GONE
        binding.searchInput.isEnabled = true
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            hideStatus()
            setLoading(true)
            runCatching {
                app.apiClientFactory.service().listFiles(
                    path = currentPath,
                    query = binding.searchInput.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                )
            }.onSuccess { response ->
                currentPath = response.path.trim('/')
                binding.pathText.text = if (currentPath.isBlank()) "/" else "/$currentPath"
                val sorted = response.items.sortedWith(
                    compareByDescending<RemoteFileItem> { it.isDirectory }.thenBy { it.name.lowercase() },
                )
                adapter.submit(sorted)
                if (sorted.isEmpty()) {
                    val message = if (binding.searchInput.text.isNullOrBlank()) R.string.empty_remote else R.string.no_search_results
                    showStatus(getString(message))
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                adapter.submit(emptyList())
                showStatus(getString(R.string.load_failed, error.message ?: getString(R.string.unknown_error)))
            }
            setLoading(false)
        }
    }

    private fun download(item: RemoteFileItem) {
        if (downloadJob?.isActive == true) return
        val app = requireContext().gujiuApp
        showTransfer(getString(R.string.download_started, item.name))
        AppToast.show(requireContext(), getString(R.string.download_started, item.name))
        downloadJob = viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                app.downloadRepository.download(item) { percent ->
                    activity?.runOnUiThread {
                        if (_binding != null) showTransfer(getString(R.string.download_progress, item.name, percent))
                    }
                }
            }.onSuccess { file ->
                showTransfer(getString(R.string.download_complete, file.name))
            }.onFailure { error ->
                if (error is CancellationException) throw error
                showTransfer(getString(R.string.download_failed, error.message ?: getString(R.string.unknown_error)))
            }
        }
    }

    private fun setLoading(loading: Boolean) {
        binding.progress.visibility = if (loading) View.VISIBLE else View.GONE
        binding.refreshButton.isEnabled = !loading
    }

    private fun showTransfer(text: String) {
        binding.transferStatus.text = text
        binding.transferStatus.visibility = View.VISIBLE
    }

    private fun showStatus(text: String) {
        binding.statusText.text = text
        binding.statusText.visibility = View.VISIBLE
    }

    private fun hideStatus() {
        binding.statusText.visibility = View.GONE
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        _binding = null
        super.onDestroyView()
    }
}
