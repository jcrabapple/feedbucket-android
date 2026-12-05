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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import me.ash.reader.ui.component.base.Subtitle
import kotlin.math.abs
import kotlin.math.roundToInt

private data class RankingPreset(
    val name: String,
    val subtitle: String,
    val source: Float,
    val signal: Float,
    val facts: Float,
    val hype: Float,
    val story: Float,
    val halfLifeHours: Int,
)

private val RANKING_PRESETS =
    listOf(
        RankingPreset(
            name = "Balanced",
            subtitle = "Everyday mix of quality and freshness (12h half-life)",
            source = 1.0f,
            signal = 1.0f,
            facts = 1.0f,
            hype = 1.0f,
            story = 1.0f,
            halfLifeHours = 12,
        ),
        RankingPreset(
            name = "Deep Reads",
            subtitle = "Essays & substantive analysis stay near the top for days",
            source = 1.0f,
            signal = 1.75f,
            facts = 1.5f,
            hype = 1.5f,
            story = 0.5f,
            halfLifeHours = 48,
        ),
        RankingPreset(
            name = "Breaking News",
            subtitle = "Fast-moving multi-source stories rise immediately",
            source = 1.0f,
            signal = 1.0f,
            facts = 1.5f,
            hype = 1.0f,
            story = 1.75f,
            halfLifeHours = 6,
        ),
        RankingPreset(
            name = "Calm (No Clickbait)",
            subtitle = "Strongly buries promotional fluff and hype",
            source = 1.25f,
            signal = 1.5f,
            facts = 1.25f,
            hype = 2.5f,
            story = 0.75f,
            halfLifeHours = 24,
        ),
    )

/** T15 (SPEC-TRIAGE-v1) — Settings → AI → For You Ranking presets, sliders & freshness half-life. */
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

    val activePreset =
        RANKING_PRESETS.firstOrNull { p ->
            abs(snapQuarter(source) - p.source) < 0.01 &&
                abs(snapQuarter(signal) - p.signal) < 0.01 &&
                abs(snapQuarter(facts) - p.facts) < 0.01 &&
                abs(snapQuarter(hype) - p.hype) < 0.01 &&
                abs(snapQuarter(story) - p.story) < 0.01 &&
                halfLife == p.halfLifeHours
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
                        Subtitle(text = "Quick presets")
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            RANKING_PRESETS.forEach { preset ->
                                FilterChip(
                                    selected = activePreset?.name == preset.name,
                                    onClick = {
                                        source = preset.source
                                        signal = preset.signal
                                        facts = preset.facts
                                        hype = preset.hype
                                        story = preset.story
                                        halfLife = preset.halfLifeHours
                                        persist()
                                    },
                                    label = { Text(preset.name) },
                                )
                            }
                        }
                        Text(
                            text = activePreset?.subtitle ?: "Custom mix — fine-tuned with the sliders below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(top = 4.dp),
                        )

                        Spacer(modifier = Modifier.height(16.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(16.dp))
                        Subtitle(text = "Fine-tune weights")
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Adjust how strongly each quality signal lifts or lowers an article in \"For you\" sort. Set any slider to Off (×0) to ignore it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        FactorSlider(
                            label = "Source weight",
                            hint = "Rewards feeds you gave a higher priority (and quiets lower-priority feeds).",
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
                            Text("Reset to Balanced defaults")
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
