package me.ash.reader.ui.page.settings.triage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import me.ash.reader.R
import me.ash.reader.infrastructure.preference.LocalFlowArticleListScores
import me.ash.reader.ui.component.HelpTipButton
import me.ash.reader.ui.component.SectionHeaderWithHelp
import me.ash.reader.ui.component.TriageGlossaryDialog
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.RYSwitch
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.page.settings.SelectableSettingGroupItem
import me.ash.reader.ui.page.settings.SettingItem
import kotlin.math.abs
import kotlin.math.roundToInt

private val SUGGESTED_TOPICS =
    listOf(
        "Programming & Software Engineering",
        "Linux & Open Source",
        "Cybersecurity & Privacy",
        "Self-Hosting & Homelab",
        "Android & Mobile",
        "AI & Machine Learning",
        "Science & Research",
        "Hardware & Gadgets",
    )

/**
 * T5/T6/T8/T11 (SPEC-TRIAGE-v1) — Settings → Signal & Triage hub.
 */
@OptIn(ExperimentalLayoutApi::class)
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val settings by viewModel.settings.collectAsState()
    val readiness by viewModel.readiness.collectAsState()
    val isScoringNow by viewModel.isScoringNow.collectAsState()
    val scoredUnread by viewModel.scoredUnreadCount.collectAsState()
    val waitingUnread by viewModel.waitingUnreadCount.collectAsState()
    val interestsDraft by viewModel.interestsDraft.collectAsState()
    val fallbackModelDraft by viewModel.fallbackModelDraft.collectAsState()
    val loaded by viewModel.loaded.collectAsState()
    val listScoresPref = LocalFlowArticleListScores.current

    var thresholdSlider by remember(settings.gateThreshold) {
        mutableFloatStateOf(settings.gateThreshold.toFloat())
    }
    var showGlossary by remember { mutableStateOf(false) }
    var showAdvancedModel by remember { mutableStateOf(false) }
    val queuedToast = stringResource(R.string.ai_triage_queued)

    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    viewModel.refreshReadiness()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.flushDraftsOnLeave()
        }
    }

    RYScaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        navigationIcon = {
            FeedbackIconButton(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = {
                    viewModel.flushDraftsOnLeave()
                    onBack()
                },
            )
        },
        actions = {
            FeedbackIconButton(
                imageVector = Icons.Outlined.HelpOutline,
                contentDescription = "How Signal & Triage works",
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = { showGlossary = true },
            )
        },
        content = {
            LazyColumn {
                item {
                    DisplayText(text = stringResource(R.string.ai_triage_title), desc = "")
                }

                // Live Readiness, Progress & Budget Status Card
                item {
                    TriageReadinessCard(
                        triageEnabled = settings.triageEnabled,
                        readiness = readiness,
                        isScoringNow = isScoringNow,
                        scoredUnread = scoredUnread,
                        waitingUnread = waitingUnread,
                        onOpenEndpoint = navigateToAiEndpoint,
                        onScoreNow = {
                            viewModel.runTriageNow()
                            context.showToast(queuedToast)
                        },
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                // Master opt-in switch (T5) & quick list-score display toggle (T11)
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
                    SettingItem(
                        title = stringResource(R.string.flow_article_list_scores),
                        desc = stringResource(R.string.flow_article_list_scores_desc),
                        onClick = { listScoresPref.toggle(context, scope) },
                    ) {
                        RYSwitch(activated = listScoresPref.value) {
                            listScoresPref.toggle(context, scope)
                        }
                    }
                }

                // Personalization tools right near the top for easy discovery
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp))
                    Spacer(modifier = Modifier.height(8.dp))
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
                }

                // Gate settings (T8) — with presets, auto-detected folder topics & auto-save
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp))
                    Spacer(modifier = Modifier.height(16.dp))
                    SectionHeaderWithHelp(
                        modifier = Modifier.padding(start = 24.dp, end = 12.dp),
                        title = stringResource(R.string.ai_triage_gate_section),
                        helpTitle = "What is the Relevance Gate?",
                        helpBody =
                            "When enabled, new articles are compared against your interests. " +
                                "Articles below your threshold are quietly moved out of your main unread list into the \"N filtered\" pill at the top of the stream.\n\n" +
                                "• Nothing is ever deleted—tap the \"filtered\" pill anytime to browse what was hidden.\n" +
                                "• Starred articles, search results, and feeds marked \"Always show\" never get filtered.\n" +
                                "• Leave the interests box blank if you want FeedBucket to use your feed folder names automatically.",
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text =
                                    stringResource(
                                        R.string.ai_triage_gate_threshold,
                                        (thresholdSlider * 100f).roundToInt(),
                                    ),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            HelpTipButton(
                                title = "Gate strictness threshold",
                                body =
                                    "Each article gets a relevance score from 0% to 100% against your interests.\n\n" +
                                        "• Relaxed (15%): Keeps almost everything; only drops obvious junk.\n" +
                                        "• Balanced (30%): Good everyday default.\n" +
                                        "• Focused (50%): Only articles clearly tied to your interests.\n" +
                                        "• Strict (70%): High-signal match only.\n\n" +
                                        "Changing this slider updates your list instantly at zero AI cost.",
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf(
                                0.15 to "Relaxed (15%)",
                                0.30 to "Balanced (30%)",
                                0.50 to "Focused (50%)",
                                0.70 to "Strict (70%)",
                            ).forEach { (preset, label) ->
                                FilterChip(
                                    selected = abs(thresholdSlider - preset.toFloat()) < 0.03f,
                                    enabled = settings.triageEnabled && settings.gateEnabled,
                                    onClick = {
                                        thresholdSlider = preset.toFloat()
                                        viewModel.setGateThreshold(preset)
                                    },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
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
                        val currentLines =
                            interestsDraft
                                .lineSequence()
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .toList()
                        val currentLower = currentLines.map { it.lowercase() }.toSet()

                        // Show reassuring auto-detected folder banner when interests box is empty
                        if (currentLines.isEmpty() && readiness.autoDetectedTopics.isNotEmpty()) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text =
                                            "Using your feed folders & tags automatically: " +
                                                readiness.autoDetectedTopics.take(6).joinToString(", ") +
                                                if (readiness.autoDetectedTopics.size > 6) "…" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    AssistChip(
                                        onClick = { viewModel.importDetectedTopics() },
                                        label = { Text("+ Copy folders into my custom list") },
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = interestsDraft,
                            enabled = loaded,
                            onValueChange = { viewModel.interestsDraft.value = it },
                            label = {
                                Text(stringResource(R.string.ai_triage_interests_label, currentLines.size))
                            },
                            placeholder = {
                                Text("e.g.\nAndroid development\nLinux & self-hosting\nSecurity research")
                            },
                            supportingText = {
                                Text("One topic per line · Saved automatically as you type.")
                            },
                            minLines = 3,
                            maxLines = 8,
                        )

                        val availableSuggestions =
                            (readiness.autoDetectedTopics + SUGGESTED_TOPICS)
                                .distinctBy { it.lowercase() }
                                .filter { it.lowercase() !in currentLower }
                                .take(6)

                        if (availableSuggestions.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Tap to add topics:",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.outline,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                availableSuggestions.forEach { topic ->
                                    AssistChip(
                                        onClick = { viewModel.addInterestTopic(topic) },
                                        label = { Text("+ $topic", style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(
                            onClick = { showAdvancedModel = !showAdvancedModel },
                        ) {
                            Icon(
                                imageVector =
                                    if (showAdvancedModel) Icons.Outlined.ExpandLess
                                    else Icons.Outlined.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Advanced: fallback model override")
                        }
                        if (showAdvancedModel || fallbackModelDraft.isNotBlank()) {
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
                        }
                    }
                }

                // Story dedupe (Wave T6 controls)
                item {
                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp))
                    Spacer(modifier = Modifier.height(16.dp))
                    SectionHeaderWithHelp(
                        modifier = Modifier.padding(start = 24.dp, end = 12.dp),
                        title = stringResource(R.string.ai_triage_dedupe_section),
                        helpTitle = "How Story clustering works",
                        helpBody =
                            "When multiple feeds report on the same event (or link to the same URL), FeedBucket collapses them into a single card with a \"+N sources\" chip.\n\n" +
                                "• Tap the \"+N sources\" chip to see every source in chronological order.\n" +
                                "• Tap \"Split\" on any article to pull it back out as its own card—nothing is deleted.\n" +
                                "• Stories covered by multiple feeds also get a small boost in \"For you\" sort.",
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

                // Background constraints (T9)
                item {
                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp))
                    Spacer(modifier = Modifier.height(16.dp))
                    SectionHeaderWithHelp(
                        modifier = Modifier.padding(start = 24.dp, end = 12.dp),
                        title = stringResource(R.string.ai_triage_display_background),
                        helpTitle = "Background triage sync",
                        helpBody =
                            "FeedBucket scores new articles automatically after feeds sync, within your monthly USD budget.\n\n" +
                                "Turn on Wi-Fi only or Charging only if you want automatic background scoring to wait until you're on Wi-Fi or plugged in. " +
                                "Tapping \"Score unread now\" at the top always runs right away.",
                    )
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
                    Spacer(modifier = Modifier.height(24.dp))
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
private fun TriageReadinessCard(
    triageEnabled: Boolean,
    readiness: TriageReadinessState,
    isScoringNow: Boolean,
    scoredUnread: Int,
    waitingUnread: Int,
    onOpenEndpoint: () -> Unit,
    onScoreNow: () -> Unit,
) {
    if (!readiness.checked) return

    if (!readiness.endpointReady) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.tertiaryContainer,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = "Connect an AI key to start scoring",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Signal & Triage uses OpenRouter's Jev model (usually under $0.10 per 1,000 articles) or your own AI endpoint.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onOpenEndpoint,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Set up OpenRouter / AI key")
                }
            }
        }
        return
    }

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(
                        text = readiness.providerLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = "$${"%.2f".format(readiness.monthUsd)} / $${"%.2f".format(readiness.budgetUsd)} mo",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            if (isScoringNow) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = "Scoring unread articles… ($scoredUnread scored so far)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                val statusText =
                    when {
                        !triageEnabled -> "Turn on \"Enable AI triage\" below to begin scoring new articles."
                        waitingUnread > 0 -> "$scoredUnread unread scored · $waitingUnread recent unread ready to score"
                        scoredUnread > 0 -> "$scoredUnread unread articles scored and ready"
                        else -> "All caught up — new articles will be scored automatically on sync."
                    }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (triageEnabled) {
                    FilledTonalButton(
                        onClick = onScoreNow,
                        enabled = !isScoringNow,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (isScoringNow) "Scoring…" else "Score unread now")
                    }
                }
                OutlinedButton(
                    onClick = onOpenEndpoint,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Key & budget")
                }
            }
        }
    }
}
