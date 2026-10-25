package com.hashim.notepad.pdf

import android.util.AtomicFile
import com.hashim.notepad.data.OcrWord
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Derived cache, not user content. A stale/missing/corrupt stamp requests a safe rerun; it never deletes OCR words. */
internal class OcrResultStamps(private val directory: File) {
    private fun file(pageId: String) = AtomicFile(File(directory, "${digest(pageId)}.json"))
    private fun read(pageId: String): JSONObject = runCatching {
        val bytes = file(pageId).readFully()
        require(bytes.size <= 16 * 1024)
        JSONObject(bytes.toString(Charsets.UTF_8))
    }.getOrElse { JSONObject() }

    fun isCurrent(pageId: String, sourceSha: String, pageIndex: Int, language: String, words: List<OcrWord>): Boolean {
        if (words.isEmpty()) return false
        val accepted = read(pageId).optJSONObject("accepted") ?: return false
        return accepted.optString("pipeline") == PIPELINE && accepted.optString("models") == modelsRevision() &&
            accepted.optString("source") == sourceSha && accepted.optInt("page", -1) == pageIndex &&
            accepted.optString("language") == language && accepted.optString("words") == wordsDigest(words)
    }

    /** Record accepted provenance only AFTER words commit. A crash between the two leaves a mismatched hash and reruns safely. */
    @Synchronized
    fun record(
        pageId: String, sourceSha: String, pageIndex: Int, language: String, state: String,
        acceptedWords: List<OcrWord>? = null, message: String? = null,
    ) {
        require(state in setOf("complete", "partial", "empty", "failed", "preserved"))
        if (!directory.isDirectory && !directory.mkdirs()) throw java.io.IOException("Cannot create OCR stamp directory")
        val root = read(pageId)
        root.put("state", state).put("attemptedAt", System.currentTimeMillis())
        root.put("message", message?.take(512) ?: JSONObject.NULL)
        if (!acceptedWords.isNullOrEmpty()) {
            root.put("accepted", JSONObject().put("pipeline", PIPELINE).put("models", modelsRevision())
                .put("source", sourceSha).put("page", pageIndex).put("language", language)
                .put("words", wordsDigest(acceptedWords)).put("acceptedAt", System.currentTimeMillis()))
        }
        val atomic = file(pageId)
        val output = atomic.startWrite()
        try {
            output.write(root.toString().toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            atomic.failWrite(output)
            throw error
        }
    }

    fun state(pageId: String): String? = read(pageId).optString("state").takeIf { it.isNotEmpty() }

    companion object {
        const val PIPELINE = "v47-original-coordinate-padded-deskew-columns-primary-only"
        private fun modelsRevision(): String = (OcrModelCatalog.optionalModels + OcrModelCatalog.bundledModels).toSortedMap().values
            .joinToString("|") { "${it.code}:${it.sha256}" }
        private fun wordsDigest(words: List<OcrWord>): String = digest(words.sortedBy { it.index }.joinToString("\u0000") {
            "${it.index}:${it.text}:${it.left.toBits()}:${it.top.toBits()}:${it.right.toBits()}:${it.bottom.toBits()}:${it.confidence.toBits()}"
        })
        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
