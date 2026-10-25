package com.hashim.notepad.pdf

import android.content.Context
import android.net.Uri
import android.os.Process
import android.provider.OpenableColumns
import com.hashim.notepad.data.Asset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID

/** A process- and restart-safe lease for an asset path that has not reached its DB commit yet. */
object ImportOwnership {
    private const val LEASE_DIR = ".ownership"
    private const val LOCK_FILE = "registry.lock"
    private const val LEASE_SUFFIX = ".lease"
    private const val OWNER_PREFIX = "owner="

    /** Long copies refresh this marker; only an abandoned owner is reclaimable after this grace. */
    const val ABANDONED_GRACE_MS: Long = 6L * 60L * 60L * 1000L

    private val monitor = Any()
    /**
     * A process-local fast path is important when /proc is unavailable to a host test or a
     * restricted Android process. It is only an additional liveness signal: markers also carry
     * a PID and process start time so another process can distinguish a live owner from a reused
     * PID after a crash.
     */
    private val liveMarkers = mutableSetOf<String>()
    private val processIdentity: ProcessIdentity? by lazy { ProcessIdentity.current() }
    private val heldRegistryLock = ThreadLocal<String?>()

    class Lease internal constructor(
        private val context: Context,
        private val marker: File,
    ) : AutoCloseable {
        @Volatile private var closed = false

        /** Refresh before/while a long copy is in progress. */
        fun touch() {
            synchronized(monitor) {
                if (!closed) withRegistryLock(context) {
                    if (marker.exists()) marker.setLastModified(System.currentTimeMillis())
                }
            }
        }

        override fun close() {
            synchronized(monitor) {
                if (closed) return
                closed = true
                withRegistryLock(context) {
                    liveMarkers.remove(markerKey(marker))
                    marker.delete()
                }
            }
        }
    }

    /** Acquire before creating or promoting any file, and keep it until its DB row is committed. */
    fun acquire(context: Context, assetId: String, paths: Collection<File> = emptyList()): Lease {
        require(assetId.isNotBlank() && assetId.none(Char::isISOControl)) { "Unsafe asset ownership ID" }
        return withRegistryLock(context) {
            val leaseDir = ownershipDir(context).apply { mkdirs() }
            require(leaseDir.isDirectory) { "Ownership registry is not a directory" }
            val marker = File(leaseDir, "${UUID.randomUUID()}$LEASE_SUFFIX")
            val canonicalPaths = paths.mapNotNull { safeAssetPath(context, it) }.distinct()
            marker.writeText(buildString {
                append(assetId)
                append('\n')
                append(OWNER_PREFIX)
                append(processIdentity?.encode() ?: "unknown")
                canonicalPaths.forEach { append('\n'); append(it) }
                append('\n')
            })
            marker.setLastModified(System.currentTimeMillis())
            Lease(context, marker).also { liveMarkers += markerKey(marker) }
        }
    }

    /**
     * Cleanup is serialized with lease creation/release. The reference provider is deliberately
     * invoked while the final-delete lock is held, so a row committed after startup's snapshot
     * cannot race a delete. A grace period only reconciles abandoned markers; it is not the guard
     * for a live owner.
     */
    fun cleanOrphans(context: Context, referencedPaths: () -> Set<String>) {
        withRegistryLock(context) {
            val assets = runCatching { safeAssetsDir(context) }.getOrElse { return@withRegistryLock }
            if (!assets.isDirectory) return@withRegistryLock
            val owners = runCatching { activeOwnersLocked(context) }.getOrElse { return@withRegistryLock }
            val startupReferences = runCatching { referencedPaths().mapTo(hashSetOf()) { canonicalPath(File(it)) } }
                .getOrElse { return@withRegistryLock }
            assets.listFiles().orEmpty().forEach { file ->
                if (!isSafeAssetChild(assets, file) || file.name == LEASE_DIR) return@forEach
                if (owners.any { it.owns(file) }) return@forEach
                if (canonicalPath(file) in startupReferences) return@forEach
                val latestReferences = runCatching { referencedPaths().mapTo(hashSetOf()) { canonicalPath(File(it)) } }
                    .getOrElse { return@forEach }
                // This is the protected final reference check, not the startup snapshot.
                if (canonicalPath(file) in latestReferences) return@forEach
                file.delete()
            }
        }
    }

    fun cleanOrphans(context: Context, referencedPaths: Set<String>) =
        cleanOrphans(context) { referencedPaths }

    private data class Owner(
        val assetId: String,
        val paths: Set<String>,
    ) {
        fun owns(file: File): Boolean =
            assetId.isBlank() ||
            assetId == "*" ||
            canonicalPath(file) in paths ||
                file.name.startsWith("$assetId.") ||
                file.name.startsWith("bundle-$assetId.")
    }

