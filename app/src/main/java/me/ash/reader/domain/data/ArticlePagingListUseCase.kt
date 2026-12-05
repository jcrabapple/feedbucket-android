package me.ash.reader.domain.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.paging.ItemSnapshotList
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.paging.cachedIn
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.ash.reader.domain.model.article.ArticleFlowItem
import me.ash.reader.domain.model.article.GenerationPagingSource
import me.ash.reader.domain.model.article.ListGeneration
import me.ash.reader.domain.model.article.NeighborRow
import me.ash.reader.domain.model.article.mapPagingFlowItem
import me.ash.reader.domain.model.ranking.RankBreakdown
import me.ash.reader.domain.model.ranking.RankCalculator
import me.ash.reader.domain.model.ranking.RankInput
import me.ash.reader.domain.model.ranking.RankingFactors
import me.ash.reader.domain.model.ranking.ScoreBounds
import me.ash.reader.domain.model.ranking.StreamSortOrder
import me.ash.reader.domain.model.triage.ArticleCheckAnswer
import me.ash.reader.domain.model.triage.ArticleTriage
import me.ash.reader.domain.model.triage.GatePolicy
import me.ash.reader.domain.model.triage.UserCheck
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.ArticleRankProjection
import me.ash.reader.domain.repository.ArticleTriageDao
import me.ash.reader.domain.repository.UserCheckDao
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.RssService
import me.ash.reader.domain.service.UserCheckService
import me.ash.reader.infrastructure.ai.AiTriageSettings
import me.ash.reader.infrastructure.ai.AiTriageSettingsStore
import me.ash.reader.infrastructure.android.AndroidStringsHelper
import me.ash.reader.infrastructure.di.ApplicationScope
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.preference.SettingsProvider

/**
 * T10/T11/T14/T22/T25 (SPEC-TRIAGE-v1) — lightweight per-article overlay
 * metadata published alongside each [ListGeneration] so `ArticleItem` renders
 * opt-in score bars, check badges, "Why?", filter reasons, and "+N sources"
 * with zero per-row DB queries.
 */
data class ArticleTriageMeta(
    val articleId: String,
    val signal: Double? = null,
    val facts: Double? = null,
    val hype: Double? = null,
    val worth: Double? = null,
    val gateReason: String? = null,
    val filterReasonText: String? = null,
    val rankBreakdown: RankBreakdown? = null,
    val storyId: Long? = null,
    val storySize: Int = 1,
    val storySiblingIds: List<String> = emptyList(),
    val checkBadges: List<Pair<String, String>> = emptyList(),
)

/**
 * Pure transformation helper for Wave T3/T5/T6 generation rolling (extracted so
 * story collapse, score/check bounds, and Kotlin ranking are JVM unit-testable).
 */
internal object GenerationRanker {

    data class RankedOutput(
        val rows: List<NeighborRow>,
        val metaById: Map<String, ArticleTriageMeta>,
    )

