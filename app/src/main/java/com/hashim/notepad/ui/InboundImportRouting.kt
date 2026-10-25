package com.hashim.notepad.ui

import android.net.Uri
import androidx.compose.runtime.saveable.listSaver
import com.hashim.notepad.InboundShare
import com.hashim.notepad.InboundShareEvent

internal val pendingImportUriSaver = listSaver<List<Uri>, String>(
    save = { items -> items.map(Uri::toString) },
    restore = { items -> items.map(Uri::parse) },
)

/** A VIEW event is an import request, not a separate eager-import/password implementation. */
internal fun libraryInboundImport(
    share: InboundShareEvent?,
    viewUri: Uri?,
    viewEventId: String?,
    handledViewEventId: String?,
): InboundShareEvent? {
    if (share != null) return share
    val uri = viewUri ?: return null
    val id = viewEventId ?: uri.toString()
    if (id == handledViewEventId) return null
    return InboundShareEvent("view:$id", InboundShare(listOf(uri), null))
}

internal fun consumedViewEventId(importId: String, viewUri: Uri?, viewEventId: String?): String? {
    val id = viewEventId ?: viewUri?.toString() ?: return null
    return id.takeIf { importId == "view:$it" }
}

/** Only uncommitted requests remain after a successful item acknowledgement. */
internal fun remainingImportUris(pending: List<Uri>, committed: Collection<Uri>): List<Uri> =
    pending.filterNot { it in committed }
