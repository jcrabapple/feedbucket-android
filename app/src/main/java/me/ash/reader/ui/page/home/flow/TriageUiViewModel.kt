package me.ash.reader.ui.page.home.flow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.ash.reader.domain.data.ArticlePagingListUseCase
import me.ash.reader.domain.data.ArticleTriageMeta
import me.ash.reader.domain.data.FilterStateUseCase
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.ranking.RankBreakdown
import me.ash.reader.domain.model.ranking.RankCalculator
import me.ash.reader.domain.model.ranking.RankInput
import me.ash.reader.domain.model.ranking.RankingFactors
import me.ash.reader.domain.model.ranking.ScoreBounds
import me.ash.reader.domain.model.ranking.StreamSortOrder
import me.ash.reader.domain.model.triage.ArticleCheckAnswer
import me.ash.reader.domain.model.triage.ArticleFeedback
import me.ash.reader.domain.model.triage.ArticleTriage
import me.ash.reader.domain.model.triage.UserCheck
import me.ash.reader.domain.repository.ArticleFeedbackDao
import me.ash.reader.domain.repository.ArticleTriageDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.StoryDao
import me.ash.reader.domain.repository.StoryMemberRow
import me.ash.reader.domain.repository.UserCheckDao
import me.ash.reader.domain.service.StoryDedupeService
import me.ash.reader.domain.service.TasteService
import me.ash.reader.domain.service.TriageOutcome
import me.ash.reader.domain.service.TriageService
import me.ash.reader.domain.service.UserCheckService
import me.ash.reader.infrastructure.ai.AiTriageSettings
import me.ash.reader.infrastructure.ai.AiTriageSettingsStore
import javax.inject.Inject

/** Data for opening the explainable "Why?" sheet from list or reader. */
data class WhySheetData(
    val title: String,
    val feedId: String,
    val feedName: String,
    val feedWeight: Double,
    val signal: Double?,
    val facts: Double?,
    val hype: Double?,
    val storySize: Int,
    val publishedAtMs: Long,
    val breakdown: RankBreakdown,
)

/**
 * Dedicated Hilt ViewModel for all SPEC-TRIAGE-v1 UI surfaces in `FlowPage`
 * and `ReadingPage` (mirrors `AiSummaryViewModel` so `ArticleListReaderViewModel`
 * and its tests stay untouched).
 */
