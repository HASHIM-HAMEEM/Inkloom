package com.hashim.notepad.export

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.hashim.notepad.audio.AudioSegmentFiles
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.pdf.ImportOwnership
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Lossless notebook bundle codec. Version 1 is the historical notebook.json shape; version 2
 * stores the complete relational closure of a notebook (including a split partner), every ink
 * layer and the bytes behind every referenced asset/audio segment.
 *
 * Import is deliberately two phase: the zip is bounded and validated into a private staging
 * directory, references/checksums are checked, files are installed without overwriting different
 * bytes, and only then is the database transaction started.
 */
class BundleCodec(private val context: Context, private val repo: NotePadRepository) {
    suspend fun export(notebookId: String, out: OutputStream) = withContext(Dispatchers.IO) {
        val snapshot = buildExportSnapshot(repo.helper.readableDatabase, notebookId)
        val tables = snapshot.tables
        val assetRows = snapshot.assetRows
        val assetFiles = JSONArray()
        val archiveBytes = longArrayOf(0)
        val strokeRefs = blobRefs(snapshot.strokeRows)
        val journalRefs = blobRefs(snapshot.journalRows)
        ZipOutputStream(out.buffered()).use { zip ->
            val manifest = JSONObject().put("format", BUNDLE_FORMAT).put("version", 2).put("exportedAt", System.currentTimeMillis())
                .put("notebook_id", notebookId).put("notebook_ids", JSONArray(snapshot.notebookIds))
                .put("expired_audio_ids", JSONArray(snapshot.expiredAudioIds.toList()))
            val assetFilesById = mutableMapOf<String, String>()
            assetRows.forEachIndexed { index, row ->
                val id = row.getString("id")
                val source = snapshot.assetSources[id]
                require(source != null && source.isFile) { "Missing asset bytes: $id" }
                val actual = sha256(source)
                val declared = row.optString("sha256").takeIf { it.isNotBlank() }
                require(declared == null || declared.equals(actual, ignoreCase = true)) { "Asset checksum mismatch: $id" }
                // Audio descriptors synthesized from the recording manifest have no DB digest;
                // bind that derived row to the bytes that are actually emitted.
                if (declared == null) row.put("sha256", actual).put("byte_size", source.length())
                val entry = "assets/$index.bin"
                assetFilesById[id] = entry
                assetFiles.put(JSONObject().put("id", id).put("entry", entry).put("sha256", actual).put("byte_size", source.length()).put("kind", row.optString("kind")))
                putFile(zip, entry, source, archiveBytes)
            }
            snapshot.strokeRows.forEachIndexed { index, row -> putBytes(zip, "strokes/$index.bin", row.bytes, archiveBytes) }
            snapshot.journalRows.forEachIndexed { index, row -> putBytes(zip, "journals/$index.bin", row.bytes, archiveBytes) }
            manifest.put("assets", assetFiles).put("stroke_refs", strokeRefs).put("journal_refs", journalRefs)
            putBytes(zip, BUNDLE_MANIFEST_ENTRY, manifest.toString().toByteArray(), archiveBytes)
            val root = JSONObject().put("tables", tables).put("asset_files", assetFiles).put("stroke_refs", strokeRefs).put("journal_refs", journalRefs)
            // Keep the v1 keys as a compatibility courtesy for tools which only inspect notebook.json.
            root.put("notebook", tables.getJSONArray("notebooks").optJSONObject(0))
            listOf("pages", "text_blocks", "page_images", "recognition", "pdf_marks", "assets").forEach { key -> root.put(key, tables.getJSONArray(key)) }
            putBytes(zip, "notebook.json", root.toString().toByteArray(), archiveBytes)
        }
    }

    private data class BlobExport(val id: String, val bytes: ByteArray, val directory: String)

    private data class ExportSnapshot(
        val notebookIds: List<String>,
        val expiredAudioIds: Set<String>,
        val tables: JSONObject,
        val assetRows: List<JSONObject>,
        val assetSources: Map<String, File?>,
        val strokeRows: List<BlobExport>,
        val journalRows: List<BlobExport>,
    )

