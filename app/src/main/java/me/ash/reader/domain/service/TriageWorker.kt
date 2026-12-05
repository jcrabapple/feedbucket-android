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
import me.ash.reader.domain.data.ArticlePagingListUseCase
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
    private val articlePagingListUseCase: ArticlePagingListUseCase,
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
        val sinceOverrideMs =
            inputData.getLong(KEY_SINCE_OVERRIDE_MS, -1L).takeIf { it >= 0L }
        val isManual = inputData.getBoolean(KEY_IS_MANUAL, false)
        return try {
            val summary =
                triageService.triagePendingBatch(
                    accountId = accountId,
                    sinceOverrideMs = sinceOverrideMs,
                )
            Timber.tag(TAG).d(
                "triage batch: processed=%d ok=%d skipped=%d failed=%d hitBudget=%s more=%s",
                summary.processed,
                summary.succeeded,
                summary.skipped,
                summary.failed,
                summary.hitBudget,
                summary.hasMoreLikely,
            )
            if (summary.succeeded > 0) {
                articlePagingListUseCase.rollGeneration()
            }
            if (summary.hasMoreLikely) {
                enqueueContinuation(
                    workManager = workManager,
                    accountId = accountId,
                    wifiOnly = if (isManual) false else settings.triageWifiOnly,
                    chargingOnly = if (isManual) false else settings.triageChargingOnly,
                    sinceOverrideMs = sinceOverrideMs,
                    isManual = isManual,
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
        const val KEY_SINCE_OVERRIDE_MS = "sinceOverrideMs"
        const val KEY_IS_MANUAL = "isManual"
        const val TRIAGE_TAG = "TRIAGE_TAG"
        const val CONTINUATION_WORK_NAME = "TRIAGE_CONTINUATION"
        const val MANUAL_BACKFILL_WINDOW_MS = 7L * 24L * 3_600_000L

        fun request(
            accountId: Int,
            wifiOnly: Boolean = true,
            chargingOnly: Boolean = false,
            sinceOverrideMs: Long? = null,
            isManual: Boolean = false,
        ): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<TriageWorker>()
                .addTag(TRIAGE_TAG)
                .addTag(SyncWorker.ONETIME_WORK_TAG)
                .setInputData(
                    workDataOf(
                        KEY_ACCOUNT_ID to accountId,
                        KEY_SINCE_OVERRIDE_MS to (sinceOverrideMs ?: -1L),
                        KEY_IS_MANUAL to isManual,
                    )
                )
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
            sinceOverrideMs: Long? = null,
            isManual: Boolean = false,
        ) {
            workManager.enqueueUniqueWork(
                CONTINUATION_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request(
                    accountId = accountId,
                    wifiOnly = wifiOnly,
                    chargingOnly = chargingOnly,
                    sinceOverrideMs = sinceOverrideMs,
                    isManual = isManual,
                ),
            )
        }

        /**
         * Explicit user-initiated run ("Score unread now" or initial enable):
         * replaces any queued Wi-Fi-gated work, runs immediately on any active
         * network, and backfills the last 7 days of unread articles newest-first.
         */
        fun enqueueManualRun(
            workManager: WorkManager,
            accountId: Int,
            nowMs: Long = System.currentTimeMillis(),
        ) {
            val sinceMs = kotlin.math.max(0L, nowMs - MANUAL_BACKFILL_WINDOW_MS)
            workManager.enqueueUniqueWork(
                CONTINUATION_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request(
                    accountId = accountId,
                    wifiOnly = false,
                    chargingOnly = false,
                    sinceOverrideMs = sinceMs,
                    isManual = true,
                ),
            )
        }
    }
}
