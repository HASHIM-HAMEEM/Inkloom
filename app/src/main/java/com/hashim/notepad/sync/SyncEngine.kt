package com.hashim.notepad.sync

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.InkHistoryStore
import com.hashim.notepad.pdf.ImportOwnership
import com.hashim.notepad.sync.SupabaseHttp.orThrow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * Replication with recoverable ink revisions between local SQLite and encrypted Supabase storage.
 *
 * Every local write queues (table, row_id) in `outbox`. Pending changes are pushed first, mutable
 * parents are pulled next, then immutable ink revisions are recovered with an ascending watermark.
 * Content fields are encrypted with the user's key before leaving the device; the server stores ciphertext.
 */
fun interface SyncJsonTransport {
    fun json(method: String, path: String, token: String?, body: String?, headers: Map<String, String>): HttpResponse
}

class SyncEngine(
    private val context: Context,
    private val repo: NotePadRepository,
    private val auth: AuthManager,
    private val key: () -> ByteArray?,
    private val transport: SyncJsonTransport = SyncJsonTransport { method, path, token, body, headers ->
        SupabaseHttp.json(method, path, token, body, headers)
    },
    private val assetDownload: (path: String, token: String, destination: File) -> HttpResponse = { path, token, destination ->
        SupabaseHttp.download(path, token, destination)
    },
) {
    constructor(context: Context, repo: NotePadRepository, auth: AuthManager, key: () -> ByteArray?) :
        this(context, repo, auth, key, SyncJsonTransport { method, path, token, body, headers ->
            SupabaseHttp.json(method, path, token, body, headers)
        })

    private val db: SQLiteDatabase get() = repo.helper.writableDatabase
    private val assetsDir = File(context.filesDir, "assets").apply { mkdirs() }

    data class Result(val pushed: Int, val pulled: Int, val rejected: Int = 0, val retainedConflicts: Int = 0)

    private data class SyncFence(val auth: AuthFence, val keyDigest: ByteArray)

	@Volatile var rejectedRows: Int = 0
	        private set

	/** Test-only seam used to deterministically race the final compare-and-clear section. */
	@androidx.annotation.VisibleForTesting
	internal var beforeFinalPushCleanup: (() -> Unit)? = null

	fun pendingCount(): Int = db.rawQuery("select count(*) from outbox", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

	internal fun pendingConflicts(capturedUserId: String): List<SyncConvergence.Conflict> {
		ensureConvergenceTables(capturedUserId)
		return db.rawQuery(
			"select table_name, row_id, remote_version, local_fingerprint, original_device from ${SyncConvergence.LOCAL_CONFLICTS} where user_id = ? and state = 'pending' order by created_at asc",
			arrayOf(capturedUserId),
		).use { c -> buildList {
			while (c.moveToNext()) add(SyncConvergence.Conflict(c.getString(0), c.getString(1), if (c.isNull(2)) 0L else c.getLong(2), c.getString(3), c.getString(4)))
		} }
	}

	internal fun keepLocal(table: String, rowId: String, viewedRemoteVersion: Long, viewedLocalFingerprint: String): SyncConvergence.ResolutionResult {
			val token = auth.token()
			val k = key() ?: throw SyncConvergence.ResolutionException("Unlock sync before resolving this conflict.")
		val fence = SyncFence(auth.currentFence(), digest(k))
		requireFence(fence)
		ensureConvergenceTables(fence.auth.userId)
		val conflict = conflictFor(fence.auth.userId, table, rowId)
		checkResolutionInputs(conflict, viewedRemoteVersion, viewedLocalFingerprint, k)
			val rows = rowsForOutbox(table, rowId)
			if (rows.isEmpty()) throw SyncConvergence.ResolutionException("The local candidate is no longer available; reconnect the original account or clone its id before retrying.")
			for (localRow in rows) {
				requireFence(fence)
				val payload = encodeRow(table, localRow, fence.auth.userId, k, token)
				val candidateId = payload.optString("id").takeIf { it.isNotBlank() } ?: rowId
				// Only the row the user actually reviewed gets the conflict's remote CAS token.
				// Every other layer must use its own last observed server version.
				val expected = if (candidateId == conflict.candidateId) viewedRemoteVersion
				else serverVersion(table, candidateId, fence.auth.userId)
				val result = applyRpc(table, payload, expected, token)
				if (!result.applied) {
					result.row?.let { recordConflict(table, rowId, payload, it, result.serverVersion, fence.auth.userId, digest(k)) }
					throw SyncConvergence.ResolutionException("Cloud changed while you were reviewing this item. Both versions remain retained; review it again.")
				}
            requireFence(fence)
            try {
                requireTextLayoutPreserved(table, payload, result)
            } catch (error: SyncCompatibilityException) {
                // Preserve the successful CAS version so a retry after migration does not conflict
                // with our own partial write. The unresolved local candidate stays available.
				result.serverVersion?.let { setServerVersion(table, candidateId, it, fence.auth.userId) }
					recordConflict(table, rowId, payload, result.row, result.serverVersion, fence.auth.userId, digest(k))
					throw error
            }
				result.serverVersion?.let { setServerVersion(table, candidateId, it, fence.auth.userId) }
			}
			requireFence(fence)
			db.beginTransaction()
			try {
				val stillSame = rowFingerprint(rowsForOutbox(table, rowId), ignoreStorageKey = table == "assets") == viewedLocalFingerprint
				resolveConflictCandidate(fence.auth.userId, table, rowId, conflict.candidateId, k)
				if (stillSame && !hasPendingConflict(table, rowId, fence.auth.userId)) {
					if (table == "stroke_batches") db.delete("stroke_delete_tombstones", "page_id = ? and quarantined = 0", arrayOf(rowId))
					clearOutbox(table, rowId)
				}
				db.setTransactionSuccessful()
			} finally { db.endTransaction() }
			return SyncConvergence.ResolutionResult(true, if (rowFingerprint(rowsForOutbox(table, rowId), ignoreStorageKey = table == "assets") == viewedLocalFingerprint) "Kept this device's version." else "Kept this version; a newer local edit remains queued.")
		}

	internal fun useCloud(table: String, rowId: String, viewedRemoteVersion: Long, viewedLocalFingerprint: String): SyncConvergence.ResolutionResult {
		val token = auth.token()
		val k = key() ?: throw SyncConvergence.ResolutionException("Unlock sync before resolving this conflict.")
		val fence = SyncFence(auth.currentFence(), digest(k))
		requireFence(fence)
		ensureConvergenceTables(fence.auth.userId)
		val conflict = conflictFor(fence.auth.userId, table, rowId)
		checkResolutionInputs(conflict, viewedRemoteVersion, viewedLocalFingerprint, k)
		val remote = JSONObject(conflict.remotePayload)
		val ownership = if (table == "assets") ImportOwnership.acquire(context, remote.getString("id")) else null
		try {
			val prepared = try {
				if (table == "assets") prepareAssetFile(remote, k, token) else null
			} catch (e: HttpException) {
				if (e.code == 403 || e.code == 404) throw SyncConvergence.ResolutionException("This cloud candidate is not accessible. Reconnect the original account or clone its id; no local data was discarded.")
				throw e
			}
			requireFence(fence)
			if (rowFingerprint(rowsForOutbox(table, rowId), ignoreStorageKey = table == "assets") != viewedLocalFingerprint) {
				throw SyncConvergence.ResolutionException("This item changed while it was open. Review the newer local candidate again.")
			}
			val result = applyRpc(table, remote, viewedRemoteVersion, token)
			if (!result.applied || result.row == null) {
				result.row?.let { recordConflict(table, rowId, null, it, result.serverVersion, fence.auth.userId, digest(k)) }
				throw SyncConvergence.ResolutionException("Cloud changed while you were reviewing this item. Both versions remain retained; review it again.")
			}
			requireFence(fence)
			db.beginTransaction()
			try {
				if (rowFingerprint(rowsForOutbox(table, rowId), ignoreStorageKey = table == "assets") != viewedLocalFingerprint) {
					throw SyncConvergence.ResolutionException("This item changed while it was open. Review the newer local candidate again.")
				}
				val hasOtherStrokeCandidates = table == "stroke_batches" &&
					rowsForOutbox(table, rowId).any { it["id"] != conflict.candidateId }
					check(applyRemoteCaptured(table, result.row, k, token, prepared, fence.auth.userId, ignorePendingConflict = true, clearPendingOutbox = false)) {
						"The retained cloud candidate could not be applied; it remains in conflict history."
					}
					val candidateId = conflict.candidateId
					if (table == "stroke_batches") db.delete("stroke_delete_tombstones", "id = ?", arrayOf(candidateId))
					result.serverVersion?.let { setServerVersion(table, candidateId, it, fence.auth.userId) }
					resolveConflictCandidate(fence.auth.userId, table, rowId, candidateId, k)
					if (!hasPendingConflict(table, rowId, fence.auth.userId) &&
						!hasOtherStrokeCandidates) clearOutbox(table, rowId)
					db.setTransactionSuccessful()
			} finally { db.endTransaction() }
			return SyncConvergence.ResolutionResult(true, "Used the retained cloud version. The original local candidate remains in conflict history.")
		} finally {
			ownership?.close()
		}
	}

		private data class StoredConflict(
			val remotePayload: String,
			val remoteVersion: Long,
			val localFingerprint: String,
			val keyDigest: String?,
			val candidateId: String,
		)

	private fun conflictFor(userId: String, table: String, rowId: String): StoredConflict {
		return db.rawQuery("select remote_payload, remote_version, local_fingerprint, key_digest, candidate_id from ${SyncConvergence.LOCAL_CONFLICTS} where user_id = ? and table_name = ? and row_id = ? and state = 'pending'", arrayOf(userId, table, rowId)).use { c ->
				if (!c.moveToFirst()) throw SyncConvergence.ResolutionException("This conflict is no longer pending.")
				val remote = JSONObject(c.getString(0))
				StoredConflict(c.getString(0), if (c.isNull(1)) 0L else c.getLong(1), c.getString(2), if (c.isNull(3)) null else c.getString(3), if (c.isNull(4)) remote.optString("id").ifBlank { rowId } else c.getString(4))
			}
	}

	private fun checkResolutionInputs(conflict: StoredConflict, viewedRemoteVersion: Long, viewedLocalFingerprint: String, k: ByteArray) {
		if (conflict.remoteVersion != viewedRemoteVersion || conflict.localFingerprint != viewedLocalFingerprint) throw SyncConvergence.ResolutionException("This conflict changed while it was open. Refresh before choosing a version.")
		if (conflict.keyDigest.isNullOrBlank() || conflict.keyDigest != hex(digest(k))) throw SyncConvergence.ResolutionException("Unlock with the same encryption passphrase used to review this conflict.")
	}

		private fun applyRpc(table: String, payload: JSONObject, expected: Long?, token: String): SyncApplyResult {
		return try {
			SyncConvergence.parse(transport.json("POST", SyncConvergence.RPC, token, SyncConvergence.body(table, payload, expected), emptyMap()).orThrow().text)
		} catch (e: HttpException) {
			if (SyncConvergence.looksLikeMissingSchema(e)) throw SyncCompatibilityException("Sync is paused: the server needs migration 0012_sync_convergence before changes can be sent safely.", e)
			throw e
		}
	}

    /** PDF assets materialised by this run's pull; their notebooks get background OCR on this device. */
    private val pulledPdfAssets = mutableSetOf<String>()

    fun sync(): Result {
        rejectedRows = 0
        pulledPdfAssets.clear()
        auth.session.value ?: throw IllegalStateException("Not signed in")
        val k = key() ?: throw IllegalStateException("Encryption passphrase not set")
        val token = auth.token()
        val fence = SyncFence(auth.currentFence(), digest(k))
        requireFence(fence)
        val session = auth.session.value ?: throw AccountTransitionException()
		ensureConvergenceTables(fence.auth.userId)
        verifyConvergenceServer(token, fence)
        // Audio segment files predate the sync outbox. Materialize deterministic asset manifests
        // before the parent recording rows are pushed; this keeps uploads outside SQLite transactions.
        ensureAudioAssets()
        ensureOutboxForLocalOnlyTables(session.userId, fence)
        // Push first: an older client may have overwritten the server row since this device last
        // synced. The server trigger records that losing ciphertext only when this device restores
        // its current version; pulling before this push could advance the watermark past recovery.
        var pushed = 0
        for (t in TABLES) {
            try {
                pushed += push(t, token, session.userId, k, fence)
            } catch (e: HttpException) {
                if (SyncSchemaFallback.shouldDeferTable(t, e.code, e.message.orEmpty())) {
                    Log.w(TAG, "server schema lacks $t; keeping queued changes for a later retry", e)
                } else {
                    throw e
                }
            }
        }
        var pulled = 0
        for (t in TABLES) {
            try {
                pulled += pull(t, token, session.userId, k, fence)
            } catch (e: HttpException) {
                if (SyncSchemaFallback.shouldDeferTable(t, e.code, e.message.orEmpty())) {
                    Log.w(TAG, "server schema lacks $t; skipping pull until migration is applied", e)
                } else {
                    throw e
                }
            }
        }
        queueOcrForPulledPdfs()
        try {
            pulled += pullInkHistory(token, session.userId, k, fence)
        } catch (e: HttpException) {
            if (SyncSchemaFallback.shouldDeferTable("ink_history", e.code, e.message.orEmpty())) {
                Log.w(TAG, "server schema lacks ink_history; skipping history recovery until migration is applied", e)
            } else {
                throw e
            }
        }
        requireFence(fence)
        repo.changed()
        return Result(pushed, pulled, rejectedRows, rejectedRows)
    }

    /** OCR word boxes are device-local (derived from the PDF), so a PDF that arrives by sync is recognised here. */
    private fun queueOcrForPulledPdfs() {
        if (pulledPdfAssets.isEmpty()) return
        val notebooks = mutableSetOf<String>()
        pulledPdfAssets.chunked(500).forEach { ids ->
            db.rawQuery(
                "select distinct notebook_id from pages where kind = 'pdf' and deleted_at is null and asset_id in (${ids.joinToString(",") { "?" }})",
                ids.toTypedArray(),
            ).use { c -> while (c.moveToNext()) notebooks += c.getString(0) }
        }
        notebooks.forEach { id ->
            runCatching { com.hashim.notepad.pdf.PdfOcrWorker.enqueueAutomatic(context, id) }
                .onFailure { Log.w(TAG, "Could not queue background OCR for pulled notebook=$id", it) }
        }
        Log.i(TAG, "Queued background OCR for ${notebooks.size} notebooks from ${pulledPdfAssets.size} pulled PDF assets")
    }

    // ---------------------------------------------------------------- pull

    private fun pull(table: String, token: String, uid: String, k: ByteArray, fence: SyncFence): Int {
        // This cursor is per invocation only. Never persist a client-clock lower bound: a server
        // commit arriving after the previous run's final page must be visible on the next run.
        var cursor: SyncVersionCursor? = null
        var total = 0
        while (true) {
            requireFence(fence)
            val boundary = SyncCursorCodec.postgrestVersionWhere(cursor).takeIf { it.isNotEmpty() }?.let { "&$it" }.orEmpty()
            val path = "/rest/v1/$table?select=*&user_id=eq.${queryComponent(uid)}$boundary&order=sync_version.asc,id.asc&limit=$PAGE"
            val rows = try {
                JSONArray(transport.json("GET", path, token, null, emptyMap()).orThrow().text)
            } catch (e: HttpException) {
                if (SyncConvergence.looksLikeMissingSchema(e)) throw SyncCompatibilityException(
                    "Sync is paused: the server needs migration 0012_sync_convergence before changes can be sent safely.", e,
                )
                throw e
            }
            requireFence(fence)
            if (rows.length() == 0) break
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val remoteVersion = row.optLong("sync_version", 0L).takeIf { it > 0L }
                    ?: throw SyncCompatibilityException("Sync is paused: server rows do not expose sync_version; apply migration 0012_sync_convergence.")
                val rowCursor = SyncVersionCursor(remoteVersion, remoteRowId(table, row))
				if (serverVersion(table, remoteRowId(table, row), fence.auth.userId) == remoteVersion) {
                    cursor = rowCursor
                    continue
                }
                // Network work happens before the transaction: holding SQLite's write lock during a
                // multi-megabyte download stalled every local save (and the UI waiting on it) until finished.
                val ownership = if (table == "assets") ImportOwnership.acquire(context, row.getString("id")) else null
                try {
                    val preparedAsset = if (table == "assets") prepareAssetFile(row, k, token) else null
                    requireFence(fence)
                    // A row and its acknowledgement are one transaction. If decoding/applying throws,
                    // neither the row nor its cursor is committed, so a later run retries this row.
                    db.beginTransaction()
                    try {
                        requireFence(fence)
						if (applyRemoteCaptured(table, row, k, token, preparedAsset, fence.auth.userId)) total++
						setServerVersion(table, remoteRowId(table, row), remoteVersion, fence.auth.userId)
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                } finally {
                    // Do not let cleanup observe the materialized file as abandoned until its row
                    // and pull cursor are durable. The DB lock is already closed here.
                    ownership?.close()
                }
                requireFence(fence)
                cursor = rowCursor
            }
            if (rows.length() < PAGE) break
        }
        return total
    }

    /** Compatibility entry point retained for existing isolated source fixtures. */
    private fun pull(table: String, token: String, uid: String, k: ByteArray): Int =
        pull(table, token, uid, k, SyncFence(auth.currentFence(), digest(k)))

    /** Enumerate immutable IDs, not a permanent timestamp watermark: late commits cannot be skipped.
     * Ciphertext is downloaded only for IDs missing locally; completed versions are never re-downloaded.
     */
    private fun pullInkHistory(token: String, uid: String, k: ByteArray, fence: SyncFence): Int {
        var cursor: InkHistoryServerCursor? = null
        var total = 0
        while (true) {
            requireFence(fence)
            val after = cursor?.let {
                "&or=(captured_at.gt.${queryComponent(it.capturedAt)},and(captured_at.eq.${queryComponent(it.capturedAt)},id.gt.${queryComponent(it.id)}))"
            } ?: ""
            val metadata = JSONArray(transport.json("GET", "/rest/v1/ink_history?select=id,captured_at&user_id=eq.${queryComponent(uid)}$after&order=captured_at.asc,id.asc&limit=$PAGE", token, null, emptyMap()).orThrow().text)
            requireFence(fence)
            if (metadata.length() == 0) break
            val ids = List(metadata.length()) { metadata.getJSONObject(it).getString("id") }
            val existing = db.rawQuery("select id from ink_history where id in (${ids.joinToString(",") { "?" }})", ids.toTypedArray()).use { c ->
                buildSet { while (c.moveToNext()) add(c.getString(0)) }
            }
            for (batch in ids.filterNot { it in existing }.chunked(20)) {
                val path = "/rest/v1/ink_history?select=id,page_id,layer,revision,stroke_count,data_enc,source_updated_at,captured_at,source" +
                    "&user_id=eq.${queryComponent(uid)}&id=in.(${batch.joinToString(",") { queryComponent(it) }})&order=captured_at.asc,id.asc&limit=20"
                val rows = JSONArray(transport.json("GET", path, token, null, emptyMap()).orThrow().text)
                requireFence(fence)
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val data = Crypto.decrypt(k, unhex(row.getString("data_enc")))
                    db.beginTransaction()
                    try {
                        requireFence(fence)
                        InkHistoryStore.recordRemote(db, row.getString("id"), row.getString("page_id"), row.getInt("layer"), row.getInt("revision"), row.getInt("stroke_count"), data,
                            ms(row.getString("source_updated_at")), ms(row.getString("captured_at")), row.optString("source", "server-overwrite"))
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                    requireFence(fence)
                    total++
                }
            }
            val last = metadata.getJSONObject(metadata.length() - 1)
            cursor = InkHistoryServerCursor(last.getString("captured_at"), last.getString("id"))
            if (metadata.length() < PAGE) break
        }
        return total
    }

    private data class InkHistoryServerCursor(val capturedAt: String, val id: String)

    /** Explicit recovery also checks current cloud ink, independent of mutable-row watermarks. */
    fun refreshPageInkRecovery(pageId: String): Int {
        require(pageId.isNotBlank()) { "pageId must not be blank" }
        if (!pageIsActive(pageId)) return 0
        if (auth.session.value == null) return 0
        // Refresh before capturing ownership. Every request field then comes from this one fence;
        // a key provider or concurrent account transition cannot mix an old uid with a new token.
        auth.token()
        val capturedAuth = auth.currentFence()
        val k = key() ?: return 0
        val fence = SyncFence(capturedAuth, digest(k))
        requireFence(fence)
        val uid = fence.auth.userId
        val token = fence.auth.accessToken
        // Never hold SQLite's write lock across the network or decryption. The complete response
        // is validated first, so malformed/cancelled responses cannot leave an early row behind.
        val response = transport.json(
            "GET",
            "/rest/v1/stroke_batches?select=page_id,layer,revision,stroke_count,data_enc,updated_at&user_id=eq.${queryComponent(uid)}&page_id=eq.${queryComponent(pageId)}&limit=200",
            token,
            null,
            emptyMap(),
        ).orThrow()
        requireFence(fence)
        val rows = JSONArray(response.text)
        data class RecoveryRow(val layer: Int, val revision: Int, val strokeCount: Int, val data: ByteArray, val updatedAt: Long)
        val decoded = ArrayList<RecoveryRow>(rows.length())
        for (i in 0 until rows.length()) {
            requireFence(fence)
            val row = rows.getJSONObject(i)
            // The page id is both a source invariant and a defense against an over-broad/misbehaving
            // transport. Do not let a response for another page enter this page's journal.
            check(row.optString("page_id") == pageId) { "Recovery response contains a different page" }
            val data = Crypto.decrypt(k, unhex(row.getString("data_enc")))
            requireFence(fence)
            decoded += RecoveryRow(
                row.getInt("layer"), row.getInt("revision"), row.getInt("stroke_count"), data,
                ms(row.getString("updated_at")),
            )
        }
        requireFence(fence)
        return auth.withSyncReadOwnership {
            requireFence(fence)
            if (!pageIsActive(pageId)) return@withSyncReadOwnership 0
            db.beginTransaction()
            try {
                requireFence(fence)
                if (!pageIsActive(pageId)) return@withSyncReadOwnership 0
                decoded.forEach { row ->
                    // Recheck around every insert: a direct/unmanaged key-provider transition is
                    // still detected and causes the whole SQLite transaction to roll back.
                    requireFence(fence)
                    InkHistoryStore.record(db, pageId, row.layer, row.revision, row.strokeCount, row.data, row.updatedAt, source = "current-cloud-version")
                    requireFence(fence)
                }
                requireFence(fence)
                db.setTransactionSuccessful()
                decoded.size
            } finally {
                db.endTransaction()
            }
        }
    }

    private fun pageIsActive(pageId: String): Boolean = db.rawQuery(
        "select 1 from pages where id = ? and deleted_at is null limit 1",
        arrayOf(pageId),
    ).use { it.moveToFirst() }

    /** Returns true when the remote row replaced local state. */
	@androidx.annotation.VisibleForTesting
	internal fun applyRemote(table: String, r: JSONObject, k: ByteArray, token: String, preparedAsset: File? = null): Boolean {
		// Kept for old source fixtures only. Production pulls call applyRemoteCaptured with the
		// immutable user id captured before transport starts.
		return applyRemoteCaptured(table, r, k, token, preparedAsset, auth.session.value?.userId)
	}

	private fun applyRemoteCaptured(
		table: String,
		r: JSONObject,
		k: ByteArray,
		token: String,
			preparedAsset: File? = null,
			capturedUserId: String?,
			ignorePendingConflict: Boolean = false,
			clearPendingOutbox: Boolean = true,
		): Boolean {
		// OCR word boxes are derived and device-local; never query or write them through sync.
        if (table == "ocr_words") return false
        val id = remoteRowId(table, r)
        val remoteUpdated = ms(r.optString("updated_at", SyncEngine.iso(System.currentTimeMillis())))
        val localKey = when (table) {
            "stroke_batches", "recognition" -> r.optString("page_id")
            "ink_timestamps" -> childRowId(table, r)
            else -> id
        }
        // A conditional push may have discovered a newer cloud row. Keep the local queued bytes
        // and the remote JSON side by side instead of allowing clock skew to choose a winner.
		if (!ignorePendingConflict && hasPendingOutbox(table, localKey)) {
			recordConflict(table, localKey, null, r, serverVersion = r.optLong("sync_version").takeIf { it > 0L }, capturedUserId, digest(k))
			return false
		}
        if (table == "assets") {
            // A DB row alone is not a downloaded asset. A missing/truncated file must be repaired.
            val localFile = localAssetPath(id)?.let(::File)
            val pending = db.rawQuery("select 1 from outbox where table_name = 'assets' and row_id = ?", arrayOf(id)).use { it.moveToFirst() }
            if (pending) return false
            val cached = db.rawQuery("select storage_key, audio_removed_at from assets where id = ?", arrayOf(id)).use { c ->
                if (c.moveToFirst()) Pair(c.getString(0), if (c.isNull(1)) null else c.getLong(1)) else null
            }
            val removedAt = if (r.isNull("audio_removed_at")) null else ms(r.getString("audio_removed_at"))
            val localMatches = if (preparedAsset != null) localFile?.absolutePath == preparedAsset.absolutePath
                else localFile != null && assetFileMatches(localFile, r)
            if (localMatches && cached?.first == str(r, "storage_key") && cached?.second == removedAt) return false
        }
        val localStroke = if (table == "stroke_batches") db.rawQuery(
            "select revision,stroke_count,data,updated_at from stroke_batches where page_id = ? and layer = ?",
            arrayOf(r.optString("page_id"), r.optInt("layer").toString()),
        ).use { c -> if (c.moveToFirst()) arrayOf(c.getInt(0), c.getInt(1), c.getBlob(2), c.getLong(3)) else null } else null
        val strokeDeletionKey = if (table == "stroke_batches") "stroke.deleted.${r.optString("page_id")}.${r.optInt("layer")}" else null
        val deletedAt = strokeDeletionKey?.let(::meta)?.toLongOrNull()
        val rowUpdated = when {
            localStroke != null -> localStroke[3] as Long
            table == "assets" || table == "ink_timestamps" || table == "audio_markers" -> null
            else -> db.rawQuery("select updated_at from $table where id = ?", arrayOf(id)).use { if (it.moveToFirst()) it.getLong(0) else null }
        }
        val localUpdated = listOfNotNull(rowUpdated, deletedAt).maxOrNull()
		// The old protocol had no server ordering and needed this compatibility guard. A verified
		// sync_version is authoritative even when its client updated_at is older due to clock skew.
		val remoteVersion = r.optLong("sync_version", 0L).takeIf { it > 0L }
		if (remoteVersion == null && localUpdated != null && localUpdated > remoteUpdated) return false
        if (remoteVersion == null && localUpdated != null && localUpdated == remoteUpdated) {
            if (table == "stroke_batches") {
                val remoteData = bytes(r, "data_enc")?.let { Crypto.decrypt(k, it) } ?: return false
                val localData = localStroke?.get(2) as? ByteArray
                if (localData != null && !localData.contentEquals(remoteData)) {
                    // Same-millisecond writes are possible on old clients. Keep the local queued
                    // version and journal the remote candidate; never clear its outbox entry.
                    InkHistoryStore.record(db, r.getString("page_id"), r.optInt("layer"), r.optInt("revision", 1), r.optInt("stroke_count"), remoteData, remoteUpdated, source = "remote-tie-kept")
                    return false
                }
            }
				if (clearPendingOutbox) clearOutbox(table, localKey); return false
        }
        val cv = ContentValues()
        when (table) {
            "notebooks" -> {
                cv.put("id", id); cv.put("title", decText(k, r, "title_enc") ?: "Untitled"); cv.put("cover_color", str(r, "cover_color"))
                val optionalColumns = SyncSchemaFallback.optionalColumns.getValue("notebooks")
                val local = db.query("notebooks", optionalColumns.toTypedArray(), "id = ?", arrayOf(id), null, null, null).use { c ->
                    if (c.moveToFirst()) c.toMap() else emptyMap()
                }
                for (column in optionalColumns) {
                    if (r.has(column)) {
                        if (r.isNull(column)) cv.putNull(column)
                        else when (column) {
                            "last_page_index" -> cv.put(column, r.optInt(column, 0))
                            "last_opened_at" -> cv.put(column, r.optLong(column))
                            else -> cv.put(column, r.optString(column))
                        }
                    } else {
                        if (column in local) {
                            when (val value = local[column]) {
                                null -> cv.putNull(column)
                                is Long -> cv.put(column, value)
                                is Int -> cv.put(column, value)
                                else -> cv.put(column, value.toString())
                            }
                        }
                    }
                }
                cv.put("language", str(r, "language") ?: "ar"); cv.put("sort_order", r.optInt("sort_order")); cv.put("deleted_at", msOrNull(r, "deleted_at"))
                cv.put("created_at", ms(r.getString("created_at"))); cv.put("updated_at", remoteUpdated)
            }
            "folders" -> {
                cv.put("id", id); cv.put("name", decText(k, r, "name_enc") ?: ""); cv.put("color", str(r, "color"))
                cv.put("sort_order", r.optInt("sort_order")); cv.put("deleted_at", msOrNull(r, "deleted_at"))
                cv.put("created_at", ms(r.getString("created_at"))); cv.put("updated_at", remoteUpdated)
            }
            "tags" -> {
                cv.put("id", id); cv.put("name", decText(k, r, "name_enc") ?: ""); cv.put("color", str(r, "color"))
                cv.put("deleted_at", msOrNull(r, "deleted_at")); cv.put("created_at", ms(r.getString("created_at"))); cv.put("updated_at", remoteUpdated)
            }
            "notebook_tags" -> {
                cv.put("id", id); cv.put("notebook_id", r.getString("notebook_id")); cv.put("tag_id", r.getString("tag_id"))
                cv.put("deleted_at", msOrNull(r, "deleted_at")); cv.put("updated_at", remoteUpdated)
            }
            "pages" -> {
                cv.put("id", id); cv.put("notebook_id", r.getString("notebook_id")); cv.put("sort_key", r.getDouble("sort_key")); cv.put("kind", r.getString("kind"))
                cv.put("asset_id", str(r, "asset_id")); if (r.isNull("pdf_page_index")) cv.putNull("pdf_page_index") else cv.put("pdf_page_index", r.getInt("pdf_page_index"))
                cv.put("width_pt", r.optDouble("width_pt", 595.0).toFloat()); cv.put("height_pt", r.optDouble("height_pt", 842.0).toFloat())
                val bookmarked = if (r.has("bookmarked")) r.optBoolean("bookmarked", false) else
                    db.rawQuery("select bookmarked from pages where id = ?", arrayOf(id)).use { if (it.moveToFirst()) it.getInt(0) != 0 else false }
                cv.put("bookmarked", if (bookmarked) 1 else 0)
                val rotation = if (r.has("rotation")) r.optInt("rotation", 0) else
                    db.rawQuery("select rotation from pages where id = ?", arrayOf(id)).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                cv.put("rotation", rotation)
                cv.put("deleted_at", msOrNull(r, "deleted_at")); cv.put("created_at", ms(r.getString("created_at"))); cv.put("updated_at", remoteUpdated)
            }
            "stroke_batches" -> {
                if (msOrNull(r, "deleted_at") != null) {
                    val pageId = r.getString("page_id")
                    val layer = r.optInt("layer")
                    localStroke?.let { old ->
                        InkHistoryStore.record(db, pageId, layer, old[0] as Int, old[1] as Int,
                            old[2] as ByteArray, old[3] as Long, source = "remote-delete")
                    }
                    db.delete("stroke_batches", "page_id = ? and layer = ?", arrayOf(pageId, layer.toString()))
                    db.delete("recognition", "page_id = ? and source = 'ink'", arrayOf(pageId))
                    db.delete("recognition_revisions", "page_id = ?", arrayOf(pageId))
					// Only legacy rows use this watermark; server versions remain authoritative.
					setMeta(strokeDeletionKey!!, maxOf(remoteUpdated, deletedAt ?: Long.MIN_VALUE).toString())
					if (clearPendingOutbox) clearOutbox(table, localKey)
					return true
                }
                val data = bytes(r, "data_enc")?.let { Crypto.decrypt(k, it) } ?: return false
                db.rawQuery(
                    "select revision,stroke_count,data,updated_at from stroke_batches where page_id = ? and layer = ?",
                    arrayOf(r.getString("page_id"), r.optInt("layer").toString()),
                ).use { c ->
                    if (c.moveToFirst()) {
                        // Save the displaced bytes before either delete or REPLACE can invoke SQLite's
                        // conflict path. This is the exact losing checkpoint, independent of triggers.
                        InkHistoryStore.record(
                            db = db,
                            pageId = r.getString("page_id"),
                            layer = r.optInt("layer"),
                            revision = c.getInt(0),
                            strokeCount = c.getInt(1),
                            data = c.getBlob(2),
                            updatedAt = c.getLong(3),
                            source = "remote-overwrite",
                        )
                    }
                }
                db.delete("stroke_batches", "page_id = ? and layer = ? and id <> ?", arrayOf(r.getString("page_id"), r.optInt("layer").toString(), id))
                cv.put("id", id); cv.put("page_id", r.getString("page_id")); cv.put("layer", r.optInt("layer")); cv.put("revision", r.optInt("revision", 1))
                cv.put("stroke_count", r.optInt("stroke_count")); cv.put("data", data); cv.put("updated_at", remoteUpdated)
            }
            "text_blocks" -> {
                cv.put("id", id); cv.put("page_id", r.getString("page_id")); cv.put("x_pt", r.getDouble("x_pt").toFloat()); cv.put("y_pt", r.getDouble("y_pt").toFloat())
                cv.put("w_pt", r.getDouble("w_pt").toFloat()); cv.put("direction", str(r, "direction") ?: "auto"); cv.put("content", decText(k, r, "content_enc") ?: "")
                if (r.has("font_size_pt") && !r.isNull("font_size_pt")) cv.put("font_size_pt", r.getDouble("font_size_pt").toFloat())
                if (r.has("rotation_degrees") && !r.isNull("rotation_degrees")) cv.put("rotation_degrees", r.getDouble("rotation_degrees").toFloat())
                if (r.has("color_argb")) {
                    if (r.isNull("color_argb")) cv.putNull("color_argb") else cv.put("color_argb", r.getInt("color_argb"))
                } else {
                    db.rawQuery("select color_argb from text_blocks where id = ?", arrayOf(id)).use { c ->
                        if (c.moveToFirst()) {
                            if (c.isNull(0)) cv.putNull("color_argb") else cv.put("color_argb", c.getInt(0))
                        }
                    }
                }
                cv.put("deleted_at", msOrNull(r, "deleted_at")); cv.put("updated_at", remoteUpdated)
            }
            "page_images" -> {
                cv.put("id", id); cv.put("page_id", r.getString("page_id")); cv.put("asset_id", r.getString("asset_id"))
                cv.put("x_pt", r.getDouble("x_pt")); cv.put("y_pt", r.getDouble("y_pt")); cv.put("w_pt", r.getDouble("w_pt")); cv.put("h_pt", r.getDouble("h_pt"))
                cv.put("deleted_at", msOrNull(r, "deleted_at")); cv.put("updated_at", remoteUpdated)
            }
            "assets" -> {
                val storageKey = str(r, "storage_key") ?: return false
                val expiredAudio = r.optString("kind") == "audio" && !r.isNull("audio_removed_at")
                val local = if (expiredAudio) localAssetPath(id)?.let(::File) ?: File(assetsDir, "$id.m4a")
                    else preparedAsset ?: prepareAssetFile(r, k, token) ?: return false
                if (expiredAudio) cv.put("audio_removed_at", ms(r.getString("audio_removed_at"))) else cv.putNull("audio_removed_at")
                cv.put("id", id); cv.put("kind", r.getString("kind")); cv.put("local_path", local.absolutePath); cv.put("storage_key", storageKey)
                if (r.optString("kind") == "pdf") pulledPdfAssets += id
                cv.put("byte_size", r.optLong("byte_size")); cv.put("sha256", r.optString("sha256")); if (r.isNull("page_count")) cv.putNull("page_count") else cv.put("page_count", r.getInt("page_count"))
                cv.put("name", decText(k, r, "name_enc")); cv.put("created_at", ms(r.getString("created_at")))
            }
            "recognition" -> {
                cv.put("id", id); cv.put("page_id", r.getString("page_id")); cv.put("source", r.getString("source")); cv.put("language", str(r, "language"))
                cv.put("text", decText(k, r, "text_enc") ?: ""); cv.put("updated_at", remoteUpdated)
                db.delete("recognition", "page_id = ? and source = ? and id <> ?", arrayOf(r.getString("page_id"), r.getString("source"), id))
            }
            "split_pairs" -> {
                if (r.optBoolean("deleted", false)) {
                    // Retain the deletion timestamp: an older pair on another
                    // device must not silently restore a dismissed split view.
                    db.update("split_pairs", ContentValues().apply {
                        put("deleted", 1); put("updated_at", remoteUpdated)
                    }, "id = ?", arrayOf(id))
                    clearOutbox(table, id)
                    return true
                }
                cv.put("deleted", 0)
                val left = str(r, "left_notebook_id") ?: return false
                val right = str(r, "right_notebook_id") ?: return false
                if (!parentExists("notebooks", left) || !parentExists("notebooks", right)) throw java.io.IOException("Sync child $table/$id awaits its parent; retry without acknowledging its server version")
                cv.put("id", id); cv.put("left_notebook_id", left); cv.put("right_notebook_id", right)
                cv.put("divider_ratio", r.optDouble("divider_ratio", 0.5)); cv.put("swapped", if (r.optBoolean("swapped")) 1 else 0)
                cv.put("updated_at", remoteUpdated)
            }
            "recordings" -> {
                if (r.optBoolean("deleted", false)) {
                    db.delete("recordings", "id = ?", arrayOf(id))
                    clearOutbox(table, id)
                    return true
                }
                val notebookId = str(r, "notebook_id") ?: return false
                if (!parentExists("notebooks", notebookId)) throw java.io.IOException("Sync child $table/$id awaits its parent; retry without acknowledging its server version")
                cv.put("id", id); cv.put("notebook_id", notebookId)
                cv.put("title", decText(k, r, "title_enc") ?: "Lecture recording")
                cv.put("started_at", r.optString("started_at").takeIf(String::isNotBlank)?.let(::ms) ?: remoteUpdated)
                cv.put("duration_ms", r.optLong("duration_ms", 0)); cv.put("active", if (r.optBoolean("active", false)) 1 else 0)
                val oldSegments = db.query("recordings", arrayOf("segments"), "id = ?", arrayOf(id), null, null, null).use { c ->
                    if (c.moveToFirst()) c.getString(0) else "[]"
                }
                val assetIds = decText(k, r, "asset_ids_enc")
                // Never drop a missing segment: it would shift playback timestamps and index-derived asset IDs.
                // Throw before replacing the row so pull retains its cursor and retries after assets are available.
                val segments = assetIds?.let { encoded ->
                    val ids = JSONArray(encoded)
                    List(ids.length()) { index ->
                        localAssetPath(ids.getString(index))
                            ?: throw java.io.IOException("Audio segment ${index + 1} is not available yet; retry sync")
                    }
                }
                cv.put("segments", JSONArray(segments ?: runCatching { JSONArray(oldSegments).let { a -> List(a.length()) { i -> a.getString(i) } } }.getOrDefault(emptyList())).toString())
                cv.put("deleted", 0); cv.put("updated_at", remoteUpdated)
            }
            "ink_timestamps" -> {
                val recordingId = str(r, "recording_id") ?: return false
                val pageId = str(r, "page_id") ?: return false
                if (r.optBoolean("deleted", false)) {
                    db.delete("ink_timestamps", "recording_id = ? and page_id = ? and item_kind = ? and item_key = ?", arrayOf(recordingId, pageId, r.optString("item_kind"), r.optString("item_key")))
                    clearOutbox(table, childRowId(table, r)); return true
                }
                if (!parentExists("recordings", recordingId) || !parentExists("pages", pageId)) throw java.io.IOException("Sync child $table/$id awaits its parent; retry without acknowledging its server version")
                cv.put("recording_id", recordingId); cv.put("page_id", pageId); cv.put("item_kind", r.optString("item_kind")); cv.put("item_key", r.optString("item_key")); cv.put("t_ms", r.optLong("t_ms", 0).coerceAtLeast(0))
                db.delete("ink_timestamps", "recording_id = ? and page_id = ? and item_kind = ? and item_key = ?", arrayOf(recordingId, pageId, r.optString("item_kind"), r.optString("item_key")))
            }
            "audio_markers" -> {
                if (r.optBoolean("deleted", false)) { db.delete("audio_markers", "id = ?", arrayOf(id)); clearOutbox(table, id); return true }
                val recordingId = str(r, "recording_id") ?: return false
                if (!parentExists("recordings", recordingId)) throw java.io.IOException("Sync child $table/$id awaits its parent; retry without acknowledging its server version")
                cv.put("id", id); cv.put("recording_id", recordingId); cv.put("t_ms", r.optLong("t_ms", 0).coerceAtLeast(0)); cv.put("kind", r.optString("kind"))
            }
            "pdf_marks" -> {
                cv.put("id", id); cv.put("notebook_id", r.getString("notebook_id")); cv.put("page_id", r.getString("page_id"))
                cv.put("kind", r.getString("kind")); cv.put("color_argb", r.optInt("color_argb"))
                cv.put("quads", r.getString("quads")); if (r.isNull("char_start")) cv.putNull("char_start") else cv.put("char_start", r.getInt("char_start"))
                if (r.isNull("char_end")) cv.putNull("char_end") else cv.put("char_end", r.getInt("char_end"))
                cv.put("text", decText(k, r, "text_enc") ?: ""); if (r.isNull("note_enc")) cv.putNull("note") else cv.put("note", decText(k, r, "note_enc"))
                cv.put("created_at", ms(r.getString("created_at"))); cv.put("updated_at", remoteUpdated); cv.put("deleted", if (r.optBoolean("deleted")) 1 else 0)
            }
        }
        // Every synced table is keyed by a TEXT id, and SQLite accepts NULL in a TEXT primary key: a branch
        // that forgets the id silently stores unaddressable rows (this is how pulled PDF marks crashed the app).
        // ink_timestamps uses its natural composite primary key locally; its deterministic remote id
        // is only a cursor/outbox key and must never be written to SQLite.
        if (table != "ink_timestamps" && !cv.containsKey("id")) cv.put("id", id)
        // Update an existing identity in place. SQLite REPLACE deletes the conflicting row first,
        // which fires ON DELETE CASCADE for notebook/page/recording descendants. Insert only when
        // the identity is new; a constraint failure then aborts the surrounding row/cursor transaction.
		if (table != "ink_timestamps") upsertSyncedRow(table, id, cv)
		else db.insertOrThrow(table, null, cv)
		if (clearPendingOutbox) clearOutbox(table, localKey)
		return true
    }

    /** Identity-preserving UPSERT compatible with the Android SQLite versions we support. */
    private fun upsertSyncedRow(table: String, id: String, values: ContentValues) {
        if (db.update(table, values, "id = ?", arrayOf(id)) == 0) {
            db.insertOrThrow(table, null, values)
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun assetFileMatches(file: File, row: JSONObject): Boolean {
        if (!file.isFile || file.length() == 0L) return false
        val size = row.optLong("byte_size", 0L)
        if (size > 0L && file.length() != size) return false
        val expectedHash = row.optString("sha256").takeIf { it.isNotBlank() && it != "null" }
        return expectedHash == null || sha256(file).equals(expectedHash, ignoreCase = true)
    }

    /** Existing local copy of a remote asset, downloading and decrypting it (streamed, via temp files) if needed. */
    private fun prepareAssetFile(r: JSONObject, k: ByteArray, token: String): File? {
        val id = r.getString("id")
        val storageKey = str(r, "storage_key") ?: return null
        val kind = r.optString("kind")
        if (kind == "audio" && !r.isNull("audio_removed_at")) return null
        val isImage = kind == "image"
        // The origin device already has audio under audio/<recording-id>. Do not download a duplicate.
        localAssetPath(id)?.let(::File)?.takeIf { assetFileMatches(it, r) }?.let { return it }
        assetsDir.listFiles().orEmpty().firstOrNull {
            it.name.startsWith("$id.") && it.extension in ASSET_EXTENSIONS && assetFileMatches(it, r)
        }?.let { return it }
        val operation = UUID.randomUUID().toString()
        val encrypted = File(assetsDir, "$id.$operation.download")
        val plain = File(assetsDir, "$id.$operation.decrypted")
        try {
            assetDownload("/storage/v1/object/assets/$storageKey", token, encrypted).orThrow()
            Crypto.decryptFile(k, encrypted, plain)
            if (!assetFileMatches(plain, r)) throw java.io.IOException("Downloaded asset $id did not match its size/hash")
            val extension = when {
                isImage -> plain.inputStream().use { imageExtension(it.readNBytesCompat(12)) }
                kind == "audio" -> "audio"
                else -> "pdf"
            }
            // Existing paths can be held by an export snapshot. Never replace their bytes: the
            // new row adopts a new durable path and cleanup later collects unleased old revisions.
            java.io.FileOutputStream(plain, true).use { it.fd.sync() }
            val target = File(assetsDir, "$id.$operation.$extension")
            check(!target.exists()) { "Asset revision destination already exists" }
            if (!plain.renameTo(target)) throw java.io.IOException("Could not store asset $id")
            return target
        } finally {
            encrypted.delete()
            plain.delete()
        }
    }

    private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
        val out = ByteArray(n)
        var read = 0
        while (read < n) {
            val r = read(out, read, n - read)
            if (r < 0) break
            read += r
        }
        return out.copyOf(read)
    }

    // ---------------------------------------------------------------- push

    private fun push(table: String, token: String, uid: String, k: ByteArray, fence: SyncFence): Int {
        val ids = db.rawQuery("select row_id from outbox where table_name = ?", arrayOf(table)).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        if (ids.isEmpty()) return 0
        var pushed = 0
        for (rowId in ids) {
            requireFence(fence)
			if (hasPendingConflict(table, rowId, fence.auth.userId)) {
                Log.w(TAG, "skipping unresolved $table conflict $rowId; local and remote versions remain retained")
                continue
            }
            val queuedRows = rowsForOutbox(table, rowId)
            if (queuedRows.isEmpty()) {
                // Recognition is derived and removed locally with a page. Once the parent delete
                // is acknowledged, an empty derived queue has no payload left to publish. Never
                // apply this rule to identity-bearing stroke deletes or an unresolved parent.
                if (table == "recognition") {
                    db.beginTransaction()
                    try {
                        val parentDeleted = db.rawQuery("select 1 from pages where id=? and deleted_at is not null", arrayOf(rowId)).use { it.moveToFirst() }
                        if (parentDeleted && !hasPendingOutbox("pages", rowId) &&
                            !hasPendingConflict("pages", rowId, fence.auth.userId) &&
                            rowsForOutbox(table, rowId).isEmpty()) clearOutbox(table, rowId)
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                }
                continue
            }
            val snapshot = rowFingerprint(queuedRows, ignoreStorageKey = table == "assets")
            var allRowsApplied = true
            var includesStrokeTombstone = false
            for (localRow in queuedRows) {
                if (table == "stroke_batches" && localRow["deleted_at"] != null) includesStrokeTombstone = true
                val payload = encodeRow(table, localRow, uid, k, token)
				val expected = serverVersion(table, payload.optString("id").takeIf { it.isNotBlank() } ?: rowId, fence.auth.userId)
                val result = try {
                    SyncConvergence.parse(
                        transport.json("POST", SyncConvergence.RPC, token, SyncConvergence.body(table, payload, expected), emptyMap()).orThrow().text,
                    )
                } catch (e: HttpException) {
                    if (SyncConvergence.looksLikeMissingSchema(e)) throw SyncCompatibilityException(
                        "Sync is paused: the server needs migration 0012_sync_convergence before changes can be sent safely.", e,
                    )
                    throw e
                }
                requireFence(fence)
                if (result.applied) {
					result.serverVersion?.let { setServerVersion(table, payload.optString("id").takeIf { it.isNotBlank() } ?: rowId, it, fence.auth.userId) }
                    requireTextLayoutPreserved(table, payload, result)
                    if (table == "recordings") {
                        val idsJson = JSONArray(Crypto.decryptText(k, unhex(payload.getString("asset_ids_enc"))))
                        val assetIds = List(idsJson.length()) { idsJson.getString(it) }
                        if (assetIds.isNotEmpty()) {
                            val registered = com.hashim.notepad.audio.AudioHousekeepingSync.registerManifest(
                                uid, token, payload.getString("id"), assetIds, payload.optBoolean("deleted"),
                                payload.optBoolean("active"), ms(payload.getString("updated_at")),
                            )
                            if (!registered.registered) throw IllegalStateException(registered.reason ?: "Audio manifest registration stayed pending")
                        }
                    }
                    pushed++
                } else if (result.conflict) {
                    allRowsApplied = false
                    rejectedRows++
					recordConflict(table, rowId, payload, result.row, result.serverVersion, fence.auth.userId, digest(k))
                    Log.w(TAG, "retained stale $table row $rowId; cloud version remains intact and conflict is pending")
                } else {
                    throw IllegalStateException("sync_apply_row returned neither applied nor conflict for $table/$rowId")
                }
            }
			// A local mutation committed while the RPC was in flight remains queued. A conflict
			// also remains queued so no version is silently discarded.
			if (allRowsApplied) {
				beforeFinalPushCleanup?.invoke()
				beforeFinalPushCleanup = null
				db.beginTransaction()
				try {
					// The mutation hook runs before this write transaction; once it starts, the
					// fingerprint/conflict check and both cleanup statements are atomic.
					val safeToCleanup = !hasPendingConflict(table, rowId, fence.auth.userId) &&
						rowFingerprint(rowsForOutbox(table, rowId), ignoreStorageKey = table == "assets") == snapshot
					if (safeToCleanup) {
						if (table == "stroke_batches" && includesStrokeTombstone) {
							// Active content is already gone; delete identity-bearing tombstones only
							// after every corresponding versioned CAS has been acknowledged.
							db.delete("stroke_delete_tombstones", "page_id = ? and quarantined = 0", arrayOf(rowId))
						}
						clearOutbox(table, rowId)
					}
					db.setTransactionSuccessful()
				} finally { db.endTransaction() }
			}
        }
        return pushed
    }

    private fun requireTextLayoutPreserved(table: String, payload: JSONObject, result: SyncApplyResult) {
        if (table != "text_blocks") return
        for (column in listOf("font_size_pt", "rotation_degrees")) {
            if (!payload.has(column)) continue
            val expected = payload.optDouble(column)
            val actual = result.row?.optDouble(column) ?: Double.NaN
            if (!actual.isFinite() || kotlin.math.abs(actual - expected) > 0.0001) {
                throw SyncCompatibilityException(
                    "Sync is paused: the server did not preserve text formatting; apply migration 0013_text_block_layout. Local changes remain queued.",
                )
            }
        }
    }

    private fun rows(table: String, where: String, arg: String): List<Map<String, Any?>> =
        db.query(table, null, where, arrayOf(arg), null, null, null).use { c ->
            buildList { while (c.moveToNext()) add(c.toMap()) }
        }

    private fun rowsForOutbox(table: String, rowId: String): List<Map<String, Any?>> = when (table) {
        "stroke_batches" -> rows(table, "page_id = ?", rowId) + strokeDeleteTombstoneRows(rowId)
        "recognition" -> rows(table, "page_id = ?", rowId)
        "ink_timestamps" -> inkOutboxParts(rowId)?.let { (recordingId, pageId, itemKind, itemKey) ->
            db.query(
                table, null,
                "recording_id = ? and page_id = ? and item_kind = ? and item_key = ?",
                arrayOf(recordingId, pageId, itemKind, itemKey), null, null, null,
            ).use { c -> buildList { while (c.moveToNext()) add(c.toMap()) } }
        } ?: emptyList()
        else -> rows(table, "id = ?", rowId)
    }

    private fun strokeDeleteTombstoneRows(pageId: String): List<Map<String, Any?>> =
        db.query("stroke_delete_tombstones", null, "page_id = ? and quarantined = 0", arrayOf(pageId), null, null, "layer asc").use { c ->
            buildList { while (c.moveToNext()) add(c.toMap()) }
        }

    private fun outboxRowId(table: String, row: JSONObject): String = when (table) {
        "stroke_batches", "recognition" -> row.optString("page_id")
        "ink_timestamps" -> inkRowId(row.optString("recording_id"), row.optString("page_id"), row.optString("item_kind"), row.optString("item_key"))
        else -> row.optString("id")
    }

    private fun rowFingerprint(rows: List<Map<String, Any?>>, ignoreStorageKey: Boolean = false): String = rows
        .map { row -> row.filterKeys { !ignoreStorageKey || it != "storage_key" }.toSortedMap().entries.joinToString(";") { (key, value) -> "$key=${fingerprintValue(value)}" } }
        .sorted()
        .joinToString("|")

    private fun fingerprintValue(value: Any?): String = when (value) {
        null -> "null"
        is ByteArray -> "blob:${value.size}:${hex(MessageDigest.getInstance("SHA-256").digest(value))}"
        else -> value.toString().let { "${value.javaClass.name}:${it.length}:$it" }
    }

    @androidx.annotation.VisibleForTesting
    internal fun encodeRow(table: String, m: Map<String, Any?>, uid: String, k: ByteArray, token: String): JSONObject {
        val o = JSONObject()
        o.put("id", m["id"]); o.put("user_id", uid)
        fun ts(col: String) = (m[col] as? Long)?.let { iso(it) }
        when (table) {
            "notebooks" -> {
                o.put("title_enc", hex(Crypto.encryptText(k, m["title"] as String))); o.put("cover_color", m["cover_color"] ?: JSONObject.NULL)
                o.put("folder_id", m["folder_id"] ?: JSONObject.NULL)
                o.put("document_kind", m["document_kind"] ?: "notes")
                o.put("last_page_index", m["last_page_index"] ?: 0)
                o.put("last_opened_at", m["last_opened_at"] ?: JSONObject.NULL)
                o.put("file_asset_id", m["file_asset_id"] ?: JSONObject.NULL)
                o.put("file_mime_type", m["file_mime_type"] ?: JSONObject.NULL)
                o.put("original_filename", m["original_filename"] ?: JSONObject.NULL)
                o.put("language", m["language"]); o.put("sort_order", m["sort_order"]); o.put("deleted_at", ts("deleted_at") ?: JSONObject.NULL)
                o.put("created_at", ts("created_at")); o.put("updated_at", ts("updated_at"))
            }
            "folders" -> {
                o.put("name_enc", hex(Crypto.encryptText(k, m["name"] as String))); o.put("color", m["color"] ?: JSONObject.NULL)
                o.put("sort_order", m["sort_order"]); o.put("deleted_at", ts("deleted_at") ?: JSONObject.NULL)
                o.put("created_at", ts("created_at")); o.put("updated_at", ts("updated_at"))
            }
            "tags" -> {
                o.put("name_enc", hex(Crypto.encryptText(k, m["name"] as String))); o.put("color", m["color"] ?: JSONObject.NULL)
                o.put("deleted_at", ts("deleted_at") ?: JSONObject.NULL); o.put("created_at", ts("created_at")); o.put("updated_at", ts("updated_at"))
            }
            "notebook_tags" -> {
                o.put("notebook_id", m["notebook_id"]); o.put("tag_id", m["tag_id"])
                o.put("deleted_at", ts("deleted_at") ?: JSONObject.NULL); o.put("updated_at", ts("updated_at"))
            }
            "pages" -> {
                o.put("notebook_id", m["notebook_id"]); o.put("sort_key", m["sort_key"]); o.put("kind", m["kind"]); o.put("asset_id", m["asset_id"] ?: JSONObject.NULL)
                o.put("pdf_page_index", m["pdf_page_index"] ?: JSONObject.NULL); o.put("width_pt", m["width_pt"]); o.put("height_pt", m["height_pt"])
                o.put("bookmarked", (m["bookmarked"] as? Number)?.toInt()?.let { it != 0 } ?: false)
                o.put("rotation", m["rotation"] ?: 0)
                o.put("deleted_at", ts("deleted_at") ?: JSONObject.NULL); o.put("created_at", ts("created_at")); o.put("updated_at", ts("updated_at"))
            }
            "stroke_batches" -> {
                val data = m["data"] as ByteArray
                o.put("page_id", m["page_id"]); o.put("layer", m["layer"]); o.put("revision", m["revision"]); o.put("stroke_count", m["stroke_count"])
                o.put("data_enc", hex(Crypto.encrypt(k, data))); o.put("byte_size", data.size); o.put("updated_at", ts("updated_at"))
                o.put("deleted_at", ts("deleted_at") ?: JSONObject.NULL)
            }
            "text_blocks" -> {
                o.put("page_id", m["page_id"]); o.put("x_pt", m["x_pt"]); o.put("y_pt", m["y_pt"]); o.put("w_pt", m["w_pt"]); o.put("direction", m["direction"])
                o.put("font_size_pt", m["font_size_pt"] ?: 12f); o.put("rotation_degrees", m["rotation_degrees"] ?: 0f)
                o.put("color_argb", m["color_argb"] ?: JSONObject.NULL)
                o.put("content_enc", hex(Crypto.encryptText(k, m["content"] as String))); o.put("deleted_at", ts("deleted_at") ?: JSONObject.NULL); o.put("updated_at", ts("updated_at"))
            }
            "page_images" -> {
                o.put("page_id", m["page_id"]); o.put("asset_id", m["asset_id"]); o.put("x_pt", m["x_pt"]); o.put("y_pt", m["y_pt"])
                o.put("w_pt", m["w_pt"]); o.put("h_pt", m["h_pt"]); o.put("deleted_at", ts("deleted_at") ?: JSONObject.NULL)
                o.put("updated_at", ts("updated_at"))
            }
            "assets" -> {
                val file = File(m["local_path"] as String)
                val storageKey = (m["storage_key"] as? String) ?: if (m["kind"] == "audio")
                    "$uid/${m["id"]}/${(m["audio_generation"] as? Number)?.toLong()?.takeIf { it > 0 } ?: System.currentTimeMillis()}" else "$uid/${m["id"]}"
                if (m["storage_key"] == null) {
                    if (!file.isFile || file.length() == 0L) {
                        throw java.io.IOException("Local ${m["kind"]} file is missing; upload stays pending")
                    }
                    val expectedSize = (m["byte_size"] as? Number)?.toLong()
                    val expectedHash = m["sha256"] as? String
                    if ((expectedSize != null && expectedSize != file.length()) ||
                        (!expectedHash.isNullOrBlank() && !sha256(file).equals(expectedHash, ignoreCase = true))
                    ) throw java.io.IOException("Local ${m["kind"]} file changed; upload stays pending")
                    SupabaseHttp.upload(
                        "PUT", "/storage/v1/object/assets/$storageKey", token,
                        contentLength = Crypto.encryptedSize(file.length()),
                        contentType = "application/octet-stream",
                        headers = mapOf("x-upsert" to "true"),
                    ) { out -> file.inputStream().buffered().use { Crypto.encryptStream(k, it, out) } }.orThrow()
                    db.execSQL("update assets set storage_key = ? where id = ?", arrayOf(storageKey, m["id"]))
                }
                if (m["kind"] == "audio" && m["storage_key"] == null) o.put("audio_removed_at", JSONObject.NULL)
                o.put("kind", m["kind"]); o.put("storage_key", storageKey); o.put("byte_size", m["byte_size"]); o.put("sha256", m["sha256"])
                o.put("page_count", m["page_count"] ?: JSONObject.NULL); o.put("name_enc", (m["name"] as? String)?.let { hex(Crypto.encryptText(k, it)) } ?: JSONObject.NULL)
                o.put("created_at", ts("created_at")); o.put("updated_at", iso(System.currentTimeMillis()))
                if (m["kind"] == "audio") o.put("updated_at", iso(maxOf((m["created_at"] as? Number)?.toLong() ?: 0L, (m["audio_generation"] as? Number)?.toLong() ?: 0L)))
            }
            "recognition" -> {
                o.put("page_id", m["page_id"]); o.put("source", m["source"]); o.put("language", m["language"] ?: JSONObject.NULL)
                o.put("text_enc", hex(Crypto.encryptText(k, m["text"] as String))); o.put("updated_at", ts("updated_at"))
            }
            "split_pairs" -> {
                o.put("left_notebook_id", m["left_notebook_id"]); o.put("right_notebook_id", m["right_notebook_id"])
                o.put("divider_ratio", m["divider_ratio"]); o.put("swapped", (m["swapped"] as? Number)?.toInt() != 0)
                o.put("deleted", ((m["deleted"] as? Number)?.toInt() ?: 0) != 0); o.put("updated_at", ts("updated_at"))
            }
            "recordings" -> {
                o.put("notebook_id", m["notebook_id"]); o.put("title_enc", hex(Crypto.encryptText(k, m["title"] as? String ?: "Lecture recording")))
                o.put("started_at", iso((m["started_at"] as? Number)?.toLong() ?: System.currentTimeMillis()))
                o.put("duration_ms", m["duration_ms"] ?: 0); o.put("active", (m["active"] as? Number)?.toInt() != 0); o.put("deleted", (m["deleted"] as? Number)?.toInt() != 0)
                val ids = recordingAssetIds(m["id"].toString(), m["segments"] as? String)
                ids.forEachIndexed { index, assetId ->
                    val uploaded = db.rawQuery("select storage_key from assets where id = ?", arrayOf(assetId)).use { c ->
                        c.moveToFirst() && !c.isNull(0) && c.getString(0).isNotBlank()
                    }
                    if (!uploaded) throw java.io.IOException("Audio segment ${index + 1} has not uploaded; recording stays pending")
                }
                o.put("asset_ids_enc", hex(Crypto.encryptText(k, JSONArray(ids).toString())))
                o.put("created_at", iso((m["started_at"] as? Number)?.toLong() ?: System.currentTimeMillis())); o.put("updated_at", ts("updated_at"))
            }
            "ink_timestamps" -> {
                o.put("id", listOf("ink", m["recording_id"], m["page_id"], m["item_kind"], m["item_key"]).joinToString(":"))
                o.put("recording_id", m["recording_id"]); o.put("page_id", m["page_id"]); o.put("item_kind", m["item_kind"]); o.put("item_key", m["item_key"])
                o.put("t_ms", m["t_ms"] ?: 0); o.put("deleted", false); o.put("updated_at", iso(System.currentTimeMillis()))
            }
            "audio_markers" -> {
                o.put("recording_id", m["recording_id"]); o.put("t_ms", m["t_ms"] ?: 0); o.put("kind", m["kind"]); o.put("deleted", false); o.put("updated_at", iso(System.currentTimeMillis()))
            }
            "pdf_marks" -> {
                o.put("notebook_id", m["notebook_id"]); o.put("page_id", m["page_id"]); o.put("kind", m["kind"])
                o.put("color_argb", m["color_argb"]); o.put("quads", m["quads"]); o.put("char_start", m["char_start"] ?: JSONObject.NULL)
                o.put("char_end", m["char_end"] ?: JSONObject.NULL); o.put("text_enc", hex(Crypto.encryptText(k, m["text"] as String)))
                o.put("note_enc", (m["note"] as? String)?.let { hex(Crypto.encryptText(k, it)) } ?: JSONObject.NULL)
                o.put("created_at", ts("created_at")); o.put("updated_at", ts("updated_at")); o.put("deleted", (m["deleted"] as? Number)?.toInt() != 0)
            }
        }
        return o
    }

    // ---------------------------------------------------------------- helpers

    private fun remoteRowId(table: String, r: JSONObject): String = r.optString("id").takeIf { it.isNotBlank() } ?: childRowId(table, r)

    private fun childRowId(table: String, r: JSONObject): String = when (table) {
        "ink_timestamps" -> inkRowId(r.optString("recording_id"), r.optString("page_id"), r.optString("item_kind"), r.optString("item_key"))
        else -> r.optString("id")
    }

    private fun inkRowId(recordingId: String, pageId: String, itemKind: String, itemKey: String): String =
        listOf("ink", recordingId, pageId, itemKind, itemKey).joinToString(":")

    private fun inkOutboxParts(rowId: String): List<String>? {
        val parts = rowId.split(":")
        return when {
            parts.size == 5 && parts[0] == "ink" -> parts.drop(1)
            parts.size == 4 -> parts
            else -> null
        }
    }

    private fun parentExists(table: String, id: String): Boolean = db.rawQuery("select 1 from $table where id = ?", arrayOf(id)).use { it.moveToFirst() }

    private fun localAssetPath(id: String): String? = db.query("assets", arrayOf("local_path"), "id = ?", arrayOf(id), null, null, null).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    private fun recordingAssetIds(recordingId: String, segmentsJson: String?): List<String> = runCatching {
        val a = JSONArray(segmentsJson ?: "[]")
        List(a.length()) { i -> UUID.nameUUIDFromBytes("notepad-audio:$recordingId:$i".toByteArray()).toString() }
    }.getOrDefault(emptyList())

	/** Additive owner-scoped tables. The old ownerless tables, when present, remain quarantined. */
	private fun ensureConvergenceTables(capturedUserId: String) {
		require(capturedUserId.isNotBlank()) { "A captured account is required for convergence state" }
		db.execSQL("create table if not exists ${SyncConvergence.LOCAL_VERSIONS} (user_id text not null, table_name text not null, row_id text not null, server_version integer not null, primary key(user_id, table_name, row_id))")
		db.execSQL("create table if not exists ${SyncConvergence.LOCAL_CONFLICTS} (user_id text not null, table_name text not null, row_id text not null, local_payload text, remote_payload text not null, remote_version integer, created_at integer not null, state text not null default 'pending', local_fingerprint text not null default '', key_digest text, original_device text not null default 'this device', candidate_id text, primary key(user_id, table_name, row_id))")
		db.execSQL("create table if not exists ${SyncConvergence.CONFLICT_ARCHIVE} (archive_id integer primary key autoincrement, user_id text not null, table_name text not null, row_id text not null, candidate_kind text not null, payload text not null, remote_version integer, archived_at integer not null, candidate_id text, state text not null default 'pending')")
		ensureColumn(SyncConvergence.LOCAL_CONFLICTS, "candidate_id", "text")
		ensureColumn(SyncConvergence.CONFLICT_ARCHIVE, "candidate_id", "text")
		ensureColumn(SyncConvergence.CONFLICT_ARCHIVE, "state", "text not null default 'pending'")
		db.execSQL("create index if not exists sync_conflicts_v2_pending_idx on ${SyncConvergence.LOCAL_CONFLICTS}(user_id, state, created_at)")
		db.execSQL("create index if not exists sync_conflict_candidates_v2_row_idx on ${SyncConvergence.CONFLICT_ARCHIVE}(user_id, table_name, row_id, archived_at)")
		// Never infer ownership from whichever account happens to sign in first. Old tables
		// are left intact for explicit recovery; no rows are copied to the current account.
		// Remove only views produced by unreleased development builds, never legacy tables.
		for (legacy in listOf("sync_versions", "sync_conflicts")) {
			val isView = db.rawQuery("select 1 from sqlite_master where type = 'view' and name = ?", arrayOf(legacy)).use { it.moveToFirst() }
			if (isView) db.execSQL("drop view $legacy")
		}
		}

		private fun ensureColumn(table: String, column: String, definition: String) {
			val present = db.rawQuery("pragma table_info($table)", null).use { c ->
				while (c.moveToNext()) if (c.getString(1) == column) return@use true
				false
			}
			if (!present) db.execSQL("alter table $table add column $column $definition")
		}

    private fun verifyConvergenceServer(token: String, fence: SyncFence) {
        val response = try {
            transport.json("POST", "/rest/v1/rpc/sync_capabilities", token, "{}", emptyMap()).orThrow()
        } catch (e: HttpException) {
            if (SyncConvergence.looksLikeMissingSchema(e)) throw SyncCompatibilityException(
                "Sync is paused: the server needs migration 0012_sync_convergence before changes can be sent safely.", e,
            )
            throw e
        }
        requireFence(fence)
        val rows = JSONArray(response.text)
        val version = rows.optJSONObject(0)?.optString("schema_version")
        if (version != SyncConvergence.SCHEMA_VERSION) {
            throw SyncCompatibilityException("Sync is paused: server convergence capability is missing or incompatible; apply migration 0012_sync_convergence.")
        }
    }

	private fun serverVersion(table: String, rowId: String, userId: String): Long? {
		if (rowId.isBlank()) return null
		return db.rawQuery(
			"select server_version from ${SyncConvergence.LOCAL_VERSIONS} where user_id = ? and table_name = ? and row_id = ?",
			arrayOf(userId, table, rowId),
		).use { if (it.moveToFirst()) it.getLong(0) else null }
	}

	private fun setServerVersion(table: String, rowId: String, version: Long, userId: String) {
		if (rowId.isBlank() || version <= 0L) return
		db.execSQL(
			"insert or replace into ${SyncConvergence.LOCAL_VERSIONS}(user_id, table_name, row_id, server_version) values (?, ?, ?, ?)",
			arrayOf<Any>(userId, table, rowId, version),
		)
	}

    private fun hasPendingOutbox(table: String, rowId: String): Boolean =
        db.rawQuery("select 1 from outbox where table_name = ? and row_id = ?", arrayOf(table, rowId)).use { it.moveToFirst() }

	private fun hasPendingConflict(table: String, rowId: String, userId: String): Boolean =
		db.rawQuery("select 1 from ${SyncConvergence.LOCAL_CONFLICTS} where user_id = ? and table_name = ? and row_id = ? and state = 'pending'", arrayOf(userId, table, rowId)).use { it.moveToFirst() }

	private fun recordConflict(table: String, rowId: String, local: JSONObject?, remote: JSONObject?, serverVersion: Long?, capturedUserId: String?, keyDigest: ByteArray? = null) {
			if (remote == null || rowId.isBlank() || capturedUserId.isNullOrBlank()) return
			val candidateId = remoteRowId(table, remote).ifBlank { rowId }
			val localFingerprint = rowFingerprint(rowsForOutbox(table, rowId), ignoreStorageKey = table == "assets")
			db.rawQuery("select local_payload, remote_payload, remote_version, candidate_id from ${SyncConvergence.LOCAL_CONFLICTS} where user_id = ? and table_name = ? and row_id = ?", arrayOf(capturedUserId, table, rowId)).use { c ->
				if (c.moveToFirst()) {
					val oldCandidateId = if (c.isNull(3)) JSONObject(c.getString(1)).optString("id").ifBlank { rowId } else c.getString(3)
					if (!c.isNull(0)) archiveConflictCandidate(capturedUserId, table, rowId, "local", c.getString(0), null, oldCandidateId, "pending")
					archiveConflictCandidate(capturedUserId, table, rowId, "remote", c.getString(1), if (c.isNull(2)) null else c.getLong(2), oldCandidateId, if (oldCandidateId == candidateId) "superseded" else "pending")
				}
			}
			local?.let { archiveConflictCandidate(capturedUserId, table, rowId, "local", it.toString(), null, candidateId, "pending") }
			archiveConflictCandidate(capturedUserId, table, rowId, "remote", remote.toString(), serverVersion, candidateId, "pending")
			db.execSQL(
				"insert or replace into ${SyncConvergence.LOCAL_CONFLICTS}(user_id, table_name, row_id, local_payload, remote_payload, remote_version, created_at, state, local_fingerprint, key_digest, candidate_id) values (?, ?, ?, coalesce((select local_payload from ${SyncConvergence.LOCAL_CONFLICTS} where user_id = ? and table_name = ? and row_id = ?), ?), ?, ?, ?, 'pending', ?, ?, ?)",
				arrayOf<Any?>(capturedUserId, table, rowId, capturedUserId, table, rowId, local?.toString(), remote.toString(), serverVersion, System.currentTimeMillis(), localFingerprint, keyDigest?.let(::hex), candidateId),
			)
		}

		private fun archiveConflictCandidate(userId: String, table: String, rowId: String, kind: String, payload: String, version: Long?, candidateId: String, state: String) {
			db.execSQL("insert into ${SyncConvergence.CONFLICT_ARCHIVE}(user_id, table_name, row_id, candidate_kind, payload, remote_version, archived_at, candidate_id, state) values (?, ?, ?, ?, ?, ?, ?, ?, ?)", arrayOf<Any?>(userId, table, rowId, kind, payload, version, System.currentTimeMillis(), candidateId, state))
		}

		private fun resolveConflictCandidate(userId: String, table: String, rowId: String, candidateId: String, k: ByteArray) {
			db.execSQL("update ${SyncConvergence.CONFLICT_ARCHIVE} set state = 'resolved' where user_id = ? and table_name = ? and row_id = ? and candidate_kind = 'remote' and candidate_id = ?", arrayOf(userId, table, rowId, candidateId))
			val next = db.rawQuery("select payload, remote_version, candidate_id from ${SyncConvergence.CONFLICT_ARCHIVE} where user_id = ? and table_name = ? and row_id = ? and candidate_kind = 'remote' and state = 'pending' and candidate_id <> ? order by archived_at desc limit 1", arrayOf(userId, table, rowId, candidateId)).use { c ->
				if (c.moveToFirst()) Triple(c.getString(0), if (c.isNull(1)) null else c.getLong(1), c.getString(2)) else null
			}
			if (next == null) {
				db.execSQL("update ${SyncConvergence.LOCAL_CONFLICTS} set state = 'resolved' where user_id = ? and table_name = ? and row_id = ? and state = 'pending'", arrayOf(userId, table, rowId))
			} else {
				db.execSQL("update ${SyncConvergence.LOCAL_CONFLICTS} set remote_payload = ?, remote_version = ?, candidate_id = ?, local_fingerprint = ?, key_digest = ?, state = 'pending', created_at = ? where user_id = ? and table_name = ? and row_id = ?", arrayOf<Any?>(next.first, next.second, next.third, rowFingerprint(rowsForOutbox(table, rowId), ignoreStorageKey = table == "assets"), hex(digest(k)), System.currentTimeMillis(), userId, table, rowId))
			}
		}

    private fun ensureOutboxForLocalOnlyTables(uid: String, fence: SyncFence) {
        // Deliberate compatibility backfill for rows created before change-based queueing.
        // Normal repository mutations already mark only the changed row.
        val marker = "outbox.compatibility.v1:$uid"
        if (meta(marker) == "done") return
        requireFence(fence)
        db.beginTransaction()
        try {
            if (meta(marker) == "done") {
                db.setTransactionSuccessful()
                return
            }
            db.execSQL("insert or ignore into outbox(table_name, row_id) select 'recordings', id from recordings")
            db.execSQL("insert or ignore into outbox(table_name, row_id) select 'audio_markers', id from audio_markers")
            db.execSQL("insert or ignore into outbox(table_name, row_id) select 'split_pairs', id from split_pairs")
            // Older clients queued the four-part local key; normalize it once to the remote key.
            db.query("ink_timestamps", arrayOf("recording_id", "page_id", "item_kind", "item_key"), null, null, null, null, null).use { c ->
                while (c.moveToNext()) {
                    val legacy = listOf(c.getString(0), c.getString(1), c.getString(2), c.getString(3)).joinToString(":")
                    val canonical = inkRowId(c.getString(0), c.getString(1), c.getString(2), c.getString(3))
                    db.execSQL("insert or ignore into outbox(table_name, row_id) values ('ink_timestamps', ?)", arrayOf(canonical))
                    db.delete("outbox", "table_name = ? and row_id = ?", arrayOf("ink_timestamps", legacy))
                }
            }
            setMeta(marker, "done")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun digest(value: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(value)

    private fun requireFence(fence: SyncFence) {
        auth.requireCurrent(fence.auth)
        val currentKey = key() ?: throw AccountTransitionException("Encryption key changed while sync was running")
        if (!MessageDigest.isEqual(fence.keyDigest, digest(currentKey))) throw AccountTransitionException()
    }

    @androidx.annotation.VisibleForTesting
    internal fun ensureAudioAssets() {
        db.query("recordings", arrayOf("id", "segments"), null, null, null, null, null).use { c ->
            while (c.moveToNext()) {
                val recordingId = c.getString(0)
                val segments = runCatching { JSONArray(c.getString(1)) }.getOrNull() ?: continue
                for (i in 0 until segments.length()) {
                    val path = segments.optString(i).takeIf { it.isNotBlank() } ?: continue
                    val file = com.hashim.notepad.audio.AudioSegmentFiles.resolve(context.filesDir, recordingId, path)
                        ?.takeIf { it.isFile && it.length() > 0 } ?: continue
                    val assetId = UUID.nameUUIDFromBytes("notepad-audio:$recordingId:$i".toByteArray()).toString()
                    val exists = db.rawQuery("select 1 from assets where id = ?", arrayOf(assetId)).use { it.moveToFirst() }
                    if (!exists) db.insertWithOnConflict("assets", null, ContentValues().apply {
                        put("id", assetId); put("kind", "audio"); put("local_path", file.absolutePath); putNull("storage_key"); put("byte_size", file.length()); put("sha256", sha256(file)); putNull("page_count"); putNull("name"); put("created_at", file.lastModified())
                    }, SQLiteDatabase.CONFLICT_IGNORE)
                    val needsUpload = db.rawQuery("select storage_key from assets where id = ?", arrayOf(assetId)).use { a ->
                        a.moveToFirst() && a.isNull(0)
                    }
                    // Existing pending rows stay queued. Successfully uploaded immutable segments are not re-queued.
                    if (needsUpload) db.execSQL("insert or ignore into outbox(table_name, row_id) values ('assets', ?)", arrayOf(assetId))
                }
            }
        }
    }

    private fun sha256(file: File): String = file.inputStream().use { input ->
        val digest = MessageDigest.getInstance("SHA-256"); val buffer = ByteArray(8192)
        while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun clearOutbox(table: String, rowId: String) { db.delete("outbox", "table_name = ? and row_id = ?", arrayOf(table, rowId)) }
    fun meta(key: String): String? = db.rawQuery("select value from sync_meta where key = ?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }
    fun setMeta(key: String, value: String) { db.execSQL("insert or replace into sync_meta(key, value) values (?, ?)", arrayOf(key, value)) }
    /** Forgets pull watermarks so the next sync re-reads everything (used after signing into a different account). */
	fun resetWatermarks(capturedUserId: String? = null) {
		db.delete("sync_meta", "key like 'pull.%'", null)
		if (capturedUserId == null) {
			runCatching { db.delete(SyncConvergence.LOCAL_VERSIONS, null, null) }
			runCatching { db.delete(SyncConvergence.LOCAL_CONFLICTS, null, null) }
		} else {
			runCatching { db.delete(SyncConvergence.LOCAL_VERSIONS, "user_id = ?", arrayOf(capturedUserId)) }
			runCatching { db.delete(SyncConvergence.LOCAL_CONFLICTS, "user_id = ?", arrayOf(capturedUserId)) }
		}
	}

    private fun Cursor.toMap(): Map<String, Any?> = buildMap {
        for (i in 0 until columnCount) put(getColumnName(i), when (getType(i)) {
            Cursor.FIELD_TYPE_NULL -> null
            Cursor.FIELD_TYPE_INTEGER -> getLong(i)
            Cursor.FIELD_TYPE_FLOAT -> getDouble(i)
            Cursor.FIELD_TYPE_BLOB -> getBlob(i)
            else -> getString(i)
        })
    }

    private fun str(r: JSONObject, key: String): String? = if (r.isNull(key)) null else r.getString(key)
    private fun bytes(r: JSONObject, key: String): ByteArray? = str(r, key)?.let { unhex(it) }
    /** A present ciphertext is required to authenticate/decrypt; only a missing/JSON-null value is nullable. */
    private fun decText(k: ByteArray, r: JSONObject, key: String): String? = bytes(r, key)?.let { Crypto.decryptText(k, it) }
    private fun msOrNull(r: JSONObject, key: String): Long? = str(r, key)?.let { ms(it) }

    private fun queryComponent(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    private fun imageExtension(bytes: ByteArray): String = when {
        bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4e.toByte() && bytes[3] == 0x47.toByte() -> "png"
        bytes.size >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() -> "jpg"
        bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
        else -> "img"
    }

    companion object {
        private const val TAG = "SyncEngine"
        private const val PAGE = 500
        private val ASSET_EXTENSIONS = listOf("pdf", "jpg", "png", "webp", "img", "audio")
        /** Parent tables first so foreign keys resolve on pull. */
        val TABLES = listOf(
            "assets", "folders", "tags", "notebooks", "pages", "split_pairs", "recordings", "notebook_tags",
            "ink_timestamps", "audio_markers", "stroke_batches", "text_blocks", "page_images", "recognition", "pdf_marks",
        )

        fun iso(ms: Long): String = Instant.ofEpochMilli(ms).toString()
        fun ms(iso: String): Long = try { Instant.parse(iso).toEpochMilli() } catch (e: DateTimeParseException) {
            // PostgREST emits "+00:00" offsets and microseconds; Instant.parse handles offsets, so only trim sub-millis noise.
            java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli()
        }
        private const val HEX = "0123456789abcdef"
        fun hex(b: ByteArray): String { val sb = StringBuilder("\\x"); for (x in b) { val v = x.toInt() and 0xff; sb.append(HEX[v ushr 4]).append(HEX[v and 0xf]) }; return sb.toString() }
        fun unhex(s: String): ByteArray {
            val h = if (s.startsWith("\\x")) s.substring(2) else s
            require(h.length % 2 == 0) { "invalid ciphertext encoding" }
            return ByteArray(h.length / 2) { i ->
                val hi = Character.digit(h[2 * i], 16)
                val lo = Character.digit(h[2 * i + 1], 16)
                require(hi >= 0 && lo >= 0) { "invalid ciphertext encoding" }
                ((hi shl 4) + lo).toByte()
            }
        }
    }
}
