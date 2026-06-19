package com.gujiu.pdf.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SwipeNavigationTest {
    @Test
    fun leftSwipeMovesForward() {
        assertEquals(1, SwipeNavigation.pageDelta(-180f, 20f, -900f, 72f, 500f))
    }

    @Test
    fun rightSwipeMovesBackward() {
        assertEquals(-1, SwipeNavigation.pageDelta(180f, -10f, 900f, 72f, 500f))
    }

    @Test
    fun verticalOrSlowGestureDoesNotTurnPage() {
        assertNull(SwipeNavigation.pageDelta(90f, 160f, 900f, 72f, 500f))
        assertNull(SwipeNavigation.pageDelta(-180f, 10f, -200f, 72f, 500f))
    }
}
