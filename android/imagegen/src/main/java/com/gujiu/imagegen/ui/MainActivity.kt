package com.gujiu.imagegen.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.gujiu.imagegen.BuildConfig
import com.gujiu.imagegen.R
import com.gujiu.imagegen.UrlUtils
import com.gujiu.imagegen.data.update.AppUpdate
import com.gujiu.imagegen.databinding.ActivityMainBinding
import com.gujiu.imagegen.imageGenApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private var updateBusy = false
    private var updateCandidate: AppUpdate? = null
    private var downloadedApk: File? = null
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { renderPermissions() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
        binding.urlInput.setText(imageGenApp.settingsStore.comfyUrl)
        binding.saveButton.setOnClickListener { saveUrl() }
        binding.testButton.setOnClickListener { checkConnection(false) }
        binding.refreshButton.setOnClickListener { checkConnection(true) }
        binding.updateButton.setOnClickListener { checkUpdate(true) }
        binding.installButton.setOnClickListener { prepareInstall() }
        binding.mediaPermissionButton.setOnClickListener { requestMedia() }
        binding.overlayButton.setOnClickListener { openOverlaySettings() }
        binding.startButton.setOnClickListener { startFloatingService() }
        binding.stopButton.setOnClickListener { stopService(Intent(this, FloatingComfyService::class.java)) }
        updateStatus(getString(R.string.installed_version, BuildConfig.VERSION_NAME))
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                FloatingComfyService.running.collect { renderPermissions() }
            }
        }
        val now = System.currentTimeMillis()
        val store = imageGenApp.settingsStore
        if (!BuildConfig.DEBUG && now - store.lastUpdateCheckMillis >= 12L * 60 * 60 * 1000) {
            store.lastUpdateCheckMillis = now
            checkUpdate(false)
        }
    }

    override fun onResume() {
        super.onResume()
        renderPermissions()
    }

    private fun saveUrl(): Boolean {
        val normalized = runCatching { UrlUtils.normalizeBaseUrl(binding.urlInput.text?.toString().orEmpty()) }
            .getOrElse {
                val error = getString(R.string.invalid_url)
                binding.urlLayout.error = error
                binding.statusText.showStudioStatus(error, UiTone.ERROR)
                return false
            }
        binding.urlLayout.error = null
        imageGenApp.settingsStore.comfyUrl = normalized
        if (normalized != binding.urlInput.text?.toString()) binding.urlInput.setText(normalized)
        binding.statusText.showStudioStatus(getString(R.string.settings_saved), UiTone.SUCCESS)
        return true
    }

    private fun checkConnection(refresh: Boolean) {
        if (!saveUrl()) return
        val controls = listOf(binding.saveButton, binding.testButton, binding.refreshButton, binding.urlInput)
        controls.forEach { it.isEnabled = false }
        binding.statusText.showStudioStatus(getString(if (refresh) R.string.status_loading_workflows else R.string.testing_connection))
        lifecycleScope.launch {
            try {
                val message = if (refresh) {
                    val count = imageGenApp.workflowRepository.refreshWorkflows().size
                    if (count == 0) getString(R.string.workflow_empty) else getString(R.string.workflow_count, count)
                } else {
                    imageGenApp.workflowRepository.testConnection().getOrThrow()
                    getString(R.string.connection_ok)
                }
                binding.statusText.showStudioStatus(message, UiTone.SUCCESS)
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                binding.statusText.showStudioStatus(getString(if (refresh) R.string.workflow_error else R.string.connection_failed, ex.message ?: ex.javaClass.simpleName), UiTone.ERROR)
            } finally {
                controls.forEach { it.isEnabled = true }
            }
        }
    }

    private fun startFloatingService() {
        if (!saveUrl()) return
        if (!Settings.canDrawOverlays(this)) {
            openOverlaySettings()
            return
        }
        runCatching { ContextCompat.startForegroundService(this, Intent(this, FloatingComfyService::class.java)) }
            .onFailure {
                binding.serviceStatusText.showStudioStatus(getString(R.string.service_start_failed), UiTone.ERROR)
                return
            }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    private fun openOverlaySettings() {
        runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
            .onFailure { binding.serviceStatusText.showStudioStatus(getString(R.string.overlay_required), UiTone.ERROR) }
    }

    private fun requestMedia() {
        if (hasMedia()) return
        permissionLauncher.launch(when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
            Build.VERSION.SDK_INT <= Build.VERSION_CODES.P -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        })
    }

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasMedia() = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> granted(Manifest.permission.READ_MEDIA_IMAGES)
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P -> granted(Manifest.permission.READ_EXTERNAL_STORAGE) && granted(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        else -> granted(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun renderPermissions() {
        val overlay = Settings.canDrawOverlays(this)
        val media = hasMedia()
        val running = FloatingComfyService.running.value
        binding.overlayButton.isEnabled = !overlay
        binding.overlayButton.setText(if (overlay) R.string.overlay_granted else R.string.open_overlay_settings)
        binding.mediaPermissionButton.isEnabled = !media
        binding.mediaPermissionButton.setText(if (media) R.string.media_granted else R.string.request_media_permission)
        binding.startButton.visibility = if (running) View.GONE else View.VISIBLE
        binding.stopButton.visibility = if (running) View.VISIBLE else View.GONE
        binding.serviceStatusText.showStudioStatus(getString(when {
            running -> R.string.service_active
            !overlay -> R.string.overlay_required
            else -> R.string.service_inactive
        }), if (running) UiTone.SUCCESS else UiTone.NEUTRAL)
    }

    private fun updateStatus(message: String, tone: UiTone = UiTone.NEUTRAL) {
        binding.updateStatusText.visibility = View.VISIBLE
        binding.updateStatusText.showStudioStatus(message, tone)
    }

    private fun checkUpdate(manual: Boolean) {
        if (updateBusy) return
        updateBusy = true
        updateCandidate = null
        downloadedApk = null
        binding.updateButton.isEnabled = false
        binding.installButton.visibility = View.GONE
        if (manual) updateStatus(getString(R.string.update_checking))
        lifecycleScope.launch {
            try {
                val update = imageGenApp.updateChecker.latestUpdate()
                updateCandidate = update
                if (update == null) {
                    if (manual) updateStatus(getString(R.string.update_latest, BuildConfig.VERSION_NAME), UiTone.SUCCESS)
                } else {
                    updateStatus(getString(R.string.update_available, update.versionName), UiTone.SUCCESS)
                    binding.installButton.setText(R.string.download_update)
                    binding.installButton.visibility = View.VISIBLE
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                if (manual) showUpdateError(ex)
            } finally {
                updateBusy = false
                binding.updateButton.isEnabled = true
            }
        }
    }

    private fun prepareInstall() {
        val update = updateCandidate ?: return
        if (updateBusy) return
        downloadedApk?.takeIf(File::isFile)?.let {
            install(it)
            return
        }
        updateBusy = true
        binding.updateButton.isEnabled = false
        binding.installButton.isEnabled = false
        updateStatus(getString(R.string.update_downloading, update.versionName))
        lifecycleScope.launch {
            try {
                val file = imageGenApp.updateChecker.download(update)
                downloadedApk = file
                updateStatus(getString(R.string.update_ready, update.versionName), UiTone.SUCCESS)
                binding.installButton.setText(R.string.install_update)
                install(file)
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                showUpdateError(ex)
            } finally {
                updateBusy = false
                binding.updateButton.isEnabled = true
                binding.installButton.isEnabled = true
            }
        }
    }

    private fun install(apk: File) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                updateStatus(getString(R.string.update_install_permission))
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } else {
                val authority = packageName + ".files"
                val uri = FileProvider.getUriForFile(this, authority, apk)
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
        }.onFailure { showUpdateError(it) }
    }

    private fun showUpdateError(error: Throwable) =
        updateStatus(getString(R.string.update_failed, error.message ?: error.javaClass.simpleName), UiTone.ERROR)
}