    private data class ProcessIdentity(
        val pid: Int,
        val startTime: Long,
    ) {
        fun encode(): String = "$pid:$startTime"

        companion object {
            fun current(): ProcessIdentity? {
                val pid = Process.myPid()
                val start = processStartTime(pid) ?: return null
                return ProcessIdentity(pid, start)
            }
        }
    }

    private data class ParsedMarker(
        val owner: ProcessIdentity?,
        val assets: Owner,
    )

    private fun activeOwnersLocked(context: Context): List<Owner> {
        val now = System.currentTimeMillis()
        return ownershipDir(context).listFiles { file -> file.name.endsWith(LEASE_SUFFIX) }.orEmpty().mapNotNull { marker ->
            val markerPath = markerKey(marker)
            // Never read through a marker symlink: a fresh unsafe entry fails safe, while an old
            // one can only have the link itself removed after the normal grace period.
            val parsed = if (Files.isSymbolicLink(marker.toPath())) {
                ParsedMarker(null, Owner("", emptySet()))
            } else {
                parseMarker(marker)
            }
            val ownerIsLive = markerPath in liveMarkers ||
                parsed.owner?.let { processStartTime(it.pid) == it.startTime } == true
            val modified = marker.lastModified()
            val isAbandoned = modified > 0L && now - modified > ABANDONED_GRACE_MS
            // A live owner is never reclaimed for age alone. A dead/legacy marker remains
            // reclaimable after the grace period, so a crashed process cannot retain bytes
            // forever. Fresh malformed metadata fails safe through Owner("", emptySet()).
            if (!ownerIsLive && isAbandoned) {
                marker.delete()
                return@mapNotNull null
            }
            parsed.assets
        }
    }

    private fun parseMarker(marker: File): ParsedMarker {
        val lines = runCatching { marker.readLines() }.getOrNull()
        if (lines.isNullOrEmpty()) return ParsedMarker(null, Owner("", emptySet()))

        val id = lines.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: return ParsedMarker(null, Owner("", emptySet()))
        val ownerLine = lines.getOrNull(1)
        if (ownerLine?.startsWith(OWNER_PREFIX) == true) {
            val identity = ownerLine.removePrefix(OWNER_PREFIX).split(':', limit = 2).let { fields ->
                if (fields.size != 2) null
                else {
                    val pid = fields[0].toIntOrNull()
                    val start = fields[1].toLongOrNull()
                    if (pid == null || pid <= 0 || start == null || start < 0L) null
                    else ProcessIdentity(pid, start)
                }
            }
            // An invalid owner header is treated as globally owning while fresh; deleting it
            // only after grace preserves the old fail-safe behavior for partial/corrupt writes.
            if (identity == null) return ParsedMarker(null, Owner("", emptySet()))
            return ParsedMarker(identity, Owner(id, lines.drop(2).filter(String::isNotBlank).toSet()))
        }
        // Markers written by an older build had no owner header. They remain grace-reclaimable.
        return ParsedMarker(null, Owner(id, lines.drop(1).filter(String::isNotBlank).toSet()))
    }

    private fun markerKey(marker: File): String =
        runCatching { marker.canonicalPath }.getOrDefault(marker.absolutePath)

    private fun processStartTime(pid: Int): Long? = runCatching {
        val stat = File("/proc/$pid/stat").readText()
        val closeParen = stat.lastIndexOf(')')
        if (closeParen < 0) return@runCatching null
        stat.substring(closeParen + 1).trim().split(Regex("\\s+")).getOrNull(19)?.toLongOrNull()
    }.getOrNull()

    private fun <T> withRegistryLock(context: Context, action: () -> T): T {
        val lockPath = File(context.filesDir.canonicalFile, ".inkloom-import-$LOCK_FILE").canonicalPath
        return synchronized(monitor) {
            // synchronized(monitor) is reentrant, but FileChannel.lock() is not. Reuse the
            // already-held same-registry lock for an in-process callback instead of opening a
            // second overlapping channel.
            if (heldRegistryLock.get() == lockPath) return@synchronized action()
            val lock = File(lockPath)
            lock.parentFile?.mkdirs()
            FileChannel.open(lock.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
                channel.lock().use {
                    heldRegistryLock.set(lockPath)
                    try {
                        action()
                    } finally {
                        heldRegistryLock.remove()
                    }
                }
            }
        }
    }

    private fun ownershipDir(context: Context): File {
        val assets = safeAssetsDir(context)
        val ownership = File(assets, LEASE_DIR)
        require(!Files.isSymbolicLink(ownership.toPath())) { "Ownership registry must not be a symlink" }
        val canonical = ownership.canonicalFile
        require(canonical.parentFile?.path == assets.path) { "Ownership registry escapes asset storage" }
        require(!canonical.exists() || canonical.isDirectory) { "Ownership registry is not a directory" }
        return canonical
    }

