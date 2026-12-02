package com.gujiu.imagegen.data.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GeneratedHistoryStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun images_returnsSupportedFilesNewestFirst() {
        val dir = temporaryFolder.newFolder("generated")
        val old = dir.resolve("old.png").apply {
            writeBytes(byteArrayOf(1))
            setLastModified(1000L)
        }
        val newest = dir.resolve("new.webp").apply {
            writeBytes(byteArrayOf(1))
            setLastModified(3000L)
        }
        dir.resolve("note.txt").writeText("skip")
        dir.resolve("empty.jpg").writeBytes(byteArrayOf())

        val images = GeneratedHistoryStore(dir).images()

        assertEquals(listOf(newest, old), images)
    }

    @Test
    fun remember_copiesExternalImageIntoHistory() {
        val dir = temporaryFolder.newFolder("generated")
        val source = temporaryFolder.newFile("output.png").apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }

        val remembered = GeneratedHistoryStore(dir).remember(source)

        assertTrue(remembered.parentFile == dir)
        assertEquals(source.readBytes().toList(), remembered.readBytes().toList())
    }

    @Test
    fun images_includesLegacyCacheDirectory() {
        val dir = temporaryFolder.newFolder("files-generated")
        val legacy = temporaryFolder.newFolder("cache-generated")
        val cached = legacy.resolve("cached.png").apply { writeBytes(byteArrayOf(1)) }

        val images = GeneratedHistoryStore(dir, legacyDirectories = listOf(legacy)).images()

        assertEquals(listOf(cached), images)
    }

    @Test
    fun images_prefersPrimaryHistoryOverDuplicateLegacyFile() {
        val dir = temporaryFolder.newFolder("files-generated")
        val legacy = temporaryFolder.newFolder("cache-generated")
        val primary = dir.resolve("same.png").apply {
            writeBytes(byteArrayOf(1))
            setLastModified(2000L)
        }
        legacy.resolve("same.png").apply {
            writeBytes(byteArrayOf(1))
            setLastModified(3000L)
        }

        val images = GeneratedHistoryStore(dir, legacyDirectories = listOf(legacy)).images()

        assertEquals(listOf(primary), images)
    }
}
