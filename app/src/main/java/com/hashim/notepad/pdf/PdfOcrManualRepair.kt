package com.hashim.notepad.pdf

import android.content.Context
import android.util.AtomicFile
import com.hashim.notepad.data.OcrWord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.UUID

data class PdfOcrSourceToken(
    val assetId: String,
    val sourceSha256: String,
    val pageIndex: Int,
) {
    init {
        require(assetId.isNotBlank()) { "assetId must not be blank" }
        require(sourceSha256.isNotBlank()) { "sourceSha256 must not be blank" }
        require(pageIndex >= 0) { "pageIndex must not be negative" }
    }
}

/** A private, not-yet-visible authority copy staged before its destination SQLite rows exist. */
data class PdfOcrManualRepairCopy(
    val stageId: String,
    val sourcePageId: String,
    val destinationPageId: String,
    val source: PdfOcrSourceToken,
    val wordsDigest: String,
)

/**
 * Local-only acceptance boundary for a deliberate manual OCR repair.
 * The store contains provenance and a digest, never private PDF bytes.
 *
 * A duplicate/extract destination is a fresh UUID that is not discoverable before its SQLite
 * transaction. That makes publishing its stage-owned authority before the transaction safe, but
 * this is a protocol requirement for this boundary, not a generic post-commit marker guarantee.
 */
interface PdfOcrManualRepairStore {
    suspend fun isAccepted(pageId: String, source: PdfOcrSourceToken, words: List<OcrWord>): Boolean
    suspend fun recordAccepted(pageId: String, source: PdfOcrSourceToken, words: List<OcrWord>)

    /** Verifies the old visible marker and stages bounded metadata under a new hidden UUID. */
    suspend fun stageAcceptedCopy(
        sourcePageId: String,
        destinationPageId: String,
        source: PdfOcrSourceToken,
        words: List<OcrWord>,
    ): PdfOcrManualRepairCopy? = null

    /** Publishes stage-owned destination authority before matching destination rows are committed. */
    suspend fun publishAcceptedCopy(copy: PdfOcrManualRepairCopy, words: List<OcrWord>): Boolean = false

    /** Removes only a caller-owned staged publication and its matching fresh destination marker. */
    suspend fun discardAcceptedCopy(copy: PdfOcrManualRepairCopy) = Unit

    /** Drops only the hidden stage after the transaction commits; durable authority remains. */
    suspend fun finalizeAcceptedCopy(copy: PdfOcrManualRepairCopy) = Unit
}

/** Durable device-local implementation. It is deliberately excluded from sync and bundle tables. */
class FilePdfOcrManualRepairStore(context: Context) : PdfOcrManualRepairStore {
    private val directory = File(context.applicationContext.filesDir, "pdf-ocr-manual-repairs")

    override suspend fun isAccepted(pageId: String, source: PdfOcrSourceToken, words: List<OcrWord>): Boolean =
        withContext(Dispatchers.IO) {
            if (words.isEmpty()) return@withContext false
            val record = read(recordFile(pageId)) ?: return@withContext false
            recordMatches(record, source, PdfOcrManualRepairPolicy.wordsDigest(words))
        }

    override suspend fun recordAccepted(pageId: String, source: PdfOcrSourceToken, words: List<OcrWord>) {
        withContext(Dispatchers.IO) {
            require(words.isNotEmpty()) { "Cannot accept an empty manual OCR repair" }
            ensureDirectory()
            writeVisibleRecord(recordFile(pageId), source, PdfOcrManualRepairPolicy.wordsDigest(words))
        }
    }

