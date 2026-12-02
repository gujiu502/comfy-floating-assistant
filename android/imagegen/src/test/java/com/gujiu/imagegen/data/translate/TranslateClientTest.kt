package com.gujiu.imagegen.data.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslateClientTest {
    @Test
    fun parseGoogleTranslation_joinsSegments() {
        val raw = """[[["A red cat","一只红色的猫",null,null,3],[", cinematic lighting","，电影光效",null,null,3]],null,"zh-CN"]"""

        assertEquals(
            "A red cat, cinematic lighting",
            TranslateClient.parseGoogleTranslation(raw),
        )
    }

    @Test
    fun hasChinese_detectsCjkText() {
        assertTrue(TranslateClient.hasChinese("赛博朋克猫"))
        assertFalse(TranslateClient.hasChinese("cyberpunk cat"))
    }
}