    fun process(
        projections: List<ArticleRankProjection>,
        checkAnswersByArticle: Map<String, List<ArticleCheckAnswer>>,
        enabledChecksById: Map<Long, UserCheck>,
        sortOrder: StreamSortOrder,
        bounds: ScoreBounds,
        factors: RankingFactors,
        collapseStories: Boolean,
        gateThreshold: Double,
        nowMs: Long,
        sortAscendingDefault: Boolean,
    ): RankedOutput {
        // 1. Apply score and custom-check bounds (T14/T22).
        val filtered =
            projections.filter { row ->
                if (!RankCalculator.matchesScoreBounds(row.signal, row.facts, row.hype, bounds)) {
                    return@filter false
                }
                val checkId = bounds.checkId
                if (checkId != null) {
                    val check = enabledChecksById[checkId] ?: return@filter false
                    val ans =
                        checkAnswersByArticle[row.articleId]
                            ?.firstOrNull { it.checkId == checkId && it.questionFingerprint == check.fingerprint }
                            ?: return@filter false
                    if (ans.applies != null && ans.applies < UserCheck.APPLIES_THRESHOLD) return@filter false
                    if (bounds.checkMin != null && ans.value < bounds.checkMin) return@filter false
                    if (bounds.checkMax != null && ans.value > bounds.checkMax) return@filter false
                    if (bounds.checkChoiceIndex != null && ans.choiceIndex != bounds.checkChoiceIndex) return@filter false
                }
                true
            }

        // 2. Non-destructive Story Collapse (T25): group non-split story members onto
        //    the earliest visible item in the scope.
        val storyGroups = HashMap<Long, MutableList<ArticleRankProjection>>()
        if (collapseStories) {
            for (row in filtered) {
                val sid = row.storyId
                if (sid != null && !row.storySplit) {
                    storyGroups.getOrPut(sid) { mutableListOf() }.add(row)
                }
            }
        }
        val leadByStoryId = HashMap<Long, ArticleRankProjection>()
        val storyFeedCount = HashMap<Long, Int>()
        val storySiblings = HashMap<Long, List<String>>()
        for ((sid, members) in storyGroups) {
            val ordered = members.sortedWith(compareBy<ArticleRankProjection> { it.publishedAtMs }.thenBy { it.rowId })
            val lead = ordered.first()
            leadByStoryId[sid] = lead
            storyFeedCount[sid] = members.map { it.feedId }.distinct().size
            storySiblings[sid] = ordered.map { it.articleId }.filter { it != lead.articleId }
        }

        val visibleRows =
            if (!collapseStories) filtered
            else filtered.filter { row ->
                val sid = row.storyId
                sid == null || row.storySplit || leadByStoryId[sid]?.articleId == row.articleId
            }

        // 3. Compute rank / sort key + meta map.
        val metaMap = HashMap<String, ArticleTriageMeta>(visibleRows.size)
        val sortKeys = HashMap<String, Long>(visibleRows.size)

        for (row in visibleRows) {
            val sid = if (row.storySplit) null else row.storyId
            val sSize = if (sid != null && collapseStories) (storyFeedCount[sid] ?: 1) else 1
            val siblings = if (sid != null && collapseStories) storySiblings[sid].orEmpty() else emptyList()

            val rankInput =
                RankInput(
                    feedWeight = row.feedWeight,
                    signal = row.signal,
                    facts = row.facts,
                    hype = row.hype,
                    storySize = sSize,
                    publishedAtMs = row.publishedAtMs,
                )
            val breakdown = RankCalculator.breakdown(rankInput, factors, nowMs)
            val forYouKey = RankCalculator.sortKey(rankInput, factors)
            sortKeys[row.articleId] = forYouKey

            val badges =
                checkAnswersByArticle[row.articleId]
                    .orEmpty()
                    .mapNotNull { ans ->
                        val check = enabledChecksById[ans.checkId] ?: return@mapNotNull null
                        if (ans.questionFingerprint != check.fingerprint) return@mapNotNull null
                        if (ans.applies != null && ans.applies < UserCheck.APPLIES_THRESHOLD) return@mapNotNull null
                        check.name to UserCheckService.formatAnswerLabel(check, ans.value, ans.choiceIndex)
                    }

            val filterText =
                if (row.triageStatus == ArticleTriage.STATUS_DONE &&
                    (row.gateReason == ArticleTriage.REASON_EMPTY || row.gateReason == ArticleTriage.REASON_WORTH)
                ) {
                    GatePolicy.filterReasonLabel(
                        ArticleTriage(
                            articleId = row.articleId,
                            status = row.triageStatus,
                            gateReason = row.gateReason,
                            worth = row.worth,
                        ),
                        gateThreshold,
                    )
                } else {
                    null
                }

            metaMap[row.articleId] =
                ArticleTriageMeta(
                    articleId = row.articleId,
                    signal = row.signal,
                    facts = row.facts,
                    hype = row.hype,
                    worth = row.worth,
                    gateReason = row.gateReason,
                    filterReasonText = filterText,
                    rankBreakdown = breakdown,
                    storyId = sid,
                    storySize = sSize,
                    storySiblingIds = siblings,
                    checkBadges = badges,
                )
        }

        // 4. Sort visible rows (T14).
        val sorted =
            when (sortOrder) {
                StreamSortOrder.DEFAULT ->
                    if (sortAscendingDefault) {
                        visibleRows.sortedWith(compareBy<ArticleRankProjection> { it.dateMs }.thenBy { it.rowId })
                    } else {
                        visibleRows.sortedWith(compareByDescending<ArticleRankProjection> { it.dateMs }.thenByDescending { it.rowId })
                    }
                StreamSortOrder.FOR_YOU ->
                    visibleRows.sortedWith(
                        compareByDescending<ArticleRankProjection> { sortKeys[it.articleId] ?: Long.MIN_VALUE }
                            .thenByDescending { it.dateMs }
                            .thenByDescending { it.rowId }
                    )
                StreamSortOrder.SIGNAL ->
                    visibleRows.sortedWith(
                        compareByDescending<ArticleRankProjection> { it.signal != null }
                            .thenByDescending { it.signal ?: -1.0 }
                            .thenByDescending { it.dateMs }
                            .thenByDescending { it.rowId }
                    )
                StreamSortOrder.FACTS ->
                    visibleRows.sortedWith(
                        compareByDescending<ArticleRankProjection> { it.facts != null }
                            .thenByDescending { it.facts ?: -1.0 }
                            .thenByDescending { it.dateMs }
                            .thenByDescending { it.rowId }
                    )
                StreamSortOrder.LEAST_HYPE ->
                    visibleRows.sortedWith(
                        compareByDescending<ArticleRankProjection> { it.hype != null }
                            .thenBy { it.hype ?: 2.0 }
                            .thenByDescending { it.dateMs }
                            .thenByDescending { it.rowId }
                    )
                StreamSortOrder.CHECK_HIGH, StreamSortOrder.CHECK_LOW -> {
                    val cid = bounds.checkId
                    val asc = sortOrder == StreamSortOrder.CHECK_LOW
                    fun checkVal(id: String): Double? {
                        if (cid == null) return null
                        val check = enabledChecksById[cid] ?: return null
                        val ans = checkAnswersByArticle[id]?.firstOrNull {
                            it.checkId == cid && it.questionFingerprint == check.fingerprint
                        } ?: return null
                        if (ans.applies != null && ans.applies < UserCheck.APPLIES_THRESHOLD) return null
                        return ans.value
                    }
                    visibleRows.sortedWith(
                        compareByDescending<ArticleRankProjection> { checkVal(it.articleId) != null }
                            .thenBy { row ->
                                val v = checkVal(row.articleId) ?: 0.0
                                if (asc) v else -v
                            }
                            .thenByDescending { it.dateMs }
                            .thenByDescending { it.rowId }
                    )
                }
            }

        val neighborRows =
            sorted.map { row ->
                NeighborRow(
                    articleId = row.articleId,
                    sortKey = if (sortOrder == StreamSortOrder.FOR_YOU) (sortKeys[row.articleId] ?: row.dateMs) else row.dateMs,
                    rowid = row.rowId,
                )
            }
        return RankedOutput(rows = neighborRows, metaById = metaMap)
    }
}

