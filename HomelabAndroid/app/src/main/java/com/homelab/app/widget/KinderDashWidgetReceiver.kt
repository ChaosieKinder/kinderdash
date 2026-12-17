package com.homelab.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.updateAll

/**
 * Owns the refresh schedule's lifecycle, so the periodic work only exists while a widget is actually
 * placed. Both widgets draw the same data, so they share one schedule and one request.
 */
abstract class RefreshingWidgetReceiver : GlanceAppWidgetReceiver() {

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
        val manager = AppWidgetManager.getInstance(context)
        val anyLeft = listOf(KinderDashWidgetReceiver::class.java, StatusWidgetReceiver::class.java)
            .any { manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty() }
        if (!anyLeft) DashboardRefreshWorker.cancel(context)
    }
}

class KinderDashWidgetReceiver : RefreshingWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = KinderDashWidget()
}

class StatusWidgetReceiver : RefreshingWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StatusWidget()
}

/** Redraws every placed widget from stored data. */
suspend fun updateAllWidgets(context: Context) {
    KinderDashWidget().updateAll(context)
    StatusWidget().updateAll(context)
}

/** Tap anywhere on either widget to force a refresh. */
class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        DashboardRefreshWorker.refreshNow(context)
    }
}
