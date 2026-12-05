package me.ash.reader.ui.page.settings.triage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import me.ash.reader.R
import me.ash.reader.domain.model.triage.TasteChange
import me.ash.reader.ui.component.HelpTipButton
import me.ash.reader.ui.component.SectionHeaderWithHelp
import me.ash.reader.ui.component.TriageGlossaryDialog
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.Subtitle
import kotlin.math.roundToInt

/** T19 (SPEC-TRIAGE-v1) — Settings → AI → Taste & Feedback page. */
@Composable
fun AiTasteSettingsPage(
    viewModel: AiTasteSettingsViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val reviews by viewModel.reviews.collectAsState()
    val proposals by viewModel.proposals.collectAsState()
    val changes by viewModel.changes.collectAsState()
    val agreement by viewModel.agreement.collectAsState()
    val weekly by viewModel.weeklyAgreement.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    var showGlossary by remember { mutableStateOf(false) }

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
                contentDescription = "How Taste & Feedback works",
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = { showGlossary = true },
            )
        },
        content = {
            LazyColumn {
                item {
                    DisplayText(text = stringResource(R.string.ai_taste_title), desc = "")
                }
                item {
                    Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Your thumbs up/down votes teach the AI your taste and gently adjust feed weights in a free, local daily review.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.weight(1f),
                            )
                            HelpTipButton(
                                title = "How Taste Reviews work",
                                body =
                                    "1. Live examples: Your recent thumbs up/down votes are shared with the AI as examples of what you like.\n\n" +
                                        "2. Automatic nudges: If you consistently upvote or downvote a feed (2–3 net votes), FeedBucket gently nudges that feed's weight in \"For you\" ranking.\n\n" +
                                        "3. Proposals: Bigger shifts (4+ net votes) appear below for you to Apply or Dismiss.\n\n" +
                                        "Reviews run locally (zero AI cost), and every applied change has a one-tap Undo button.",
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.reviewNow() },
                        ) {
                            Text("Review feedback now")
                        }
                        if (!statusMessage.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Text(
                                    text = statusMessage!!,
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }

                // Agreement trend (8 weeks)
                item {
                    Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                        val pctText =
                            agreement.rate?.let { "${(it * 100.0).roundToInt()}% (${agreement.agreed}/${agreement.total})" }
                                ?: "No labeled articles yet"
                        SectionHeaderWithHelp(
                            title = "AI agreement · $pctText",
                            helpTitle = "What is AI agreement?",
                            helpBody =
                                "Inside any article, you can tap the Signal, Facts, or Hype chips to record your own opinion.\n\n" +
                                    "This chart tracks how often the AI's scores matched your labels over the last 8 weeks—so you can see whether scoring is improving as it learns your taste.",
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        if (weekly.any { it.total > 0 }) {
                            Row(
                                modifier = Modifier.fillMaxWidth().height(56.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.Bottom,
                            ) {
                                weekly.forEach { bucket ->
                                    val h =
                                        bucket.rate?.let { (it * 48.0).toFloat().coerceAtLeast(6f) } ?: 4f
                                    val barColor =
                                        if (bucket.total > 0) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHighest
                                    Box(
                                        modifier =
                                            Modifier
                                                .weight(1f)
                                                .height(h.dp)
                                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                                .background(barColor),
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }

                // Pending proposals
                if (proposals.isNotEmpty()) {
                    item {
                        Subtitle(
                            text = "Proposed weight changes",
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                        )
                    }
                    items(proposals, key = { "prop_${it.id}" }) { change ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = "${change.targetName}: ${"%.2f".format(change.fromWeight)} → ${"%.2f".format(change.toWeight)}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Text(
                                    text = "Based on ${change.netVotes} net votes",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(onClick = { viewModel.applyProposal(change.id) }) {
                                        Text("Apply")
                                    }
                                    OutlinedButton(onClick = { viewModel.dismissProposal(change.id) }) {
                                        Text("Dismiss")
                                    }
                                }
                            }
                        }
                    }
                }

                // Change log with Undo
                if (changes.isNotEmpty()) {
                    item {
                        Subtitle(
                            text = "Weight change log",
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                        )
                    }
                    items(changes, key = { "chg_${it.id}" }) { change ->
                        val struck =
                            change.status == TasteChange.STATUS_UNDONE ||
                                change.status == TasteChange.STATUS_DISMISSED
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${change.targetName}: ${"%.2f".format(change.fromWeight)} → ${"%.2f".format(change.toWeight)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    textDecoration = if (struck) TextDecoration.LineThrough else TextDecoration.None,
                                    color =
                                        if (struck) MaterialTheme.colorScheme.outline
                                        else MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "${change.status} · ${change.netVotes} net votes",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                            if (change.status == TasteChange.STATUS_APPLIED) {
                                Spacer(modifier = Modifier.width(8.dp))
                                TextButton(onClick = { viewModel.undoChange(change.id) }) {
                                    Text("Undo")
                                }
                            }
                        }
                    }
                }

                // Recent review summaries
                if (reviews.isNotEmpty()) {
                    item {
                        Subtitle(
                            text = "Recent reviews",
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                        )
                    }
                    items(reviews, key = { "rev_${it.id}" }) { review ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Text(
                                text = review.summary,
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (proposals.isEmpty() && changes.isEmpty() && reviews.isEmpty()) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = "How to get started",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text =
                                        "1. Open any article and tap \"More like this\" or \"Less\".\n" +
                                            "2. Your votes immediately guide future scoring.\n" +
                                            "3. After a few votes on a feed, tap \"Review feedback now\" (or wait for the automatic daily review) to gently adjust feed priorities.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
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

    if (showGlossary) {
        TriageGlossaryDialog(onDismiss = { showGlossary = false })
    }
}
