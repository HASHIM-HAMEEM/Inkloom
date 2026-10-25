package com.hashim.notepad.pdf

import org.junit.Assert.assertEquals
import org.junit.Test

class OcrReadingOrderTest {
    @Test
    fun alignedTwoColumnsAreReadAsBlocksBeforeNextColumn() {
        val leftTop = OcrBox("left-one", 0, 0, 40, 15, 90f)
        val leftBottom = OcrBox("left-two", 0, 25, 40, 40, 90f)
        val rightTop = OcrBox("right-one", 140, 0, 180, 15, 90f)
        val rightBottom = OcrBox("right-two", 140, 25, 180, 40, 90f)

        assertEquals(
            listOf(leftTop, leftBottom, rightTop, rightBottom),
            PdfOcrPolicy.orderForReading(listOf(rightBottom, leftTop, rightTop, leftBottom)),
        )
    }

    @Test
    fun unequalColumnHeightsStillUseTheRepeatedGutterConservatively() {
        val leftTop = OcrBox("left-one", 0, 0, 40, 15, 90f)
        val leftMiddle = OcrBox("left-two", 0, 25, 40, 40, 90f)
        val leftBottom = OcrBox("left-three", 0, 50, 40, 65, 90f)
        val rightOnly = OcrBox("right-one", 140, 0, 180, 15, 90f)

        assertEquals(
            listOf(leftTop, leftMiddle, leftBottom, rightOnly),
            PdfOcrPolicy.orderForReading(listOf(rightOnly, leftBottom, leftMiddle, leftTop)),
        )
    }

    @Test
    fun spanningHeadingPrecedesColumnBlocksWithoutSemanticDetection() {
        val heading = OcrBox("Chapter", 0, 0, 65, 15, 90f)
        val headingEnd = OcrBox("Heading", 70, 0, 180, 15, 90f)
        val leftTop = OcrBox("left-one", 0, 30, 40, 45, 90f)
        val leftBottom = OcrBox("left-two", 0, 55, 40, 70, 90f)
        val rightOnly = OcrBox("right-one", 140, 30, 180, 45, 90f)

        assertEquals(
            listOf(heading, headingEnd, leftTop, leftBottom, rightOnly),
            PdfOcrPolicy.orderForReading(listOf(rightOnly, headingEnd, leftBottom, heading, leftTop)),
        )
    }

    @Test
    fun rtlColumnsAreReadFromRightColumnToLeftColumn() {
        val left = OcrBox("يسار", 0, 0, 40, 15, 90f)
        val leftNext = OcrBox("ثان", 0, 25, 40, 40, 90f)
        val right = OcrBox("يمين", 140, 0, 180, 15, 90f)
        val rightNext = OcrBox("أول", 140, 25, 180, 40, 90f)

        assertEquals(
            listOf(right, rightNext, left, leftNext),
            PdfOcrPolicy.orderForReading(listOf(leftNext, right, left, rightNext)),
        )
    }
}
