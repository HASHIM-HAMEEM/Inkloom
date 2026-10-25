package com.hashim.notepad.recognition

import com.google.mlkit.vision.digitalink.common.RecognitionCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class RecognitionCandidatePolicyTest {
    @Test
    fun lowerScoreWinsWithinTheSelectedLanguageAndTieRetainsModelOrder() {
        val first = InkRecognitionCandidate("first", 0.2f, "ar")
        val lowerCost = InkRecognitionCandidate("lower-cost", 0.1f, "ar")
        val tied = InkRecognitionCandidate("tied", 0.1f, "ar")

        assertSame(
            lowerCost,
            RecognitionCandidatePolicy.selectPrimary(
                listOf(RecognitionLanguageResult("ar", listOf(first, lowerCost, tied))),
                preferredLanguage = "ar",
            ),
        )
    }

    @Test
    fun preferredLanguageWinsWithoutComparingRawScoresAcrossModels() {
        val preferred = InkRecognitionCandidate("preferred", 0.9f, "ar")
        val fallback = InkRecognitionCandidate("fallback", 0.01f, "en")

        assertSame(
            preferred,
            RecognitionCandidatePolicy.selectPrimary(
                listOf(
                    RecognitionLanguageResult("en", listOf(fallback)),
                    RecognitionLanguageResult("ar", listOf(preferred)),
                ),
                preferredLanguage = "ar",
                fallbackLanguages = listOf("en"),
            ),
        )
    }

    @Test
    fun emptyPreferredBatchUsesOnlyTheExplicitFallback() {
        val fallback = InkRecognitionCandidate("fallback", 0.2f, "en")

        assertSame(
            fallback,
            RecognitionCandidatePolicy.selectPrimary(
                listOf(
                    RecognitionLanguageResult("ar", emptyList()),
                    RecognitionLanguageResult("en", listOf(fallback)),
                ),
                preferredLanguage = "ar",
                fallbackLanguages = listOf("en"),
            ),
        )
    }

    @Test
    fun allNullScoresKeepTheFirstCandidateAndDoNotDiscardNulls() {
        val first = InkRecognitionCandidate("first\u0301", null, "ur")
        val second = InkRecognitionCandidate("second", null, "ur")

        assertSame(
            first,
            RecognitionCandidatePolicy.selectPrimary(
                listOf(RecognitionLanguageResult("ur", listOf(first, second))),
                preferredLanguage = "ur",
            ),
        )
    }

    @Test
    fun mixedNullAndNumericScoresPreserveSdkRank() {
        val first = InkRecognitionCandidate("unscored first", null, "ar")
        val numeric = InkRecognitionCandidate("numeric", 0.1f, "ar")
        assertSame(first, RecognitionCandidatePolicy.selectPrimary(
            listOf(RecognitionLanguageResult("ar", listOf(first, numeric))), "ar"))
        val rankedFirst = InkRecognitionCandidate("ranked first", 0.9f, "ar")
        assertSame(rankedFirst, RecognitionCandidatePolicy.selectPrimary(
            listOf(RecognitionLanguageResult("ar", listOf(rankedFirst, numeric, first))), "ar"))
    }

    @Test
    fun nonFiniteScoresDoNotInventRankComparisons() {
        val first = InkRecognitionCandidate("first", Float.NaN, "en")
        assertSame(first, RecognitionCandidatePolicy.selectPrimary(
            listOf(RecognitionLanguageResult("en", listOf(first, InkRecognitionCandidate("second", 0.1f, "en")))), "en"))
    }

    @Test
    fun rawUnicodeAndDirectionAreNotTrimmedOrRewritten() {
        val text = "  مَرْحَبًا\u0301  "
        assertEquals("rtl", RecognitionCandidatePolicy.directionFor(text))
        assertEquals(text, InkRecognitionInterop.mapCandidates("ar", listOf(RecognitionCandidate(text))).single().text)
        assertNull(InkRecognitionInterop.mapCandidates("ar", listOf(RecognitionCandidate(text))).single().score)
    }
}
