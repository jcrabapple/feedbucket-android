package me.ash.reader.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
 * T16 (SPEC-TRIAGE-v1) — Explainable "Why?" ranking breakdown bottom sheet,
 * with a plain-English takeaway and inline one-tap feed priority adjustment.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    onChangeFeedWeight: ((Double) -> Unit)? = null,
    onOpenRankingSettings: (() -> Unit)? = null,
) {
    val takeaway =
        plainEnglishTakeaway(
            feedWeight = feedWeight,
            signal = signal,
            facts = facts,
            hype = hype,
            storySize = storySize,
            breakdown = breakdown,
        )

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
                    text = "For You Rank: ${signedPoints(breakdown.total)}",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                HelpTipButton(
                    title = "How to read this score",
                    body =
                        "Higher is better, and 0.00 is a brand-new, neutral article from a normal (1.0×) feed.\n\n" +
                            "• +1.00 point equals one freshness half-life (default 12 hours). A great article with +1.00 in quality ranks equal to an average article published 12 hours newer.\n" +
                            "• Freshness is negative because articles gradually lose points as they age—so a slightly negative total like -0.21 is completely normal for an average article a few hours old.\n" +
                            "• Unscored traits show \"not scored yet\" and contribute 0.00.",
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
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    text = takeaway,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            BreakdownRow("Feed priority · $feedName (${"%.2f".format(feedWeight).trimEnd('0').trimEnd('.')}×)", breakdown.source)
            BreakdownRow("Signal · ${GatePolicy.scorePercent(signal)?.let { "$it/100" } ?: "not scored yet"}", breakdown.signal)
            BreakdownRow("Facts · ${GatePolicy.scorePercent(facts)?.let { "$it/100" } ?: "not scored yet"}", breakdown.facts)
            BreakdownRow("Low Hype · ${GatePolicy.scorePercent(hype)?.let { "$it/100 hype" } ?: "not scored yet"}", breakdown.hype)
            if (storySize > 1 || abs(breakdown.story) > 0.001) {
                BreakdownRow("Multi-source story · $storySize feeds", breakdown.story)
            }
            BreakdownRow("Age decay · ${formatAge(breakdown.ageHours)}", breakdown.freshness)

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))
            BreakdownRow("Total For You rank", breakdown.total, bold = true)

            if (onChangeFeedWeight != null && feedName.isNotBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Adjust priority for $feedName:",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
                Spacer(modifier = Modifier.height(4.dp))
                val steps =
                    listOf(
                        0.5 to "Less (0.5×)",
                        1.0 to "Normal (1×)",
                        1.5 to "More (1.5×)",
                        2.0 to "Favorite (2×)",
                    )
                val nearest = steps.minByOrNull { abs(it.first - feedWeight) }?.first ?: 1.0
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    steps.forEach { (w, label) ->
                        FilterChip(
                            selected = w == nearest,
                            onClick = { onChangeFeedWeight(w) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }

            if (onOpenRankingSettings != null) {
                Spacer(modifier = Modifier.height(8.dp))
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

private fun plainEnglishTakeaway(
    feedWeight: Double,
    signal: Double?,
    facts: Double?,
    hype: Double?,
    storySize: Int,
    breakdown: RankBreakdown,
): String {
    if (signal == null && facts == null && hype == null) {
        return "Not scored by AI yet — currently ranked by feed priority (${"%.2f".format(feedWeight).trimEnd('0').trimEnd('.')}×) and publish time (${formatAge(breakdown.ageHours)}) only."
    }
    val boosts = mutableListOf<String>()
    val drags = mutableListOf<String>()

    if (breakdown.signal >= 0.25) boosts.add("strong Signal (${GatePolicy.scorePercent(signal)})")
    else if (breakdown.signal <= -0.25) drags.add("low Signal (${GatePolicy.scorePercent(signal)})")

    if (breakdown.facts >= 0.25) boosts.add("solid Facts (${GatePolicy.scorePercent(facts)})")
    else if (breakdown.facts <= -0.25) drags.add("thin Facts (${GatePolicy.scorePercent(facts)})")

    if (breakdown.hype >= 0.25) boosts.add("calm, low-hype tone")
    else if (breakdown.hype <= -0.25) drags.add("high Hype/clickbait (${GatePolicy.scorePercent(hype)})")

    if (breakdown.source >= 0.25) boosts.add("boosted feed")
    else if (breakdown.source <= -0.25) drags.add("lower-priority feed")

    if (storySize > 1 && breakdown.story >= 0.25) boosts.add("covered by $storySize feeds")
    if (breakdown.freshness <= -0.20) drags.add("age (${formatAge(breakdown.ageHours)})")

    return when {
        boosts.isNotEmpty() && drags.isNotEmpty() ->
            "Lifted by ${boosts.joinToString(", ")}; pulled down by ${drags.joinToString(", ")}."
        boosts.isNotEmpty() ->
            "Lifted near the top by ${boosts.joinToString(", ")}."
        drags.isNotEmpty() ->
            "Ranked lower mainly due to ${drags.joinToString(", ")}."
        else ->
            "Close to a neutral average article right now."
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
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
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
