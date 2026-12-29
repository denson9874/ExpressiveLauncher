/*
 * Copyright 2021, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences.components.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.PreferenceAdapter
import app.lawnchair.preferences.rememberTransformAdapter
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.components.layout.settingsSearchTarget
import app.lawnchair.ui.theme.LawnchairTheme
import app.lawnchair.ui.util.preview.PreferenceGroupPreviewContainer
import app.lawnchair.ui.util.preview.PreviewLawnchair
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.util.MSDLPlayerWrapper
import com.google.android.msdl.data.model.MSDLToken
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class SliderThreshold {
    START,
    END,
}

internal enum class SliderHapticOutcome {
    NONE,
    STEP_DISCRETE,
    STEP_CONTINUOUS,
    LIMIT_START,
    LIMIT_END,
}

internal data class SliderHapticDecision(
    val outcome: SliderHapticOutcome,
    val nextThreshold: SliderThreshold?,
    val nextLastHapticValue: Float,
    val scale: Float,
)

internal fun evaluateSliderHaptic(
    newValue: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    previousThreshold: SliderThreshold?,
    lastHapticValue: Float,
): SliderHapticDecision {
    val range = valueRange.endInclusive - valueRange.start
    val scale = if (range <= 0f) {
        1f
    } else {
        ((newValue - valueRange.start) / range).coerceIn(0f, 1f)
    }
    val threshold = when {
        newValue <= valueRange.start -> SliderThreshold.START
        newValue >= valueRange.endInclusive -> SliderThreshold.END
        else -> null
    }
    val snapped = snapSliderValue(valueRange.start, newValue, step)
    if (threshold != null) {
        val outcome = if (threshold != previousThreshold) {
            if (threshold == SliderThreshold.START) SliderHapticOutcome.LIMIT_START else SliderHapticOutcome.LIMIT_END
        } else {
            SliderHapticOutcome.NONE
        }
        return SliderHapticDecision(
            outcome = outcome,
            nextThreshold = threshold,
            nextLastHapticValue = snapped,
            scale = scale,
        )
    }
    if (step > 0f) {
        return if (abs(snapped - lastHapticValue) >= step * 0.5f) {
            SliderHapticDecision(
                outcome = SliderHapticOutcome.STEP_DISCRETE,
                nextThreshold = null,
                nextLastHapticValue = snapped,
                scale = scale,
            )
        } else {
            SliderHapticDecision(
                outcome = SliderHapticOutcome.NONE,
                nextThreshold = null,
                nextLastHapticValue = lastHapticValue,
                scale = scale,
            )
        }
    }
    val minContinuousDelta = if (range > 0f) range * 0.02f else 0f
    return if (abs(newValue - lastHapticValue) >= minContinuousDelta) {
        SliderHapticDecision(
            outcome = SliderHapticOutcome.STEP_CONTINUOUS,
            nextThreshold = null,
            nextLastHapticValue = newValue,
            scale = scale,
        )
    } else {
        SliderHapticDecision(
            outcome = SliderHapticOutcome.NONE,
            nextThreshold = null,
            nextLastHapticValue = lastHapticValue,
            scale = scale,
        )
    }
}

@Composable
fun SliderPreference(
    label: String,
    adapter: PreferenceAdapter<Int>,
    valueRange: ClosedRange<Int>,
    step: Int,
    showAsPercentage: Boolean = false,
    showUnit: String = "",
    enabled: Boolean = true,
    formatValue: ((Int) -> String)? = null,
) {
    val transformedAdapter = rememberTransformAdapter(
        adapter = adapter,
        transformGet = { it.toFloat() },
        transformSet = { it.roundToInt() },
    )
    val start = valueRange.start.toFloat()
    val endInclusive = valueRange.endInclusive.toFloat()
    SliderPreference(
        label = label,
        adapter = transformedAdapter,
        valueRange = start..endInclusive,
        step = step.toFloat(),
        showAsPercentage = showAsPercentage,
        showUnit = showUnit,
        enabled = enabled,
        formatValue = formatValue?.let { formatter -> { value -> formatter(value.roundToInt()) } },
    )
}

@Composable
fun SliderPreference(
    label: String,
    adapter: PreferenceAdapter<Float>,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    modifier: Modifier = Modifier,
    showAsPercentage: Boolean = false,
    showUnit: String = "",
    enabled: Boolean = true,
    formatValue: ((Float) -> String)? = null,
) {
    var adapterValue by adapter

    SliderPreference(
        label = label,
        value = adapterValue,
        onValueChangeFinished = { newValue ->
            adapterValue = newValue
        },
        valueRange = valueRange,
        step = step,
        modifier = modifier,
        showAsPercentage = showAsPercentage,
        showUnit = showUnit,
        enabled = enabled,
        formatValue = formatValue,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SliderPreference(
    label: String,
    value: Float,
    onValueChangeFinished: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    modifier: Modifier = Modifier,
    showAsPercentage: Boolean = false,
    showUnit: String = "",
    enabled: Boolean = true,
    formatValue: ((Float) -> String)? = null,
) {
    var sliderValue by remember { mutableFloatStateOf(value) }
    var thresholdReached by remember { mutableStateOf<SliderThreshold?>(null) }
    var lastHapticValue by remember { mutableFloatStateOf(snapSliderValue(valueRange.start, value, step)) }
    val mMSDLPlayerWrapper = MSDLPlayerWrapper.INSTANCE.get(LocalContext.current)

    DisposableEffect(value, step) {
        sliderValue = value
        thresholdReached = null
        lastHapticValue = snapSliderValue(valueRange.start, value, step)
        onDispose { }
    }

    PreferenceTemplate(
        title = {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = label,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )
                CompositionLocalProvider(
                    LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                    LocalTextStyle provides MaterialTheme.typography.bodyLarge.copy(
                        fontFeatureSettings = "tnum",
                    ),
                ) {
                    val value = snapSliderValue(valueRange.start, sliderValue, step)
                    val unitSuffix = if (showUnit.isNotEmpty()) " $showUnit" else ""
                    Text(
                        text = when {
                            formatValue != null -> formatValue(value)

                            showAsPercentage -> stringResource(
                                id = R.string.n_percent,
                                (value * 100).roundToInt(),
                            ) + unitSuffix

                            else -> value.roundToInt().toString() + unitSuffix
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        modifier = modifier.settingsSearchTarget(label),
        enabled = enabled,
        description = {
            Slider(
                value = sliderValue,
                onValueChange = { newValue ->
                    sliderValue = newValue
                    val decision = evaluateSliderHaptic(
                        newValue = newValue,
                        valueRange = valueRange,
                        step = step,
                        previousThreshold = thresholdReached,
                        lastHapticValue = lastHapticValue,
                    )
                    thresholdReached = decision.nextThreshold
                    lastHapticValue = decision.nextLastHapticValue
                    when (decision.outcome) {
                        SliderHapticOutcome.LIMIT_START,
                        SliderHapticOutcome.LIMIT_END,
                        -> mMSDLPlayerWrapper.playToken(MSDLToken.DRAG_THRESHOLD_INDICATOR_LIMIT)

                        SliderHapticOutcome.STEP_DISCRETE -> {
                            if (Utilities.ATLEAST_S) {
                                playScaledSliderHaptic(
                                    mMSDLPlayerWrapper,
                                    MSDLToken.DRAG_INDICATOR_DISCRETE,
                                    decision.scale,
                                )
                            } else {
                                mMSDLPlayerWrapper.playToken(MSDLToken.DRAG_INDICATOR_DISCRETE)
                            }
                        }

                        SliderHapticOutcome.STEP_CONTINUOUS -> {
                            if (Utilities.ATLEAST_S) {
                                playScaledSliderHaptic(
                                    mMSDLPlayerWrapper,
                                    MSDLToken.DRAG_INDICATOR_CONTINUOUS,
                                    decision.scale,
                                )
                            } else {
                                mMSDLPlayerWrapper.playToken(MSDLToken.DRAG_INDICATOR_CONTINUOUS)
                            }
                        }

                        SliderHapticOutcome.NONE -> Unit
                    }
                },
                onValueChangeFinished = { onValueChangeFinished(sliderValue) },
                valueRange = valueRange,
                steps = getSteps(valueRange, step),
                modifier = Modifier
                    .padding(top = 2.dp, bottom = 8.dp),
                enabled = enabled,
            )
        },
    )
}

fun getSteps(valueRange: ClosedFloatingPointRange<Float>, step: Float): Int {
    if (step == 0f) return 0
    val start = valueRange.start.toBigDecimal()
    val end = valueRange.endInclusive.toBigDecimal()
    val decimalSteps = (end - start) / step.toBigDecimal()
    val steps = decimalSteps.toInt()
    require(decimalSteps.compareTo(steps.toBigDecimal()) == 0) {
        "value range must be a multiple of step"
    }
    return steps - 1
}

fun snapSliderValue(start: Float, value: Float, step: Float): Float {
    if (step == 0f) return value
    val distance = value - start
    val stepsFromStart = (distance / step).roundToInt()
    val snappedDistance = stepsFromStart * step
    return start + snappedDistance
}

@PreviewLawnchair
@Composable
private fun SliderPreferencePreview(
    @PreviewParameter(SliderPreferencePreviewParameterProvider::class) sliderValue: Float,
) {
    LawnchairTheme {
        PreferenceGroupPreviewContainer {
            SliderPreference(
                label = "Label",
                value = sliderValue,
                onValueChangeFinished = {},
                valueRange = 0f..1f,
                step = 0.1f,
                showAsPercentage = true,
            )
        }
    }
}

private class SliderPreferencePreviewParameterProvider : PreviewParameterProvider<Float> {
    override val values = sequenceOf(0f, 0.25f, 0.5f, 0.75f, 1f)
}