    override suspend fun stageAcceptedCopy(
        sourcePageId: String,
        destinationPageId: String,
        source: PdfOcrSourceToken,
        words: List<OcrWord>,
    ): PdfOcrManualRepairCopy? = withContext(Dispatchers.IO) {
        if (sourcePageId.isBlank() || destinationPageId.isBlank() || words.isEmpty()) return@withContext null
        val digest = PdfOcrManualRepairPolicy.wordsDigest(words)
        val sourceRecord = read(recordFile(sourcePageId)) ?: return@withContext null
        if (!recordMatches(sourceRecord, source, digest)) return@withContext null
        ensureDirectory()
        val copy = PdfOcrManualRepairCopy(
            stageId = UUID.randomUUID().toString(),
            sourcePageId = sourcePageId,
            destinationPageId = destinationPageId,
            source = source,
            wordsDigest = digest,
        )
        val target = AtomicFile(stageFile(copy.stageId))
        val output = target.startWrite()
        try {
            output.write(
                JSONObject()
                    .put(KEY_VERSION, VERSION)
                    .put(KEY_STAGE, copy.stageId)
                    .put(KEY_SOURCE_PAGE, sourcePageId)
                    .put(KEY_DESTINATION_PAGE, destinationPageId)
                    .put(KEY_ASSET, source.assetId)
                    .put(KEY_SOURCE, source.sourceSha256)
                    .put(KEY_PAGE, source.pageIndex)
                    .put(KEY_WORDS, digest)
                    .toString()
                    .toByteArray(Charsets.UTF_8),
            )
            target.finishWrite(output)
            copy
        } catch (error: Throwable) {
            target.failWrite(output)
            throw error
        }
    }

    override suspend fun publishAcceptedCopy(copy: PdfOcrManualRepairCopy, words: List<OcrWord>): Boolean =
        withContext(Dispatchers.IO) {
            if (words.isEmpty() || PdfOcrManualRepairPolicy.wordsDigest(words) != copy.wordsDigest) {
                discardStage(copy.stageId)
                return@withContext false
            }
            val staged = read(stageFile(copy.stageId))
            if (staged == null ||
                staged.optString(KEY_STAGE) != copy.stageId ||
                staged.optString(KEY_SOURCE_PAGE) != copy.sourcePageId ||
                staged.optString(KEY_DESTINATION_PAGE) != copy.destinationPageId ||
                !recordMatches(staged, copy.source, copy.wordsDigest)
            ) {
                discardStage(copy.stageId)
                return@withContext false
            }
            val existing = read(recordFile(copy.destinationPageId))
            if (existing != null && !visibleRecordMatchesCopy(existing, copy)) {
                // The destination is expected to be a fresh UUID. Never replace an unowned
                // marker, even if a caller supplied a colliding or already-used destination ID.
                discardStage(copy.stageId)
                return@withContext false
            }
            ensureDirectory()
            // Keep the hidden stage until the SQLite transaction commits. If that transaction
            // rolls back, discardAcceptedCopy can prove ownership before removing this marker.
            writeVisibleRecord(recordFile(copy.destinationPageId), copy.source, copy.wordsDigest, copy.stageId)
            true
        }

    override suspend fun discardAcceptedCopy(copy: PdfOcrManualRepairCopy) {
        withContext(Dispatchers.IO) {
            val staged = read(stageFile(copy.stageId))
            if (!stagedRecordMatchesCopy(staged, copy)) return@withContext
            val visibleFile = recordFile(copy.destinationPageId)
            val visible = read(visibleFile)
            if (visible != null && visibleRecordMatchesCopy(visible, copy)) {
                // AtomicFile deletion is restricted to the fresh destination named by this copy
                // and only after both stage and visible provenance match exactly.
                AtomicFile(visibleFile).delete()
            }
            discardStage(copy.stageId)
        }
    }

    override suspend fun finalizeAcceptedCopy(copy: PdfOcrManualRepairCopy) {
        withContext(Dispatchers.IO) {
            val staged = read(stageFile(copy.stageId))
            if (stagedRecordMatchesCopy(staged, copy)) discardStage(copy.stageId)
        }
    }

