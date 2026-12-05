package me.ash.reader.ui.page.settings.aisummary

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import me.ash.reader.infrastructure.ai.AiCostOverview
import me.ash.reader.infrastructure.ai.OpenRouterDecisionsClient
import me.ash.reader.ui.component.HelpTipButton
import me.ash.reader.ui.component.base.RYSwitch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import me.ash.reader.R
import me.ash.reader.infrastructure.aisummary.AiSummarySettingsStore
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.ext.showToast

private const val PRESET_OPENAI = "https://api.openai.com/v1"
private const val PRESET_OLLAMA_LAN = "http://192.168.1.100:11434/v1"

/**
 * Settings → AI Summaries: OpenAI-compatible endpoint configuration.
 * Base URL + provider preset chips, masked API key (Android Keystore
 * encrypted at rest), model picker with a curated OpenRouter catalog,
 * a live connection probe, and explicit save with persistence feedback.
 */
@Composable
fun AiSummariesPage(
    viewModel: AiSummariesViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val baseUrl by viewModel.baseUrl.collectAsState()
    val model by viewModel.model.collectAsState()
    val apiKey by viewModel.apiKey.collectAsState()
    val monthlyBudgetInput by viewModel.monthlyBudgetInput.collectAsState()
    val useJevWhenOpenRouter by viewModel.useJevWhenOpenRouter.collectAsState()
    val loaded by viewModel.loaded.collectAsState()
    val testState by viewModel.testState.collectAsState()
    val jevTestState by viewModel.jevTestState.collectAsState()
    val costOverview by viewModel.costOverview.collectAsState()

    var showKey by remember { mutableStateOf(false) }
    var showRecommended by remember { mutableStateOf(false) }
    val savedToast = stringResource(R.string.ai_summary_saved)

    DisposableEffect(Unit) {
        onDispose { viewModel.flushBudgetOnLeave() }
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
                    DisplayText(text = stringResource(R.string.ai_summaries), desc = "")
                }
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = baseUrl,
                            enabled = loaded,
                            onValueChange = { viewModel.baseUrl.value = it },
                            label = { Text(stringResource(R.string.ai_summary_base_url)) },
                            singleLine = true,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip(
                                onClick = {
                                    viewModel.baseUrl.value =
                                        AiSummarySettingsStore.DEFAULT_BASE_URL
                                },
                                label = { Text("OpenRouter") },
                            )
                            AssistChip(
                                onClick = { viewModel.baseUrl.value = PRESET_OPENAI },
                                label = { Text("OpenAI") },
                            )
                            AssistChip(
                                onClick = { viewModel.baseUrl.value = PRESET_OLLAMA_LAN },
                                label = { Text("Ollama (LAN)") },
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = apiKey,
                            enabled = loaded,
                            onValueChange = { viewModel.apiKey.value = it },
                            label = { Text(stringResource(R.string.ai_summary_api_key)) },
                            singleLine = true,
                            visualTransformation =
                                if (showKey) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                            trailingIcon = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (apiKey.isNotEmpty()) {
                                        IconButton(
                                            onClick = { viewModel.apiKey.value = "" },
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription =
                                                    stringResource(R.string.ai_summary_clear_key),
                                            )
                                        }
                                    }
                                    IconButton(onClick = { showKey = !showKey }) {
                                        Icon(
                                            imageVector =
                                                if (showKey) {
                                                    Icons.Outlined.VisibilityOff
                                                } else {
                                                    Icons.Outlined.Visibility
                                                },
                                            contentDescription =
                                                stringResource(
                                                    if (showKey) {
                                                        R.string.ai_summary_hide_key
                                                    } else {
                                                        R.string.ai_summary_show_key
                                                    }
                                                ),
                                        )
                                    }
                                }
                            },
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.ai_summary_key_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = model,
                            enabled = loaded,
                            onValueChange = { viewModel.model.value = it },
                            label = { Text(stringResource(R.string.ai_summary_model)) },
                            singleLine = true,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        FilledTonalButton(onClick = { showRecommended = true }) {
                            Icon(
                                imageVector = Icons.Outlined.Psychology,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(stringResource(R.string.ai_summary_recommended_models))
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                        TestStatusCard(testState = testState)
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = { viewModel.testConnection() },
                            enabled = testState != AiSummaryTestState.Running,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (testState == AiSummaryTestState.Running) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(modifier = Modifier.size(8.dp))
                                Text(stringResource(R.string.ai_summary_testing))
                            } else {
                                Text(stringResource(R.string.ai_summary_test))
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = { viewModel.save { context.showToast(savedToast) } },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.save))
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(20.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.ai_triage_budget_section),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            HelpTipButton(
                                title = "What is Jev & the monthly budget?",
                                body =
                                    "Jev is a fast, specialized decision model on OpenRouter built for scoring articles instead of writing long text. " +
                                        "Because it only bills your article text once per call, scoring 1,000 articles usually costs under $0.10.\n\n" +
                                        "• Automatic fallback: If Jev is unavailable or you use another provider (like Ollama), FeedBucket falls back to your regular chat model.\n" +
                                        "• Monthly cap: Once estimated spend hits your USD budget, background triage pauses until next month. Summaries you tap manually still work.",
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = monthlyBudgetInput,
                            enabled = loaded,
                            onValueChange = { viewModel.monthlyBudgetInput.value = it },
                            label = { Text(stringResource(R.string.ai_triage_budget_label)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.ai_triage_budget_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = stringResource(R.string.ai_triage_use_jev),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.ai_triage_use_jev_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                            RYSwitch(activated = useJevWhenOpenRouter) {
                                viewModel.setUseJev(!useJevWhenOpenRouter)
                            }
                        }
                        if (OpenRouterDecisionsClient.isOpenRouterBaseUrl(baseUrl)) {
                            Spacer(modifier = Modifier.height(12.dp))
                            JevTestStatusCard(testState = jevTestState)
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { viewModel.testJevConnection() },
                                enabled = jevTestState != AiSummaryTestState.Running,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (jevTestState == AiSummaryTestState.Running) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(modifier = Modifier.size(8.dp))
                                    Text(stringResource(R.string.ai_triage_testing_jev))
                                } else {
                                    Text(stringResource(R.string.ai_triage_test_jev))
                                }
                            }
                        }
                        costOverview?.let { overview ->
                            Spacer(modifier = Modifier.height(16.dp))
                            CostOverviewCard(overview = overview)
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

    if (showRecommended) {
        RecommendedModelsDialog(
            onDismiss = { showRecommended = false },
            onPick = {
                viewModel.applyRecommendedModel(it)
                showRecommended = false
            },
        )
    }
}