@HiltViewModel
class TriageUiViewModel @Inject constructor(
    private val triageSettingsStore: AiTriageSettingsStore,
    private val filterStateUseCase: FilterStateUseCase,
    private val articlePagingListUseCase: ArticlePagingListUseCase,
    private val articleTriageDao: ArticleTriageDao,
    private val feedbackDao: ArticleFeedbackDao,
    private val userCheckDao: UserCheckDao,
    private val storyDao: StoryDao,
    private val feedDao: FeedDao,
    private val triageService: TriageService,
    private val tasteService: TasteService,
    private val storyDedupeService: StoryDedupeService,
) : ViewModel() {

    val triageSettings: StateFlow<AiTriageSettings> =
        triageSettingsStore.settingsFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AiTriageSettings(),
        )

    val filteredCount: StateFlow<Int> = articlePagingListUseCase.filteredCountFlow
    val articleMetaMap: StateFlow<Map<String, ArticleTriageMeta>> = articlePagingListUseCase.articleMetaFlow
    val filterState = filterStateUseCase.filterStateFlow

    val enabledChecks: StateFlow<List<UserCheck>> =
        userCheckDao.observeAllChecks().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    private val _whySheet = MutableStateFlow<WhySheetData?>(null)
    val whySheet: StateFlow<WhySheetData?> = _whySheet.asStateFlow()

    private val _storyMembers = MutableStateFlow<List<StoryMemberRow>?>(null)
    val storyMembers: StateFlow<List<StoryMemberRow>?> = _storyMembers.asStateFlow()

    private val _rescoringArticleId = MutableStateFlow<String?>(null)
    val rescoringArticleId: StateFlow<String?> = _rescoringArticleId.asStateFlow()

    fun setSortOrder(order: StreamSortOrder) {
        filterStateUseCase.updateFilterState(sortOrder = order)
    }

    fun setScoreBounds(bounds: ScoreBounds) {
        filterStateUseCase.updateFilterState(scoreBounds = bounds)
    }

    fun clearSortAndBounds() {
        filterStateUseCase.updateFilterState(
            sortOrder = StreamSortOrder.DEFAULT,
            scoreBounds = ScoreBounds.NONE,
        )
    }

    fun setShowFiltered(show: Boolean) {
        filterStateUseCase.updateFilterState(showFiltered = show)
    }

    fun openWhyForArticle(
        articleWithFeed: ArticleWithFeed,
        meta: ArticleTriageMeta?,
        liveTriage: ArticleTriage? = null,
    ) {
        val settings = triageSettings.value
        val factors = RankingFactors.fromSettings(settings)
        val pubMs = (articleWithFeed.article.publishedAt ?: articleWithFeed.article.date).time
        val storySize = meta?.storySize ?: 1
        val sig = liveTriage?.signal ?: meta?.signal
        val fac = liveTriage?.facts ?: meta?.facts
        val hyp = liveTriage?.hype ?: meta?.hype
        val breakdown =
            RankCalculator.breakdown(
                input =
                    RankInput(
                        feedWeight = articleWithFeed.feed.weight,
                        signal = sig,
                        facts = fac,
                        hype = hyp,
                        storySize = storySize,
                        publishedAtMs = pubMs,
                    ),
                factors = factors,
                nowMs = System.currentTimeMillis(),
            )
        _whySheet.value =
            WhySheetData(
                title = articleWithFeed.article.title,
                feedId = articleWithFeed.feed.id,
                feedName = articleWithFeed.feed.name,
                feedWeight = articleWithFeed.feed.weight,
                signal = sig,
                facts = fac,
                hype = hyp,
                storySize = storySize,
                publishedAtMs = pubMs,
                breakdown = breakdown,
            )
    }

    fun updateFeedWeightFromWhy(newWeight: Double) {
        val current = _whySheet.value ?: return
        viewModelScope.launch {
            feedDao.updateWeight(current.feedId, newWeight)
            val factors = RankingFactors.fromSettings(triageSettings.value)
            val newBreakdown =
                RankCalculator.breakdown(
                    input =
                        RankInput(
                            feedWeight = newWeight,
                            signal = current.signal,
                            facts = current.facts,
                            hype = current.hype,
                            storySize = current.storySize,
                            publishedAtMs = current.publishedAtMs,
                        ),
                    factors = factors,
                    nowMs = System.currentTimeMillis(),
                )
            _whySheet.value = current.copy(feedWeight = newWeight, breakdown = newBreakdown)
            articlePagingListUseCase.rollGeneration()
        }
    }

    fun dismissWhySheet() {
        _whySheet.value = null
    }

    fun openStorySheet(storyId: Long) {
        viewModelScope.launch {
            val members = storyDao.queryActiveMembers(storyId)
            if (members.isNotEmpty()) {
                _storyMembers.value = members
            }
        }
    }

    fun dismissStorySheet() {
        _storyMembers.value = null
    }

    fun splitFromStory(articleId: String) {
        viewModelScope.launch {
            storyDedupeService.splitFromStory(articleId)
            _storyMembers.value = null
            articlePagingListUseCase.rollGeneration()
        }
    }

    fun alwaysShowFeed(feedId: String) {
        viewModelScope.launch {
            feedDao.updateAlwaysShow(feedId, true)
            articlePagingListUseCase.rollGeneration()
        }
    }

    fun observeTriage(articleId: String?): Flow<ArticleTriage?> =
        if (articleId.isNullOrBlank()) flowOf(null) else articleTriageDao.observeByArticleId(articleId)

    fun observeFeedback(articleId: String?): Flow<ArticleFeedback?> =
        if (articleId.isNullOrBlank()) flowOf(null) else feedbackDao.observeByArticleId(articleId)

    fun observeCheckAnswers(articleId: String?): Flow<List<ArticleCheckAnswer>> =
        if (articleId.isNullOrBlank()) flowOf(emptyList()) else userCheckDao.observeAnswersForArticle(articleId)

    fun formatCheckLabels(
        checks: List<UserCheck>,
        answers: List<ArticleCheckAnswer>,
    ): List<Pair<String, String>> {
        val byId = checks.filter { it.enabled }.associateBy { it.id }
        return answers.mapNotNull { ans ->
            val check = byId[ans.checkId] ?: return@mapNotNull null
            if (ans.questionFingerprint != check.fingerprint) return@mapNotNull null
            if (ans.applies != null && ans.applies < UserCheck.APPLIES_THRESHOLD) return@mapNotNull null
            check.name to UserCheckService.formatAnswerLabel(check, ans.value, ans.choiceIndex)
        }
    }

    fun recordVote(articleId: String, vote: Int, reason: String?) {
        viewModelScope.launch {
            tasteService.recordVote(articleId, vote, reason)
        }
    }

    fun toggleLabel(articleId: String, label: String) {
        viewModelScope.launch {
            tasteService.toggleLabel(articleId, label)
        }
    }

    fun rescoreArticle(articleId: String, onDone: (String) -> Unit = {}) {
        if (_rescoringArticleId.value == articleId) return
        _rescoringArticleId.value = articleId
        viewModelScope.launch {
            val msg =
                when (val outcome = triageService.rescoreArticle(articleId)) {
                    is TriageOutcome.Done -> {
                        articlePagingListUseCase.rollGeneration()
                        "Article re-scored"
                    }
                    is TriageOutcome.Skipped -> "Skipped (${outcome.reason})"
                    is TriageOutcome.Failed -> outcome.message
                }
            _rescoringArticleId.value = null
            onDone(msg)
        }
    }
}
