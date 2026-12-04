package me.ash.reader.domain.service

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.*
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit
import me.ash.reader.domain.model.account.Account
import me.ash.reader.infrastructure.ai.AiTriageSettingsStore

@HiltWorker
class SyncWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val rssService: RssService,
    private val workManager: WorkManager,
    private val accountService: AccountService,
    private val triageSettingsStore: AiTriageSettingsStore,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val data = inputData
        val accountId = data.getInt("accountId", -1)
        require(accountId != -1)
        val feedId = data.getString("feedId")
        val groupId = data.getString("groupId")

        return rssService
            .get()
            .sync(accountId = accountId, feedId = feedId, groupId = groupId)
            .also {
                // E3/E9 — the keep-archived cleanup stays; the legacy
                // `deleteCacheFor` loop is gone with the disk cache (the
                // canonical extraction store is the article row).
                rssService.get().clearKeepArchivedArticles()
                enqueuePostSyncChain(accountService.getAccountById(accountId))
            }
    }

    /**
     * S27a/S28a/T9 — post-sync chain: ReaderWorker (auto-extraction) →
     * [optional TriageWorker when AI Triage is enabled] →
     * DownloadWorker (pending downloads under UNMETERED; +charging when the
     * account requires it) → WidgetUpdateWorker.
     */
    private suspend fun enqueuePostSyncChain(account: Account?) {
        val triageSettings = triageSettingsStore.snapshot()
        var chain =
            workManager.beginUniqueWork(
                uniqueWorkName = POST_SYNC_WORK_NAME,
                existingWorkPolicy = ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<ReaderWorker>()
                    .addTag(READER_TAG)
                    .addTag(ONETIME_WORK_TAG)
                    .setBackoffCriteria(
                        backoffPolicy = BackoffPolicy.EXPONENTIAL,
                        backoffDelay = 30,
                        timeUnit = TimeUnit.SECONDS,
                    )
                    .build(),
            )
        val accountId = account?.id
        if (triageSettings.triageEnabled && accountId != null) {
            chain =
                chain.then(
                    TriageWorker.request(
                        accountId = accountId,
                        wifiOnly = triageSettings.triageWifiOnly,
                        chargingOnly = triageSettings.triageChargingOnly,
                    )
                )
        }
        chain
            .then(
                DownloadWorker.bulkRequest(
                    requiresCharging = account?.syncOnlyWhenCharging?.value == true
                )
            )
            .then(OneTimeWorkRequestBuilder<WidgetUpdateWorker>().build())
            .enqueue()
    }

    companion object {
        private const val SYNC_WORK_NAME_PERIODIC = "FeedBucket"
        @Deprecated("do not use")
        private const val READER_WORK_NAME_PERIODIC = "FETCH_FULL_CONTENT_PERIODIC"
        private const val POST_SYNC_WORK_NAME = "POST_SYNC_WORK"

        private const val SYNC_ONETIME_NAME = "SYNC_ONETIME"

        const val SYNC_TAG = "SYNC_TAG"
        const val READER_TAG = "READER_TAG"
        const val ONETIME_WORK_TAG = "ONETIME_WORK_TAG"
        const val PERIODIC_WORK_TAG = "PERIODIC_WORK_TAG"

        fun cancelOneTimeWork(workManager: WorkManager) {
            workManager.cancelUniqueWork(SYNC_ONETIME_NAME)
        }

        fun cancelPeriodicWork(workManager: WorkManager) {
            workManager.cancelUniqueWork(SYNC_WORK_NAME_PERIODIC)
            workManager.cancelUniqueWork(READER_WORK_NAME_PERIODIC)
        }

        fun enqueueOneTimeWork(workManager: WorkManager, inputData: Data = workDataOf()) {
            workManager
                .beginUniqueWork(
                    SYNC_ONETIME_NAME,
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<SyncWorker>()
                        .addTag(SYNC_TAG)
                        .addTag(ONETIME_WORK_TAG)
                        .setInputData(inputData)
                        .build(),
                )
                .enqueue()
        }

        fun enqueuePeriodicWork(account: Account, workManager: WorkManager) {
            val syncInterval = account.syncInterval
            val syncOnlyWhenCharging = account.syncOnlyWhenCharging
            val syncOnlyOnWiFi = account.syncOnlyOnWiFi
            val workState =
                workManager
                    .getWorkInfosForUniqueWork(SYNC_WORK_NAME_PERIODIC)
                    .get()
                    .firstOrNull()
                    ?.state

            val policy =
                if (workState == WorkInfo.State.ENQUEUED || workState == WorkInfo.State.RUNNING)
                    ExistingPeriodicWorkPolicy.UPDATE
                else ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE

            workManager.enqueueUniquePeriodicWork(
                SYNC_WORK_NAME_PERIODIC,
                policy,
                PeriodicWorkRequestBuilder<SyncWorker>(syncInterval.value, TimeUnit.MINUTES)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiresCharging(syncOnlyWhenCharging.value)
                            .setRequiredNetworkType(
                                if (syncOnlyOnWiFi.value) NetworkType.UNMETERED
                                else NetworkType.CONNECTED
                            )
                            .build()
                    )
                    .setBackoffCriteria(
                        backoffPolicy = BackoffPolicy.EXPONENTIAL,
                        backoffDelay = 30,
                        timeUnit = TimeUnit.SECONDS,
                    )
                    .setInputData(workDataOf("accountId" to account.id))
                    .addTag(SYNC_TAG)
                    .addTag(PERIODIC_WORK_TAG)
                    .setInitialDelay(syncInterval.value, TimeUnit.MINUTES)
                    .build(),
            )

            workManager.cancelUniqueWork(READER_WORK_NAME_PERIODIC)
        }
    }
}
