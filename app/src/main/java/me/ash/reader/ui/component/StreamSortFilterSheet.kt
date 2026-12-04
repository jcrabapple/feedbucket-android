package me.ash.reader.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.ash.reader.domain.model.ranking.ScoreBounds
import me.ash.reader.domain.model.ranking.StreamSortOrder
import me.ash.reader.domain.model.triage.TriagePrompts
import me.ash.reader.domain.model.triage.UserCheck
import me.ash.reader.ui.component.base.RYSelectionChip

/**
 * T15/T22 (SPEC-TRIAGE-v1) — Stream Sort & Score/Check Bounds modal sheet
 * opened from `FlowPage` when AI Triage is enabled.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun StreamSortFilterSheet(
    currentSort: StreamSortOrder,
    currentBounds: ScoreBounds,
    enabledChecks: List<UserCheck> = emptyList(),
    onSelectSort: (StreamSortOrder) -> Unit,
    onUpdateBounds: (ScoreBounds) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Sort & signal filters",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (currentSort != StreamSortOrder.DEFAULT || currentBounds.isActive) {
                    TextButton(onClick = onClearAll) {
                        Text("Reset")
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Sort order", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.outline)
                HelpTipButton(
                    title = "Sort orders explained",
                    body =
                        "• Chronological: Classic newest-first order.\n" +
                            "• For you: Blends your feed weights, Signal, Facts, low Hype, multi-source coverage, and freshness into one rank.\n" +
                            "• Most Signal: Highest utility & insight first.\n" +
                            "• Most Facts: Most evidence-backed & primary reporting first.\n" +
                            "• Least Hype: Calmest, least clickbaity articles first.",
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            val sortChoices =
                listOf(
                    StreamSortOrder.DEFAULT to "Chronological",
                    StreamSortOrder.FOR_YOU to "For you",
                    StreamSortOrder.SIGNAL to "Most Signal",
                    StreamSortOrder.FACTS to "Most Facts",
                    StreamSortOrder.LEAST_HYPE to "Least Hype",
                )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sortChoices.forEach { (order, label) ->
                    RYSelectionChip(
                        modifier = Modifier.heightIn(min = 48.dp),
                        content = label,
                        selected = currentSort == order,
                    ) {
                        onSelectSort(order)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Signal at least", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.outline)
                HelpTipButton(
                    title = "Score filters explained",
                    body =
                        "Scores run from 0 to 100:\n" +
                            "• Signal: Usefulness & originality (higher is better).\n" +
                            "• Facts: Evidence & primary reporting (higher is better).\n" +
                            "• Hype: Clickbait & promotional tone (lower is better—use \"≤ 25\" for calm reads only).\n\n" +
                            "Note: Turning on a score filter hides articles that haven't been scored yet.",
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            BoundChipRow(
                options = listOf(null to "Any", 0.25 to "25+", 0.50 to "50+", 0.75 to "75+"),
                selected = currentBounds.minSignal,
                onSelect = { onUpdateBounds(currentBounds.copy(minSignal = it)) },
            )

            Spacer(modifier = Modifier.height(12.dp))
            Text("Facts at least", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.outline)
            Spacer(modifier = Modifier.height(6.dp))
            BoundChipRow(
                options = listOf(null to "Any", 0.25 to "25+", 0.50 to "50+", 0.75 to "75+"),
                selected = currentBounds.minFacts,
                onSelect = { onUpdateBounds(currentBounds.copy(minFacts = it)) },
            )

            Spacer(modifier = Modifier.height(12.dp))
            Text("Hype at most", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.outline)
            Spacer(modifier = Modifier.height(6.dp))
            BoundChipRow(
                options = listOf(null to "Any", 0.75 to "≤ 75", 0.50 to "≤ 50", 0.25 to "≤ 25"),
                selected = currentBounds.maxHype,
                onSelect = { onUpdateBounds(currentBounds.copy(maxHype = it)) },
            )

            if (enabledChecks.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                Text("Custom checks", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.outline)
                Spacer(modifier = Modifier.height(6.dp))
                enabledChecks.forEach { check ->
                    Text(
                        text = check.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when (check.kind) {
                            UserCheck.KIND_YESNO -> {
                                val yesSelected = currentBounds.checkId == check.id && currentBounds.checkMin == 0.5
                                val noSelected = currentBounds.checkId == check.id && currentBounds.checkMax == 0.5
                                RYSelectionChip(
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    content = check.highLabel?.ifBlank { null } ?: "Yes",
                                    selected = yesSelected,
                                ) {
                                    onUpdateBounds(
                                        if (yesSelected) currentBounds.copy(checkId = null, checkMin = null, checkMax = null, checkChoiceIndex = null)
                                        else currentBounds.copy(checkId = check.id, checkMin = 0.5, checkMax = null, checkChoiceIndex = null)
                                    )
                                }
                                RYSelectionChip(
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    content = check.lowLabel?.ifBlank { null } ?: "No",
                                    selected = noSelected,
                                ) {
                                    onUpdateBounds(
                                        if (noSelected) currentBounds.copy(checkId = null, checkMin = null, checkMax = null, checkChoiceIndex = null)
                                        else currentBounds.copy(checkId = check.id, checkMin = null, checkMax = 0.5, checkChoiceIndex = null)
                                    )
                                }
                            }
                            UserCheck.KIND_SCALE -> {
                                val lowSelected = currentBounds.checkId == check.id && currentBounds.checkMax == 0.35
                                val highSelected = currentBounds.checkId == check.id && currentBounds.checkMin == 0.65
                                RYSelectionChip(
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    content = check.lowLabel?.ifBlank { null } ?: "Low",
                                    selected = lowSelected,
                                ) {
                                    onUpdateBounds(
                                        if (lowSelected) currentBounds.copy(checkId = null, checkMin = null, checkMax = null, checkChoiceIndex = null)
                                        else currentBounds.copy(checkId = check.id, checkMin = null, checkMax = 0.35, checkChoiceIndex = null)
                                    )
                                }
                                RYSelectionChip(
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    content = check.highLabel?.ifBlank { null } ?: "High",
                                    selected = highSelected,
                                ) {
                                    onUpdateBounds(
                                        if (highSelected) currentBounds.copy(checkId = null, checkMin = null, checkMax = null, checkChoiceIndex = null)
                                        else currentBounds.copy(checkId = check.id, checkMin = 0.65, checkMax = null, checkChoiceIndex = null)
                                    )
                                }
                            }
                            UserCheck.KIND_CHOICE -> {
                                TriagePrompts.parseCheckOptions(check).forEachIndexed { idx, optLabel ->
                                    val selected = currentBounds.checkId == check.id && currentBounds.checkChoiceIndex == idx
                                    RYSelectionChip(
                                        modifier = Modifier.heightIn(min = 48.dp),
                                        content = optLabel,
                                        selected = selected,
                                    ) {
                                        onUpdateBounds(
                                            if (selected) currentBounds.copy(checkId = null, checkMin = null, checkMax = null, checkChoiceIndex = null)
                                            else currentBounds.copy(checkId = check.id, checkMin = null, checkMax = null, checkChoiceIndex = idx)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoundChipRow(
    options: List<Pair<Double?, String>>,
    selected: Double?,
    onSelect: (Double?) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (value, label) ->
            RYSelectionChip(
                modifier = Modifier.heightIn(min = 48.dp),
                content = label,
                selected = selected == value,
            ) {
                onSelect(value)
            }
        }
    }
}
