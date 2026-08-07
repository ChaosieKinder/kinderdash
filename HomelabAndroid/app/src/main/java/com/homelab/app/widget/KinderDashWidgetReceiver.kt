package com.homelab.app.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters

/**
 * Manifest entry point for the widget. Also owns the refresh schedule's lifecycle, so the periodic
 * work only exists while at least one widget is actually placed.
 */
class KinderDashWidgetReceiver : GlanceAppWidgetReceiver() {

    override val glanceAppWidget: GlanceAppWidget = KinderDashWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        scheduleWidgetWork(context)
        // Periodic work does not run immediately on enqueue, so without this the first widget would
        // sit empty for up to 15 minutes — and a whole day for the slow-tier figures.
        DashboardRefreshWorker.refreshNow(context)
        SlowFactsRefreshWorker.refreshNow(context)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)

        // Self-healing, and not merely belt-and-braces: onEnabled fires only for the FIRST widget
        // ever placed. An app update, a force-stop, or anything that drops the WorkManager schedule
        // would otherwise leave an already-placed widget permanently stale with no way back short of
        // removing and re-adding it. schedule() uses KEEP, so this is idempotent.
        scheduleWidgetWork(context)

        // Safe to refresh here because updatePeriodMillis is 0 — the system doesn't drive onUpdate
        // on a timer, so this only runs on explicit update requests and restores.
        //
        // Only the fast tier. onUpdate fires on restores and app updates, and kicking off the
        // section walk each time would undo the saving the slow tier exists for; its own periodic
        // schedule is what keeps it current.
        DashboardRefreshWorker.refreshNow(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        // Only when nothing of any kind is left — the per-service widgets read the same snapshot,
        // so removing the full-page one must not stop refreshing for them.
        if (!anyWidgetPlaced(context)) {
            DashboardRefreshWorker.cancel(context)
            SlowFactsRefreshWorker.cancel(context)
        }
    }
}

/** Tap anywhere on the widget to force a refresh. */
class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        DashboardRefreshWorker.refreshNow(context)
    }
}