    private fun ensureDirectory() {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw java.io.IOException("Cannot create manual OCR repair directory")
        }
    }

    private fun writeVisibleRecord(
        targetFile: File,
        source: PdfOcrSourceToken,
        digest: String,
        stageId: String? = null,
    ) {
        val target = AtomicFile(targetFile)
        val output = target.startWrite()
        try {
            output.write(
                JSONObject()
                    .put(KEY_VERSION, VERSION)
                    .put(KEY_ASSET, source.assetId)
                    .put(KEY_SOURCE, source.sourceSha256)
                    .put(KEY_PAGE, source.pageIndex)
                    .put(KEY_WORDS, digest)
                    .put(KEY_ACCEPTED_AT, System.currentTimeMillis())
                    .apply { if (stageId != null) put(KEY_STAGE, stageId) }
                    .toString()
                    .toByteArray(Charsets.UTF_8),
            )
            target.finishWrite(output)
        } catch (error: Throwable) {
            target.failWrite(output)
            throw error
        }
    }

    private fun recordMatches(record: JSONObject, source: PdfOcrSourceToken, digest: String): Boolean =
        record.optInt(KEY_VERSION, -1) == VERSION &&
            record.optString(KEY_ASSET) == source.assetId &&
            record.optString(KEY_SOURCE) == source.sourceSha256 &&
            record.optInt(KEY_PAGE, -1) == source.pageIndex &&
            record.optString(KEY_WORDS) == digest

    private fun stagedRecordMatchesCopy(record: JSONObject?, copy: PdfOcrManualRepairCopy): Boolean =
        record != null &&
            record.optString(KEY_STAGE) == copy.stageId &&
            record.optString(KEY_SOURCE_PAGE) == copy.sourcePageId &&
            record.optString(KEY_DESTINATION_PAGE) == copy.destinationPageId &&
            recordMatches(record, copy.source, copy.wordsDigest)

    private fun visibleRecordMatchesCopy(record: JSONObject, copy: PdfOcrManualRepairCopy): Boolean =
        record.optString(KEY_STAGE) == copy.stageId && recordMatches(record, copy.source, copy.wordsDigest)

    /** Read only bounded metadata; malformed, oversized, or concurrently replaced files are unproved. */
    private fun read(file: File): JSONObject? = runCatching {
        if (!file.isFile || file.length() > MAX_RECORD_BYTES) return@runCatching null
        val bytes = FileInputStream(file).use { input ->
            val buffer = ByteArray(MAX_RECORD_BYTES + 1)
            var count = 0
            while (count < buffer.size) {
                val read = input.read(buffer, count, buffer.size - count)
                if (read <= 0) break
                count += read
            }
            if (count > MAX_RECORD_BYTES) return@runCatching null
            buffer.copyOf(count)
        }
        JSONObject(bytes.toString(Charsets.UTF_8)).takeIf { it.optInt(KEY_VERSION, -1) == VERSION }
    }.getOrNull()

    private fun recordFile(pageId: String): File = File(directory, "${digest(pageId)}.json")
    private fun stageFile(stageId: String): File = File(directory, ".pending-${digest(stageId)}.json")
    private fun discardStage(stageId: String) { AtomicFile(stageFile(stageId)).delete() }
    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    companion object {
        private const val VERSION = 1
        private const val MAX_RECORD_BYTES = 16 * 1024
        private const val KEY_VERSION = "version"
        private const val KEY_STAGE = "stage"
        private const val KEY_SOURCE_PAGE = "source_page"
        private const val KEY_DESTINATION_PAGE = "destination_page"
        private const val KEY_ASSET = "asset"
        private const val KEY_SOURCE = "source"
        private const val KEY_PAGE = "page"
        private const val KEY_WORDS = "words"
        private const val KEY_ACCEPTED_AT = "accepted_at"
    }
}

internal object PdfOcrManualRepairPolicy {
    /** Manual acceptance bypasses only the plausible embedded-layer/replacement margin gates. */
    fun shouldPersistCandidate(manualRepair: Boolean, candidate: List<OcrBox>): Boolean =
        manualRepair && candidate.isNotEmpty() && candidate.all { box ->
            box.text.isNotBlank() && box.left >= 0 && box.top >= 0 && box.right > box.left && box.bottom > box.top && box.confidence.isFinite()
        }

    fun wordsDigest(words: List<OcrWord>): String = MessageDigest.getInstance("SHA-256")
        .digest(words.sortedBy { it.index }.joinToString("\u0000") {
            "${it.index}:${it.text}:${it.left.toBits()}:${it.top.toBits()}:${it.right.toBits()}:${it.bottom.toBits()}:${it.confidence.toBits()}"
        }.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
