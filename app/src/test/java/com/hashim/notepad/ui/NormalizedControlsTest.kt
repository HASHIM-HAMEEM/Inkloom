package com.hashim.notepad.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class NormalizedControlsTest {
    @Test fun fractionMapsDomainRangeToZeroOne() {
        assertEquals(0f, normalizedSliderFraction(1f, 1f..10f), 0.0001f)
        assertEquals(0.5f, normalizedSliderFraction(5.5f, 1f..10f), 0.0001f)
        assertEquals(1f, normalizedSliderFraction(10f, 1f..10f), 0.0001f)
    }

    @Test fun valueClampsNormalizedInputToDomainRange() {
        assertEquals(0.1f, normalizedSliderValue(-1f, 0.1f..1f), 0.0001f)
        assertEquals(0.55f, normalizedSliderValue(0.5f, 0.1f..1f), 0.0001f)
        assertEquals(1f, normalizedSliderValue(2f, 0.1f..1f), 0.0001f)
    }
}
