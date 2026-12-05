package me.ash.reader.ui.page.settings.aisummary

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.infrastructure.ai.AiBudgetGuard
import me.ash.reader.infrastructure.ai.AiCostOverview
import me.ash.reader.infrastructure.ai.AiTriageSettings
import me.ash.reader.infrastructure.ai.AiTriageSettingsStore
import me.ash.reader.infrastructure.ai.DecisionOutcome
import me.ash.reader.infrastructure.ai.OpenRouterDecisionsClient
import me.ash.reader.infrastructure.aisummary.AiSummaryOutcome
import me.ash.reader.infrastructure.aisummary.AiSummarySecretStore
import me.ash.reader.infrastructure.aisummary.AiSummaryService
import me.ash.reader.infrastructure.aisummary.AiSummarySettingsStore
import me.ash.reader.infrastructure.di.IODispatcher
import javax.inject.Inject

/** Curated OpenRouter catalog for fast, low-cost summarization. */
data class RecommendedModel(val id: String, val note: String)

val recommendedModels =
    listOf(
        RecommendedModel("google/gemini-2.5-flash-lite", "Fast, low-cost, 1M context"),
        RecommendedModel("deepseek/deepseek-v4-flash", "Fast & inexpensive, 1M context"),
        RecommendedModel("z-ai/glm-5.3-flash", "Fast synthesis, 1M context"),
        RecommendedModel("anthropic/claude-haiku-5.5", "Crisp summaries, 1M context"),
        RecommendedModel("openai/gpt-5-nano", "Ultra-low cost OpenAI tier"),
        RecommendedModel("openai/gpt-oss-120b", "High-throughput open weights"),
    )

sealed interface AiSummaryTestState {
    data object Idle : AiSummaryTestState
    data object Running : AiSummaryTestState
    data class Pass(val model: String, val latencyMs: Long) : AiSummaryTestState
    data class Fail(val message: String) : AiSummaryTestState
}

