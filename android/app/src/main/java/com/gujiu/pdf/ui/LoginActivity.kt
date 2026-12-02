package com.gujiu.pdf.ui

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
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
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val safeArea = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.updatePadding(left = safeArea.left, top = safeArea.top, right = safeArea.right, bottom = safeArea.bottom)
            insets
        }
        binding.serverInput.setText(gujiuApp.credentialStore.serverUrl)
        binding.usernameInput.setText(gujiuApp.credentialStore.username.orEmpty())
        binding.loginButton.setOnClickListener { login() }
        binding.cancelButton.setOnClickListener { finish() }
        binding.passwordInput.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE && binding.loginButton.isEnabled) {
                login()
                true
            } else false
        }
    }

    private fun login() {
        binding.loginError.visibility = View.GONE
        val url = binding.serverInput.text?.toString().orEmpty()
        val username = binding.usernameInput.text?.toString().orEmpty().trim()
        val password = binding.passwordInput.text?.toString().orEmpty()
        val normalizedUrl = runCatching {
            PathFileUtils.normalizeServerUrl(url).also { require(it.startsWith("https://")) }
        }.getOrElse {
            binding.serverLayout.error = getString(R.string.invalid_server_url)
            return
        }
        binding.serverLayout.error = null
        if (username.isBlank() || password.isBlank()) {
            showLoginError(R.string.credentials_required)
            return
        }

        setLoading(true)
        lifecycleScope.launch {
            runCatching {
                gujiuApp.apiClientFactory.loginService(normalizedUrl).login(LoginRequest(username, password))
            }.onSuccess { response ->
                gujiuApp.credentialStore.serverUrl = normalizedUrl
                gujiuApp.apiClientFactory.invalidate()
                gujiuApp.credentialStore.saveLogin(response.accessToken, response.user.username)
                binding.passwordInput.text?.clear()
                setResult(Activity.RESULT_OK)
                finish()
            }.onFailure {
                setLoading(false)
                binding.passwordInput.text?.clear()
                showLoginError(R.string.login_failed)
            }
        }
    }

    private fun showLoginError(message: Int) {
        binding.loginError.setText(message)
        binding.loginError.visibility = View.VISIBLE
    }

    private fun setLoading(loading: Boolean) {
        binding.progress.visibility = if (loading) View.VISIBLE else View.GONE
        binding.loginButton.isEnabled = !loading
        binding.cancelButton.isEnabled = !loading
    }
}
