package com.hashim.notepad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hashim.notepad.pdf.PdfOcrPhase
import com.hashim.notepad.pdf.PdfOcrStatus

/**
 * Reader-owned integration point for OCR work state. The parent screen supplies actions from WorkManager; this
 * component deliberately does not enqueue work or access document data itself.
 */
@Composable
fun PdfOcrStatusBanner(
    status: PdfOcrStatus,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
) {
    val (title, fallback, tone) = when (status.phase) {
        PdfOcrPhase.QUEUED -> Triple("Recognition queued", "Preparing the page for on-device recognition.", Tone.Neutral)
        PdfOcrPhase.RENDERING -> Triple("Preparing page", "Rendering a local page image…", Tone.Neutral)
        PdfOcrPhase.RECOGNIZING -> Triple("Recognizing on this device", "No document is uploaded.", Tone.Accent)
        PdfOcrPhase.SAVING -> Triple("Saving recognition", "Keeping the text and page coordinates together.", Tone.Neutral)
        PdfOcrPhase.COMPLETE -> Triple("Recognition complete", "The recognized text is searchable and selectable.", Tone.Success)
        PdfOcrPhase.LOW_CONFIDENCE -> Triple("Review recognition", "Some pages were low confidence. Retry those pages if the text is incomplete.", Tone.Warning)
        PdfOcrPhase.CANCELED -> Triple("Recognition canceled", "Completed pages were kept. You can retry when ready.", Tone.Warning)
        PdfOcrPhase.FAILED -> Triple("Recognition failed", "No document was uploaded. Retry after checking the local PDF and model.", Tone.Danger)
    }
    val text = status.message?.takeIf { it.isNotBlank() } ?: fallback
    val action = when {
        status.phase == PdfOcrPhase.CANCELED || status.phase == PdfOcrPhase.FAILED || status.hasQualityWarning ->
            onRetry?.let { "Retry" to it }
        !status.isTerminal -> onCancel?.let { "Cancel" to it }
        else -> null
    }
    Column(modifier.padding(vertical = 4.dp)) {
        InlineBanner(
            title = title,
            text = text,
            tone = tone,
            actionLabel = action?.first,
            onAction = action?.second,
        )
        if (!status.isTerminal) AppProgressBar(status.progress, Modifier.padding(top = 8.dp))
    }
}