@HiltViewModel
class AiSummariesViewModel @Inject constructor(
    private val settingsStore: AiSummarySettingsStore,
    private val secretStore: AiSummarySecretStore,
    private val service: AiSummaryService,
    private val decisionsClient: OpenRouterDecisionsClient,
    private val triageSettingsStore: AiTriageSettingsStore,
    private val budgetGuard: AiBudgetGuard,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    val baseUrl = MutableStateFlow("")
    val model = MutableStateFlow("")
    val apiKey = MutableStateFlow("")
    val monthlyBudgetInput = MutableStateFlow(AiTriageSettings.DEFAULT_MONTHLY_BUDGET_USD.toString())
    val useJevWhenOpenRouter = MutableStateFlow(true)
    val loaded = MutableStateFlow(false)

    private val _testState = MutableStateFlow<AiSummaryTestState>(AiSummaryTestState.Idle)
    val testState: StateFlow<AiSummaryTestState> = _testState.asStateFlow()

    private val _jevTestState = MutableStateFlow<AiSummaryTestState>(AiSummaryTestState.Idle)
    val jevTestState: StateFlow<AiSummaryTestState> = _jevTestState.asStateFlow()

    private val _costOverview = MutableStateFlow<AiCostOverview?>(null)
    val costOverview: StateFlow<AiCostOverview?> = _costOverview.asStateFlow()

    private val _savedTick = MutableStateFlow(0)

    /** Bumped on every successful persist so the UI can give feedback. */
    val savedTick: StateFlow<Int> = _savedTick.asStateFlow()

    init {
        viewModelScope.launch {
            val settings = settingsStore.snapshot()
            val triageSettings = triageSettingsStore.snapshot()
            val key = withContext(ioDispatcher) { secretStore.getApiKey() }
            baseUrl.value = settings.baseUrl
            model.value = settings.model
            apiKey.value = key.orEmpty()
            monthlyBudgetInput.value = "%.2f".format(triageSettings.monthlyBudgetUsd)
            useJevWhenOpenRouter.value = triageSettings.useJevWhenOpenRouter
            loaded.value = true
            refreshCosts(triageSettings.monthlyBudgetUsd)
        }
    }

    private suspend fun persistAll(): Double {
        val currentTriage = triageSettingsStore.snapshot()
        val parsedBudget =
            monthlyBudgetInput.value.trim().toDoubleOrNull()?.let { AiTriageSettings.clampBudget(it) }
                ?: currentTriage.monthlyBudgetUsd
        settingsStore.save(baseUrl.value, model.value)
        triageSettingsStore.saveBudgetAndTransport(
            monthlyBudgetUsd = parsedBudget,
            enforceBudgetOnManualSummaries = currentTriage.enforceBudgetOnManualSummaries,
            useJevWhenOpenRouter = useJevWhenOpenRouter.value,
            triageFallbackModel = currentTriage.triageFallbackModel,
            triageWifiOnly = currentTriage.triageWifiOnly,
            triageChargingOnly = currentTriage.triageChargingOnly,
        )
        withContext(ioDispatcher) { secretStore.setApiKey(apiKey.value) }
        monthlyBudgetInput.value = "%.2f".format(parsedBudget)
        _savedTick.value += 1
        return parsedBudget
    }

    private suspend fun refreshCosts(budgetUsd: Double) {
        _costOverview.value = withContext(ioDispatcher) { budgetGuard.getCostOverview(budgetUsd) }
    }

    /** Persists URL/model/budget (DataStore) and the key (encrypted store). */
    fun save(onSaved: (() -> Unit)? = null) {
        viewModelScope.launch {
            val budget = persistAll()
            refreshCosts(budget)
            onSaved?.invoke()
        }
    }

    /** Auto-saves Jev toggle immediately so users don't have to scroll back up to Save. */
    fun setUseJev(enabled: Boolean) {
        useJevWhenOpenRouter.value = enabled
        if (!loaded.value) return
        viewModelScope.launch {
            val budget = persistAll()
            refreshCosts(budget)
        }
    }

    /** Flushes budget/Jev settings when leaving the page. */
    fun flushBudgetOnLeave() {
        if (!loaded.value) return
        viewModelScope.launch {
            val currentTriage = triageSettingsStore.snapshot()
            val parsedBudget =
                monthlyBudgetInput.value.trim().toDoubleOrNull()?.let { AiTriageSettings.clampBudget(it) }
                    ?: currentTriage.monthlyBudgetUsd
            triageSettingsStore.saveBudgetAndTransport(
                monthlyBudgetUsd = parsedBudget,
                enforceBudgetOnManualSummaries = currentTriage.enforceBudgetOnManualSummaries,
                useJevWhenOpenRouter = useJevWhenOpenRouter.value,
                triageFallbackModel = currentTriage.triageFallbackModel,
                triageWifiOnly = currentTriage.triageWifiOnly,
                triageChargingOnly = currentTriage.triageChargingOnly,
            )
        }
    }

    fun applyRecommendedModel(id: String) {
        model.value = id
        if (baseUrl.value.isBlank()) {
            baseUrl.value = AiSummarySettingsStore.DEFAULT_BASE_URL
        }
    }

    /** Saves first, then probes the configured chat endpoint via [AiSummaryService]. */
    fun testConnection() {
        if (_testState.value == AiSummaryTestState.Running) return
        _testState.value = AiSummaryTestState.Running
        viewModelScope.launch {
            val budget = persistAll()
            val outcome =
                service.testConnection(
                    baseUrl = baseUrl.value,
                    apiKey = apiKey.value,
                    model = model.value,
                )
            _testState.value =
                when (outcome) {
                    is AiSummaryOutcome.Success ->
                        AiSummaryTestState.Pass(outcome.model, outcome.latencyMs)
                    is AiSummaryOutcome.Failure -> AiSummaryTestState.Fail(outcome.message)
                }
            refreshCosts(budget)
        }
    }

    /** Saves first, then probes OpenRouter's Jev `/api/alpha/decisions` endpoint. */
    fun testJevConnection() {
        if (_jevTestState.value == AiSummaryTestState.Running) return
        _jevTestState.value = AiSummaryTestState.Running
        viewModelScope.launch {
            val budget = persistAll()
            val outcome =
                decisionsClient.testJevConnection(
                    baseUrl = baseUrl.value,
                    apiKey = apiKey.value,
                )
            _jevTestState.value =
                when (outcome) {
                    is DecisionOutcome.Success ->
                        AiSummaryTestState.Pass(outcome.model, outcome.latencyMs)
                    is DecisionOutcome.Failure -> AiSummaryTestState.Fail(outcome.message)
                }
            refreshCosts(budget)
        }
    }
}
