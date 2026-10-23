package com.hashim.notepad.ink

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolBrushSizePolicyTest {
    @Test
    fun tapePresetsKeepDistinctPagePointWidths() {
        listOf(16f, 24f, 36f).forEach { width ->
            assertEquals(width, brushSizeForTool(InkTool.TAPE, width), 0f)
        }
    }

    @Test
    fun tapeRetainsOtherPositiveFiniteImportedWidths() {
        assertEquals(20f, brushSizeForTool(InkTool.TAPE, 20f), 0f)
    }

    @Test
    fun invalidTapeWidthsUseTheExistingDefault() {
        listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0f, -2f).forEach { width ->
            assertEquals(24f, brushSizeForTool(InkTool.TAPE, width), 0f)
        }
    }

    @Test
    fun highlighterAndOtherToolSanitizationIsUnchanged() {
        val inputs = listOf(Float.NaN, Float.POSITIVE_INFINITY, 0f, -2f, 1f, 5f, 100f)
        InkTool.entries.filter { it != InkTool.TAPE }.forEach { tool ->
            inputs.forEach { width ->
                assertEquals(HighlighterInputPolicy.brushSize(width), brushSizeForTool(tool, width), 0f)
            }
        }
    }
}
