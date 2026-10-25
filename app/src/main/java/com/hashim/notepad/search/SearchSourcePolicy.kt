package com.hashim.notepad.search

import com.hashim.notepad.data.SearchHit

/**
 * Canonical source vocabulary shared by search filters and result labels.
 *
 * PDF OCR and locally-created PDF marks are PDF-owned sources even though they
 * are persisted in the generic recognition/pdf_marks tables. Unknown legacy
 * sources remain visible to All and retain their stored value as a fallback
 * label; they are never silently reclassified.
 */
enum class SearchFilter(val label: String, private val sources: Set<String>) {
    All("All", emptySet()),
    Handwriting("Handwriting", setOf(SearchSource.INK)),
    Typed("Typed", setOf(SearchSource.TEXT)),
    Pdf("PDF", SearchSource.PDF_SOURCES),
    Names("Names", setOf(SearchSource.TITLE, SearchSource.FILENAME)),
    ;

    fun accepts(hit: SearchHit): Boolean = this == All || hit.source in sources
}

object SearchSource {
    const val INK = "ink"
    const val TEXT = "text"
    const val PDF = "pdf"
    const val OCR = "ocr"
    const val PDF_ANNOT = "pdf_annot"
    const val PDF_MARK = "pdf_mark"
    const val TITLE = "title"
    const val FILENAME = "filename"

    /** All source values emitted by the PDF importer, OCR worker, or local mark search. */
    val PDF_SOURCES: Set<String> = setOf(PDF, OCR, PDF_ANNOT, PDF_MARK)
}

object SearchSourcePolicy {
    fun label(source: String): String = when (source) {
        SearchSource.INK -> "Handwriting"
        SearchSource.TEXT -> "Typed"
        SearchSource.PDF -> "PDF text"
        SearchSource.OCR -> "PDF OCR"
        SearchSource.PDF_ANNOT -> "PDF note"
        SearchSource.PDF_MARK -> "PDF mark"
        SearchSource.TITLE -> "Title"
        SearchSource.FILENAME -> "Filename"
        else -> source
    }
}