    private fun safeAssetsDir(context: Context): File {
        val filesRoot = context.filesDir.canonicalFile
        val assets = File(filesRoot, "assets")
        require(!Files.isSymbolicLink(assets.toPath())) { "Assets directory must not be a symlink" }
        val canonical = assets.canonicalFile
        require(canonical.parentFile?.path == filesRoot.path) { "Assets directory escapes app storage" }
        return canonical
    }

    private fun safeAssetPath(context: Context, file: File): String? {
        val root = safeAssetsDir(context)
        val candidate = runCatching { file.canonicalFile }.getOrNull() ?: return null
        return candidate.path.takeIf { it.startsWith(root.path + File.separator) }
    }

    private fun isSafeAssetChild(root: File, file: File): Boolean {
        if (Files.isSymbolicLink(file.toPath())) return false
        return runCatching { file.canonicalFile.parentFile?.path == root.path }.getOrDefault(false)
    }

    private fun canonicalPath(file: File): String = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
}

data class ImportProgress(val filename: String, val percent: Int)

internal class StagedAsset(
    val id: String,
    val kind: String,
    val name: String,
    val mimeType: String,
    val byteSize: Long,
    val sha256: String,
    val temporaryFile: File,
    val finalFile: File,
    private val ownership: ImportOwnership.Lease,
) {
    fun promote(): Asset {
        ownership.touch()
        check(temporaryFile.renameTo(finalFile)) { "Could not finalize imported file" }
        ownership.touch()
        return asset()
    }

    fun asset(): Asset = Asset(id, kind, finalFile.absolutePath, byteSize, sha256, null, name)

    /** Called only after the repository transaction has committed. */
    fun release() = ownership.close()

    fun discard() {
        temporaryFile.delete()
        finalFile.delete()
        ownership.close()
    }
}

internal class ImportStorage(
    private val context: Context,
    private val inputFactory: (Uri) -> InputStream? = { uri -> context.contentResolver.openInputStream(uri) },
) {
    suspend fun copy(
        uri: Uri,
        kind: String,
        fallbackName: String,
        progress: (ImportProgress) -> Unit = {},
    ): StagedAsset = withContext(Dispatchers.IO) {
        val name = displayName(uri).ifBlank { fallbackName }
        val mime = context.contentResolver.getType(uri) ?: mimeFromName(name)
        val extension = name.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() }.take(12)
            .ifBlank { if (kind == "pdf") "pdf" else "bin" }
        val id = UUID.randomUUID().toString()
        val dir = File(context.filesDir, "assets").apply { mkdirs() }
        val temp = File(dir, "$id.$extension.part")
        val target = File(dir, "$id.$extension")
        val size = size(uri)
        val digest = MessageDigest.getInstance("SHA-256")
        val ownership = ImportOwnership.acquire(context, id, listOf(temp, target))
        var copied = 0L
        try {
            val input = inputFactory(uri) ?: throw IllegalStateException("Cannot read $uri")
            input.use { source ->
                FileOutputStream(temp).use { sink ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        ownership.touch()
                        val count = source.read(buffer)
                        if (count < 0) break
                        sink.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        copied += count
                        if (size > 0) progress(ImportProgress(name, (copied * 55 / size).toInt().coerceIn(1, 55)))
                    }
                    sink.fd.sync()
                }
            }
            require(copied > 0) { "The selected file is empty" }
            progress(ImportProgress(name, 60))
            StagedAsset(
                id = id,
                kind = kind,
                name = name,
                mimeType = mime,
                byteSize = copied,
                sha256 = digest.digest().joinToString("") { "%02x".format(it) },
                temporaryFile = temp,
                finalFile = target,
                ownership = ownership,
            )
        } catch (error: Throwable) {
            temp.delete()
            target.delete()
            ownership.close()
            throw error
        }
    }

    fun displayName(uri: Uri): String = context.contentResolver.query(
        uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
    )?.use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: ""

    private fun size(uri: Uri): Long = context.contentResolver.query(
        uri, arrayOf(OpenableColumns.SIZE), null, null, null,
    )?.use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L } ?: -1L

    private fun mimeFromName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "doc", "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "ppt", "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "xls", "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "epub" -> "application/epub+zip"
        "zip" -> "application/zip"
        else -> "application/octet-stream"
    }

    companion object {
        fun cleanOrphans(context: Context, referencedPaths: Set<String>) =
            ImportOwnership.cleanOrphans(context, referencedPaths)

        fun cleanOrphans(context: Context, referencedPaths: () -> Set<String>) =
            ImportOwnership.cleanOrphans(context, referencedPaths)
    }
}
