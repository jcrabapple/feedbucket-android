package me.ash.reader.ui.page.settings.triage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.ash.reader.domain.data.ArticlePagingListUseCase
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.TasteReviewWorker
import me.ash.reader.domain.service.TriageWorker
import me.ash.reader.infrastructure.ai.AiTriageSettings
import me.ash.reader.infrastructure.ai.AiTriageSettingsStore
import javax.inject.Inject

/**
 * T5/T8/T11 (SPEC-TRIAGE-v1) — ViewModel for Settings → Signal & Triage.
 */
@HiltViewModel
class AiTriageSettingsViewModel @Inject constructor(
    private val settingsStore: AiTriageSettingsStore,
    private val accountService: AccountService,
    private val workManager: WorkManager,
    private val articlePagingListUseCase: ArticlePagingListUseCase,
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

    init {
        viewModelScope.launch {
            val snap = settingsStore.snapshot()
            interestsDraft.value = snap.gateInterests
            fallbackModelDraft.value = snap.triageFallbackModel
            _loaded.value = true
        }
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
            val current = settingsStore.snapshot()
            val normalized = AiTriageSettings.normalizeInterests(interestsDraft.value)
            interestsDraft.value = normalized
            settingsStore.saveGateSettings(
                gateEnabled = current.gateEnabled,
                gateThreshold = current.gateThreshold,
                gateInterests = normalized,
            )
            settingsStore.saveBudgetAndTransport(
                monthlyBudgetUsd = current.monthlyBudgetUsd,
                enforceBudgetOnManualSummaries = current.enforceBudgetOnManualSummaries,
                useJevWhenOpenRouter = current.useJevWhenOpenRouter,
                triageFallbackModel = fallbackModelDraft.value,
                triageWifiOnly = current.triageWifiOnly,
                triageChargingOnly = current.triageChargingOnly,
            )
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
            TriageWorker.enqueueContinuation(
                workManager = workManager,
                accountId = accountId,
                wifiOnly = false, // explicit manual trigger ignores Wi-Fi constraint
                chargingOnly = false,
            )
        }
    }
}
