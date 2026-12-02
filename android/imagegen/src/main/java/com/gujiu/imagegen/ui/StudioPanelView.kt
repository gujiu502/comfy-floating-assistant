package com.gujiu.imagegen.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.ScrollView

/** Keep tall overlay content scrollable on small displays and when the keyboard is visible. */
class StudioPanelView @JvmOverloads constructor(
    context: Context,
    attributes: AttributeSet? = null,
    style: Int = android.R.attr.scrollViewStyle,
) : ScrollView(context, attributes, style) {
    var maxHeightPx: Int = Int.MAX_VALUE

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val parentLimit = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            maxHeightPx
        } else {
            minOf(MeasureSpec.getSize(heightMeasureSpec), maxHeightPx)
        }
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(parentLimit, MeasureSpec.AT_MOST))
    }
}