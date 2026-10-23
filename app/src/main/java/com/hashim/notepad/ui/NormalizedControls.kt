package com.hashim.notepad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Shared labeled slider for values that are stored in a domain range but edited through a
 * normalized 0..1 control. Keeping conversion here prevents individual popovers from drifting in
 * accessibility, hit-target and range behavior.
 */
@Composable
fun AppLabeledNormalizedSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    valueText: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val normalized = normalizedSliderFraction(value, valueRange)
    Column(
        modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = label
                stateDescription = valueText
            },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = NotePadTheme.tokens.ink2)
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = NotePadTheme.tokens.ink)
        }
        AppSlider(
            value = normalized,
            onValueChange = { fraction ->
                onValueChange(normalizedSliderValue(fraction, valueRange))
            },
            valueRange = 0f..1f,
            enabled = enabled,
            modifier = Modifier.semantics {
                contentDescription = "$label slider"
                stateDescription = valueText
            },
        )
    }
}

internal fun normalizedSliderFraction(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
): Float {
    val span = valueRange.endInclusive - valueRange.start
    if (span <= 0f || !span.isFinite()) return 0f
    return ((value - valueRange.start) / span).coerceIn(0f, 1f)
}

internal fun normalizedSliderValue(
    fraction: Float,
    valueRange: ClosedFloatingPointRange<Float>,
): Float {
    val span = valueRange.endInclusive - valueRange.start
    if (span <= 0f || !span.isFinite()) return valueRange.start
    return (valueRange.start + fraction.coerceIn(0f, 1f) * span).coerceIn(valueRange.start, valueRange.endInclusive)
}

internal fun normalizedSliderValueText(value: Float, suffix: String = ""): String =
    if (abs(value - value.toInt()) < 0.001f) "${value.toInt()}$suffix" else "%.1f%s".format(value, suffix)
