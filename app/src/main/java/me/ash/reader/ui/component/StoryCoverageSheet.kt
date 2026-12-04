package me.ash.reader.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.ash.reader.domain.model.triage.ArticleStory
import me.ash.reader.domain.repository.StoryMemberRow

/**
 * T25 (SPEC-TRIAGE-v1) — Story Coverage modal sheet listing every source
 * covering a clustered story chronologically, with non-destructive one-tap
 * "Split from story" undo per article (D13).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoryCoverageSheet(
    members: List<StoryMemberRow>,
    onOpenArticle: (String) -> Unit,
    onSplitArticle: (String) -> Unit,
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
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Story coverage (${members.size} sources)",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                HelpTipButton(
                    title = "About Story clustering",
                    body =
                        "FeedBucket grouped these articles because they link to the same URL or report on the same event.\n\n" +
                            "• Tap any source below to read its version.\n" +
                            "• Tap \"Split\" if an article was grouped by mistake—it immediately becomes its own card again without deleting anything.",
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Ordered chronologically. Splitting an item restores it as its own card without deleting anything.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
            Spacer(modifier = Modifier.height(12.dp))
            LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                itemsIndexed(members, key = { _, m -> m.articleId }) { idx, member ->
                    val badge =
                        when {
                            idx == 0 -> "First report"
                            member.matchKind == ArticleStory.MATCH_URL -> "Same link"
                            else -> "Same story"
                        }
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onDismiss()
                                    onOpenArticle(member.articleId)
                                }
                                .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "${member.feedName} · $badge",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = member.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                            )
                        }
                        if (members.size > 1) {
                            TextButton(onClick = { onSplitArticle(member.articleId) }) {
                                Text("Split")
                            }
                        }
                    }
                    if (idx < members.lastIndex) HorizontalDivider()
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
