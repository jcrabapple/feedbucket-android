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
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import me.ash.reader.R
import me.ash.reader.infrastructure.ai.AiTriageSettings
import me.ash.reader.ui.component.SectionHeaderWithHelp
import me.ash.reader.ui.component.TriageGlossaryDialog
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.RYSelectionChip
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
    var showGlossary by remember { mutableStateOf(false) }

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
        actions = {
            FeedbackIconButton(
                imageVector = Icons.Outlined.HelpOutline,
                contentDescription = "How ranking works",
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = { showGlossary = true },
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
                            text = "Adjust how strongly each quality signal lifts or lowers an article in \"For you\" sort. Set any slider to Off (×0) to ignore it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        FactorSlider(
                            label = "Source weight",
                            hint = "Rewards feeds you gave a higher weight (and quiets lower-weighted feeds).",
                            value = source,
                            onValueChange = { source = it },
                            onFinished = ::persist,
                        )
                        FactorSlider(
                            label = "Signal score",
                            hint = "Lifts insightful, original, and practical articles.",
                            value = signal,
                            onValueChange = { signal = it },
                            onFinished = ::persist,
                        )
                        FactorSlider(
                            label = "Facts score",
                            hint = "Lifts evidence-backed, data-driven, and primary reporting.",
                            value = facts,
                            onValueChange = { facts = it },
                            onFinished = ::persist,
                        )
                        FactorSlider(
                            label = "Low Hype bonus",
                            hint = "Lifts calm reporting and pushes clickbait or promotional fluff down.",
                            value = hype,
                            onValueChange = { hype = it },
                            onFinished = ::persist,
                        )
                        FactorSlider(
                            label = "Multi-source story coverage",
                            hint = "Gives a gentle boost when several of your feeds cover the same story.",
                            value = story,
                            onValueChange = { story = it },
                            onFinished = ::persist,
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                        SectionHeaderWithHelp(
                            title = "Freshness half-life",
                            helpTitle = "What is freshness half-life?",
                            helpBody =
                                "Controls how quickly articles lose points as they get older.\n\n" +
                                    "Every +1.00 point of quality is worth one half-life of age:\n" +
                                    "• Shorter (6h–12h): Best for fast-moving news—fresh posts rise quickly.\n" +
                                    "• Longer (1–3 days): Best for essays and blogs—great pieces stay near the top even if they're a couple days old.",
                        )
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

    if (showGlossary) {
        TriageGlossaryDialog(onDismiss = { showGlossary = false })
    }
}

@Composable
private fun FactorSlider(
    label: String,
    hint: String,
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
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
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
