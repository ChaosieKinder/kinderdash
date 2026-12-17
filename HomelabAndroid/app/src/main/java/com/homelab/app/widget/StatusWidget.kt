package com.homelab.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.homelab.app.data.local.WidgetSnapshot
import com.homelab.app.domain.model.ServicesSection
import com.homelab.app.domain.model.StorageVolume
import com.homelab.app.domain.model.WidgetData

/** Disk space and the container count, as a strip with no title. Shares [KinderDashWidget]'s data. */
class StatusWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = widgetSnapshot(context)
        provideContent { StatusStrip(snapshot) }
    }
}

private const val TITLE_SP = 13
private const val DETAIL_SP = 12
private val BarHeight = 6.dp
private val BarGap = 5.dp
private val ColumnGap = 12.dp
private val RowGap = 8.dp

/** Room for "● 41/41 containers" at the normal text size. */
private val FullCountWidth = 130.dp

/** Room for "● 41/41" and a short notice such as "Can't reach server". */
private val ShortCountWidth = 100.dp

private fun textHeight(sp: Int, fontScale: Float): Dp = (sp * 1.4f * fontScale).dp

@Composable
internal fun StatusStrip(snapshot: WidgetSnapshot) {
    val size = LocalSize.current
    val fontScale = LocalContext.current.resources.configuration.fontScale
    val volumeHeight = textHeight(TITLE_SP, fontScale) + BarGap * 2 + BarHeight + textHeight(DETAIL_SP, fontScale)
    val twoRows = volumeHeight + RowGap + textHeight(TITLE_SP, fontScale)
    val data = snapshot.data

    Box(
        modifier = GlanceModifier.fillMaxSize().padding(horizontal = PagePadding)
            .clickable(actionRunCallback<RefreshWidgetAction>())
    ) {
        Column(
            modifier = GlanceModifier.fillMaxSize()
                .background(Card).cornerRadius(16.dp).padding(horizontal = CardPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val notice = data?.let { snapshot.error ?: statusNotice(it) }
            val width = size.width - PagePadding * 2 - CardPadding * 2
            when {
                data == null -> Message(emptyMessage(snapshot.error))
                size.height >= twoRows + CardPadding * 2 -> {
                    Columns(data, width)
                    Spacer(GlanceModifier.height(RowGap))
                    ServicesLine(data.services, notice)
                }
                else -> {
                    val share = (width - ColumnGap * 2) / 3
                    val roomy = share >= FullCountWidth * fontScale
                    Columns(data, width, if (roomy) share else minOf(share, ShortCountWidth * fontScale)) {
                        ServicesColumn(data.services, notice, roomy)
                    }
                }
            }
        }
    }
}

/** The volumes side by side, with the container [count] as a last column when there's no row for it. */
@Composable
private fun Columns(data: WidgetData, width: Dp, countWidth: Dp = 0.dp, count: (@Composable () -> Unit)? = null) {
    val volumes = data.storage?.volumes.orEmpty()
    val columns = volumes.size.coerceAtLeast(1)
    val forVolumes = if (count != null) width - countWidth - ColumnGap else width
    val columnWidth = (forVolumes - ColumnGap * (columns - 1)) / columns

    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (volumes.isEmpty()) {
            Column(modifier = GlanceModifier.defaultWeight()) { StatusText("Storage unavailable", Muted, TITLE_SP) }
        }
        volumes.forEachIndexed { index, volume ->
            if (index > 0) Spacer(GlanceModifier.width(ColumnGap))
            Volume(volume, columnWidth, GlanceModifier.defaultWeight())
        }
        if (count != null) {
            Spacer(GlanceModifier.width(ColumnGap))
            Column(modifier = GlanceModifier.width(countWidth)) { count() }
        }
    }
}

@Composable
private fun Volume(volume: StorageVolume, width: Dp, modifier: GlanceModifier) {
    val fontScale = LocalContext.current.resources.configuration.fontScale
    val (used, free) = storageLabels(volume, width.value, DETAIL_SP, fontScale)
    Column(modifier = modifier) {
        StatusText(volume.name, Foreground, TITLE_SP)
        Spacer(GlanceModifier.height(BarGap))
        LinearProgressIndicator(
            progress = usedFraction(volume),
            color = ColorProvider(colorFor(storageSeverity(volume))),
            backgroundColor = ColorProvider(Track),
            modifier = GlanceModifier.fillMaxWidth().height(BarHeight)
        )
        Spacer(GlanceModifier.height(BarGap))
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            StatusText(used, Muted, DETAIL_SP, GlanceModifier.defaultWeight())
            StatusText(free, Muted, DETAIL_SP)
        }
    }
}

/** A [notice] means the numbers are old, so it outranks whatever they say and is never green. */
@Composable
private fun ServicesLine(services: ServicesSection?, notice: String?) {
    val count = services?.let { "● ${it.running}/${it.total} containers" } ?: "Services unavailable"
    val detail = notice ?: services?.let(::servicesDetail)
    StatusText(listOfNotNull(count, detail).joinToString(" · "), servicesColor(services, notice), TITLE_SP)
}

@Composable
private fun ServicesColumn(services: ServicesSection?, notice: String?, roomy: Boolean) {
    val color = servicesColor(services, notice)
    val detail = notice ?: services?.let(::servicesDetail)
    val count = services?.let { "● ${it.running}/${it.total}" + if (roomy) " containers" else "" }
    StatusText(count ?: "Services", color, TITLE_SP)
    Spacer(GlanceModifier.height(BarGap))
    StatusText(
        detail ?: if (services == null) "Unavailable" else if (roomy) "All running" else "containers",
        if (detail == null) Muted else color,
        DETAIL_SP
    )
}

private fun servicesColor(services: ServicesSection?, notice: String?): Color = when {
    notice != null -> Amber
    services == null -> Muted
    else -> colorFor(servicesSeverity(services))
}

@Composable
private fun StatusText(text: String, color: Color, sizeSp: Int, modifier: GlanceModifier = GlanceModifier) = Text(
    text = text,
    modifier = modifier,
    maxLines = 1,
    style = TextStyle(
        color = ColorProvider(color),
        fontSize = sizeSp.sp(),
        fontWeight = if (sizeSp == TITLE_SP) FontWeight.Medium else FontWeight.Normal
    )
)

private fun colorFor(severity: Severity): Color = when (severity) {
    Severity.GOOD -> Green
    Severity.WARNING -> Amber
    Severity.DANGER -> Red
}