@Composable
private fun TestStatusCard(testState: AiSummaryTestState) {
    when (testState) {
        AiSummaryTestState.Idle,
        AiSummaryTestState.Running -> Unit
        is AiSummaryTestState.Pass ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
            ) {
                Text(
                    modifier = Modifier.padding(16.dp),
                    text =
                        stringResource(
                            R.string.ai_summary_test_passed,
                            testState.model,
                            testState.latencyMs,
                        ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        is AiSummaryTestState.Fail ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.ai_summary_test_failed),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = testState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
    }
}

@Composable
private fun RecommendedModelsDialog(
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Psychology, contentDescription = null) },
        title = { Text(stringResource(R.string.ai_summary_recommended_models)) },
        text = {
            Column {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(recommendedModels, key = { it.id }) { entry ->
                        Column(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .clickable { onPick(entry.id) }
                                    .padding(vertical = 10.dp, horizontal = 4.dp)
                        ) {
                            Text(
                                text = entry.id,
                                style = MaterialTheme.typography.bodyLarge,
                                fontFamily = FontFamily.Monospace,
                            )
                            Text(
                                text = entry.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.ai_summary_recommended_models_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        },
    )
}

@Composable
private fun JevTestStatusCard(testState: AiSummaryTestState) {
    when (testState) {
        AiSummaryTestState.Idle,
        AiSummaryTestState.Running -> Unit
        is AiSummaryTestState.Pass ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
            ) {
                Text(
                    modifier = Modifier.padding(16.dp),
                    text =
                        stringResource(
                            R.string.ai_triage_jev_passed,
                            testState.model,
                            testState.latencyMs,
                        ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        is AiSummaryTestState.Fail -> TestStatusCard(testState = testState)
    }
}

@Composable
private fun CostOverviewCard(overview: AiCostOverview) {
    val progress =
        if (overview.budgetUsd > 0.0) {
            (overview.monthUsd / overview.budgetUsd).toFloat().coerceIn(0f, 1f)
        } else {
            1f
        }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.ai_triage_costs_today),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Text(
                        text = "$${"%.4f".format(overview.todayUsd)}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.ai_triage_costs_month),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Text(
                        text = "$${"%.4f".format(overview.monthUsd)} / $${"%.2f".format(overview.budgetUsd)}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(R.string.ai_triage_costs_forecast),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Text(
                        text = "$${"%.2f".format(overview.forecastMonthUsd)}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
            )
            if (overview.byStage.isEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.ai_triage_costs_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            } else {
                Spacer(modifier = Modifier.height(10.dp))
                overview.byStage.forEach { stage ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${stage.stage} (${stage.callCount})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "$${"%.4f".format(stage.costUsd)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}