    /**
     * Reads the complete relational closure and blob bytes under one short SQLite snapshot. ZIP
     * output and potentially slow asset hashing happen only after the transaction has ended, so
     * archive I/O never holds a database write lock. Asset bytes are checked against the captured
     * row digest while writing; a concurrent replacement fails rather than producing a mixed bundle.
     */
    private fun buildExportSnapshot(db: SQLiteDatabase, notebookId: String): ExportSnapshot {
        db.beginTransactionNonExclusive()
        try {
            require(notebookExists(db, notebookId)) { "Unknown notebook: $notebookId" }
            val notebookIds = linkedSetOf(notebookId)
            var expanded: Boolean
            do {
                val before = notebookIds.size
                val args = (notebookIds + notebookIds).toTypedArray()
                db.rawQuery(
                    "select left_notebook_id, right_notebook_id from split_pairs where deleted = 0 and (left_notebook_id in (${placeholders(notebookIds.size)}) or right_notebook_id in (${placeholders(notebookIds.size)}))",
                    args,
                ).use { c -> while (c.moveToNext()) { notebookIds += c.getString(0); notebookIds += c.getString(1) } }
                expanded = notebookIds.size != before
            } while (expanded)
            val pageIds = ids(db, "pages", "notebook_id in (${placeholders(notebookIds.size)})", notebookIds.toTypedArray())
            val recordingIds = ids(db, "recordings", "notebook_id in (${placeholders(notebookIds.size)})", notebookIds.toTypedArray())
            val expiredAudioIds = recordingIds.filter { recordingId ->
                val row = db.rawQuery("select deleted, active, segments from recordings where id = ?", arrayOf(recordingId)).use { c ->
                    if (!c.moveToFirst() || c.getInt(0) == 0 || c.getInt(1) != 0) null else JSONArray(c.getString(2))
                } ?: return@filter false
                var missing = false
                var retainedBytes = false
                var onlyKnownExpiry = true
                for (index in 0 until row.length()) {
                    if (resolveAudio(recordingId, row.getString(index)) == null) {
                        missing = true
                        val id = audioAssetId(recordingId, index)
                        val expired = db.rawQuery("select audio_removed_at from assets where id = ?", arrayOf(id)).use { it.moveToFirst() && !it.isNull(0) }
                        if (!expired) onlyKnownExpiry = false
                    } else retainedBytes = true
                }
                missing && !retainedBytes && onlyKnownExpiry
            }.toSet()
            val assetById = linkedMapOf<String, JSONObject>()
            fun addAssets(rows: JSONArray) { for (i in 0 until rows.length()) { val row = rows.getJSONObject(i); assetById[row.getString("id")] = row } }
            addAssets(rows(db, "select distinct a.* from assets a join pages p on p.asset_id = a.id where p.id in (${placeholders(pageIds.size)})", pageIds.toTypedArray()))
            addAssets(rows(db, "select distinct a.* from assets a join page_images i on i.asset_id = a.id where i.page_id in (${placeholders(pageIds.size)})", pageIds.toTypedArray()))
            addAssets(rows(db, "select distinct a.* from assets a join notebooks n on n.file_asset_id = a.id where n.id in (${placeholders(notebookIds.size)})", notebookIds.toTypedArray()))
            recordingIds.forEach { recordingId ->
                if (recordingId in expiredAudioIds) return@forEach
                val segments = db.rawQuery("select segments from recordings where id = ?", arrayOf(recordingId)).use { if (it.moveToFirst()) JSONArray(it.getString(0)) else JSONArray() }
                for (index in 0 until segments.length()) {
                    val assetId = audioAssetId(recordingId, index)
                    if (!assetById.containsKey(assetId)) {
                        val stored = segments.getString(index)
                        val file = resolveAudio(recordingId, stored) ?: error("Missing audio segment $recordingId/$index")
                        assetById[assetId] = JSONObject().put("id", assetId).put("kind", "audio").put("local_path", file.absolutePath)
                            .put("byte_size", file.length()).put("sha256", "").put("created_at", file.lastModified())
                    }
                }
            }
            val assetRows = assetById.values.toList()
            val tables = JSONObject()
            tables.put("notebooks", rows(db, "select * from notebooks where id in (${placeholders(notebookIds.size)})", notebookIds.toTypedArray()))
            tables.put("folders", rows(db, "select * from folders where id in (select folder_id from notebooks where id in (${placeholders(notebookIds.size)}))", notebookIds.toTypedArray()))
            tables.put("tags", rows(db, "select distinct t.* from tags t join notebook_tags nt on nt.tag_id=t.id where nt.notebook_id in (${placeholders(notebookIds.size)})", notebookIds.toTypedArray()))
            tables.put("notebook_tags", rows(db, "select * from notebook_tags where notebook_id in (${placeholders(notebookIds.size)})", notebookIds.toTypedArray()))
            tables.put("pages", rows(db, "select * from pages where notebook_id in (${placeholders(notebookIds.size)})", notebookIds.toTypedArray()))
            tables.put("stroke_batches", rows(db, "select id,page_id,layer,revision,stroke_count,updated_at from stroke_batches where page_id in (${placeholders(pageIds.size)})", pageIds.toTypedArray()))
            val journalPresent = tableExists(db, "ink_history")
            if (journalPresent) tables.put("ink_history", rows(db, "select id,page_id,layer,revision,stroke_count,updated_at,captured_at,source,restored_at from ink_history where page_id in (${placeholders(pageIds.size)})", pageIds.toTypedArray()))
            tables.put("text_blocks", rows(db, "select * from text_blocks where page_id in (${placeholders(pageIds.size)})", pageIds.toTypedArray()))
            tables.put("page_images", rows(db, "select * from page_images where page_id in (${placeholders(pageIds.size)})", pageIds.toTypedArray()))
            tables.put("recognition", rows(db, "select * from recognition where page_id in (${placeholders(pageIds.size)})", pageIds.toTypedArray()))
            tables.put("ocr_words", rows(db, "select * from ocr_words where page_id in (${placeholders(pageIds.size)})", pageIds.toTypedArray()))
            tables.put("pdf_marks", rows(db, "select * from pdf_marks where notebook_id in (${placeholders(notebookIds.size)})", notebookIds.toTypedArray()))
            tables.put("split_pairs", rows(db, "select * from split_pairs where deleted = 0 and (left_notebook_id in (${placeholders(notebookIds.size)}) or right_notebook_id in (${placeholders(notebookIds.size)}))", (notebookIds + notebookIds).toTypedArray()))
            val recordingRows = rows(db, "select * from recordings where id in (${placeholders(recordingIds.size)})", recordingIds.toTypedArray())
            for (index in 0 until recordingRows.length()) {
                val row = recordingRows.getJSONObject(index)
                if (row.getString("id") in expiredAudioIds) row.put("segments", "[]")
            }
            tables.put("recordings", recordingRows)
            tables.put("ink_timestamps", rows(db, "select * from ink_timestamps where recording_id in (${placeholders(recordingIds.size)})", recordingIds.toTypedArray()))
            tables.put("audio_markers", rows(db, "select * from audio_markers where recording_id in (${placeholders(recordingIds.size)})", recordingIds.toTypedArray()))
            tables.put("assets", JSONArray().also { a -> assetRows.forEach(a::put) })
            val assetSources = assetRows.associate { row -> row.getString("id") to sourceFile(row, recordingIds, db) }
            val strokeRows = readBlobRows(db, "select id,data,length(data) from stroke_batches where page_id in (${placeholders(pageIds.size)})", pageIds.toTypedArray(), "strokes")
            val journalRows = if (journalPresent) readBlobRows(db, "select id,data,length(data) from ink_history where page_id in (${placeholders(pageIds.size)})", pageIds.toTypedArray(), "journals") else emptyList()
            db.setTransactionSuccessful()
            return ExportSnapshot(notebookIds.toList(), expiredAudioIds, tables, assetRows, assetSources, strokeRows, journalRows)
        } finally {
            db.endTransaction()
        }
    }

