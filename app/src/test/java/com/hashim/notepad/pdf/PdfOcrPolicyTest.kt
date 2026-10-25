package com.hashim.notepad.pdf

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PdfOcrPolicyTest {
    @Test
    fun arabicNotebookUsesArabicAndEnglishModels() {
        assertEquals("ara+eng", ocrLanguageForNotebook("ar"))
        assertEquals("ara+eng", ocrLanguageForNotebook("ar-SA"))
    }

    @Test
    fun ArabicMixedPagesUseBoundedSeparatedPassesButUrduRoutingIsUnchanged() {
        assertTrue(PdfOcrPolicy.shouldUseSeparatedArabicPass("ara+eng"))
        assertTrue(PdfOcrPolicy.shouldUseSeparatedArabicPass("ara"))
        assertFalse(PdfOcrPolicy.shouldUseSeparatedArabicPass("eng"))
        assertFalse(PdfOcrPolicy.shouldUseSeparatedArabicPass("urd"))
        assertFalse(PdfOcrPolicy.shouldUseSeparatedArabicPass("fas+eng"))
    }

    @Test
    fun arabicPagesUseLowerRenderDpiWhileOtherLanguagesKeepStandardDpi() {
        assertEquals(300, PdfOcrPolicy.renderDpi("ar"))
        assertEquals(300, PdfOcrPolicy.renderDpi("ar-SA"))
        assertEquals(300, PdfOcrPolicy.renderDpi("en"))
    }

    @Test
    fun explicitRecognitionDoesNotReuseExistingOcrWords() {
        assertFalse(PdfOcrPolicy.shouldSkipPage(isScannedPage = true, hasOcrWords = true, forceRecognition = true))
        assertTrue(PdfOcrPolicy.shouldSkipPage(isScannedPage = true, hasOcrWords = true, forceRecognition = false))
        assertFalse(PdfOcrPolicy.shouldSkipPage(isScannedPage = false, hasOcrWords = false, forceRecognition = true))
    }

    @Test
    fun automaticPassSkipsPagesWithEmbeddedTextOrExistingWords() {
        assertTrue(PdfOcrPolicy.shouldSkipPage(isScannedPage = false, hasOcrWords = false, forceRecognition = false))
        assertTrue(PdfOcrPolicy.shouldSkipPage(isScannedPage = true, hasOcrWords = true, forceRecognition = false))
        assertFalse(PdfOcrPolicy.shouldSkipPage(isScannedPage = true, hasOcrWords = false, forceRecognition = false))
    }

    @Test
    fun explicitPageRecognitionFailsWhenNoWordsAreRecognized() {
        assertTrue(PdfOcrPolicy.shouldFailWhenNoWords(requestedPage = true, wordCount = 0))
        assertFalse(PdfOcrPolicy.shouldFailWhenNoWords(requestedPage = false, wordCount = 0))
        assertFalse(PdfOcrPolicy.shouldFailWhenNoWords(requestedPage = true, wordCount = 1))
    }

    @Test
    fun sparseArabicAutomaticPassRetriesAndPrefersBetterSingleBlockPass() {
        val automatic = listOf(OcrBox("لُغَةٌ", 0, 0, 10, 10, 70f))
        val singleBlock = listOf(
            OcrBox("لُغَةٌ", 0, 0, 10, 10, 80f),
            OcrBox("عَرَبِيَّةٌ", 11, 0, 30, 10, 85f),
            OcrBox("جَمِيلَةٌ", 31, 0, 50, 10, 90f),
        )

        assertTrue(PdfOcrPolicy.shouldRetryArabicWithSingleBlock("ara+eng", automatic))
        assertFalse(PdfOcrPolicy.shouldRetryArabicWithSingleBlock("eng", automatic))
        assertTrue(PdfOcrPolicy.preferSingleBlock(automatic, singleBlock))
        assertFalse(PdfOcrPolicy.preferSingleBlock(singleBlock, automatic))
    }

    @Test
    fun equalArabicCountPrefersMateriallyHigherConfidenceWithIdenticalCoverage() {
        val automatic = listOf(
            OcrBox("کتاب", 20, 20, 70, 40, 65f),
            OcrBox("اور", 80, 20, 120, 40, 70f),
        )
        val singleBlock = listOf(
            OcrBox("کِتاب", 20, 20, 70, 40, 82f),
            OcrBox("اور", 80, 20, 120, 40, 84f),
        )

        assertEquals(2, automatic.count { PdfOcrPolicy.containsArabicScript(it.text) })
        assertEquals(2, singleBlock.count { PdfOcrPolicy.containsArabicScript(it.text) })
        assertTrue(PdfOcrPolicy.preferSingleBlock(automatic, singleBlock))
        assertEquals(listOf("کِتاب", "اور"), singleBlock.map { it.text })
        assertEquals(listOf(20, 80), singleBlock.map { it.left })
    }

    @Test
    fun equalArabicCountWeakerRetryDoesNotDisplaceAutomaticResult() {
        val automatic = listOf(
            OcrBox("العربية", 0, 0, 55, 20, 91f),
            OcrBox("لغة", 60, 0, 95, 20, 89f),
        )
        val weakerRetry = listOf(
            OcrBox("العربيه", 0, 0, 55, 20, 84f),
            OcrBox("لغة", 60, 0, 95, 20, 83f),
        )

        assertFalse(PdfOcrPolicy.preferSingleBlock(automatic, weakerRetry))
    }

    @Test
    fun highConfidenceEqualCountRetryMissingAnAutomaticLineIsRejected() {
        val automatic = listOf(
            OcrBox("سطر", 0, 0, 40, 15, 60f),
            OcrBox("ثان", 0, 35, 40, 50, 60f),
            OcrBox("ثالث", 0, 70, 40, 85, 60f),
        )
        val missingMiddleLine = listOf(
            OcrBox("سطر", 0, 0, 40, 15, 99f),
            OcrBox("ثان", 45, 0, 85, 15, 99f),
            OcrBox("ثالث", 0, 70, 40, 85, 99f),
        )

        assertFalse(PdfOcrPolicy.preferSingleBlock(automatic, missingMiddleLine))
    }

    @Test
    fun bilingualDigitsAndNastaliqRemainRawWhileEqualArabicCountCanWin() {
        val automatic = listOf(
            OcrBox("کتاب", 0, 0, 45, 20, 58f),
            OcrBox("42", 50, 0, 70, 20, 95f),
            OcrBox("Chapter", 75, 0, 135, 20, 95f),
        )
        val singleBlock = listOf(
            OcrBox("کِتاب", 0, 0, 45, 20, 81f),
            OcrBox("42", 50, 0, 70, 20, 95f),
            OcrBox("Chapter", 75, 0, 135, 20, 95f),
        )

        assertEquals(1, automatic.count { PdfOcrPolicy.containsArabicScript(it.text) })
        assertEquals(1, singleBlock.count { PdfOcrPolicy.containsArabicScript(it.text) })
        assertTrue(PdfOcrPolicy.preferSingleBlock(automatic, singleBlock))
        assertEquals(listOf("کِتاب", "42", "Chapter"), singleBlock.map { it.text })
    }

    @Test
    fun equalConfidenceTieIsDeterministicAndKeepsAutomaticCandidate() {
        val automatic = listOf(
            OcrBox("نص", 0, 0, 40, 20, 80f),
            OcrBox("اور", 45, 0, 80, 20, 80f),
        )
        val tiedRetry = listOf(
            OcrBox("نص", 0, 0, 40, 20, 80f),
            OcrBox("اور", 45, 0, 80, 20, 80f),
        )

        assertFalse(PdfOcrPolicy.preferSingleBlock(automatic, tiedRetry))
        assertFalse(PdfOcrPolicy.preferSingleBlock(automatic, tiedRetry))
    }

    @Test
    fun weakUrduAutomaticPassGetsOneBoundedSingleBlockRetry() {
        val weak = listOf(
            OcrBox("خلیہ", 0, 0, 30, 20, 38f),
            OcrBox("پاکستان", 35, 0, 75, 20, 42f),
            OcrBox("اور", 80, 0, 100, 20, 40f),
        )
        val strong = listOf(
            OcrBox("خلیہ", 0, 0, 30, 20, 82f),
            OcrBox("پاکستان", 35, 0, 75, 20, 86f),
            OcrBox("اور", 80, 0, 100, 20, 81f),
        )

        assertTrue(PdfOcrPolicy.shouldRetryWithSingleBlock("urd", weak))
        assertFalse(PdfOcrPolicy.shouldRetryWithSingleBlock("urd", strong))
        assertFalse(PdfOcrPolicy.shouldRetryWithSingleBlock("eng", weak))
    }

    @Test
    fun weakArabicPassRetriesWithUrduOnlyWhenModelInstalled() {
        val weak = listOf(OcrBox("عاضا", 0, 0, 10, 10, 31f), OcrBox("yh", 0, 0, 10, 10, 80f))
        val strong = listOf(OcrBox("المكتبة", 0, 0, 10, 10, 91f), OcrBox("الطلاب", 0, 0, 10, 10, 88f))
        assertTrue(PdfOcrPolicy.shouldRetryWithUrdu("ara+eng", weak, urduModelAvailable = true))
        assertFalse(PdfOcrPolicy.shouldRetryWithUrdu("ara+eng", weak, urduModelAvailable = false))
        assertFalse(PdfOcrPolicy.shouldRetryWithUrdu("ara+eng", strong, urduModelAvailable = true))
        assertFalse(PdfOcrPolicy.shouldRetryWithUrdu("eng", weak, urduModelAvailable = true))
        assertTrue(PdfOcrPolicy.preferUrdu(weak, strong))
        assertFalse(PdfOcrPolicy.preferUrdu(strong, weak))
    }

    @Test
    fun urduNotebookRunsUrduAloneWithSeparateEnglishPass() {
        assertEquals("urd", ocrLanguageForNotebook("ur"))
        assertEquals("urd", ocrLanguageForNotebook("ur-PK"))
        assertEquals("urd", ocrLanguageForNotebook("ur_PK"))
        assertTrue(PdfOcrPolicy.isUrduPass("urd"))
        assertFalse(PdfOcrPolicy.isUrduPass("ara+eng"))
        assertFalse(PdfOcrPolicy.isUrduPass("eng"))
    }

    @Test
    fun mergeReplacesUrduJunkWithConfidentEnglishAndKeepsRealUrdu() {
        val urduWord = OcrBox("خلیہ", 0, 0, 10, 10, 70f)
        val junkOverEnglish = OcrBox("ڈی", 20, 0, 40, 10, 40f)
        val dna = OcrBox("DNA", 20, 0, 40, 10, 92f)
        val lowConfidenceLatin = OcrBox("zx", 0, 0, 10, 10, 50f)
        val cell = OcrBox("cell", 50, 0, 70, 10, 90f)
        val merged = PdfOcrPolicy.mergeLatinWords(listOf(urduWord, junkOverEnglish), listOf(dna, lowConfidenceLatin, cell))
        assertEquals(setOf(urduWord, dna, cell), merged.toSet())
    }

    @Test
    fun mergeKeepsStrongerUrduAndPreservesShortValidLatinOrLayoutTokens() {
        val urdu = OcrBox("پاکستان", 0, 0, 10, 10, 95f)
        val weakerLatin = OcrBox("ab", 0, 0, 10, 10, 85f)
        val singleLetter = OcrBox("a.", 30, 0, 35, 10, 99f)
        val notLatin = OcrBox("یہ", 40, 0, 50, 10, 99f)
        assertEquals(listOf(singleLetter, urdu), PdfOcrPolicy.mergeLatinWords(listOf(urdu), listOf(weakerLatin, singleLetter, notLatin)))
        assertEquals(listOf(urdu), PdfOcrPolicy.mergeLatinWords(listOf(urdu), emptyList()))
    }

    @Test
    fun urduMergeKeepsUnicodeDigitsCombiningLatinAndPunctuatedIdentifiersRaw() {
        val tokens = listOf(
            OcrBox("A", 0, 0, 10, 15, 90f),
            OcrBox("A.", 12, 0, 25, 15, 90f),
            OcrBox("١٤٢٨", 27, 0, 55, 15, 90f),
            OcrBox("Imām", 57, 0, 90, 15, 90f),
            OcrBox("Laqa\u0304ni", 92, 0, 130, 15, 90f),
            OcrBox("A/A.", 132, 0, 165, 15, 90f),
        )

        assertEquals(tokens, PdfOcrPolicy.mergeLatinWords(emptyList(), tokens))
        assertTrue(PdfOcrPolicy.isMixedLatinOrLayoutToken("A"))
        assertTrue(PdfOcrPolicy.isMixedLatinOrLayoutToken("A."))
        assertTrue(PdfOcrPolicy.isMixedLatinOrLayoutToken("١٤٢٨"))
        assertTrue(PdfOcrPolicy.isMixedLatinOrLayoutToken("Imām"))
        assertTrue(PdfOcrPolicy.isMixedLatinOrLayoutToken("A/A."))
    }

    @Test
    fun mergeOrdersMixedLinesWithoutChangingBoxesOrConfidence() {
        val rightUrdu = OcrBox("پاکستان", 80, 0, 110, 20, 91f)
        val middleUrdu = OcrBox("اور", 45, 0, 70, 20, 88f)
        val leftEnglish = OcrBox("AI", 5, 0, 30, 20, 94f)

        val merged = PdfOcrPolicy.mergeLatinWords(listOf(rightUrdu, middleUrdu), listOf(leftEnglish))

        assertEquals(listOf(rightUrdu, middleUrdu, leftEnglish), merged)
        assertEquals(setOf(rightUrdu, middleUrdu, leftEnglish), merged.toSet())
        assertTrue(merged.all { it.right > it.left && it.confidence in 0f..100f })
    }

    @Test
    fun separatedArabicAndEnglishPassKeepsBothScriptsAndDropsCompetition() {
        val Arabic = OcrBox("التوحيد", 80, 24, 140, 44, 78f)
        val ArabicNeighbor = OcrBox("الحمد", 0, 24, 60, 44, 82f)
        val title = OcrBox("Jawhara", 10, 0, 70, 20, 92f)
        val translation = OcrBox("Upon", 10, 50, 50, 68, 88f)
        val competingLatin = OcrBox("Gall", 80, 24, 140, 44, 95f)
        val lowConfidenceLatin = OcrBox("noise", 160, 0, 200, 20, 64f)

        val merged = PdfOcrPolicy.mergeSeparatedArabicAndLatin(
            arabic = listOf(Arabic, ArabicNeighbor),
            english = listOf(title, translation, competingLatin, lowConfidenceLatin),
        )

        assertEquals(listOf(title, Arabic, ArabicNeighbor, translation), merged)
        assertTrue(merged.any { PdfOcrPolicy.containsArabicScript(it.text) })
        assertTrue(merged.any { PdfOcrPolicy.isLatinWord(it.text) })
    }

    @Test
    fun separatedPassUsesLineEvidenceToPreferRealEnglishOverArabicNoise() {
        val arabicNoise = listOf(
            OcrBox("عع", 0, 0, 20, 20, 24f),
            OcrBox("طم", 22, 0, 42, 20, 31f),
        )
        val englishLine = listOf(
            OcrBox("All", 0, 0, 28, 20, 96f),
            OcrBox("praise", 30, 0, 75, 20, 97f),
        )
        val merged = PdfOcrPolicy.mergeSeparatedArabicAndLatin(arabicNoise, englishLine)
        assertEquals(englishLine, merged)
    }

    @Test
    fun separatedPassKeepsGenuineArabicOverFalseLatinAndRetainsLayoutTokens() {
        val validArabic = OcrBox("الحمد", 0, 0, 40, 20, 20f)
        val weakArabic = OcrBox("ع", 50, 0, 60, 20, 19f)
        val genuineArabicNeighbor = OcrBox("لله", 42, 0, 78, 20, 84f)
        val genuineArabicThird = OcrBox("على", 82, 0, 118, 20, 82f)
        val falseLatin = OcrBox("Gall", 42, 0, 78, 20, 96f)
        val shortLatin = OcrBox("A", 0, 30, 10, 45, 99f)
        val punctuationOnly = OcrBox("...", 20, 30, 40, 45, 99f)
        val date = OcrBox("1428", 42, 30, 75, 45, 88f)
        val validLatin = OcrBox("Allah", 80, 30, 125, 45, 65f)

        val merged = PdfOcrPolicy.mergeSeparatedArabicAndLatin(
            arabic = listOf(validArabic, weakArabic, genuineArabicNeighbor, genuineArabicThird),
            english = listOf(falseLatin, shortLatin, punctuationOnly, date, validLatin),
        )

        assertEquals(listOf(genuineArabicThird, genuineArabicNeighbor, validArabic, shortLatin, punctuationOnly, date, validLatin), merged)
        assertFalse(merged.contains(falseLatin))
        assertFalse(merged.contains(weakArabic))
    }

    @Test
    fun separatedPassPreservesRtlOrderAfterCompetition() {
        val rightArabic = OcrBox("يمين", 80, 0, 120, 20, 88f)
        val leftArabic = OcrBox("يسار", 20, 0, 60, 20, 86f)
        val falseLatin = OcrBox("Gall", 80, 0, 120, 20, 96f)
        val merged = PdfOcrPolicy.mergeSeparatedArabicAndLatin(
            arabic = listOf(leftArabic, rightArabic),
            english = listOf(falseLatin),
        )
        assertEquals(listOf(rightArabic, leftArabic), merged)
    }

    @Test
    fun separatedPassRetainsUnicodeLatinTransliterationsButNotArabicMarks() {
        val imam = OcrBox("Imām", 0, 0, 40, 18, 92f)
        val decomposed = OcrBox("Laqa\u0304ni", 45, 0, 95, 18, 91f)
        val merged = PdfOcrPolicy.mergeSeparatedArabicAndLatin(emptyList(), listOf(imam, decomposed))

        assertEquals(listOf(imam, decomposed), merged)
        assertTrue(PdfOcrPolicy.isMixedLatinOrLayoutToken("Ibrāhīm"))
        assertTrue(PdfOcrPolicy.isMixedLatinOrLayoutToken("al-Laqa\u0304ni"))
        assertFalse(PdfOcrPolicy.isMixedLatinOrLayoutToken("a\u064e"))
    }

    @Test
    fun equalConfidenceIdenticalArabicAndLatinBoxesChooseOneDeterministicPrimary() {
        val arabic = OcrBox("نص", 10, 10, 50, 30, 80f)
        val latin = OcrBox("text", 10, 10, 50, 30, 80f)

        assertEquals(listOf(arabic), PdfOcrPolicy.mergeSeparatedArabicAndLatin(listOf(arabic), listOf(latin)))
        assertEquals(listOf(arabic), PdfOcrPolicy.mergeSeparatedArabicAndLatin(listOf(arabic), listOf(latin)))
    }

    @Test
    fun overlapIsMeasuredAgainstTheSmallerBox() {
        val big = OcrBox("x", 0, 0, 100, 10, 0f)
        val inside = OcrBox("y", 10, 0, 20, 10, 0f)
        val apart = OcrBox("z", 200, 0, 210, 10, 0f)
        assertEquals(1f, PdfOcrPolicy.overlapOfSmaller(big, inside), 0.001f)
        assertEquals(0f, PdfOcrPolicy.overlapOfSmaller(big, apart), 0.001f)
    }

    @Test
    fun lowConfidenceGuidanceIsBoundedToNonEmptyWeakCandidates() {
        assertFalse(PdfOcrPolicy.isLowConfidence(emptyList()))
        assertTrue(PdfOcrPolicy.isLowConfidence(listOf(OcrBox("نص", 0, 0, 20, 20, 40f))))
        assertFalse(PdfOcrPolicy.isLowConfidence(listOf(OcrBox("نص", 0, 0, 20, 20, 80f))))
        assertEquals(55f, PdfOcrPolicy.lowConfidenceThreshold(), 0f)
    }

    @Test
    fun weakForcedRetryCannotReplaceStrongerExistingOcr() {
        val existing = listOf(
            com.hashim.notepad.data.OcrWord("page", 0, "العربية", 0f, 0f, 50f, 20f, 94f),
            com.hashim.notepad.data.OcrWord("page", 1, "لغة", 55f, 0f, 90f, 20f, 92f),
        )
        val weakRetry = listOf(
            OcrBox("عع", 0, 0, 50, 20, 42f),
            OcrBox("لل", 55, 0, 90, 20, 38f),
        )
        val strongRetry = listOf(
            OcrBox("العربية", 0, 0, 50, 20, 97f),
            OcrBox("لغة", 55, 0, 90, 20, 95f),
            OcrBox("جميلة", 95, 0, 140, 20, 94f),
        )
        assertFalse(PdfOcrPolicy.shouldReplaceExistingOcr(existing, weakRetry, "ara+eng"))
        assertTrue(PdfOcrPolicy.shouldReplaceExistingOcr(existing, strongRetry, "ara+eng"))
    }

    @Test
    fun highConfidenceFragmentCannotReplaceExistingWordsWithWiderLineExtent() {
        val existing = listOf(
            com.hashim.notepad.data.OcrWord("page", 0, "العربية", 0f, 0f, 50f, 20f, 55f),
            com.hashim.notepad.data.OcrWord("page", 1, "لغة", 0f, 40f, 50f, 60f, 55f),
            com.hashim.notepad.data.OcrWord("page", 2, "جميلة", 0f, 80f, 50f, 100f, 55f),
        )
        val fragmentedRetry = listOf(
            OcrBox("العربية", 0, 0, 50, 20, 99f),
            OcrBox("لغة", 55, 0, 105, 20, 99f),
            OcrBox("جميلة", 110, 0, 160, 20, 99f),
            OcrBox("زيادة", 165, 0, 215, 20, 99f),
        )

        assertFalse(PdfOcrPolicy.shouldReplaceExistingOcr(existing, fragmentedRetry, "ara"))
    }

    @Test
    fun singleBlockRetryKeepsBaselineWhenItOmitsMostLines() {
        val automatic = listOf(
            OcrBox("سطر", 0, 0, 40, 15, 60f),
            OcrBox("ثان", 0, 30, 40, 45, 60f),
            OcrBox("ثالث", 0, 60, 40, 75, 60f),
        )
        val fragmented = listOf(
            OcrBox("سطر", 0, 0, 40, 15, 99f),
            OcrBox("ثان", 45, 0, 85, 15, 99f),
            OcrBox("ثالث", 90, 0, 130, 15, 99f),
            OcrBox("رابع", 135, 0, 175, 15, 99f),
        )

        assertFalse(PdfOcrPolicy.preferSingleBlock(automatic, fragmented))
    }

    @Test
    fun substantialEmbeddedTextIsNeverBlindlyReplaced() {
        val candidate = listOf(OcrBox("noise", 0, 0, 40, 20, 99f))
        assertFalse(PdfOcrPolicy.shouldPersistOverEmbeddedText("A usable embedded PDF text layer with context", candidate))
        assertTrue(PdfOcrPolicy.shouldPersistOverEmbeddedText("", candidate))
    }

    @Test
    fun strongEmbeddedTextWinsEvenWhenWeakExistingOcrWouldLoseToBetterCandidate() {
        val existing = listOf(
            com.hashim.notepad.data.OcrWord("page", 0, "weak", 0f, 0f, 40f, 20f, 30f),
        )
        val betterCandidate = listOf(
            OcrBox("clean", 0, 0, 40, 20, 99f),
            OcrBox("text", 45, 0, 80, 20, 99f),
        )
        assertFalse(
            PdfOcrWorker.shouldPersistCandidate(
                embeddedText = "A substantial embedded layer that is already usable for search",
                existingWords = existing,
                candidate = betterCandidate,
                language = "eng",
            ),
        )
    }

    @Test
    fun rtlLinePreservesInternalOrderOfContiguousLatinPhrase() {
        val leftArabic = OcrBox("يسار", 0, 0, 35, 20, 90f)
        val hello = OcrBox("Hello", 45, 0, 80, 20, 90f)
        val world = OcrBox("World", 84, 0, 120, 20, 90f)
        val rightArabic = OcrBox("يمين", 135, 0, 170, 20, 90f)

        assertEquals(
            listOf(rightArabic, hello, world, leftArabic),
            PdfOcrPolicy.orderForReading(listOf(leftArabic, world, rightArabic, hello)),
        )
    }
}
