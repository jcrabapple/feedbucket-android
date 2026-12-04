package me.ash.reader.ui.page.settings.triage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.ash.reader.domain.data.ArticlePagingListUseCase
import me.ash.reader.infrastructure.ai.AiTriageSettings
import me.ash.reader.infrastructure.ai.AiTriageSettingsStore
import javax.inject.Inject

/** T15 (SPEC-TRIAGE-v1) — ViewModel for Settings → AI → For You Ranking. */
@HiltViewModel
class AiRankingSettingsViewModel @Inject constructor(
    private val settingsStore: AiTriageSettingsStore,
    private val articlePagingListUseCase: ArticlePagingListUseCase,
) : ViewModel() {

    val settings: StateFlow<AiTriageSettings> =
        settingsStore.settingsFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AiTriageSettings(),
        )

    fun save(
        sourceFactor: Double,
        signalFactor: Double,
        factsFactor: Double,
        hypeFactor: Double,
        storyFactor: Double,
        halfLifeHours: Int,
    ) {
        viewModelScope.launch {
            settingsStore.saveRankingSettings(
                sourceFactor = sourceFactor,
                signalFactor = signalFactor,
                factsFactor = factsFactor,
                hypeFactor = hypeFactor,
                storyFactor = storyFactor,
                halfLifeHours = halfLifeHours,
            )
            articlePagingListUseCase.rollGeneration()
        }
    }

    fun resetDefaults() {
        viewModelScope.launch {
            settingsStore.resetRankingDefaults()
            articlePagingListUseCase.rollGeneration()
        }
    }
}
