package com.gujiu.imagegen.ui

import android.content.Context
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.gujiu.imagegen.R

internal enum class UiTone { NEUTRAL, SUCCESS, ERROR }

internal fun TextView.showStudioStatus(message: CharSequence, tone: UiTone = UiTone.NEUTRAL) {
    text = message
    setBackgroundResource(when (tone) {
        UiTone.NEUTRAL -> R.drawable.bg_status
        UiTone.SUCCESS -> R.drawable.bg_status_good
        UiTone.ERROR -> R.drawable.bg_status_error
    })
    setTextColor(ContextCompat.getColor(context, when (tone) {
        UiTone.NEUTRAL -> R.color.charcoal
        UiTone.SUCCESS -> R.color.success
        UiTone.ERROR -> R.color.error
    }))
}
