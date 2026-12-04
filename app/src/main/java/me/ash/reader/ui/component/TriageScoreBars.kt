package me.ash.reader.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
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
 * T11 (SPEC-TRIAGE-v1) — compact Signal, Facts and Hype score micro-bars.
 *
 * Uses Material 3 semantic color roles only (no hardcoded hex, S37):
 * - Signal: `primary` (high value / actionable)
 * - Facts: `onSurfaceVariant` (evidence-backed)
 * - Hype: `tertiary` (warning / promotional tone)
 *
 * Merges into a single concise TalkBack description:
 * `"Signal 72, Facts 40, Hype 10"`.
 */
@Composable
fun TriageScoreBars(
    signal: Double?,
    facts: Double?,
    hype: Double?,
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

    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (signalPct != null) {
            ScoreBarItem(
                icon = Icons.Outlined.Bolt,
                fraction = signalPct / 100f,
                fillColor = MaterialTheme.colorScheme.primary,
            )
        }
        if (factsPct != null) {
            ScoreBarItem(
                icon = Icons.Outlined.Verified,
                fraction = factsPct / 100f,
                fillColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (hypePct != null) {
            ScoreBarItem(
                icon = Icons.Outlined.Campaign,
                fraction = hypePct / 100f,
                fillColor = MaterialTheme.colorScheme.tertiary,
            )
        }
    }
}

@Composable
private fun ScoreBarItem(
    icon: ImageVector,
    fraction: Float,
    fillColor: Color,
) {
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fillColor,
            modifier = Modifier.size(14.dp),
        )
        Box(
            modifier =
                Modifier
                    .width(28.dp)
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(trackColor),
        ) {
            val fillWidth = (28f * fraction.coerceIn(0f, 1f)).dp
            Box(
                modifier =
                    Modifier
                        .width(fillWidth)
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(fillColor),
            )
        }
    }
}
