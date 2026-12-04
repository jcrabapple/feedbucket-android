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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.ash.reader.domain.model.triage.ArticleFeedback
import me.ash.reader.domain.model.triage.ArticleTriage

/**
 * T11/T12/T17/T22/T25 (SPEC-TRIAGE-v1) — quiet, semantic triage metadata &
 * feedback strip rendered inside the Reader when AI Triage is enabled.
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

    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (triage != null && (triage.signal != null || triage.facts != null || triage.hype != null)) {
                        TriageScoreBars(
                            signal = triage.signal,
                            facts = triage.facts,
                            hype = triage.hype,
                        )
                    } else {
                        Text(
                            text = "Not scored yet",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                    HelpTipButton(
                        title = "Article scores & controls",
                        body =
                            "Score bars (0–100):\n" +
                                "• Bolt = Signal: How useful, original, or worth reading it is (higher is better).\n" +
                                "• Check = Facts: How much it relies on evidence or primary reporting (higher is better).\n" +
                                "• Megaphone = Hype: How clickbaity or promotional it feels (lower is better).\n\n" +
                                "Controls:\n" +
                                "• Thumbs up / down: Teaches the AI your taste and nudges this feed's weight over time.\n" +
                                "• Refresh icon: Re-scores this article now.\n" +
                                "• \"Why?\" chip: Shows how this article's For You rank was calculated.\n" +
                                "• Signal / Facts / Hype chips below: Optional tags to record what you actually thought, used to track AI agreement.",
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            val next = if (activeVote == ArticleFeedback.VOTE_UP) 0 else ArticleFeedback.VOTE_UP
                            onVote(next, null)
                        },
                    ) {
                        Icon(
                            imageVector =
                                if (activeVote == ArticleFeedback.VOTE_UP) Icons.Filled.ThumbUp
                                else Icons.Outlined.ThumbUp,
                            contentDescription = "More like this",
                            tint =
                                if (activeVote == ArticleFeedback.VOTE_UP) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            val next = if (activeVote == ArticleFeedback.VOTE_DOWN) 0 else ArticleFeedback.VOTE_DOWN
                            onVote(next, null)
                        },
                    ) {
                        Icon(
                            imageVector =
                                if (activeVote == ArticleFeedback.VOTE_DOWN) Icons.Filled.ThumbDown
                                else Icons.Outlined.ThumbDown,
                            contentDescription = "Less like this",
                            tint =
                                if (activeVote == ArticleFeedback.VOTE_DOWN) MaterialTheme.colorScheme.tertiary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onRescore, enabled = !isRescoring) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Re-score article",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // Optional downvote reason chips (T17)
            if (activeVote == ArticleFeedback.VOTE_DOWN) {
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        ArticleFeedback.REASON_TOPIC to "Not my topic",
                        ArticleFeedback.REASON_SOURCE to "Bad source",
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

            // Chips row: Why?, +N sources, custom checks, ground-truth labels
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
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
                        label = { Text("Why? ${signedPoints(rankTotal)}") },
                    )
                }
                if (storySize > 1) {
                    AssistChip(
                        onClick = onOpenStory,
                        label = { Text("+${storySize - 1} sources") },
                    )
                }
                checkLabels.forEach { (name, value) ->
                    AssistChip(
                        onClick = {},
                        label = { Text("$name: $value") },
                    )
                }
                listOf(
                    ArticleFeedback.LABEL_SIGNAL to "Signal",
                    ArticleFeedback.LABEL_FACTS to "Facts",
                    ArticleFeedback.LABEL_HYPE to "Hype",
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
