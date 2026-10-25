package com.hashim.notepad.pdf

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.util.UUID

/** Production-seam regressions for lease liveness and orphan cleanup boundaries. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], application = android.app.Application::class)
class ReviewQ02ImportOwnershipSeamTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "assets").deleteRecursively()
        File(context.filesDir, "assets").mkdirs()
    }

    @After
    fun tearDown() {
        File(context.filesDir, "assets").deleteRecursively()
    }

    @Test
    fun finalReferenceRecheckWinsAgainstStartupSnapshot() {
        val file = assetFile("q02-recheck", "keep")
        var reads = 0
        ImportOwnership.cleanOrphans(context) {
            reads++
            if (reads == 1) emptySet() else setOf(file.absolutePath)
        }
        assertTrue(file.exists())
        assertEquals("cleanup must perform a protected final reference read", 2, reads)
    }

    @Test
    fun referenceCallbackCanReenterTheSameRegistryWithoutOverlappingFileLock() {
        val file = assetFile("q02-reentrant", "delete")
        var reads = 0
        ImportOwnership.cleanOrphans(context) {
            reads++
            ImportOwnership.acquire(context, "q02-reentrant-callback").close()
            emptySet()
        }
        assertFalse(file.exists())
        assertEquals("startup and final checks should both complete", 2, reads)
    }

    @Test
    fun oldAbandonedMarkerIsReclaimedAfterGrace() {
        val file = assetFile("q02-abandoned-marker", "old")
        val marker = markerFile().apply {
            writeText("q02-abandoned-marker\nowner=2147483647:1\n${file.canonicalPath}\n")
            setLastModified(System.currentTimeMillis() - ImportOwnership.ABANDONED_GRACE_MS - 1L)
        }
        ImportOwnership.cleanOrphans(context, emptySet())
        assertFalse("dead owner marker was not reclaimed", marker.exists())
        assertFalse("file protected by a dead owner marker was not reclaimed", file.exists())
    }

    @Test
    fun malformedFreshMarkerFailsSafeAndProtectsAllAssets() {
        val first = assetFile("q02-malformed-one", "one")
        val second = assetFile("q02-malformed-two", "two")
        markerFile().writeText("")

        ImportOwnership.cleanOrphans(context, emptySet())

        assertTrue("malformed fresh marker failed open for the first asset", first.exists())
        assertTrue("malformed fresh marker failed open for the second asset", second.exists())
    }

    @Test
    fun unsafeSymlinkChildIsNeverDeletedOrFollowed() {
        val outside = File(context.cacheDir, "q02-outside-${UUID.randomUUID()}.bin").apply { writeText("outside") }
        val link = File(context.filesDir, "assets/q02-link-${UUID.randomUUID()}.bin")
        try {
            Files.createSymbolicLink(link.toPath(), outside.toPath())
            ImportOwnership.cleanOrphans(context, emptySet())
            assertTrue("cleanup followed an unsafe asset symlink", outside.exists())
            assertTrue("cleanup removed the symlink instead of ignoring it", Files.isSymbolicLink(link.toPath()))
        } finally {
            Files.deleteIfExists(link.toPath())
            outside.delete()
        }
    }

    @Test
    fun unsafeOwnershipRegistrySymlinkFailsClosed() {
        val orphan = assetFile("q02-registry-link-orphan", "retain")
        val outsideRegistry = File(context.cacheDir, "q02-registry-${UUID.randomUUID()}").apply { mkdirs() }
        val registryLink = File(context.filesDir, "assets/.ownership")
        try {
            Files.createSymbolicLink(registryLink.toPath(), outsideRegistry.toPath())
            ImportOwnership.cleanOrphans(context, emptySet())
            assertTrue("cleanup deleted assets while the ownership registry was unsafe", orphan.exists())
        } finally {
            Files.deleteIfExists(registryLink.toPath())
            outsideRegistry.deleteRecursively()
        }
    }

    private fun assetFile(prefix: String, contents: String): File =
        File(context.filesDir, "assets/$prefix-${UUID.randomUUID()}.bin").apply { writeText(contents) }

    private fun markerFile(): File =
        File(context.filesDir, "assets/.ownership/${UUID.randomUUID()}.lease").apply {
            parentFile!!.mkdirs()
        }
}
