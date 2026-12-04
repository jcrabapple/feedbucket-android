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
import me.ash.reader.domain.model.triage.UserCheck
import me.ash.reader.domain.repository.UserCheckDao
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.CheckPreviewItem
import me.ash.reader.domain.service.CheckPreviewOutcome
import me.ash.reader.domain.service.UserCheckService
import javax.inject.Inject

sealed interface CheckPreviewUiState {
    data object Idle : CheckPreviewUiState
    data object Running : CheckPreviewUiState
    data class Result(val items: List<CheckPreviewItem>, val model: String, val costUsd: Double) : CheckPreviewUiState
    data class Error(val message: String) : CheckPreviewUiState
}

/** T20/T22 (SPEC-TRIAGE-v1) — ViewModel for Settings → AI → Custom Checks. */
@HiltViewModel
class AiChecksSettingsViewModel @Inject constructor(
    private val userCheckDao: UserCheckDao,
    private val userCheckService: UserCheckService,
    private val accountService: AccountService,
) : ViewModel() {

    val checks: StateFlow<List<UserCheck>> =
        userCheckDao.observeAllChecks().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    private val _previewState = MutableStateFlow<CheckPreviewUiState>(CheckPreviewUiState.Idle)
    val previewState: StateFlow<CheckPreviewUiState> = _previewState.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun addTemplate(template: UserCheck) {
        viewModelScope.launch {
            val res =
                userCheckService.createCheck(
                    name = template.name,
                    iconKey = template.iconKey,
                    kind = template.kind,
                    question = template.question,
                    lowLabel = template.lowLabel,
                    highLabel = template.highLabel,
                    levels = template.levels,
                    colorScheme = template.colorScheme,
                )
            _error.value = res.exceptionOrNull()?.message
        }
    }

    fun saveCustomCheck(
        name: String,
        kind: String,
        question: String,
        lowLabel: String,
        highLabel: String,
        levels: Int,
        optionsCsv: String,
        colorScheme: String,
        onSuccess: () -> Unit,
    ) {
        viewModelScope.launch {
            val options =
                optionsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val res =
                userCheckService.createCheck(
                    name = name,
                    iconKey = "label",
                    kind = kind,
                    question = question,
                    lowLabel = lowLabel.ifBlank { null },
                    highLabel = highLabel.ifBlank { null },
                    levels = if (kind == UserCheck.KIND_SCALE) levels else null,
                    options = options,
                    colorScheme = colorScheme,
                )
            if (res.isSuccess) {
                _error.value = null
                _previewState.value = CheckPreviewUiState.Idle
                onSuccess()
            } else {
                _error.value = res.exceptionOrNull()?.message
            }
        }
    }

    fun toggleEnabled(check: UserCheck) {
        viewModelScope.launch {
            userCheckService.toggleEnabled(check.id, !check.enabled)
        }
    }

    fun deleteCheck(checkId: Long) {
        viewModelScope.launch {
            userCheckService.deleteCheck(checkId)
        }
    }

    fun previewDraft(
        name: String,
        kind: String,
        question: String,
        lowLabel: String,
        highLabel: String,
        levels: Int,
        optionsCsv: String,
    ) {
        if (_previewState.value == CheckPreviewUiState.Running) return
        _previewState.value = CheckPreviewUiState.Running
        viewModelScope.launch {
            val options = optionsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val optionsJson = if (kind == UserCheck.KIND_CHOICE) UserCheckService.encodeOptions(options) else null
            val normLevels = if (kind == UserCheck.KIND_SCALE) levels.coerceIn(2, 10) else null
            val draft =
                UserCheck(
                    id = 0,
                    name = name.ifBlank { "Preview" },
                    iconKey = "label",
                    kind = kind,
                    question = question.trim(),
                    lowLabel = lowLabel.ifBlank { null },
                    highLabel = highLabel.ifBlank { null },
                    levels = normLevels,
                    optionsJson = optionsJson,
                    fingerprint =
                        UserCheckService.computeFingerprint(
                            kind,
                            question.trim(),
                            lowLabel.ifBlank { null },
                            highLabel.ifBlank { null },
                            normLevels,
                            optionsJson,
                        ),
                    createdAt = System.currentTimeMillis(),
                )
            val accountId = accountService.getCurrentAccountId()
            when (val outcome = userCheckService.previewDraft(draft, accountId)) {
                is CheckPreviewOutcome.Success ->
                    _previewState.value =
                        CheckPreviewUiState.Result(outcome.items, outcome.model, outcome.totalCostUsd)
                is CheckPreviewOutcome.Failure ->
                    _previewState.value = CheckPreviewUiState.Error(outcome.message)
            }
        }
    }

    fun resetPreview() {
        _previewState.value = CheckPreviewUiState.Idle
    }
}
