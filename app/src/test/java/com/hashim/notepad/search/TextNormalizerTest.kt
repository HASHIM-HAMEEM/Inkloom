package com.hashim.notepad.search

import org.junit.Assert.assertEquals
import org.junit.Test

class TextNormalizerTest {
    @Test fun removesArabicDiacriticsAndFoldsLetters() {
        assertEquals("العربی", TextNormalizer.normalize("اَلْعَرَبِيُّ").text)
        assertEquals("ی ک", TextNormalizer.normalize("ي ك").text)
    }

    @Test fun foldsUrduAndFarsiVariants() {
        assertEquals("ه ه", TextNormalizer.normalize("ہ ھ").text)
        assertEquals("میخواهم", TextNormalizer.normalize("می\u200Cخواهم").text)
    }

    @Test fun foldsIndicDigitsAndEnglishCase() {
        assertEquals("0123456789", TextNormalizer.normalize("٠١٢٣٤٥٦٧٨٩").text)
        assertEquals("012", TextNormalizer.normalize("۰۱۲").text)
        assertEquals("the quick fox", TextNormalizer.normalize("THE   Quick Fox").text)
    }

    @Test fun mapsEveryNormalizedCharacterBackToItsOriginalCharacter() {
        val source = "اَلْعَرَبِي"
        val normalized = TextNormalizer.normalize(source)
        assertEquals("العربی", normalized.text)
        assertEquals(normalized.text.length, normalized.indexMap.size)
        assertEquals("اَلْعَرَبِي".filter { it !in "َِْ" }, buildString {
            normalized.indexMap.forEach { append(source[it]) }
        })
    }

    @Test fun appliesCompatibilityNormalizationAcrossCombiningCharacters() {
        assertEquals("café", TextNormalizer.normalize("cafe\u0301").text)
    }

    @Test fun removesPdfiumNulAndNormalizesArabicPresentationForms() {
        assertEquals("الربع", TextNormalizer.normalize("\u0000\uFE8D\uFEDF\uFEAE\uFE91\uFECC").text)
    }

    @Test fun arabicMatchRangeIncludesDiacriticsAndTatweelInSource() {
        val source = "مُحَمَّــــد"
        val normalized = TextNormalizer.normalize(source)
        val at = normalized.text.indexOf("محمد")

        val (start, end) = normalized.sourceRange(source, at, at + "محمد".length)

        assertEquals(0, start)
        assertEquals(source.length, end)
        assertEquals(source, source.substring(start, end))
    }

    @Test fun urduMatchRangeMapsFoldedYehAndKafToOriginalCharacters() {
        val source = "يــہ كِتاب"
        val normalized = TextNormalizer.normalize(source)
        val at = normalized.text.indexOf("یه کتاب")

        val (start, end) = normalized.sourceRange(source, at, at + "یه کتاب".length)

        assertEquals(0, start)
        assertEquals(source.length, end)
        assertEquals(source, source.substring(start, end))
    }
}
