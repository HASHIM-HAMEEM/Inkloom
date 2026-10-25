package com.hashim.notepad.pdf

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID
import java.util.concurrent.CancellationException

/** Deterministic production-path regressions for staged import ownership and cleanup. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], application = android.app.Application::class)
class ReviewQ02ImportStorageOwnershipTest {
    private lateinit var context: Context
    private val created = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "assets").deleteRecursively()
        File(context.filesDir, "assets").mkdirs()
    }

    @After
    fun tearDown() {
        created.forEach { it.delete() }
        File(context.filesDir, "assets").deleteRecursively()
    }

    @Test
    fun activeStagedCopySurvivesCleanupUntilImportCancels() = runBlocking {
        val source = sourceFile("q02-source", ByteArray(4096) { (it % 251).toByte() })
        val staged = ImportStorage(context).copy(Uri.fromFile(source), "file", "fixture")
        try {
            ImportStorage.cleanOrphans(context, emptySet())
            assertTrue("active .part was reclaimed during copy", staged.temporaryFile.exists())
        } finally {
            staged.discard()
        }
    }

    @Test
    fun promotedFileSurvivesCleanupUntilRepositoryCommitThenCanBeReclaimed() = runBlocking {
        val source = sourceFile("q02-promote", byteArrayOf(1, 2, 3, 4))
        val staged = ImportStorage(context).copy(Uri.fromFile(source), "file", "fixture")
        val asset = staged.promote()
        try {
            ImportStorage.cleanOrphans(context, emptySet())
            assertTrue("promoted file was reclaimed before row commit", File(asset.localPath).exists())
            staged.release()
            ImportStorage.cleanOrphans(context, emptySet())
            assertFalse("unreferenced committed file was not reclaimable", File(asset.localPath).exists())
        } finally {
            staged.discard()
        }
    }

    @Test
    fun oldUnreferencedFileRemainsReclaimableWithoutAnOwner() {
        val orphan = assetFile("q02-abandoned", "abandoned")
        ImportStorage.cleanOrphans(context, emptySet())
        assertFalse(orphan.exists())
    }

    @Test
    fun agedHeldLeaseStillProtectsItsDestination() {
        val destination = assetFile("q02-aged-live", "live")
        val lease = ImportOwnership.acquire(context, "q02-aged-live", listOf(destination))
        try {
            val marker = leaseMarkers().single()
            marker.setLastModified(System.currentTimeMillis() - ImportOwnership.ABANDONED_GRACE_MS - 1L)
            ImportOwnership.cleanOrphans(context, emptySet())
            assertTrue("a live lease was reclaimed solely because it was old", destination.exists())
            assertTrue("the live marker was reclaimed solely because it was old", marker.exists())
        } finally {
            lease.close()
        }
    }

    @Test
    fun cancellationRemovesStagedBytesAndReleasesOwnership() = runBlocking {
        val source = sourceFile("q02-cancel", ByteArray(4096) { 7 })
        var cancelled = false
        try {
            ImportStorage(context).copy(Uri.fromFile(source), "file", "fixture") {
                throw CancellationException("test cancellation")
            }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue("copy did not propagate cancellation", cancelled)
        assertTrue(
            "cancellation leaked staged bytes or ownership markers",
            File(context.filesDir, "assets").listFiles().orEmpty().none { it.name != ".ownership" },
        )
        assertTrue("cancellation leaked an ownership marker", leaseMarkers().isEmpty())
    }

    private fun sourceFile(prefix: String, bytes: ByteArray): File =
        File(context.cacheDir, "$prefix-${UUID.randomUUID()}.bin").apply {
            writeBytes(bytes)
            created += this
        }

    private fun assetFile(prefix: String, contents: String): File =
        File(context.filesDir, "assets/$prefix-${UUID.randomUUID()}.bin").apply {
            writeText(contents)
            created += this
        }

    private fun leaseMarkers(): List<File> =
        File(context.filesDir, "assets/.ownership").listFiles { file -> file.name.endsWith(".lease") }.orEmpty().toList()
}
