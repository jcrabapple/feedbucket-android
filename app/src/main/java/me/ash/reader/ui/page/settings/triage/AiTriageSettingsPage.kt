package me.ash.reader.ui.page.settings.triage

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import me.ash.reader.R
import me.ash.reader.infrastructure.preference.LocalFlowArticleListScores
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.RYSwitch
import me.ash.reader.ui.component.base.Subtitle
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.page.settings.SelectableSettingGroupItem
import me.ash.reader.ui.page.settings.SettingItem
import kotlin.math.roundToInt

/**
 * T5/T6/T8/T11 (SPEC-TRIAGE-v1) — Settings → Signal & Triage hub.
 */
@Composable
fun AiTriageSettingsPage(
    viewModel: AiTriageSettingsViewModel = hiltViewModel(),
    onBack: () -> Unit,
    navigateToAiEndpoint: () -> Unit,
    navigateToRanking: () -> Unit = {},
    navigateToTaste: () -> Unit = {},
    navigateToChecks: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.collectAsState()
    val interestsDraft by viewModel.interestsDraft.collectAsState()
    val fallbackModelDraft by viewModel.fallbackModelDraft.collectAsState()
    val loaded by viewModel.loaded.collectAsState()
    val listScoresPref = LocalFlowArticleListScores.current

    var thresholdSlider by remember(settings.gateThreshold) {
        mutableFloatStateOf(settings.gateThreshold.toFloat())
    }
    val savedToast = stringResource(R.string.ai_triage_saved)
    val queuedToast = stringResource(R.string.ai_triage_queued)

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
                    DisplayText(text = stringResource(R.string.ai_triage_title), desc = "")
                }

                // Master opt-in switch (T5)
                item {
                    SettingItem(
                        title = stringResource(R.string.ai_triage_enable),
                        desc = stringResource(R.string.ai_triage_enable_desc),
                        onClick = { viewModel.setTriageEnabled(!settings.triageEnabled) },
                    ) {
                        RYSwitch(activated = settings.triageEnabled) {
                            viewModel.setTriageEnabled(!settings.triageEnabled)
                        }
                    }
                    SelectableSettingGroupItem(
                        title = stringResource(R.string.ai_triage_endpoint_budget),
                        desc = stringResource(R.string.ai_triage_endpoint_budget_desc),
                        icon = Icons.Outlined.Psychology,
                        onClick = navigateToAiEndpoint,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                // Gate settings (T8)
                item {
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp))
                    Spacer(modifier = Modifier.height(16.dp))
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.ai_triage_gate_section),
                    )
                    SettingItem(
                        title = stringResource(R.string.ai_triage_gate_enable),
                        desc = stringResource(R.string.ai_triage_gate_enable_desc),
                        enabled = settings.triageEnabled,
                        onClick = { viewModel.setGateEnabled(!settings.gateEnabled) },
                    ) {
                        RYSwitch(
                            activated = settings.gateEnabled,
                            enable = settings.triageEnabled,
                        ) {
                            viewModel.setGateEnabled(!settings.gateEnabled)
                        }
                    }

                    Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                        Text(
                            text =
                                stringResource(
                                    R.string.ai_triage_gate_threshold,
                                    (thresholdSlider * 100f).roundToInt(),
                                ),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.ai_triage_gate_threshold_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        Slider(
                            value = thresholdSlider,
                            onValueChange = { thresholdSlider = it },
                            onValueChangeFinished = {
                                viewModel.setGateThreshold(thresholdSlider.toDouble())
                            },
                            valueRange = 0.05f..0.95f,
                            steps = 17,
                            enabled = settings.triageEnabled && settings.gateEnabled,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        val lineCount =
                            interestsDraft.lineSequence().map { it.trim() }.count { it.isNotEmpty() }
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = interestsDraft,
                            enabled = loaded,
                            onValueChange = { viewModel.interestsDraft.value = it },
                            label = {
                                Text(stringResource(R.string.ai_triage_interests_label, lineCount))
                            },
                            supportingText = {
                                Text(stringResource(R.string.ai_triage_interests_hint))
                            },
                            minLines = 3,
                            maxLines = 8,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = fallbackModelDraft,
                            enabled = loaded,
                            onValueChange = { viewModel.fallbackModelDraft.value = it },
                            label = { Text(stringResource(R.string.ai_triage_fallback_model)) },
                            supportingText = {
                                Text(stringResource(R.string.ai_triage_fallback_model_hint))
                            },
                            singleLine = true,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                viewModel.saveInterestsAndFallback { context.showToast(savedToast) }
                            },
                        ) {
                            Text(stringResource(R.string.save))
                        }
                        if (settings.triageEnabled) {
                            Spacer(modifier = Modifier.height(8.dp))
                            FilledTonalButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    viewModel.runTriageNow()
                                    context.showToast(queuedToast)
                                },
                            ) {
                                Text(stringResource(R.string.ai_triage_run_now))
                            }
                        }
                    }
                }

                // List visibility (T11) & background constraints (T9)
                item {
                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp))
                    Spacer(modifier = Modifier.height(16.dp))
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.ai_triage_display_background),
                    )
                    SettingItem(
                        title = stringResource(R.string.flow_article_list_scores),
                        desc = stringResource(R.string.flow_article_list_scores_desc),
                        onClick = { listScoresPref.toggle(context, scope) },
                    ) {
                        RYSwitch(activated = listScoresPref.value) {
                            listScoresPref.toggle(context, scope)
                        }
                    }
                    SettingItem(
                        title = stringResource(R.string.ai_triage_wifi_only),
                        desc = stringResource(R.string.ai_triage_wifi_only_desc),
                        onClick = { viewModel.setWifiOnly(!settings.triageWifiOnly) },
                    ) {
                        RYSwitch(activated = settings.triageWifiOnly) {
                            viewModel.setWifiOnly(!settings.triageWifiOnly)
                        }
                    }
                    SettingItem(
                        title = stringResource(R.string.ai_triage_charging_only),
                        onClick = { viewModel.setChargingOnly(!settings.triageChargingOnly) },
                    ) {
                        RYSwitch(activated = settings.triageChargingOnly) {
                            viewModel.setChargingOnly(!settings.triageChargingOnly)
                        }
                    }
                }

                // Story dedupe (Wave T6 controls)
                item {
                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp))
                    Spacer(modifier = Modifier.height(16.dp))
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.ai_triage_dedupe_section),
                    )
                    SettingItem(
                        title = stringResource(R.string.ai_triage_dedupe_enable),
                        desc = stringResource(R.string.ai_triage_dedupe_enable_desc),
                        enabled = settings.triageEnabled,
                        onClick = { viewModel.setDedupeEnabled(!settings.dedupeEnabled) },
                    ) {
                        RYSwitch(
                            activated = settings.dedupeEnabled,
                            enable = settings.triageEnabled,
                        ) {
                            viewModel.setDedupeEnabled(!settings.dedupeEnabled)
                        }
                    }
                    SettingItem(
                        title = stringResource(R.string.ai_triage_story_mark_siblings),
                        desc = stringResource(R.string.ai_triage_story_mark_siblings_desc),
                        enabled = settings.triageEnabled && settings.dedupeEnabled,
                        onClick = {
                            viewModel.setStoryMarkSiblingsRead(!settings.storyMarkSiblingsRead)
                        },
                    ) {
                        RYSwitch(
                            activated = settings.storyMarkSiblingsRead,
                            enable = settings.triageEnabled && settings.dedupeEnabled,
                        ) {
                            viewModel.setStoryMarkSiblingsRead(!settings.storyMarkSiblingsRead)
                        }
                    }
                }

                // Sub-pages: Ranking (T3), Taste (T4), Checks (T5)
                item {
                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    SelectableSettingGroupItem(
                        title = stringResource(R.string.ai_ranking_title),
                        desc = stringResource(R.string.ai_ranking_desc),
                        icon = Icons.Outlined.Tune,
                        onClick = navigateToRanking,
                    )
                    SelectableSettingGroupItem(
                        title = stringResource(R.string.ai_taste_title),
                        desc = stringResource(R.string.ai_taste_desc),
                        icon = Icons.Outlined.AutoAwesome,
                        onClick = navigateToTaste,
                    )
                    SelectableSettingGroupItem(
                        title = stringResource(R.string.ai_checks_title),
                        desc = stringResource(R.string.ai_checks_desc),
                        icon = Icons.Outlined.FactCheck,
                        onClick = navigateToChecks,
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Spacer(modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                }
            }
        },
    )
}
