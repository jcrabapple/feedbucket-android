package me.ash.reader.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.ash.reader.ui.component.base.Subtitle

/**
 * Tap-to-open plain-language help button (`?`) for mobile touchscreens.
 *
 * Uses a Material 3 dialog rather than a long-press-only tooltip so users can
 * simply tap any `(?)` icon and read multi-sentence explanations comfortably.
 */
@Composable
fun HelpTipButton(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    contentDescription: String = "Explain $title",
) {
    var open by remember { mutableStateOf(false) }

    IconButton(
        onClick = { open = true },
        modifier = modifier,
    ) {
        Icon(
            imageVector = Icons.Outlined.HelpOutline,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }

    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(text = title) },
            text = {
                Column(
                    modifier =
                        Modifier
                            .heightIn(max = 380.dp)
                            .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { open = false }) {
                    Text("Got it")
                }
            },
        )
    }
}

/**
 * Section subtitle paired with a tap-to-open [HelpTipButton].
 */
@Composable
fun SectionHeaderWithHelp(
    title: String,
    helpTitle: String = title,
    helpBody: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Subtitle(text = title)
        HelpTipButton(
            title = helpTitle,
            body = helpBody,
        )
    }
}

/**
 * Quick-reference plain-English glossary for all Signal & Triage concepts.
 */
@Composable
fun TriageGlossaryDialog(
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("How Signal & Triage works") },
        text = {
            Column(
                modifier =
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlossaryEntry(
                    term = "Signal, Facts & Hype",
                    desc =
                        "Every new article can be scored 0–100 on three traits:\n" +
                            "• Signal (bolt): How useful, original, or worth your time it is. Higher is better.\n" +
                            "• Facts (check): How much it relies on evidence, data, or primary reporting instead of rumor. Higher is better.\n" +
                            "• Hype (megaphone): How clickbaity, sensational, or promotional it feels. Lower is better.",
                )
                GlossaryEntry(
                    term = "Relevance Gate",
                    desc =
                        "Matches new articles against your interests. Low-relevance articles are quietly moved out of your main unread stream into the \"filtered\" pill—nothing is ever deleted, and feeds marked Always show skip the gate.",
                )
                GlossaryEntry(
                    term = "For You rank (\"Why?\" score)",
                    desc =
                        "A single point score combining feed weight, Signal, Facts, low Hype, multi-source coverage, and age. 0.00 is a brand-new average article; +1.00 point equals one freshness half-life (default 12h). Older articles drift negative as freshness decays.",
                )
                GlossaryEntry(
                    term = "Taste feedback",
                    desc =
                        "Thumbs up / down inside an article teaches the AI what you like and gently adjusts feed weights in a daily review. Every weight change can be undone in one tap.",
                )
                GlossaryEntry(
                    term = "Custom checks",
                    desc =
                        "Your own Yes/No, Scale, or Multiple-Choice questions answered automatically on each article during scoring.",
                )
                GlossaryEntry(
                    term = "Story clustering",
                    desc =
                        "Groups multiple feeds covering the same news event into a single card with a \"+N sources\" chip. Tap the chip to read any source or split a mistaken match.",
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Got it")
            }
        },
    )
}

@Composable
private fun GlossaryEntry(
    term: String,
    desc: String,
) {
    Column {
        Text(
            text = term,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = desc,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
