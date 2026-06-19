package com.gujiu.pdf.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast

object AppToast {
    fun show(context: Context, text: CharSequence, long: Boolean = false) {
        val appContext = context.applicationContext
        val density = appContext.resources.displayMetrics.density
        val label = TextView(appContext).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(
                (20 * density).toInt(),
                (12 * density).toInt(),
                (20 * density).toInt(),
                (12 * density).toInt(),
            )
            background = GradientDrawable().apply {
                setColor(Color.rgb(48, 48, 48))
                cornerRadius = 8 * density
            }
        }
        Toast(appContext).apply {
            duration = if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, (64 * density).toInt())
            view = label
        }.show()
    }
}
