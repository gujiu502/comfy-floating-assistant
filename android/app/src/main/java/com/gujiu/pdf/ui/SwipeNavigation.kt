package com.gujiu.pdf.ui

import kotlin.math.abs

object SwipeNavigation {
    fun pageDelta(
        deltaX: Float,
        deltaY: Float,
        velocityX: Float,
        minimumDistance: Float,
        minimumVelocity: Float,
    ): Int? {
        val horizontal = abs(deltaX) >= minimumDistance && abs(deltaX) > abs(deltaY) * 1.25f
        if (!horizontal || abs(velocityX) < minimumVelocity) return null
        return if (deltaX < 0f) 1 else -1
    }
}
