package me.ash.reader.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.ash.reader.domain.model.triage.ArticleFeedback
import me.ash.reader.domain.model.triage.ArticleTriage

/**
 * T11/T12/T17/T22/T25 (SPEC-TRIAGE-v1) — friendly, self-explanatory triage
 * metadata & taste feedback card inside the Reader when AI Triage is enabled.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderTriageStrip(
    triage: ArticleTriage?,
    feedback: ArticleFeedback?,
    checkLabels: List<Pair<String, String>>,
    storySize: Int,
    rankTotal: Double?,
    isRescoring: Boolean,
    onVote: (Int, String?) -> Unit,
    onToggleLabel: (String) -> Unit,
    onOpenWhy: () -> Unit,
    onOpenStory: () -> Unit,
    onRescore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeVote = feedback?.vote ?: 0
    val activeReason = feedback?.voteReason
    val activeLabels =
        feedback?.labels
            ?.split(',')
            ?.map { it.trim().lowercase() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?: emptySet()
    var showAgreementTags by remember { mutableStateOf(activeLabels.isNotEmpty()) }

    val hasScores =
        triage != null && (triage.signal != null || triage.facts != null || triage.hype != null)

    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // Row 1: Named score bars (or "Score this article" CTA) + Help & Re-score
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BoxOrScores(
                    hasScores = hasScores,
                    triage = triage,
                    isRescoring = isRescoring,
                    onRescore = onRescore,
                    modifier = Modifier.weight(1f),
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (hasScores) {
                        IconButton(onClick = onRescore, enabled = !isRescoring) {
                            if (isRescoring) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = "Re-score article",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    HelpTipButton(
                        title = "Article scores & taste training",
                        body =
                            "Scores (0–100):\n" +
                                "• Signal: How useful, original, or worth reading it is (higher is better).\n" +
                                "• Facts: How much it relies on evidence or primary reporting (higher is better).\n" +
                                "• Hype: How clickbaity or promotional it feels (lower is better).\n\n" +
                                "Train your feed:\n" +
                                "• Tap \"More\" or \"Less\" to teach the AI your taste and gently adjust this feed's priority over time.\n" +
                                "• Tap \"Rank · Why?\" to see why this article ranked where it did (and adjust this feed's priority on the spot).",
                    )
                }
            }

            // Custom Check answers (shown as calm badges when present)
            if (checkLabels.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    checkLabels.forEach { (name, value) ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                text = "$name: $value",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            // Row 2: Clear labeled actions — More / Less taste buttons + Rank Why? + Sources
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FilterChip(
                    selected = activeVote == ArticleFeedback.VOTE_UP,
                    onClick = {
                        val next = if (activeVote == ArticleFeedback.VOTE_UP) 0 else ArticleFeedback.VOTE_UP
                        onVote(next, null)
                    },
                    leadingIcon = {
                        Icon(
                            imageVector =
                                if (activeVote == ArticleFeedback.VOTE_UP) Icons.Filled.ThumbUp
                                else Icons.Outlined.ThumbUp,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                    },
                    label = { Text("More like this", style = MaterialTheme.typography.labelSmall) },
                )
                FilterChip(
                    selected = activeVote == ArticleFeedback.VOTE_DOWN,
                    onClick = {
                        val next = if (activeVote == ArticleFeedback.VOTE_DOWN) 0 else ArticleFeedback.VOTE_DOWN
                        onVote(next, null)
                    },
                    leadingIcon = {
                        Icon(
                            imageVector =
                                if (activeVote == ArticleFeedback.VOTE_DOWN) Icons.Filled.ThumbDown
                                else Icons.Outlined.ThumbDown,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                    },
                    label = { Text("Less", style = MaterialTheme.typography.labelSmall) },
                )
                if (rankTotal != null) {
                    AssistChip(
                        onClick = onOpenWhy,
                        leadingIcon = {
                            Icon(
                                Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                        },
                        label = {
                            Text(
                                text = "Rank ${signedPoints(rankTotal)} · Why?",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                    )
                }
                if (storySize > 1) {
                    AssistChip(
                        onClick = onOpenStory,
                        label = {
                            Text(
                                text = "+${storySize - 1} sources",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                    )
                }
                if (hasScores) {
                    FilterChip(
                        selected = showAgreementTags || activeLabels.isNotEmpty(),
                        onClick = { showAgreementTags = !showAgreementTags },
                        label = {
                            Text(
                                text = "Rate AI",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                    )
                }
            }

            // Optional downvote reason chips (T17)
            if (activeVote == ArticleFeedback.VOTE_DOWN) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Why less like this? (optional)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
                Spacer(modifier = Modifier.height(2.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        ArticleFeedback.REASON_TOPIC to "Not my topic",
                        ArticleFeedback.REASON_SOURCE to "Noisy feed",
                        ArticleFeedback.REASON_CLICKBAIT to "Clickbait",
                    ).forEach { (key, label) ->
                        FilterChip(
                            selected = activeReason == key,
                            onClick = {
                                onVote(
                                    ArticleFeedback.VOTE_DOWN,
                                    if (activeReason == key) null else key,
                                )
                            },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }

            // Expandable AI accuracy self-labeling (keeps the strip uncluttered by default)
            if (showAgreementTags && hasScores) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "How would you describe this article? (tracks AI accuracy in Taste & Feedback)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
                Spacer(modifier = Modifier.height(2.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        ArticleFeedback.LABEL_SIGNAL to "High Signal",
                        ArticleFeedback.LABEL_FACTS to "Fact-driven",
                        ArticleFeedback.LABEL_HYPE to "Mostly Hype",
                    ).forEach { (key, label) ->
                        FilterChip(
                            selected = key in activeLabels,
                            onClick = { onToggleLabel(key) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxOrScores(
    hasScores: Boolean,
    triage: ArticleTriage?,
    isRescoring: Boolean,
    onRescore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        if (hasScores && triage != null) {
            TriageScoreBars(
                signal = triage.signal,
                facts = triage.facts,
                hype = triage.hype,
                labeled = true,
            )
        } else {
            AssistChip(
                onClick = onRescore,
                enabled = !isRescoring,
                leadingIcon = {
                    if (isRescoring) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                },
                label = {
                    Text(
                        text = if (isRescoring) "Scoring article…" else "Score this article now",
                        style = MaterialTheme.typography.labelMedium,
                    )
                },
            )
        }
    }
}
