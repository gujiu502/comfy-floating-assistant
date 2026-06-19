package com.gujiu.pdf.data.files

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class PathFileUtilsTest {
    @Test
    fun normalizeServerUrl_acceptsHttpAndAddsSlash() {
        assertEquals("http://192.168.1.67/", PathFileUtils.normalizeServerUrl(" http://192.168.1.67 "))
        assertEquals("https://example.com/api/", PathFileUtils.normalizeServerUrl("https://example.com/api/"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun normalizeServerUrl_rejectsUnsupportedSchemes() {
        PathFileUtils.normalizeServerUrl("ftp://example.com")
    }

    @Test
    fun parentRemotePath_neverAddsTraversal() {
        assertEquals("manuals", PathFileUtils.parentRemotePath("manuals/archive"))
        assertEquals("", PathFileUtils.parentRemotePath("manuals"))
        assertEquals("", PathFileUtils.parentRemotePath(""))
    }

    @Test
    fun sanitizePdfName_keepsChineseAndRemovesUnsafeCharacters() {
        assertEquals("古籍_第一卷.pdf", PathFileUtils.sanitizePdfName("folder/古籍:第一卷"))
        assertEquals("guide.PDF", PathFileUtils.sanitizePdfName("guide.PDF"))
        assertEquals("document.pdf", PathFileUtils.sanitizePdfName("..."))
    }

    @Test
    fun sidecarAndPartNamesAreDeterministic() {
        val pdf = File("/tmp/PDF/guide.pdf")
        assertEquals("guide.annotations.json", PathFileUtils.sidecarFor(pdf).name)
        assertEquals("guide.pdf.part", PathFileUtils.partFor(pdf).name)
    }

    @Test
    fun formatBytesUsesStableUnits() {
        assertEquals("512 B", PathFileUtils.formatBytes(512))
        assertEquals("1.5 KB", PathFileUtils.formatBytes(1536))
        assertEquals("2.0 MB", PathFileUtils.formatBytes(2L * 1024 * 1024))
    }
}

