package com.homelab.app.widget

import android.content.Context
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
import com.homelab.app.data.local.SlowFactsStore
import com.homelab.app.domain.manager.DashboardAggregator
import com.homelab.app.domain.model.SlowFacts
import com.homelab.app.util.Logger
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * Refreshes the figures that don't move — library totals, disk usage — once a day.
 *
 * This is the whole point of the tiering. Counting Plex libraries costs one request per section
 * plus the sections list; on the fifteen-minute cycle that was ~96 runs a day for a number that
 * changes maybe twice. Here it is one run, and the fast cycle drops to one request per service.
 */
@HiltWorker
class SlowFactsRefreshWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val aggregator: DashboardAggregator,
    private val slowFactsStore: SlowFactsStore
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val previous = slowFactsStore.load() ?: SlowFacts()
            val facts = aggregator.loadSlowFacts(System.currentTimeMillis(), previous)
            slowFactsStore.save(facts)

            // Splice the new figures into what's on screen now. Without this they would sit in the
            // store unseen for up to fifteen minutes, which on first placement is the difference
            // between a tile with library counts and a tile without.
            DashboardRefreshWorker.refreshNow(applicationContext)

            // loadSlowFacts only advances the timestamp when something actually refreshed, so an
            // unmoved one means every service failed. Retry rather than wait out the full day.
            if (facts.generatedAtMillis == previous.generatedAtMillis) {
                Logger.w(TAG, "Slow refresh reached nothing; retrying")
                Result.retry()
            } else {
                Result.success()
            }
        } catch (error: Exception) {
            // Per-service failures are already absorbed inside loadSlowFacts, so reaching here
            // means something structural.
            Logger.e(TAG, "Slow refresh failed: ${error.message}")
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "SlowFactsRefreshWorker"
        private const val PERIODIC_WORK = "kinderdash-slow-facts-refresh"
        private const val ONE_SHOT_WORK = "kinderdash-slow-facts-refresh-now"

        private const val REFRESH_INTERVAL_HOURS = 24L

        /**
         * A six-hour flex window on a 24-hour period. The saving here isn't the request count —
         * it's letting the system fire this alongside whatever else it was already waking up for,
         * instead of demanding its own radio power-up at a fixed moment.
         */
        private const val FLEX_INTERVAL_HOURS = 6L

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SlowFactsRefreshWorker>(
                REFRESH_INTERVAL_HOURS, TimeUnit.HOURS,
                FLEX_INTERVAL_HOURS, TimeUnit.HOURS
            ).setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    // Deliberately not UNMETERED. Six small requests once a day is nothing on
                    // cellular, whereas a phone that goes a week without wifi would otherwise show
                    // a week-old library count. Battery is the constraint worth having here.
                    .setRequiresBatteryNotLow(true)
                    .build()
            ).build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK,
                // KEEP for the same reason as the fast tier: re-enqueueing on every placement would
                // reset the interval and push the next run out indefinitely.
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        /**
         * Immediate run, for first placement — otherwise the tiles that depend on these figures
         * would stay blank until the periodic window came round.
         */
        fun refreshNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                ONE_SHOT_WORK,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<SlowFactsRefreshWorker>()
                    .setConstraints(
                        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                    )
                    .build()
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK)
        }
    }
}
