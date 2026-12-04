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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import me.ash.reader.R
import me.ash.reader.domain.model.triage.UserCheck
import me.ash.reader.domain.service.UserCheckService
import me.ash.reader.ui.component.HelpTipButton
import me.ash.reader.ui.component.SectionHeaderWithHelp
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.RYSelectionChip
import me.ash.reader.ui.component.base.RYSwitch
import me.ash.reader.ui.component.base.Subtitle

/** T20/T22 (SPEC-TRIAGE-v1) — Settings → AI → Custom Checks page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiChecksSettingsPage(
    viewModel: AiChecksSettingsViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val checks by viewModel.checks.collectAsState()
    val previewState by viewModel.previewState.collectAsState()
    val error by viewModel.error.collectAsState()
    var showCreateDialog by remember { mutableStateOf(false) }
    var showChecksHelp by remember { mutableStateOf(false) }

    val templates = remember { UserCheckService.starterTemplates() }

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
                contentDescription = "How Custom Checks work",
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = { showChecksHelp = true },
            )
        },
        content = {
            LazyColumn {
                item {
                    DisplayText(text = stringResource(R.string.ai_checks_title), desc = "")
                }
                item {
                    Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                        Text(
                            text = "Ask up to ${UserCheck.MAX_CHECKS} custom questions per article. Checks ride on the same Jev call (~40–160 tokens each).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        if (!error.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = error!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = checks.size < UserCheck.MAX_CHECKS,
                            onClick = {
                                viewModel.resetPreview()
                                showCreateDialog = true
                            },
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("New custom check (${checks.size}/${UserCheck.MAX_CHECKS})")
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        SectionHeaderWithHelp(
                            title = "Starter templates",
                            helpTitle = "What are Custom Checks?",
                            helpBody =
                                "Custom Checks let you ask your own questions about every article—for example, \"Is this primary reporting?\" or \"How deep is this technically?\".\n\n" +
                                    "• Yes/No: Simple true/false answer.\n" +
                                    "• Scale: Low-to-high rating.\n" +
                                    "• Choice: Picks one label from your comma-separated options.\n\n" +
                                    "Checks run inside the same scoring call so they add almost zero cost, and you can filter your article list by any check in the Sort & Filter sheet.",
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            templates.forEach { tpl ->
                                val exists = checks.any { it.name.equals(tpl.name, ignoreCase = true) }
                                AssistChip(
                                    onClick = { if (!exists) viewModel.addTemplate(tpl) },
                                    enabled = !exists && checks.size < UserCheck.MAX_CHECKS,
                                    label = { Text(if (exists) "${tpl.name} ✓" else "+ ${tpl.name}") },
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }

                if (checks.isNotEmpty()) {
                    item {
                        Subtitle(
                            text = "Your checks",
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                        )
                    }
                    items(checks, key = { it.id }) { check ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${check.name} (${check.kind})",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = check.question,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                RYSwitch(activated = check.enabled) {
                                    viewModel.toggleEnabled(check)
                                }
                                IconButton(onClick = { viewModel.deleteCheck(check.id) }) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Delete check ${check.name}",
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(24.dp))
                    Spacer(modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                }
            }
        },
    )

    if (showCreateDialog) {
        CreateCheckDialog(
            previewState = previewState,
            onPreview = { name, kind, question, low, high, levels, opts ->
                viewModel.previewDraft(name, kind, question, low, high, levels, opts)
            },
            onSave = { name, kind, question, low, high, levels, opts, colors ->
                viewModel.saveCustomCheck(name, kind, question, low, high, levels, opts, colors) {
                    showCreateDialog = false
                }
            },
            onDismiss = { showCreateDialog = false },
        )
    }

    if (showChecksHelp) {
        AlertDialog(
            onDismissRequest = { showChecksHelp = false },
            title = { Text("How Custom Checks work") },
            text = {
                Text(
                    text =
                        "Ask up to ${UserCheck.MAX_CHECKS} personal questions on every scored article.\n\n" +
                            "• Yes/No: e.g. \"Contains original code or benchmarks?\"\n" +
                            "• Scale: e.g. \"How beginner-friendly vs. advanced is this?\"\n" +
                            "• Choice: e.g. \"News, Tutorial, Opinion, Release\"\n\n" +
                            "Tip: Use \"Try on 10 recent articles\" before saving to verify the AI answers your question the way you expect.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = { showChecksHelp = false }) { Text("Got it") }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateCheckDialog(
    previewState: CheckPreviewUiState,
    onPreview: (String, String, String, String, String, Int, String) -> Unit,
    onSave: (String, String, String, String, String, Int, String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(UserCheck.KIND_YESNO) }
    var question by remember { mutableStateOf("") }
    var lowLabel by remember { mutableStateOf("No") }
    var highLabel by remember { mutableStateOf("Yes") }
    var levels by remember { mutableIntStateOf(5) }
    var optionsCsv by remember { mutableStateOf("") }
    var colorScheme by remember { mutableStateOf(UserCheck.COLOR_HIGH_GOOD) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New custom check") },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                item {
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name") },
                        singleLine = true,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Answer format",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        HelpTipButton(
                            title = "Check answer formats",
                            body =
                                "• Yes/No: Best for clear binary questions (e.g., \"Has a security CVE?\").\n" +
                                    "• Scale: Best for degrees from Low to High (e.g., \"Depth: Brief → Deep dive\").\n" +
                                    "• Choice: Best for categories (provide 2–8 comma-separated options).",
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            UserCheck.KIND_YESNO to "Yes/No",
                            UserCheck.KIND_SCALE to "Scale",
                            UserCheck.KIND_CHOICE to "Choice",
                        ).forEach { (k, label) ->
                            RYSelectionChip(content = label, selected = kind == k) { kind = k }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = question,
                        onValueChange = { question = it },
                        label = { Text("Question") },
                        minLines = 2,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    if (kind == UserCheck.KIND_CHOICE) {
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = optionsCsv,
                            onValueChange = { optionsCsv = it },
                            label = { Text("Options (comma-separated, 2–8)") },
                            singleLine = true,
                        )
                    } else {
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = lowLabel,
                            onValueChange = { lowLabel = it },
                            label = { Text("Low / No label") },
                            singleLine = true,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = highLabel,
                            onValueChange = { highLabel = it },
                            label = { Text("High / Yes label") },
                            singleLine = true,
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = question.isNotBlank() && previewState != CheckPreviewUiState.Running,
                        onClick = { onPreview(name, kind, question, lowLabel, highLabel, levels, optionsCsv) },
                    ) {
                        if (previewState == CheckPreviewUiState.Running) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("Running preview…")
                        } else {
                            Text("Try on 10 recent articles")
                        }
                    }
                    when (previewState) {
                        is CheckPreviewUiState.Error -> {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = previewState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        is CheckPreviewUiState.Result -> {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Preview (${previewState.model} · $${"%.5f".format(previewState.costUsd)}):",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                            previewState.items.forEach { item ->
                                Text(
                                    text = "• ${item.title.take(42)} → ${item.answerLabel}",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(vertical = 2.dp),
                                )
                            }
                        }
                        else -> Unit
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && question.isNotBlank(),
                onClick = { onSave(name, kind, question, lowLabel, highLabel, levels, optionsCsv, colorScheme) },
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
