package com.gujiu.pdf.ui

import android.app.Activity
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.gujiu.pdf.R
import com.gujiu.pdf.data.files.PathFileUtils
import com.gujiu.pdf.data.model.LoginRequest
import com.gujiu.pdf.databinding.ActivityLoginBinding
import com.gujiu.pdf.gujiuApp
import kotlinx.coroutines.launch

class LoginActivity : AppCompatActivity() {
    private lateinit var binding: ActivityLoginBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.serverInput.setText(gujiuApp.credentialStore.serverUrl)
        binding.usernameInput.setText(gujiuApp.credentialStore.username.orEmpty())
        binding.loginButton.setOnClickListener { login() }
        binding.cancelButton.setOnClickListener { finish() }
    }

    private fun login() {
        val url = binding.serverInput.text?.toString().orEmpty()
        val username = binding.usernameInput.text?.toString().orEmpty().trim()
        val password = binding.passwordInput.text?.toString().orEmpty()
        val normalizedUrl = runCatching { PathFileUtils.normalizeServerUrl(url) }.getOrElse {
            binding.serverLayout.error = getString(R.string.invalid_server_url)
            return
        }
        binding.serverLayout.error = null
        if (username.isBlank() || password.isBlank()) {
            AppToast.show(this, getString(R.string.login_failed))
            return
        }

        setLoading(true)
        gujiuApp.credentialStore.serverUrl = normalizedUrl
        gujiuApp.apiClientFactory.invalidate()
        lifecycleScope.launch {
            runCatching {
                gujiuApp.apiClientFactory.service().login(LoginRequest(username, password))
            }.onSuccess { response ->
                gujiuApp.credentialStore.saveLogin(response.accessToken, response.user.username)
                binding.passwordInput.text?.clear()
                setResult(Activity.RESULT_OK)
                finish()
            }.onFailure {
                setLoading(false)
                binding.passwordInput.text?.clear()
                AppToast.show(this@LoginActivity, getString(R.string.login_failed), long = true)
            }
        }
    }

    private fun setLoading(loading: Boolean) {
        binding.progress.visibility = if (loading) View.VISIBLE else View.GONE
        binding.loginButton.isEnabled = !loading
        binding.cancelButton.isEnabled = !loading
    }
}