class ArticlePagingListUseCase
@Inject
constructor(
    private val rssService: RssService,
    private val androidStringsHelper: AndroidStringsHelper,
    @ApplicationScope private val applicationScope: CoroutineScope,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
    private val settingsProvider: SettingsProvider,
    private val filterStateUseCase: FilterStateUseCase,
    private val accountService: AccountService,
    private val triageSettingsStore: AiTriageSettingsStore,
    private val articleDao: ArticleDao,
    private val articleTriageDao: ArticleTriageDao,
    private val userCheckDao: UserCheckDao,
) {

    private val mutablePagerFlow =
        MutableStateFlow<PagerData>(
            PagerData(filterState = filterStateUseCase.filterStateFlow.value)
        )
    val pagerFlow: StateFlow<PagerData> = mutablePagerFlow

    private val _generationFlow = MutableStateFlow<ListGeneration?>(null)
    val generationFlow: StateFlow<ListGeneration?> = _generationFlow

    private val _filteredCountFlow = MutableStateFlow(0)
    val filteredCountFlow: StateFlow<Int> = _filteredCountFlow.asStateFlow()

    private val _articleMetaFlow = MutableStateFlow<Map<String, ArticleTriageMeta>>(emptyMap())
    val articleMetaFlow: StateFlow<Map<String, ArticleTriageMeta>> = _articleMetaFlow.asStateFlow()

    /** S25a(2) — refresh/sync completion rolls a new generation. */
    private val generationTrigger = MutableStateFlow(0L)

    fun rollGeneration() {
        generationTrigger.value += 1L
    }

    var itemSnapshotList by
        mutableStateOf(
            ItemSnapshotList<ArticleFlowItem>(
                placeholdersBefore = 0,
                placeholdersAfter = 0,
                items = emptyList(),
            )
        )
        private set

    val pagingDataPresenter =
        object : PagingDataPresenter<ArticleFlowItem>() {
            override suspend fun presentPagingDataEvent(event: PagingDataEvent<ArticleFlowItem>) {
                itemSnapshotList = snapshot()
            }
        }

    init {
        applicationScope.launch(ioDispatcher) {
            combine(
                filterStateUseCase.filterStateFlow,
                accountService.currentAccountIdFlow,
                triageSettingsStore.settingsFlow,
                generationTrigger,
            ) { filterState, accountId, triageSettings, _ ->
                Triple(filterState, accountId, triageSettings)
            }.collectLatest { (filterState, accountId, triageSettings) ->
                val searchContent = filterState.searchContent
                val sortAscending = settingsProvider.settings.flowSortUnreadArticles.value
                val gateActive = triageSettings.triageEnabled && triageSettings.gateEnabled
                val gateThreshold = if (gateActive) triageSettings.gateThreshold else null

                // Update filtered count badge for current scope (T10).
                _filteredCountFlow.value =
                    if (accountId != null && gateActive && searchContent.isNullOrBlank()) {
                        articleTriageDao.countFiltered(
                            accountId = accountId,
                            feedId = filterState.feed?.id,
                            groupId = filterState.group?.id,
                            threshold = triageSettings.gateThreshold,
                        )
                    } else {
                        0
                    }

                val effectiveView =
                    if (filterState.showFiltered && gateActive && searchContent.isNullOrBlank()) {
                        "filtered"
                    } else {
                        filterState.filter.viewName()
                    }

                val scopeRows =
                    rssService
                        .get()
                        .queryScopeRows(
                            view = effectiveView,
                            feedId = filterState.feed?.id,
                            groupId = filterState.group?.id,
                            sortAscending = sortAscending,
                            searchContent = searchContent,
                            gateThreshold = if (effectiveView == "filtered") triageSettings.gateThreshold else gateThreshold,
                        )

                val useTriageOverlay = triageSettings.triageEnabled && scopeRows.isNotEmpty()
                val needsRankOrCollapse =
                    useTriageOverlay &&
                        (filterState.sortOrder != StreamSortOrder.DEFAULT ||
                            filterState.scoreBounds.isActive ||
                            (triageSettings.dedupeEnabled &&
                                searchContent.isNullOrBlank() &&
                                (effectiveView == "unread" || effectiveView == "all")))

                val (finalRows, metaMap) =
                    if (useTriageOverlay) {
                        val allIds = scopeRows.map { it.articleId }
                        val projections = loadProjectionsChunked(allIds)
                        val enabledChecks = userCheckDao.queryEnabledChecks().associateBy { it.id }
                        val checkAnswers =
                            if (enabledChecks.isNotEmpty()) loadCheckAnswersChunked(allIds)
                            else emptyMap()

                        val collapse =
                            triageSettings.dedupeEnabled &&
                                searchContent.isNullOrBlank() &&
                                (effectiveView == "unread" || effectiveView == "all")
                        val ranked =
                            GenerationRanker.process(
                                projections = projections,
                                checkAnswersByArticle = checkAnswers,
                                enabledChecksById = enabledChecks,
                                sortOrder =
                                    if (searchContent.isNullOrBlank() && effectiveView != "filtered") {
                                        filterState.sortOrder
                                    } else {
                                        StreamSortOrder.DEFAULT
                                    },
                                bounds =
                                    if (searchContent.isNullOrBlank() && effectiveView != "filtered") {
                                        filterState.scoreBounds
                                    } else {
                                        ScoreBounds.NONE
                                    },
                                factors = RankingFactors.fromSettings(triageSettings),
                                collapseStories = collapse,
                                gateThreshold = triageSettings.gateThreshold,
                                nowMs = System.currentTimeMillis(),
                                sortAscendingDefault = sortAscending,
                            )
                        val rows =
                            if (needsRankOrCollapse) {
                                ranked.rows
                            } else {
                                scopeRows.map { NeighborRow(it.articleId, it.sortKey, it.rowId) }
                            }
                        rows to ranked.metaById
                    } else {
                        scopeRows.map { NeighborRow(it.articleId, it.sortKey, it.rowId) } to emptyMap()
                    }

                val effectiveSortOrder =
                    if (useTriageOverlay && searchContent.isNullOrBlank() && effectiveView != "filtered") {
                        filterState.sortOrder
                    } else {
                        StreamSortOrder.DEFAULT
                    }
                val includeDateSeparators = effectiveSortOrder == StreamSortOrder.DEFAULT

                _articleMetaFlow.value = metaMap
                val generation =
                    ListGeneration(
                        rows = finalRows,
                        rolledAt = System.currentTimeMillis(),
                    )
                _generationFlow.value = generation
                mutablePagerFlow.value =
                    PagerData(
                        Pager(
                            config = PagingConfig(pageSize = 50, enablePlaceholders = false)
                        ) {
                            GenerationPagingSource(generation) { ids ->
                                rssService.get().queryArticleWithFeedByIds(ids)
                            }
                        }
                            .flow
                            .map {
                                it.mapPagingFlowItem(
                                    androidStringsHelper = androidStringsHelper,
                                    includeDateSeparators = includeDateSeparators,
                                )
                            }
                            .cachedIn(applicationScope),
                        filterState = filterState,
                    )
            }
        }
        applicationScope.launch {
            pagerFlow.collectLatest { (pager, _) ->
                pager.collectLatest { pagingDataPresenter.collectFrom(it) }
            }
        }
    }

    /** Chunks SQLite `IN(...)` queries under the 900-bind safety limit. */
    private suspend fun loadProjectionsChunked(ids: List<String>): List<ArticleRankProjection> {
        if (ids.size <= 500) return articleDao.queryRankProjectionByIds(ids)
        val out = ArrayList<ArticleRankProjection>(ids.size)
        for (chunk in ids.chunked(500)) {
            out.addAll(articleDao.queryRankProjectionByIds(chunk))
        }
        return out
    }

    private suspend fun loadCheckAnswersChunked(ids: List<String>): Map<String, List<ArticleCheckAnswer>> {
        val out = HashMap<String, MutableList<ArticleCheckAnswer>>()
        for (chunk in ids.chunked(500)) {
            for (ans in userCheckDao.queryAnswersForArticles(chunk)) {
                out.getOrPut(ans.articleId) { mutableListOf() }.add(ans)
            }
        }
        return out
    }
}

data class PagerData(
    val pager: Flow<PagingData<ArticleFlowItem>> = emptyFlow(),
    val filterState: FilterState = FilterState(),
)
