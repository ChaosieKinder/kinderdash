package com.homelab.app.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.homelab.app.data.local.WidgetStore
import com.homelab.app.data.remote.WidgetServiceClient
import com.homelab.app.data.remote.WidgetServiceException
import com.homelab.app.util.Logger
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * Refreshes the widget's data off its render path, with one request to the widget service.
 *
 * A failed refresh keeps the previous data and records why, so the header can say so.
 */
@HiltWorker
class DashboardRefreshWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val client: WidgetServiceClient,
    private val store: WidgetStore
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val connection = store.connection()
        if (connection == null) {
            store.saveError(NOT_SET_UP)
        } else {
            try {
                store.saveData(client.fetch(connection))
            } catch (error: WidgetServiceException) {
                Logger.w(TAG, "Widget refresh failed: ${error.message}")
                store.saveError(error.message.orEmpty())
            }
        }
        KinderDashWidget().updateAll(applicationContext)
        // Always success: the next periodic run is the retry, and a tap forces one sooner.
        return Result.success()
    }

    companion object {
        private const val TAG = "DashboardRefreshWorker"
        private const val PERIODIC_WORK = "kinderdash-dashboard-refresh"
        private const val ONE_SHOT_WORK = "kinderdash-dashboard-refresh-now"

        /** Daily job from before the widget service. Its worker class no longer exists. */
        private const val RETIRED_SLOW_WORK = "kinderdash-slow-facts-refresh"

        /** 15 minutes is WorkManager's floor for periodic work; anything smaller is silently raised. */
        private const val REFRESH_INTERVAL_MINUTES = 15L

        internal const val NOT_SET_UP = "Not set up"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<DashboardRefreshWorker>(
                REFRESH_INTERVAL_MINUTES, TimeUnit.MINUTES
            ).setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            ).build()

            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(RETIRED_SLOW_WORK)
            workManager.enqueueUniquePeriodicWork(
                PERIODIC_WORK,
                // KEEP, not UPDATE: re-enqueueing on every widget placement would otherwise reset
                // the interval each time and delay the next run indefinitely.
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        /** Immediate refresh — on placement, and on tap. */
        fun refreshNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                ONE_SHOT_WORK,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<DashboardRefreshWorker>().build()
            )
        }

        /** Called when the last widget is removed — nothing left to refresh for. */
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK)
        }
    }
}
