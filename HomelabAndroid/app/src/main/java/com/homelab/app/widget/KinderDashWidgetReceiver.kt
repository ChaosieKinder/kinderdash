package com.homelab.app.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback

/**
 * Manifest entry point for the widget. Also owns the refresh schedule's lifecycle, so the periodic
 * work only exists while the widget is actually placed.
 */
class KinderDashWidgetReceiver : GlanceAppWidgetReceiver() {

    override val glanceAppWidget: GlanceAppWidget = KinderDashWidget()

    /**
     * Schedules from here rather than onEnabled, which fires only for the first widget ever placed.
     * An app update or force-stop that drops the WorkManager schedule would otherwise leave a placed
     * widget permanently stale.
     *
     * Refreshing here is safe because updatePeriodMillis is 0, so this runs on placement, restores
     * and app updates rather than on a timer.
     */
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        DashboardRefreshWorker.schedule(context)
        DashboardRefreshWorker.refreshNow(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        DashboardRefreshWorker.cancel(context)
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
