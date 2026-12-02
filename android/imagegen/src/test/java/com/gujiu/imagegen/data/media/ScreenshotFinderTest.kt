package com.gujiu.imagegen.data.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotFinderTest {
    @Test
    fun screenshotNameMatchesEnglishAndChineseSignals() {
        assertTrue(ScreenshotFinder.isScreenshotName("Screenshot_20260618.png", "Pictures/Screenshots/"))
        assertTrue(ScreenshotFinder.isScreenshotName("IMG_1.png", "Pictures/截图/"))
        assertTrue(ScreenshotFinder.isScreenshotName("截屏_20260618.jpg", "DCIM/Camera/"))
    }

    @Test
    fun screenshotNameRejectsOrdinaryCameraImages() {
        assertFalse(ScreenshotFinder.isScreenshotName("IMG_20260618.jpg", "DCIM/Camera/"))
        assertFalse(ScreenshotFinder.isScreenshotName("wallpaper.png", "Pictures/Wallpapers/"))
    }

    @Test
    fun recentWindowIsFiveMinutesWithSmallFutureTolerance() {
        val now = 1_000_000L

        assertTrue(ScreenshotFinder.isRecent(now - ScreenshotFinder.RECENT_WINDOW_MILLIS, now))
        assertTrue(ScreenshotFinder.isRecent(now + 5_000L, now))
        assertFalse(ScreenshotFinder.isRecent(now - ScreenshotFinder.RECENT_WINDOW_MILLIS - 1, now))
        assertFalse(ScreenshotFinder.isRecent(now + 5_001L, now))
    }
}
