package com.hashim.notepad.export

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BundleAssetPathTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun rejectsDotDotTraversal() {
        assertRejected("assets/../../sentinel")
    }

    @Test
    fun rejectsAbsoluteAssetPath() {
        assertRejected("assets//tmp/sentinel")
        assertRejected("assets/C:/tmp/sentinel")
    }

    @Test
    fun rejectsBackslashTraversal() {
        assertRejected("assets/..\\..\\sentinel")
    }

    @Test
    fun rejectsCanonicalDestinationInSiblingDespitePrefix() {
        val assets = temporaryFolder.newFolder("assets")
        val sibling = temporaryFolder.newFolder("assets-sibling")
        val link = File(assets, "linked")
        try {
            Files.createSymbolicLink(link.toPath(), sibling.toPath())
        } catch (_: UnsupportedOperationException) {
            assumeTrue("Symbolic links are unavailable", false)
        } catch (_: SecurityException) {
            assumeTrue("Symbolic links are unavailable", false)
        }

        assertRejected("assets/linked/sentinel", assets)
        assertFalse(File(sibling, "sentinel").exists())
    }

    @Test
    fun acceptsValidNestedAsset() {
        val assets = temporaryFolder.newFolder("assets")
        val destination = BundleAssetPath.destination(assets, "assets/nested/image.png")

        assertTrue(destination.path.startsWith(assets.canonicalPath + File.separator))
        destination.parentFile.mkdirs()
        destination.writeText("asset")
        assertEquals("asset", destination.readText())
    }

    private fun assertRejected(entryName: String, assets: File = temporaryFolder.newFolder()) {
        try {
            BundleAssetPath.destination(assets, entryName)
            org.junit.Assert.fail("Expected rejection for $entryName")
        } catch (_: IllegalArgumentException) {
            // Expected: the destination must never be handed to the extractor.
        }
    }
}
