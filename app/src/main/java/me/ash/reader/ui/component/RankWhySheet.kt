package me.ash.reader.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import me.ash.reader.domain.model.ranking.RankBreakdown
import me.ash.reader.domain.model.triage.GatePolicy
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * T16 (SPEC-TRIAGE-v1) — Explainable "Why?" ranking breakdown bottom sheet.
 * Displays each point component contributing to an article's "For you" rank.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RankWhySheet(
    title: String,
    feedName: String,
    feedWeight: Double,
    signal: Double?,
    facts: Double?,
    hype: Double?,
    storySize: Int,
    breakdown: RankBreakdown,
    onDismiss: () -> Unit,
    onOpenRankingSettings: (() -> Unit)? = null,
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
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Why this rank? (${signedPoints(breakdown.total)})",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                HelpTipButton(
                    title = "How to read this score",
                    body =
                        "Higher is better, and 0.00 is a brand-new, neutral article from a normal (1.0×) feed.\n\n" +
                            "• +1.00 point equals one freshness half-life (default 12 hours). A great article with +1.00 in quality ranks equal to an average article published 12 hours newer.\n" +
                            "• Freshness is negative because articles gradually lose points as they age—so a slightly negative total like -0.21 is totally normal for an average article a few hours old.\n" +
                            "• Unscored traits show \"no score\" and contribute 0.00.",
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Text(
                    text = "Higher is better · 0.00 = brand-new neutral post · each +1.00 pt buys one freshness half-life. Older posts drift negative.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            BreakdownRow("Source · $feedName (${"%.2f".format(feedWeight)}×)", breakdown.source)
            BreakdownRow("Signal · ${GatePolicy.scorePercent(signal)?.toString() ?: "no score"}", breakdown.signal)
            BreakdownRow("Facts · ${GatePolicy.scorePercent(facts)?.toString() ?: "no score"}", breakdown.facts)
            BreakdownRow("Hype · ${GatePolicy.scorePercent(hype)?.toString() ?: "no score"}", breakdown.hype)
            if (storySize > 1 || abs(breakdown.story) > 0.001) {
                BreakdownRow("Story · $storySize sources", breakdown.story)
            }
            BreakdownRow("Freshness · ${formatAge(breakdown.ageHours)}", breakdown.freshness)

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))
            BreakdownRow("Total rank", breakdown.total, bold = true)

            if (onOpenRankingSettings != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = {
                            onDismiss()
                            onOpenRankingSettings()
                        },
                    ) {
                        Text("Tune ranking weights")
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun BreakdownRow(
    label: String,
    points: Double,
    bold: Boolean = false,
) {
    val color =
        when {
            points > 0.05 -> MaterialTheme.colorScheme.primary
            points < -0.05 -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        Text(
            text = signedPoints(points),
            style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            color = color,
        )
    }
}

fun signedPoints(points: Double): String {
    val rounded = (points * 100.0).roundToInt() / 100.0
    return when {
        rounded > 0.0 -> "+%.2f".format(rounded)
        rounded < 0.0 -> "%.2f".format(rounded)
        else -> "0.00"
    }
}

private fun formatAge(ageHours: Double): String {
    val hrs = ageHours.roundToInt()
    return when {
        hrs < 1 -> "< 1h old"
        hrs < 48 -> "${hrs}h old"
        else -> "${hrs / 24}d old"
    }
}
