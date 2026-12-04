package me.ash.reader.domain.service

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import me.ash.reader.infrastructure.ai.AiTriageSettingsStore
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * T19 (SPEC-TRIAGE-v1) — zero-AI daily Taste Review periodic worker.
 * Runs in one Room transaction, nudges feed weights from recent votes, and
 * proposes larger step shifts for explicit user approval.
 */
@HiltWorker
class TasteReviewWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val tasteService: TasteService,
    private val triageSettingsStore: AiTriageSettingsStore,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        if (!triageSettingsStore.snapshot().triageEnabled) return Result.success()
        return try {
            val review = tasteService.runTasteReview(force = false)
            if (review != null) {
                Timber.tag(TAG).d("taste review completed: %s", review.summary)
            }
            Result.success()
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "taste review failed")
            Result.success()
        }
    }

    companion object {
        private const val TAG = "RLog"
        const val WORK_NAME = "FEEDBUCKET_TASTE_REVIEW"

        fun enqueueDaily(workManager: WorkManager) {
            workManager.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<TasteReviewWorker>(1, TimeUnit.DAYS).build(),
            )
        }

        fun cancel(workManager: WorkManager) {
            workManager.cancelUniqueWork(WORK_NAME)
        }
    }
}
