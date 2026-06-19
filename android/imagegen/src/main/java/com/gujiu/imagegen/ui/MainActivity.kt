package com.gujiu.imagegen.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.gujiu.imagegen.BuildConfig
import com.gujiu.imagegen.R
import com.gujiu.imagegen.UrlUtils
import com.gujiu.imagegen.databinding.ActivityMainBinding
import com.gujiu.imagegen.imageGenApp
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private var updateCheckRunning = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        updatePermissionButtons()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.urlInput.setText(imageGenApp.settingsStore.comfyUrl)
        binding.saveButton.setOnClickListener { saveUrl() }
        binding.testButton.setOnClickListener { testConnection() }
        binding.updateButton.setOnClickListener { checkForUpdate(manual = true) }
        binding.refreshButton.setOnClickListener { refreshWorkflows() }
        binding.mediaPermissionButton.setOnClickListener { requestMediaPermission() }
        binding.overlayButton.setOnClickListener { openOverlaySettings() }
        binding.startButton.setOnClickListener { startFloatingService() }
        binding.stopButton.setOnClickListener {
            stopService(Intent(this, FloatingComfyService::class.java))
        }
        maybeAutoCheckUpdate()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionButtons()
    }

    private fun saveUrl(): Boolean {
        val normalized = runCatching {
            UrlUtils.normalizeBaseUrl(binding.urlInput.text?.toString().orEmpty())
        }.getOrElse {
            binding.urlLayout.error = it.message
            return false
        }
        binding.urlLayout.error = null
        imageGenApp.settingsStore.comfyUrl = normalized
        binding.urlInput.setText(normalized)
        binding.statusText.text = getString(R.string.settings_saved)
        return true
    }

    private fun testConnection() {
        if (!saveUrl()) return
        binding.testButton.isEnabled = false
        binding.statusText.text = getString(R.string.status_loading_workflows)
        lifecycleScope.launch {
            imageGenApp.workflowRepository.testConnection()
                .onSuccess { binding.statusText.text = getString(R.string.connection_ok) }
                .onFailure {
                    binding.statusText.text = getString(
                        R.string.connection_failed,
                        it.message ?: it.javaClass.simpleName,
                    )
                }
            binding.testButton.isEnabled = true
        }
    }

    private fun refreshWorkflows() {
        if (!saveUrl()) return
        binding.refreshButton.isEnabled = false
        binding.statusText.text = getString(R.string.status_loading_workflows)
        lifecycleScope.launch {
            runCatching { imageGenApp.workflowRepository.refreshWorkflows() }
                .onSuccess { workflows ->
                    binding.statusText.text = if (workflows.isEmpty()) {
                        getString(R.string.workflow_empty)
                    } else {
                        getString(R.string.workflow_count, workflows.size)
                    }
                }
                .onFailure {
                    binding.statusText.text = getString(
                        R.string.workflow_error,
                        it.message ?: it.javaClass.simpleName,
                    )
                }
            binding.refreshButton.isEnabled = true
        }
    }

    private fun startFloatingService() {
        if (!saveUrl()) return
        if (!AndroidSettings.canDrawOverlays(this)) {
            openOverlaySettings()
            return
        }
        requestNotificationPermissionIfNeeded()
        val intent = Intent(this, FloatingComfyService::class.java)
        ContextCompat.startForegroundService(this, intent)
    }

    private fun openOverlaySettings() {
        startActivity(
            Intent(
                AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName"),
            ),
        )
    }

    private fun requestMediaPermission() {
        permissionLauncher.launch(mediaPermissions())
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    private fun maybeAutoCheckUpdate() {
        val now = System.currentTimeMillis()
        val settings = imageGenApp.settingsStore
        if (now - settings.lastUpdateCheckMillis < UPDATE_CHECK_INTERVAL_MILLIS) return
        settings.lastUpdateCheckMillis = now
        checkForUpdate(manual = false)
    }

    private fun checkForUpdate(manual: Boolean) {
        if (updateCheckRunning) return
        updateCheckRunning = true
        binding.updateButton.isEnabled = false
        if (manual) binding.statusText.text = getString(R.string.update_checking)
        lifecycleScope.launch {
            runCatching {
                val update = imageGenApp.updateChecker.latestUpdate()
                if (update == null) {
                    null
                } else {
                    binding.statusText.text = getString(R.string.update_downloading, update.versionName)
                    update to imageGenApp.updateChecker.download(update)
                }
            }.onSuccess { result ->
                if (result == null) {
                    if (manual) {
                        binding.statusText.text = getString(R.string.update_latest, BuildConfig.VERSION_NAME)
                    }
                } else {
                    binding.statusText.text = getString(R.string.update_ready, result.first.versionName)
                    installUpdate(result.second)
                }
            }.onFailure {
                if (manual) {
                    binding.statusText.text = getString(
                        R.string.update_failed,
                        it.message ?: it.javaClass.simpleName,
                    )
                }
            }
            updateCheckRunning = false
            binding.updateButton.isEnabled = true
        }
    }

    private fun installUpdate(apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            binding.statusText.text = getString(R.string.update_install_permission)
            startActivity(
                Intent(
                    AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName"),
                ),
            )
            return
        }
        val apkUri = FileProvider.getUriForFile(this, "$packageName.files", apk)
        startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(apkUri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }

    private fun updatePermissionButtons() {
        binding.overlayButton.isEnabled = !AndroidSettings.canDrawOverlays(this)
        binding.mediaPermissionButton.isEnabled = mediaPermissions().any { permission ->
            ContextCompat.checkSelfPermission(this, permission) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }

    private fun mediaPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    companion object {
        private const val UPDATE_CHECK_INTERVAL_MILLIS = 12L * 60L * 60L * 1000L
    }
}
