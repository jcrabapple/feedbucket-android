package me.ash.reader.ui.page.settings.triage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.ash.reader.domain.data.ArticlePagingListUseCase
import me.ash.reader.domain.model.triage.TasteChange
import me.ash.reader.domain.model.triage.TasteReview
import me.ash.reader.domain.repository.TasteReviewDao
import me.ash.reader.domain.service.AgreementStats
import me.ash.reader.domain.service.TasteService
import me.ash.reader.domain.service.WeeklyAgreementBucket
import javax.inject.Inject

/** T19 (SPEC-TRIAGE-v1) — ViewModel for Settings → AI → Taste & Feedback. */
@HiltViewModel
class AiTasteSettingsViewModel @Inject constructor(
    private val tasteService: TasteService,
    private val tasteReviewDao: TasteReviewDao,
    private val articlePagingListUseCase: ArticlePagingListUseCase,
) : ViewModel() {

    val reviews: StateFlow<List<TasteReview>> =
        tasteReviewDao.observeRecentReviews(10).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val proposals: StateFlow<List<TasteChange>> =
        tasteReviewDao.observeProposals().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val changes: StateFlow<List<TasteChange>> =
        tasteReviewDao.observeChanges(50).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    private val _agreement = MutableStateFlow(AgreementStats(0, 0))
    val agreement: StateFlow<AgreementStats> = _agreement.asStateFlow()

    private val _weeklyAgreement = MutableStateFlow<List<WeeklyAgreementBucket>>(emptyList())
    val weeklyAgreement: StateFlow<List<WeeklyAgreementBucket>> = _weeklyAgreement.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    init {
        refreshAgreement()
    }

    private fun refreshAgreement() {
        viewModelScope.launch {
            val (overall, weekly) = tasteService.getWeeklyAgreement()
            _agreement.value = overall
            _weeklyAgreement.value = weekly
        }
    }

    fun reviewNow() {
        viewModelScope.launch {
            val review = tasteService.runTasteReview(force = true)
            _statusMessage.value =
                review?.summary ?: "No new votes or labels since the last review."
            refreshAgreement()
            if (review != null) articlePagingListUseCase.rollGeneration()
        }
    }

    fun applyProposal(changeId: Long) {
        viewModelScope.launch {
            if (tasteService.applyProposal(changeId)) {
                articlePagingListUseCase.rollGeneration()
            }
        }
    }

    fun dismissProposal(changeId: Long) {
        viewModelScope.launch {
            tasteService.dismissProposal(changeId)
        }
    }

    fun undoChange(changeId: Long) {
        viewModelScope.launch {
            if (tasteService.undoChange(changeId)) {
                articlePagingListUseCase.rollGeneration()
            }
        }
    }
}
