package com.gujiu.pdf.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.gujiu.pdf.R
import com.gujiu.pdf.data.files.PathFileUtils
import com.gujiu.pdf.databinding.FragmentSettingsBinding
import com.gujiu.pdf.gujiuApp

class SettingsFragment : Fragment(), SessionAware {
    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = requireNotNull(_binding)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        binding.serverInput.setText(requireContext().gujiuApp.credentialStore.serverUrl)
        binding.saveButton.setOnClickListener { saveServer() }
        binding.loginButton.setOnClickListener { (activity as? MainActivity)?.launchLogin() }
        binding.logoutButton.setOnClickListener {
            requireContext().gujiuApp.credentialStore.clearLogin()
            updateAccount()
        }
        updateAccount()
    }

    override fun onSessionChanged() {
        if (_binding != null) updateAccount()
    }

    private fun saveServer() {
        val normalized = runCatching {
            PathFileUtils.normalizeServerUrl(binding.serverInput.text?.toString().orEmpty())
                .also { require(it.startsWith("https://")) }
        }.getOrElse {
            binding.serverLayout.error = getString(R.string.invalid_server_url)
            return
        }
        binding.serverLayout.error = null
        val app = requireContext().gujiuApp
        if (app.credentialStore.serverUrl != normalized) app.credentialStore.clearLogin()
        app.credentialStore.serverUrl = normalized
        app.apiClientFactory.invalidate()
        binding.serverInput.setText(normalized)
        updateAccount()
        AppToast.show(requireContext(), getString(R.string.server_saved))
    }

    private fun updateAccount() {
        val store = requireContext().gujiuApp.credentialStore
        val loggedIn = !store.token.isNullOrBlank()
        binding.accountText.text = if (loggedIn) {
            getString(R.string.logged_in_as, store.username.orEmpty())
        } else {
            getString(R.string.not_logged_in)
        }
        binding.loginButton.visibility = if (loggedIn) View.GONE else View.VISIBLE
        binding.logoutButton.visibility = if (loggedIn) View.VISIBLE else View.GONE
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
