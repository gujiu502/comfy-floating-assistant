package com.gujiu.imagegen

import android.content.Context

class SettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var comfyUrl: String
        get() = preferences.getString(KEY_COMFY_URL, null) ?: DEFAULT_COMFY_URL
        set(value) {
            preferences.edit().putString(KEY_COMFY_URL, UrlUtils.normalizeBaseUrl(value)).apply()
        }

    var lastWorkflowPath: String?
        get() = preferences.getString(KEY_LAST_WORKFLOW_PATH, null)
        set(value) {
            preferences.edit().putString(KEY_LAST_WORKFLOW_PATH, value).apply()
        }

    var lastPrompt: String
        get() = preferences.getString(KEY_LAST_PROMPT, null).orEmpty()
        set(value) {
            preferences.edit().putString(KEY_LAST_PROMPT, value).apply()
        }

    var rejectedScreenshotUri: String?
        get() = preferences.getString(KEY_REJECTED_SCREENSHOT_URI, null)
        set(value) {
            preferences.edit().putString(KEY_REJECTED_SCREENSHOT_URI, value).apply()
        }

    var bubbleX: Int
        get() = preferences.getInt(KEY_BUBBLE_X, 24)
        set(value) {
            preferences.edit().putInt(KEY_BUBBLE_X, value).apply()
        }

    var bubbleY: Int
        get() = preferences.getInt(KEY_BUBBLE_Y, 160)
        set(value) {
            preferences.edit().putInt(KEY_BUBBLE_Y, value).apply()
        }

    var lastUpdateCheckMillis: Long
        get() = preferences.getLong(KEY_LAST_UPDATE_CHECK_MILLIS, 0L)
        set(value) {
            preferences.edit().putLong(KEY_LAST_UPDATE_CHECK_MILLIS, value).apply()
        }

    companion object {
        const val DEFAULT_COMFY_URL = "http://127.0.0.1:8188/"

        private const val PREFS_NAME = "comfy_float_settings"
        private const val KEY_COMFY_URL = "comfy_url"
        private const val KEY_LAST_WORKFLOW_PATH = "last_workflow_path"
        private const val KEY_LAST_PROMPT = "last_prompt"
        private const val KEY_REJECTED_SCREENSHOT_URI = "rejected_screenshot_uri"
        private const val KEY_BUBBLE_X = "bubble_x"
        private const val KEY_BUBBLE_Y = "bubble_y"
        private const val KEY_LAST_UPDATE_CHECK_MILLIS = "last_update_check_millis"
    }
}
