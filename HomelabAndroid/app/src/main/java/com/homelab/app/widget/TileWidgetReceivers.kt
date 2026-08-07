package com.homelab.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver

/**
 * Shared lifecycle for the per-service widgets.
 *
 * The interesting part is [onDisabled]. With a single widget, "the last one was removed" and "stop
 * refreshing" were the same event. With seven widget types they are not: `onDisabled` fires when
 * the last widget *of this type* goes, which says nothing about the other six. Cancelling there
 * would silently freeze every remaining widget the moment you removed any one kind — so the check
 * has to span all of them.
 */
abstract class TileWidgetReceiver : GlanceAppWidgetReceiver() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        scheduleWidgetWork(context)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        // Self-healing: onEnabled fires only for the first widget of this type ever placed, so an
        // app update or force-stop that drops the WorkManager schedule would otherwise leave a
        // placed widget permanently stale. schedule() uses KEEP, so this is idempotent.
        scheduleWidgetWork(context)
        DashboardRefreshWorker.refreshNow(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        if (!anyWidgetPlaced(context)) {
            DashboardRefreshWorker.cancel(context)
            SlowFactsRefreshWorker.cancel(context)
        }
    }
}

class CalendarWidgetReceiver : TileWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CalendarWidget()
}

class UptimeWidgetReceiver : TileWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = UptimeWidget()
}

class PlexWidgetReceiver : TileWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PlexWidget()
}

class HomeAssistantWidgetReceiver : TileWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HomeAssistantWidget()
}

class NextcloudWidgetReceiver : TileWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NextcloudWidget()
}

class TransmissionWidgetReceiver : TileWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TransmissionWidget()
}

/**
 * Every receiver this app declares. Kept next to the receivers themselves so adding one is a
 * single-file change — a receiver missing from here would keep refreshing after the last widget was
 * removed, which is invisible until someone reads a battery report.
 */
private val WIDGET_RECEIVERS = listOf(
    KinderDashWidgetReceiver::class.java,
    CalendarWidgetReceiver::class.java,
    UptimeWidgetReceiver::class.java,
    PlexWidgetReceiver::class.java,
    HomeAssistantWidgetReceiver::class.java,
    NextcloudWidgetReceiver::class.java,
    TransmissionWidgetReceiver::class.java
)

/** True while at least one widget of any kind is on a home screen. */
internal fun anyWidgetPlaced(context: Context): Boolean {
    val manager = AppWidgetManager.getInstance(context) ?: return false
    return WIDGET_RECEIVERS.any { receiver ->
        runCatching {
            manager.getAppWidgetIds(ComponentName(context, receiver)).isNotEmpty()
        }.getOrDefault(false)
    }
}

/** Both tiers, scheduled together — every widget reads the snapshot both of them feed. */
internal fun scheduleWidgetWork(context: Context) {
    DashboardRefreshWorker.schedule(context)
    SlowFactsRefreshWorker.schedule(context)
}
