package me.ash.reader.ui.page.settings.triage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import me.ash.reader.R
import me.ash.reader.infrastructure.ai.AiTriageSettings
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.RYSelectionChip
import me.ash.reader.ui.component.base.Subtitle
import kotlin.math.roundToInt

/** T15 (SPEC-TRIAGE-v1) — Settings → AI → For You Ranking sliders & freshness half-life. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiRankingSettingsPage(
    viewModel: AiRankingSettingsViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val settings by viewModel.settings.collectAsState()

    var source by remember(settings.rankingSourceFactor) { mutableFloatStateOf(settings.rankingSourceFactor.toFloat()) }
    var signal by remember(settings.rankingSignalFactor) { mutableFloatStateOf(settings.rankingSignalFactor.toFloat()) }
    var facts by remember(settings.rankingFactsFactor) { mutableFloatStateOf(settings.rankingFactsFactor.toFloat()) }
    var hype by remember(settings.rankingHypeFactor) { mutableFloatStateOf(settings.rankingHypeFactor.toFloat()) }
    var story by remember(settings.rankingStoryFactor) { mutableFloatStateOf(settings.rankingStoryFactor.toFloat()) }
    var halfLife by remember(settings.rankingHalfLifeHours) { mutableIntStateOf(settings.rankingHalfLifeHours) }

    fun persist() {
        viewModel.save(
            sourceFactor = snapQuarter(source),
            signalFactor = snapQuarter(signal),
            factsFactor = snapQuarter(facts),
            hypeFactor = snapQuarter(hype),
            storyFactor = snapQuarter(story),
            halfLifeHours = halfLife,
        )
    }

    RYScaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        navigationIcon = {
            FeedbackIconButton(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onBack,
            )
        },
        content = {
            LazyColumn {
                item {
                    DisplayText(text = stringResource(R.string.ai_ranking_title), desc = "")
                }
                item {
                    Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                        Text(
                            text = "Each factor scales how many points a part contributes to For You. +1 point equals one freshness half-life.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        FactorSlider("Source weight", source, { source = it }, ::persist)
                        FactorSlider("Signal score", signal, { signal = it }, ::persist)
                        FactorSlider("Facts score", facts, { facts = it }, ::persist)
                        FactorSlider("Low Hype bonus", hype, { hype = it }, ::persist)
                        FactorSlider("Multi-source story coverage", story, { story = it }, ::persist)

                        Spacer(modifier = Modifier.height(16.dp))
                        Subtitle(text = "Freshness half-life")
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AiTriageSettings.HALF_LIFE_PRESETS.forEach { hrs ->
                                RYSelectionChip(
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    content = formatHalfLife(hrs),
                                    selected = halfLife == hrs,
                                ) {
                                    halfLife = hrs
                                    persist()
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.resetDefaults() },
                        ) {
                            Text("Reset to defaults")
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }
                item {
                    Spacer(modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                }
            }
        },
    )
}

@Composable
private fun FactorSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onFinished: () -> Unit,
) {
    val snapped = snapQuarter(value)
    val valueText = if (snapped == 0.0) "Off" else "×%.2f".format(snapped).trimEnd('0').trimEnd('.')
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(
            text = "$label · $valueText",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onFinished,
            valueRange = 0f..3f,
            steps = 11, // 0.25 increments
        )
    }
}

private fun snapQuarter(value: Float): Double = (value * 4f).roundToInt() / 4.0

private fun formatHalfLife(hours: Int): String =
    when {
        hours < 24 -> "${hours}h"
        hours == 24 -> "1 day"
        hours == 168 -> "1 week"
        else -> "${hours / 24} days"
    }
