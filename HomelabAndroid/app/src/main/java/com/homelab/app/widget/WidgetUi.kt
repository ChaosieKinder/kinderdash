package com.homelab.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.homelab.app.data.local.WidgetSnapshot
import com.homelab.app.data.local.WidgetStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

// Opaque cards on a transparent page: the widget floats on the wallpaper, and the text keeps its
// contrast whatever is behind it.
internal val Card = Color(0xFF1F2933)
internal val Track = Color(0xFF374350)
internal val Foreground = Color(0xFFF3F4F6)
internal val Muted = Color(0xFF9CA3AF)
internal val Green = Color(0xFF2FB38F)
internal val Amber = Color(0xFFF5B942)
internal val Red = Color(0xFFF87171)

/** Both widgets use the same side padding, so their cards line up when stacked. */
internal val PagePadding = 12.dp
internal val CardPadding = 12.dp

internal fun Int.sp() = TextUnit(toFloat(), TextUnitType.Sp)

@Composable
internal fun Message(text: String) =
    Text(text, style = TextStyle(color = ColorProvider(Muted), fontSize = 15.sp()))

internal fun emptyMessage(error: String?): String = when (error) {
    null -> "Loading…"
    DashboardRefreshWorker.NOT_SET_UP -> "Open KinderDash and add the widget service address in Settings"
    else -> "$error. Tap to retry"
}

internal suspend fun widgetSnapshot(context: Context): WidgetSnapshot = EntryPointAccessors
    .fromApplication(context.applicationContext, WidgetEntryPoint::class.java)
    .widgetStore()
    .snapshot()

/** GlanceAppWidget is constructed by the framework, so Hilt has to be reached rather than injected. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun widgetStore(): WidgetStore
}
