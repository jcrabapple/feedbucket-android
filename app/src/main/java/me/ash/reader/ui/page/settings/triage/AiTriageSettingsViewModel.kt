package me.ash.reader.ui.page.settings.triage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.domain.data.ArticlePagingListUseCase
import me.ash.reader.domain.model.triage.GatePolicy
import me.ash.reader.domain.repository.ArticleTriageDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.TasteReviewWorker
import me.ash.reader.domain.service.TriageWorker
import me.ash.reader.infrastructure.ai.AiBudgetGuard
import me.ash.reader.infrastructure.ai.AiTriageSettings
import me.ash.reader.infrastructure.ai.AiTriageSettingsStore
import me.ash.reader.infrastructure.ai.OpenRouterDecisionsClient
import me.ash.reader.infrastructure.aisummary.AiSummarySecretStore
import me.ash.reader.infrastructure.aisummary.AiSummarySettingsStore
import me.ash.reader.infrastructure.di.IODispatcher
import javax.inject.Inject

/** Live setup, progress, and cost status shown at the top of Signal & Triage. */
data class TriageReadinessState(
    val checked: Boolean = false,
    val endpointReady: Boolean = false,
    val providerLabel: String = "",
    val monthUsd: Double = 0.0,
    val budgetUsd: Double = AiTriageSettings.DEFAULT_MONTHLY_BUDGET_USD,
    val autoDetectedTopics: List<String> = emptyList(),
)

/**
 * T5/T8/T11 (SPEC-TRIAGE-v1) — ViewModel for Settings → Signal & Triage.
 */
@OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class AiTriageSettingsViewModel @Inject constructor(
    private val settingsStore: AiTriageSettingsStore,
    private val summarySettingsStore: AiSummarySettingsStore,
    private val secretStore: AiSummarySecretStore,
    private val budgetGuard: AiBudgetGuard,
    private val articleTriageDao: ArticleTriageDao,
    private val groupDao: GroupDao,
    private val feedDao: FeedDao,
    private val accountService: AccountService,
    private val workManager: WorkManager,
    private val articlePagingListUseCase: ArticlePagingListUseCase,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    val settings: StateFlow<AiTriageSettings> =
        settingsStore.settingsFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AiTriageSettings(),
        )

    val interestsDraft = MutableStateFlow("")
    val fallbackModelDraft = MutableStateFlow("")
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _readiness = MutableStateFlow(TriageReadinessState())
    val readiness: StateFlow<TriageReadinessState> = _readiness.asStateFlow()

    val isScoringNow: StateFlow<Boolean> =
        workManager
            .getWorkInfosByTagFlow(TriageWorker.TRIAGE_TAG)
            .map { infos -> infos.any { it.state == WorkInfo.State.RUNNING } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = false,
            )

    val scoredUnreadCount: StateFlow<Int> =
        accountService.currentAccountIdFlow
            .flatMapLatest { id ->
                if (id == null) flowOf(0) else articleTriageDao.observeScoredUnreadCount(id)
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = 0,
            )

    val waitingUnreadCount: StateFlow<Int> =
        combine(accountService.currentAccountIdFlow, settings) { id, s -> id to s }
            .flatMapLatest { (id, _) ->
                if (id == null) {
                    flowOf(0)
                } else {
                    val sinceMs =
                        kotlin.math.max(
                            0L,
                            System.currentTimeMillis() - TriageWorker.MANUAL_BACKFILL_WINDOW_MS,
                        )
                    articleTriageDao.observeWaitingUnreadCount(id, sinceMs)
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = 0,
            )

    init {
        viewModelScope.launch {
            val snap = settingsStore.snapshot()
            interestsDraft.value = snap.gateInterests
            fallbackModelDraft.value = snap.triageFallbackModel
            _loaded.value = true
            refreshReadiness()
        }
        // Auto-save text drafts quietly after a brief pause in typing so edits
        // are never lost if the user navigates back without tapping Save.
        viewModelScope.launch {
            combine(interestsDraft, fallbackModelDraft) { i, f -> i to f }
                .drop(1)
                .debounce(600)
                .collect {
                    if (_loaded.value) {
                        persistDraftsQuietly()
                    }
                }
        }
    }

    fun refreshReadiness() {
        viewModelScope.launch {
            val triageSnap = settingsStore.snapshot()
            val summarySnap = summarySettingsStore.snapshot()
            val key = withContext(ioDispatcher) { secretStore.getApiKey().orEmpty() }
            val isOpenRouter = OpenRouterDecisionsClient.isOpenRouterBaseUrl(summarySnap.baseUrl)
            val isLocalNoKeyAllowed =
                summarySnap.baseUrl.startsWith("http://127.") ||
                    summarySnap.baseUrl.startsWith("http://10.") ||
                    summarySnap.baseUrl.startsWith("http://192.168.") ||
                    summarySnap.baseUrl.contains("localhost")
            val ready =
                summarySnap.baseUrl.isNotBlank() &&
                    (key.isNotBlank() || (!isOpenRouter && isLocalNoKeyAllowed))
            val providerLabel =
                when {
                    !ready -> "API key needed"
                    isOpenRouter && triageSnap.useJevWhenOpenRouter -> "Jev on OpenRouter"
                    isOpenRouter -> "OpenRouter (${summarySnap.model.ifBlank { "chat model" }})"
                    else -> summarySnap.model.ifBlank { "Custom AI endpoint" }
                }

            val cost =
                withContext(ioDispatcher) {
                    budgetGuard.getCostOverview(triageSnap.monthlyBudgetUsd)
                }
            val detected =
                withContext(ioDispatcher) {
                    val accountId = accountService.getCurrentAccountId()
                    val groups = groupDao.queryAll(accountId)
                    val feeds = feedDao.queryAll(accountId)
                    GatePolicy.resolveInterests(
                        configuredInterests = emptyList(),
                        groupNames = groups.map { it.name },
                        feedTagsCsvList = feeds.map { it.tags },
                    )
                }
            _readiness.value =
                TriageReadinessState(
                    checked = true,
                    endpointReady = ready,
                    providerLabel = providerLabel,
                    monthUsd = cost.monthUsd,
                    budgetUsd = triageSnap.monthlyBudgetUsd,
                    autoDetectedTopics = detected,
                )
        }
    }

    private suspend fun persistDraftsQuietly() {
        val current = settingsStore.snapshot()
        val normalized = AiTriageSettings.normalizeInterests(interestsDraft.value)
        settingsStore.saveGateSettings(
            gateEnabled = current.gateEnabled,
            gateThreshold = current.gateThreshold,
            gateInterests = normalized,
        )
        settingsStore.saveBudgetAndTransport(
            monthlyBudgetUsd = current.monthlyBudgetUsd,
            enforceBudgetOnManualSummaries = current.enforceBudgetOnManualSummaries,
            useJevWhenOpenRouter = current.useJevWhenOpenRouter,
            triageFallbackModel = fallbackModelDraft.value.trim(),
            triageWifiOnly = current.triageWifiOnly,
            triageChargingOnly = current.triageChargingOnly,
        )
    }

    fun flushDraftsOnLeave() {
        if (!_loaded.value) return
        viewModelScope.launch { persistDraftsQuietly() }
    }

    fun addInterestTopic(topic: String) {
        val trimmed = topic.trim()
        if (trimmed.isEmpty()) return
        val combined =
            if (interestsDraft.value.isBlank()) trimmed
            else "${interestsDraft.value}\n$trimmed"
        val normalized = AiTriageSettings.normalizeInterests(combined)
        interestsDraft.value = normalized
        viewModelScope.launch { persistDraftsQuietly() }
    }

    fun importDetectedTopics() {
        val detected = _readiness.value.autoDetectedTopics
        if (detected.isEmpty()) return
        val combined =
            (interestsDraft.value.lines() + detected).joinToString("\n")
        val normalized = AiTriageSettings.normalizeInterests(combined)
        interestsDraft.value = normalized
        viewModelScope.launch { persistDraftsQuietly() }
    }

    fun setTriageEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setTriageEnabled(enabled)
            articlePagingListUseCase.rollGeneration()
            if (enabled) {
                TasteReviewWorker.enqueueDaily(workManager)
                runTriageNow()
            } else {
                TasteReviewWorker.cancel(workManager)
            }
        }
    }

    fun setGateEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val current = settingsStore.snapshot()
            settingsStore.saveGateSettings(
                gateEnabled = enabled,
                gateThreshold = current.gateThreshold,
                gateInterests = current.gateInterests,
            )
            articlePagingListUseCase.rollGeneration()
        }
    }

    fun setGateThreshold(threshold: Double) {
        viewModelScope.launch {
            val current = settingsStore.snapshot()
            settingsStore.saveGateSettings(
                gateEnabled = current.gateEnabled,
                gateThreshold = threshold,
                gateInterests = current.gateInterests,
            )
            // T8: live local re-thresholding — zero API calls, instant list update.
            articlePagingListUseCase.rollGeneration()
        }
    }

    fun saveInterestsAndFallback(onSaved: (() -> Unit)? = null) {
        viewModelScope.launch {
            val normalized = AiTriageSettings.normalizeInterests(interestsDraft.value)
            interestsDraft.value = normalized
            persistDraftsQuietly()
            onSaved?.invoke()
        }
    }

    fun setWifiOnly(wifiOnly: Boolean) {
        viewModelScope.launch {
            val current = settingsStore.snapshot()
            settingsStore.saveBudgetAndTransport(
                monthlyBudgetUsd = current.monthlyBudgetUsd,
                enforceBudgetOnManualSummaries = current.enforceBudgetOnManualSummaries,
                useJevWhenOpenRouter = current.useJevWhenOpenRouter,
                triageFallbackModel = current.triageFallbackModel,
                triageWifiOnly = wifiOnly,
                triageChargingOnly = current.triageChargingOnly,
            )
        }
    }

    fun setChargingOnly(chargingOnly: Boolean) {
        viewModelScope.launch {
            val current = settingsStore.snapshot()
            settingsStore.saveBudgetAndTransport(
                monthlyBudgetUsd = current.monthlyBudgetUsd,
                enforceBudgetOnManualSummaries = current.enforceBudgetOnManualSummaries,
                useJevWhenOpenRouter = current.useJevWhenOpenRouter,
                triageFallbackModel = current.triageFallbackModel,
                triageWifiOnly = current.triageWifiOnly,
                triageChargingOnly = chargingOnly,
            )
        }
    }

    fun setDedupeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val current = settingsStore.snapshot()
            settingsStore.saveDedupeSettings(
                dedupeEnabled = enabled,
                storyMarkSiblingsRead = current.storyMarkSiblingsRead,
            )
            articlePagingListUseCase.rollGeneration()
        }
    }

    fun setStoryMarkSiblingsRead(enabled: Boolean) {
        viewModelScope.launch {
            val current = settingsStore.snapshot()
            settingsStore.saveDedupeSettings(
                dedupeEnabled = current.dedupeEnabled,
                storyMarkSiblingsRead = enabled,
            )
        }
    }

    fun runTriageNow() {
        viewModelScope.launch {
            val current = settingsStore.snapshot()
            if (!current.triageEnabled) return@launch
            val accountId = accountService.getCurrentAccountId()
            TriageWorker.enqueueManualRun(
                workManager = workManager,
                accountId = accountId,
            )
        }
    }
}