    /** Imports v1 and v2 bundles and returns the primary notebook id. */
    suspend fun import(input: InputStream): String = withContext(Dispatchers.IO) {
        val stage = File(context.cacheDir, "notepad-bundle-${UUID.randomUUID()}").apply { mkdirs() }
        val entries = linkedMapOf<String, File>()
        var manifest: JSONObject? = null
        var root: JSONObject? = null
        var total = 0L
        val ownership = mutableListOf<ImportOwnership.Lease>()
        try {
            ZipInputStream(input.buffered()).use { zip ->
                var entry = zip.nextEntry
                var count = 0
                while (entry != null) {
                    require(++count <= BundleLimits.MAX_ENTRIES) { "Bundle has too many entries" }
                    require(!entry.isDirectory && entry.name != "") { "Directories are not bundle content" }
                    require(entry.name == BUNDLE_MANIFEST_ENTRY || entry.name == "notebook.json" || entry.name.startsWith("assets/") || entry.name.startsWith("strokes/") || entry.name.startsWith("journals/")) { "Unexpected bundle entry: ${entry.name}" }
                    val portableEntry = entry.name.replace('\\', '/')
                    require(!portableEntry.startsWith("/") && portableEntry.split('/').none { it == ".." }) { "Traversal bundle entry: ${entry.name}" }
                    require(entries.put(entry.name, stageFile(stage, entry.name)) == null) { "Duplicate bundle entry: ${entry.name}" }
                    val file = entries.getValue(entry.name).apply { parentFile?.mkdirs() }
                    val copied = file.outputStream().use { copyBounded(zip, it, BundleLimits.MAX_ENTRY_BYTES, total) }
                    total += copied
                    require(total <= BundleLimits.MAX_TOTAL_BYTES) { "Bundle exceeds size limit" }
                    if (entry.name == BUNDLE_MANIFEST_ENTRY) manifest = JSONObject(readJsonFile(file))
                    if (entry.name == "notebook.json") root = JSONObject(readJsonFile(file))
                    entry = zip.nextEntry
                }
            }
            val m = manifest ?: throw IllegalArgumentException("Not a NotePad bundle: missing manifest")
            require(m.optString("format") == BUNDLE_FORMAT) { "Unsupported bundle format" }
            val version = m.optInt("version", 1)
            require(version in 1..2) { "Unsupported bundle version: $version" }
            val json = root ?: throw IllegalArgumentException("Not a NotePad bundle: missing notebook.json")
            val tables = if (version >= 2 && json.has("tables")) json.getJSONObject("tables") else legacyTables(json)
            if (version == 1) applyLegacyDefaults(tables)
            val primaryId = m.optString("notebook_id").takeIf { it.isNotBlank() } ?: tables.getJSONArray("notebooks").getJSONObject(0).getString("id")
            val assetFiles = if (version >= 2) json.optJSONArray("asset_files") ?: m.optJSONArray("assets") ?: JSONArray() else legacyAssetFiles(tables, entries)
            val strokeRefs = if (version >= 2) json.optJSONArray("stroke_refs") ?: m.optJSONArray("stroke_refs") ?: JSONArray() else JSONArray()
            val journalRefs = if (version >= 2) json.optJSONArray("journal_refs") ?: m.optJSONArray("journal_refs") ?: JSONArray() else JSONArray()
            val strokeData = mutableMapOf<String, ByteArray>()
            val journalData = mutableMapOf<String, ByteArray>()
            if (version >= 2) {
                readBlobRefs(strokeRefs, entries, strokeData)
                readBlobRefs(journalRefs, entries, journalData)
            }
            else entries.filterKeys { it.startsWith("strokes/") && it.endsWith(".npik") }.forEach { (name, file) ->
                val pageId = name.removePrefix("strokes/").removeSuffix(".npik")
                val row = JSONObject().put("id", UUID.randomUUID().toString()).put("page_id", pageId).put("layer", 0).put("revision", 1).put("stroke_count", 0).put("updated_at", System.currentTimeMillis())
                if (tables.getJSONArray("pages").let { pages -> (0 until pages.length()).any { pages.getJSONObject(it).getString("id") == pageId } }) {
                    tables.getJSONArray("stroke_batches").put(row)
                    strokeData[row.getString("id")] = file.readBytes()
                }
            }
            validateBundle(tables, assetFiles, strokeRefs, journalRefs, entries, primaryId)
            val db = repo.helper.writableDatabase
            checkNoUnrelatedOverwrite(db, tables)
            preflightInstallDestinations(tables, assetFiles)
            try {
                val createdFiles = mutableListOf<File>()
                val installed = installFiles(stage, tables, assetFiles, entries, createdFiles, ownership)
                try {
                    db.beginTransaction()
                    try {
                        importTables(db, tables, installed, strokeData, journalData)
                        if (version == 1) restoreLegacyLabels(db, m, primaryId)
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                } catch (failure: Throwable) {
                    // The database transaction is authoritative. Remove only files created by this
                    // import; pre-existing identical files were never added to createdFiles.
                    createdFiles.asReversed().forEach { it.delete() }
                    throw failure
                }
            } catch (failure: Throwable) {
                throw failure
            }
            // Notify observers and schedule ordinary sync only after SQLite has committed both
            // imported rows and their outbox entries.
            repo.changed()
            repo.onLocalChange?.invoke()
            primaryId
        } finally {
            ownership.asReversed().forEach { it.close() }
            stage.deleteRecursively()
        }
    }

    private fun validateBundle(t: JSONObject, files: JSONArray, strokes: JSONArray, journals: JSONArray, entries: Map<String, File>, primary: String) {
        val notebooks = t.getJSONArray("notebooks"); val notebookIds = jsonIds(notebooks, "id")
        require(primary in notebookIds) { "Primary notebook is not in bundle" }
        val pages = t.optJSONArray("pages") ?: JSONArray(); val pageIds = jsonIds(pages, "id")
        forEach(pages) { require(it.getString("notebook_id") in notebookIds) { "Dangling page reference" } }
        val assets = t.optJSONArray("assets") ?: JSONArray(); val assetIds = jsonIds(assets, "id"); val fileIds = filesById(files).keys
        forEach(assets) { require(it.getString("id") in fileIds) { "Missing bytes for asset ${it.getString("id")}" } }
        val recordings = t.optJSONArray("recordings") ?: JSONArray(); val recordingIds = jsonIds(recordings, "id")
        forEach(recordings) { recording ->
            require(recording.getString("notebook_id") in notebookIds) { "Dangling recording reference" }
            val segments = JSONArray(recording.optString("segments", "[]"))
            for (i in 0 until segments.length()) require(audioAssetId(recording.getString("id"), i) in assetIds) { "Missing audio segment asset" }
        }
        forEach(t.optJSONArray("stroke_batches") ?: JSONArray()) { require(it.getString("page_id") in pageIds) { "Dangling stroke reference" } }
        listOf("text_blocks", "page_images", "recognition", "ocr_words").forEach { key -> forEach(t.optJSONArray(key) ?: JSONArray()) { require(it.getString("page_id") in pageIds) { "Dangling $key reference" } } }
        forEach(t.optJSONArray("pdf_marks") ?: JSONArray()) { require(it.getString("notebook_id") in notebookIds) { "Dangling pdf mark reference" } }
        forEach(t.optJSONArray("ink_timestamps") ?: JSONArray()) { require(it.getString("recording_id") in recordingIds && it.getString("page_id") in pageIds) { "Dangling ink timestamp reference" } }
        forEach(t.optJSONArray("audio_markers") ?: JSONArray()) { require(it.getString("recording_id") in recordingIds) { "Dangling audio marker reference" } }
        forEach(t.optJSONArray("notebook_tags") ?: JSONArray()) { require(it.getString("notebook_id") in notebookIds) { "Dangling tag reference" } }
        forEach(t.optJSONArray("split_pairs") ?: JSONArray()) { require(it.getString("left_notebook_id") in notebookIds && it.getString("right_notebook_id") in notebookIds) { "Split pair partner is not bundled" } }
        forEach(files) { f -> require(f.getString("id") in assetIds && entries.containsKey(f.getString("entry"))) { "Missing asset bytes" }; require(sha256(entries.getValue(f.getString("entry"))) == f.getString("sha256")) { "Asset checksum mismatch" } }
        forEach(strokes) { s -> require(entries.containsKey(s.getString("entry"))) { "Missing stroke layer bytes" } }
        val journalRows = t.optJSONArray("ink_history") ?: JSONArray()
        forEach(journalRows) { row -> require(row.getString("page_id") in pageIds) { "Dangling ink history reference" } }
        forEach(journals) { j -> require(entries.containsKey(j.getString("entry"))) { "Missing ink history bytes" } }
    }

    private fun installFiles(
        stage: File,
        tables: JSONObject,
        files: JSONArray,
        entries: Map<String, File>,
        created: MutableList<File>,
        ownership: MutableList<ImportOwnership.Lease>,
    ): Map<String, String> {
        val installed = mutableMapOf<String, String>()
        return try {
            val assetsDir = File(context.filesDir, "assets")
            forEach(files) { f ->
                val destination = BundleAssetPath.destinationForId(assetsDir, f.getString("id"))
                installed[f.getString("id")] = destination.absolutePath
                ownership += ImportOwnership.acquire(context, f.getString("id"), listOf(destination))
                installNoOverwrite(entries.getValue(f.getString("entry")), destination, created)
            }
            val recordings = tables.optJSONArray("recordings") ?: JSONArray()
            val assetFiles = filesById(files)
            forEach(recordings) { recording ->
                val id = recording.getString("id")
                val segments = JSONArray(recording.optString("segments", "[]"))
                val normalized = JSONArray()
                for (i in 0 until segments.length()) {
                    val assetId = audioAssetId(id, i); val descriptor = assetFiles[assetId] ?: continue
                    val stored = segments.getString(i)
                    val safeName = if (File(stored).isAbsolute) "segment-$i${File(stored).extension.takeIf { it.isNotBlank() }?.let { ".$it" } ?: ".audio"}" else stored
                    val destination = AudioSegmentFiles.resolve(context.filesDir, id, safeName) ?: throw IllegalArgumentException("Unsafe audio path")
                    ownership += ImportOwnership.acquire(context, assetId, listOf(destination))
                    installNoOverwrite(entries.getValue(descriptor.getString("entry")), destination, created)
                    normalized.put(if (File(stored).isAbsolute) safeName else stored)
                    installed[assetId] = destination.absolutePath
                }
                recording.put("segments", normalized)
            }
            installed
        } catch (e: Exception) { created.asReversed().forEach { it.delete() }; throw e }
    }

    /** Validate every destination before creating an app directory or installing any bytes. */
    private fun preflightInstallDestinations(tables: JSONObject, files: JSONArray) {
        val destinations = hashSetOf<String>()
        val assetsDir = File(context.filesDir, "assets")
        forEach(files) { file ->
            val destination = BundleAssetPath.destinationForId(assetsDir, file.getString("id"))
            require(destinations.add(destination.path)) { "Duplicate asset destination: $destination" }
        }
        val recordings = tables.optJSONArray("recordings") ?: JSONArray()
        val assetFiles = filesById(files)
        forEach(recordings) { recording ->
            val recordingId = recording.getString("id")
            val segments = JSONArray(recording.optString("segments", "[]"))
            for (index in 0 until segments.length()) {
                val assetId = audioAssetId(recordingId, index)
                val descriptor = assetFiles[assetId] ?: continue
                val stored = segments.getString(index)
                val safeName = if (File(stored).isAbsolute) {
                    "segment-$index${File(stored).extension.takeIf { it.isNotBlank() }?.let { ".${it}" } ?: ".audio"}"
                } else stored
                val destination = AudioSegmentFiles.resolve(context.filesDir, recordingId, safeName)
                    ?: throw IllegalArgumentException("Unsafe audio path")
                require(destinations.add(destination.canonicalPath)) { "Duplicate asset destination: $destination" }
            }
        }
    }

    private fun importTables(db: SQLiteDatabase, t: JSONObject, installed: Map<String, String>, strokeData: Map<String, ByteArray>, journalData: Map<String, ByteArray>) {
        val ordered = listOf("folders", "tags", "notebooks", "assets", "pages", "notebook_tags", "stroke_batches", "ink_history", "text_blocks", "page_images", "recognition", "ocr_words", "pdf_marks", "split_pairs", "recordings", "ink_timestamps", "audio_markers")
        for (table in ordered) {
            if (table == "ink_history" && !tableExists(db, "ink_history")) continue
            val array = t.optJSONArray(table) ?: continue
            forEach(array) { row ->
                if (table == "assets") {
                    row.put("local_path", installed[row.getString("id")] ?: row.optString("local_path"))
                    // Bundle bytes are local to this device. Do not retain an exporting account's
                    // storage reference; normal sync must upload them under the target account.
                    row.put("storage_key", JSONObject.NULL)
                }
                val values = row.toValues()
                if (table == "stroke_batches") {
                    val data = strokeData[row.getString("id")] ?: throw IllegalArgumentException("Missing stroke layer bytes")
                    values.put("data", data)
                }
                if (table == "ink_history") {
                    val data = journalData[row.getString("id")] ?: throw IllegalArgumentException("Missing ink history bytes")
                    values.put("data", data)
                }
                val actualId = upsertImportedRow(db, table, values)
                queueImportedOutbox(db, table, row, actualId)
            }
        }
    }

    /** Merge without SQLite REPLACE, which deletes the old row first and can cascade local children. */
    private fun upsertImportedRow(db: SQLiteDatabase, table: String, values: ContentValues): String {
        val natural = when (table) {
            "stroke_batches" -> NaturalKey("page_id = ? and layer = ?", arrayOf(values.getAsString("page_id"), values.getAsString("layer")))
            "recognition" -> NaturalKey("page_id = ? and source = ?", arrayOf(values.getAsString("page_id"), values.getAsString("source")))
            "notebook_tags" -> NaturalKey("notebook_id = ? and tag_id = ?", arrayOf(values.getAsString("notebook_id"), values.getAsString("tag_id")))
            "ink_timestamps" -> NaturalKey(
                "recording_id = ? and page_id = ? and item_kind = ? and item_key = ?",
                arrayOf(values.getAsString("recording_id"), values.getAsString("page_id"), values.getAsString("item_kind"), values.getAsString("item_key")),
            )
            "ocr_words" -> NaturalKey("page_id = ? and word_index = ?", arrayOf(values.getAsString("page_id"), values.getAsString("word_index")))
            else -> null
        }
        if (natural != null) {
            val existingId = db.rawQuery(
                "select ${if (table == "ink_timestamps" || table == "ocr_words") "1" else "id"} from $table where ${natural.where} limit 1",
                natural.args,
            ).use { cursor ->
                if (!cursor.moveToFirst()) null else when (table) {
                    "ink_timestamps" -> inkTimestampOutboxKey(values)
                    "ocr_words" -> ""
                    else -> cursor.getString(0)
                }
            }
            if (existingId != null) {
                val update = ContentValues(values).apply { remove("id") }
                db.update(table, update, natural.where, natural.args)
                return existingId
            }
        } else {
            val id = values.getAsString("id") ?: throw IllegalArgumentException("Imported $table row has no id")
            if (db.update(table, values, "id = ?", arrayOf(id)) > 0) return id
        }
        db.insertOrThrow(table, null, values)
        return natural?.let {
            when (table) {
                "ink_timestamps" -> inkTimestampOutboxKey(values)
                "ocr_words" -> ""
                else -> values.getAsString("id")
            }
        }
            ?: values.getAsString("id")
            ?: throw IllegalArgumentException("Imported $table row has no id")
    }

    private data class NaturalKey(val where: String, val args: Array<String>)

    private fun queueImportedOutbox(db: SQLiteDatabase, table: String, row: JSONObject, actualId: String) {
        val key = when (table) {
            "stroke_batches", "recognition" -> row.getString("page_id")
            "ink_timestamps" -> inkTimestampOutboxKey(row)
            "assets", "folders", "tags", "notebooks", "pages", "split_pairs", "recordings", "notebook_tags", "audio_markers", "text_blocks", "page_images", "pdf_marks" -> actualId
            else -> null // OCR words and ink history are device-local/recovery-only tables.
        } ?: return
        db.execSQL("insert or ignore into outbox(table_name, row_id) values (?, ?)", arrayOf(table, key))
    }

    private fun inkTimestampOutboxKey(row: JSONObject): String = listOf(
        "ink", row.getString("recording_id"), row.getString("page_id"), row.getString("item_kind"), row.getString("item_key"),
    ).joinToString(":")

    private fun inkTimestampOutboxKey(values: ContentValues): String = listOf(
        "ink", values.getAsString("recording_id"), values.getAsString("page_id"), values.getAsString("item_kind"), values.getAsString("item_key"),
    ).joinToString(":")

    private fun checkNoUnrelatedOverwrite(db: SQLiteDatabase, tables: JSONObject) {
        forEach(tables.getJSONArray("notebooks")) { row ->
            db.rawQuery("select title, created_at from notebooks where id = ?", arrayOf(row.getString("id"))).use { c ->
                if (c.moveToFirst() && (c.getString(0) != row.optString("title") || c.getLong(1) != row.optLong("created_at"))) {
                    throw IllegalStateException("Refusing to overwrite a different notebook: ${row.getString("id")}")
                }
            }
        }
        checkSameParent(db, tables, "pages", arrayOf("notebook_id"))
        checkSameParent(db, tables, "stroke_batches", arrayOf("page_id", "layer"))
        checkSameParent(db, tables, "text_blocks", arrayOf("page_id"))
        checkSameParent(db, tables, "page_images", arrayOf("page_id"))
        checkSameParent(db, tables, "recognition", arrayOf("page_id"))
        checkSameParent(db, tables, "ocr_words", arrayOf("page_id", "word_index"))
        checkSameParent(db, tables, "pdf_marks", arrayOf("notebook_id", "page_id"))
        checkSameParent(db, tables, "recordings", arrayOf("notebook_id"))
        checkSameParent(db, tables, "audio_markers", arrayOf("recording_id"))
        checkSameParent(db, tables, "notebook_tags", arrayOf("notebook_id", "tag_id"))
        checkSameParent(db, tables, "split_pairs", arrayOf("left_notebook_id", "right_notebook_id"))
        checkSameParent(db, tables, "ink_history", arrayOf("page_id"))
    }

    private fun checkSameParent(db: SQLiteDatabase, tables: JSONObject, table: String, columns: Array<String>) {
        val rows = tables.optJSONArray(table) ?: return
        if (!tableExists(db, table)) return
        forEach(rows) { row ->
            val identity = if (table == "ocr_words") "page_id = ? and word_index = ?" else "id = ?"
            val identityArgs = if (table == "ocr_words") arrayOf(row.getString("page_id"), row.getString("word_index")) else arrayOf(row.optString("id"))
            if (identityArgs.any(String::isBlank)) return@forEach
            val rowLabel = if (table == "ocr_words") "${row.getString("page_id")}/${row.getString("word_index")}" else row.getString("id")
            db.rawQuery("select ${columns.joinToString(",")} from $table where $identity", identityArgs).use { cursor ->
                if (!cursor.moveToFirst()) return@use
                columns.forEachIndexed { index, column ->
                    val incoming = row.optString(column)
                    val existing = cursor.getString(index)
                    if (incoming != existing) throw IllegalStateException("Refusing to rebind $table/$rowLabel to a different $column")
                }
            }
        }
    }

    private fun sourceFile(row: JSONObject, recordings: List<String>, db: SQLiteDatabase): File? {
        if (row.optString("kind") == "audio") {
            for (recordingId in recordings) {
                val segments = db.rawQuery("select segments from recordings where id = ?", arrayOf(recordingId)).use { if (it.moveToFirst()) JSONArray(it.getString(0)) else JSONArray() }
                for (i in 0 until segments.length()) if (audioAssetId(recordingId, i) == row.getString("id")) return resolveAudio(recordingId, segments.getString(i))
            }
        }
        return row.optString("local_path").takeIf { it.isNotBlank() }?.let(::File)
    }

    private fun resolveAudio(recordingId: String, stored: String): File? = AudioSegmentFiles.resolve(context.filesDir, recordingId, stored)?.takeIf { it.isFile }
    private fun tableExists(db: SQLiteDatabase, table: String): Boolean = db.rawQuery("select 1 from sqlite_master where type='table' and name = ?", arrayOf(table)).use { it.moveToFirst() }
    private fun notebookExists(db: SQLiteDatabase, id: String) = db.rawQuery("select 1 from notebooks where id = ?", arrayOf(id)).use { it.moveToFirst() }
    private fun ids(db: SQLiteDatabase, table: String, where: String, args: Array<String>): List<String> = db.rawQuery("select id from $table where $where", args).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
    private fun placeholders(n: Int) = if (n == 0) "NULL" else List(n) { "?" }.joinToString(",")
    private fun rows(db: SQLiteDatabase, sql: String, args: Array<String>): JSONArray = db.rawQuery(sql, args).use { c -> JSONArray().also { a -> while (c.moveToNext()) a.put(c.toJson()) } }
    private fun Cursor.toJson() = JSONObject().also { o -> for (i in 0 until columnCount) when (getType(i)) { Cursor.FIELD_TYPE_NULL -> o.put(getColumnName(i), JSONObject.NULL); Cursor.FIELD_TYPE_INTEGER -> o.put(getColumnName(i), getLong(i)); Cursor.FIELD_TYPE_FLOAT -> o.put(getColumnName(i), getDouble(i)); Cursor.FIELD_TYPE_BLOB -> Unit; else -> o.put(getColumnName(i), getString(i)) } }
    private fun JSONObject.toValues() = ContentValues().also { v -> keys().forEach { k -> when (val x = get(k)) { JSONObject.NULL -> v.putNull(k); is Int -> v.put(k, x); is Long -> v.put(k, x); is Double -> v.put(k, x); is Boolean -> v.put(k, x); is ByteArray -> v.put(k, x); else -> v.put(k, x.toString()) } } }
    private fun putBytes(zip: ZipOutputStream, name: String, bytes: ByteArray, total: LongArray) { require(bytes.size <= BundleLimits.MAX_ENTRY_BYTES); total[0] += bytes.size; require(total[0] <= BundleLimits.MAX_TOTAL_BYTES); zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
    private fun putFile(zip: ZipOutputStream, name: String, file: File, total: LongArray) { require(file.length() <= BundleLimits.MAX_ENTRY_BYTES); zip.putNextEntry(ZipEntry(name)); file.inputStream().use { it.copyTo(zip) }; zip.closeEntry(); total[0] += file.length(); require(total[0] <= BundleLimits.MAX_TOTAL_BYTES) }
    private fun copyBounded(input: InputStream, output: OutputStream, limit: Long, already: Long): Long { val buffer = ByteArray(8192); var copied = 0L; while (true) { val n = input.read(buffer); if (n < 0) break; require(copied + n <= limit && already + copied + n <= BundleLimits.MAX_TOTAL_BYTES) { "Bundle entry exceeds size limit" }; output.write(buffer, 0, n); copied += n }; return copied }
    private fun readBlobRows(db: SQLiteDatabase, sql: String, args: Array<String>, directory: String): List<BlobExport> {
        var total = 0L
        return db.rawQuery(sql, args).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val declaredLength = c.getLong(2)
                    require(declaredLength in 0..BundleLimits.MAX_ENTRY_BYTES) { "Blob row is too large" }
                    val bytes = c.getBlob(1)
                    require(bytes.size.toLong() == declaredLength) { "Blob length changed during snapshot" }
                    total += bytes.size
                    require(total <= BundleLimits.MAX_TOTAL_BYTES) { "Blob snapshot exceeds bundle size limit" }
                    add(BlobExport(c.getString(0), bytes, directory))
                }
            }
        }
    }
    private fun blobRefs(rows: List<BlobExport>) = JSONArray().also { refs ->
        rows.forEachIndexed { index, row ->
            refs.put(JSONObject().put("id", row.id).put("entry", "${row.directory}/$index.bin")
                .put("byte_size", row.bytes.size).put("sha256", sha256(row.bytes)))
        }
    }
    private fun readJsonFile(file: File): String { require(file.length() <= BundleLimits.MAX_JSON_BYTES) { "Bundle JSON is too large" }; return file.readBytes().decodeToString() }
    private fun stageFile(stage: File, name: String): File { val safe = name.replace('/', '_').replace('\\', '_'); return File(stage, safe) }
    private fun installNoOverwrite(source: File, destination: File, created: MutableList<File>) {
        destination.parentFile?.mkdirs()
        if (destination.exists()) {
            require(destination.isFile && destination.length() == source.length() && sha256(destination).equals(sha256(source), true)) { "Refusing to overwrite existing asset: $destination" }
            return
        }
        val temporary = File(destination.parentFile ?: error("Destination has no parent"), ".${destination.name}.${UUID.randomUUID()}.importing")
        try {
            source.copyTo(temporary, overwrite = false)
            require(temporary.length() == source.length() && sha256(temporary).equals(sha256(source), true)) { "Imported file verification failed: $destination" }
            require(temporary.renameTo(destination)) { "Could not install imported file: $destination" }
            created += destination
        } finally {
            temporary.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val b = ByteArray(8192); while (true) { val n = input.read(b); if (n < 0) break; digest.update(b, 0, n) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun readBlobRefs(refs: JSONArray, entries: Map<String, File>, output: MutableMap<String, ByteArray>) {
        forEach(refs) { ref ->
            val file = entries[ref.getString("entry")] ?: throw IllegalArgumentException("Missing blob entry")
            val bytes = file.readBytes()
            if (ref.has("byte_size")) require(ref.getLong("byte_size") == bytes.size.toLong()) { "Blob size mismatch" }
            if (ref.has("sha256")) require(ref.getString("sha256").equals(sha256(bytes), ignoreCase = true)) { "Blob checksum mismatch" }
            require(output.put(ref.getString("id"), bytes) == null) { "Duplicate blob reference" }
        }
    }
    private fun jsonIds(a: JSONArray, key: String) = buildSet { forEach(a) { require(add(it.getString(key))) { "Duplicate $key" } } }
    private fun forEach(a: JSONArray, f: (JSONObject) -> Unit) { for (i in 0 until a.length()) f(a.getJSONObject(i)) }
    private fun filesById(a: JSONArray) = buildMap { forEach(a) { put(it.getString("id"), it) } }

    private fun applyLegacyDefaults(t: JSONObject) {
        val pages = t.optJSONArray("pages") ?: JSONArray()
        val kinds = buildList { forEach(pages) { add(it.optString("kind")) } }
        forEach(t.getJSONArray("notebooks")) { row ->
            if (!row.has("document_kind")) row.put("document_kind", legacyNotebookDefaults(kinds).documentKind)
            if (!row.has("last_page_index")) row.put("last_page_index", legacyNotebookDefaults(kinds).lastPageIndex)
            if (!row.has("last_opened_at")) row.put("last_opened_at", JSONObject.NULL)
            if (!row.has("folder_id")) row.put("folder_id", JSONObject.NULL)
        }
    }

    private fun restoreLegacyLabels(db: SQLiteDatabase, manifest: JSONObject, notebookId: String) {
        val folder = manifest.optString("folder_name").trim().takeIf { it.isNotEmpty() && it != "null" }
        if (folder != null) {
            val existing = db.rawQuery("select id from folders where name = ? collate nocase and deleted_at is null limit 1", arrayOf(folder)).use { if (it.moveToFirst()) it.getString(0) else null }
            val folderId = existing ?: UUID.randomUUID().toString().also { id ->
                val now = System.currentTimeMillis()
                db.insertOrThrow("folders", null, ContentValues().apply {
                    put("id", id); put("name", folder); putNull("color"); put("sort_order", 0)
                    put("created_at", now); put("updated_at", now)
                })
                markInTransaction(db, "folders", id)
            }
            val changed = db.update("notebooks", ContentValues().apply {
                put("folder_id", folderId); put("updated_at", System.currentTimeMillis())
            }, "id = ? and deleted_at is null", arrayOf(notebookId))
            require(changed == 1) { "Notebook is no longer available" }
            markInTransaction(db, "notebooks", notebookId)
        }
        if (manifest.has("tags")) {
            val tagIds = linkedSetOf<String>()
            manifest.optJSONArray("tags")?.let { a ->
                for (i in 0 until a.length()) {
                    val name = a.optString(i).trim().takeIf { it.isNotEmpty() } ?: continue
                    val existing = db.rawQuery("select id from tags where name = ? collate nocase and deleted_at is null limit 1", arrayOf(name)).use { if (it.moveToFirst()) it.getString(0) else null }
                    tagIds += existing ?: UUID.randomUUID().toString().also { id ->
                        val now = System.currentTimeMillis()
                        db.insertOrThrow("tags", null, ContentValues().apply {
                            put("id", id); put("name", name); putNull("color")
                            put("created_at", now); put("updated_at", now)
                        })
                        markInTransaction(db, "tags", id)
                    }
                }
            }
            restoreLegacyNotebookTags(db, notebookId, tagIds)
        }
    }

    private fun restoreLegacyNotebookTags(db: SQLiteDatabase, notebookId: String, tagIds: Set<String>) {
        val activeTags = db.rawQuery("select id from tags where deleted_at is null", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }
        require(activeTags.containsAll(tagIds)) { "A selected tag no longer exists" }
        data class Link(val id: String, val tagId: String, val deleted: Boolean)
        val links = db.rawQuery("select id, tag_id, deleted_at from notebook_tags where notebook_id = ?", arrayOf(notebookId)).use { c ->
            buildList { while (c.moveToNext()) add(Link(c.getString(0), c.getString(1), !c.isNull(2))) }
        }
        val now = System.currentTimeMillis()
        links.filter { !it.deleted && it.tagId !in tagIds }.forEach { link ->
            db.update("notebook_tags", ContentValues().apply { put("deleted_at", now); put("updated_at", now) }, "id = ?", arrayOf(link.id))
            markInTransaction(db, "notebook_tags", link.id)
        }
        tagIds.forEach { tagId ->
            val link = links.firstOrNull { it.tagId == tagId }
            if (link == null) {
                val id = UUID.randomUUID().toString()
                db.insertOrThrow("notebook_tags", null, ContentValues().apply {
                    put("id", id); put("notebook_id", notebookId); put("tag_id", tagId)
                    put("updated_at", now); putNull("deleted_at")
                })
                markInTransaction(db, "notebook_tags", id)
            } else if (link.deleted) {
                db.update("notebook_tags", ContentValues().apply { putNull("deleted_at"); put("updated_at", now) }, "id = ?", arrayOf(link.id))
                markInTransaction(db, "notebook_tags", link.id)
            }
        }
    }

    private fun markInTransaction(db: SQLiteDatabase, table: String, rowId: String) {
        db.execSQL("insert or ignore into outbox(table_name, row_id) values (?, ?)", arrayOf(table, rowId))
    }

    private fun legacyTables(root: JSONObject): JSONObject = JSONObject().apply {
        listOf("notebook", "pages", "text_blocks", "page_images", "recognition", "pdf_marks", "assets").forEach { key -> put(if (key == "notebook") "notebooks" else key, if (key == "notebook") JSONArray().put(root.getJSONObject(key)) else root.optJSONArray(key) ?: JSONArray()) }
        listOf("folders", "tags", "notebook_tags", "stroke_batches", "ocr_words", "split_pairs", "recordings", "ink_timestamps", "audio_markers").forEach { put(it, JSONArray()) }
    }
    private fun legacyAssetFiles(t: JSONObject, entries: Map<String, File>): JSONArray = JSONArray().apply { forEach(t.optJSONArray("assets") ?: JSONArray()) { a -> val match = entries.keys.firstOrNull { it.startsWith("assets/${a.getString("id")}") }; if (match != null) put(JSONObject().put("id", a.getString("id")).put("entry", match).put("sha256", sha256(entries.getValue(match))).put("byte_size", entries.getValue(match).length())) } }

    private fun audioAssetId(recordingId: String, index: Int) = UUID.nameUUIDFromBytes("notepad-audio:$recordingId:$index".toByteArray()).toString()
    companion object { private const val BUNDLE_MANIFEST_ENTRY = "manifest.json" }
}

internal object BundleLimits {
    const val MAX_ENTRIES = 20_000
    const val MAX_ENTRY_BYTES = 256L * 1024L * 1024L
    const val MAX_JSON_BYTES = 16L * 1024L * 1024L
    const val MAX_TOTAL_BYTES = 1024L * 1024L * 1024L
}
