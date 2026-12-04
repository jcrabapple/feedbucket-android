package me.ash.reader.domain.service

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import me.ash.reader.infrastructure.ai.AiTriageSettingsStore
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * T9 (SPEC-TRIAGE-v1) — best-effort background worker that runs Jev/fallback
 * Gate & Signal/Facts/Hype triage (and Wave T6 Story Dedupe) on newly synced
 * unread articles. Chained in [SyncWorker.enqueuePostSyncChain] after
 * [ReaderWorker] and before [DownloadWorker].
 *
 * Mirrors [ReaderWorker] (E9c): when AI Triage is OFF, returns
 * `Result.success()` immediately with zero network work; per-article failures
 * are isolated and NEVER trigger `Result.retry()`.
 */
@HiltWorker
class TriageWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val triageService: TriageService,
    private val triageSettingsStore: AiTriageSettingsStore,
    private val accountService: AccountService,
    private val workManager: WorkManager,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val settings = triageSettingsStore.snapshot()
        if (!settings.triageEnabled) {
            return Result.success()
        }
        val accountId =
            inputData.getInt(KEY_ACCOUNT_ID, -1).takeIf { it != -1 }
                ?: accountService.getCurrentAccountId()
        return try {
            val summary = triageService.triagePendingBatch(accountId)
            Timber.tag(TAG).d(
                "triage batch: processed=%d ok=%d skipped=%d failed=%d hitBudget=%s more=%s",
                summary.processed,
                summary.succeeded,
                summary.skipped,
                summary.failed,
                summary.hitBudget,
                summary.hasMoreLikely,
            )
            if (summary.hasMoreLikely) {
                enqueueContinuation(
                    workManager = workManager,
                    accountId = accountId,
                    wifiOnly = settings.triageWifiOnly,
                    chargingOnly = settings.triageChargingOnly,
                )
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "triage worker: structural failure — retry")
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "RLog"
        const val KEY_ACCOUNT_ID = "accountId"
        const val TRIAGE_TAG = "TRIAGE_TAG"
        const val CONTINUATION_WORK_NAME = "TRIAGE_CONTINUATION"

        fun request(
            accountId: Int,
            wifiOnly: Boolean = true,
            chargingOnly: Boolean = false,
        ): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<TriageWorker>()
                .addTag(TRIAGE_TAG)
                .addTag(SyncWorker.ONETIME_WORK_TAG)
                .setInputData(workDataOf(KEY_ACCOUNT_ID to accountId))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(
                            if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
                        )
                        .setRequiresCharging(chargingOnly)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()

        fun enqueueContinuation(
            workManager: WorkManager,
            accountId: Int,
            wifiOnly: Boolean,
            chargingOnly: Boolean,
        ) {
            workManager.enqueueUniqueWork(
                CONTINUATION_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request(accountId = accountId, wifiOnly = wifiOnly, chargingOnly = chargingOnly),
            )
        }
    }
}
