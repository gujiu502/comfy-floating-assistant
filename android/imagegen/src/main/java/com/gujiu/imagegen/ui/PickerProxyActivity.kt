package com.gujiu.imagegen.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class PickerProxyActivity : AppCompatActivity() {
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val serviceIntent = Intent(this, FloatingComfyService::class.java)
            .setAction(FloatingComfyService.ACTION_IMAGE_PICKED)
            .putExtra(FloatingComfyService.EXTRA_SLOT_INDEX, intent.getIntExtra(FloatingComfyService.EXTRA_SLOT_INDEX, 0))
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            serviceIntent.putExtra(FloatingComfyService.EXTRA_IMAGE_URI, uri.toString())
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            picker.launch(arrayOf("image/*"))
        }
    }
}
