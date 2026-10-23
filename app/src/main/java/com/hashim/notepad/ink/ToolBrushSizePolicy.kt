package com.hashim.notepad.ink

/** Tape widths are page-point widths, not the pen/highlighter slider's 1–10 scale. */
internal fun brushSizeForTool(tool: InkTool, size: Float): Float = when (tool) {
    InkTool.TAPE -> if (size.isFinite() && size > 0f) size else 24f
    else -> HighlighterInputPolicy.brushSize(size)
}
