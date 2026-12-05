package me.ash.reader.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import me.ash.reader.domain.model.triage.GatePolicy

/**
 * T11 (SPEC-TRIAGE-v1) — Signal, Facts and Hype score micro-bars.
 *
 * - Default (`labeled = false`, for article list rows): compact icon + score
 *   number + 22dp bar so scores are readable at a glance without clutter.
 * - `labeled = true` (for the Reader strip): full human-readable words +
 *   numbers (`Signal 78`, `Facts 65`, `Hype 12`) + 36dp bars so icons never
 *   need guessing.
 *
 * Uses Material 3 semantic color roles only (no hardcoded hex, S37).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TriageScoreBars(
    signal: Double?,
    facts: Double?,
    hype: Double?,
    labeled: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val signalPct = GatePolicy.scorePercent(signal)
    val factsPct = GatePolicy.scorePercent(facts)
    val hypePct = GatePolicy.scorePercent(hype)
    if (signalPct == null && factsPct == null && hypePct == null) return

    val description =
        buildList {
            if (signalPct != null) add("Signal $signalPct")
            if (factsPct != null) add("Facts $factsPct")
            if (hypePct != null) add("Hype $hypePct")
        }.joinToString(", ")

    FlowRow(
        modifier = modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(if (labeled) 14.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (signalPct != null) {
            ScoreBarItem(
                icon = Icons.Outlined.Bolt,
                label = if (labeled) "Signal" else null,
                pct = signalPct,
                fillColor = MaterialTheme.colorScheme.primary,
            )
        }
        if (factsPct != null) {
            ScoreBarItem(
                icon = Icons.Outlined.Verified,
                label = if (labeled) "Facts" else null,
                pct = factsPct,
                fillColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (hypePct != null) {
            ScoreBarItem(
                icon = Icons.Outlined.Campaign,
                label = if (labeled) "Hype" else null,
                pct = hypePct,
                fillColor = MaterialTheme.colorScheme.tertiary,
            )
        }
    }
}

@Composable
private fun ScoreBarItem(
    icon: ImageVector,
    label: String?,
    pct: Int,
    fillColor: Color,
) {
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val fraction = (pct / 100f).coerceIn(0f, 1f)
    if (label != null) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fillColor,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "$label $pct",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Box(
                modifier =
                    Modifier
                        .width(44.dp)
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(trackColor),
            ) {
                Box(
                    modifier =
                        Modifier
                            .width((44f * fraction).dp)
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(fillColor),
                )
            }
        }
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fillColor,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = pct.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(1.dp))
            Box(
                modifier =
                    Modifier
                        .width(22.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(trackColor),
            ) {
                Box(
                    modifier =
                        Modifier
                            .width((22f * fraction).dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(fillColor),
                )
            }
        }
    }
}
