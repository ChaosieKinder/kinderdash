package com.homelab.app.widget

import android.app.Application
import android.appwidget.AppWidgetHostView
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import com.homelab.app.data.local.WidgetSnapshot
import com.homelab.app.domain.model.EntryState
import com.homelab.app.domain.model.ScheduleDay
import com.homelab.app.domain.model.ScheduleEntry
import com.homelab.app.domain.model.ScheduleSection
import com.homelab.app.domain.model.ServicesSection
import com.homelab.app.domain.model.StorageSection
import com.homelab.app.domain.model.StorageVolume
import com.homelab.app.domain.model.WidgetData
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Inflates the real widgets at each target size and checks that every show is listed, nothing is cut
 * off, and only a schedule too long for the page scrolls.
 * Images land in `app/build/widget-renders/`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "xhdpi")
class WidgetRenderTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private val today = LocalDate.of(2030, 1, 2)
    private val noon = millis(today, 12)

    private fun millis(date: LocalDate, hour: Int) =
        date.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun data(vararg counts: Int) = WidgetData(
        title = "Example.test",
        generatedAt = noon,
        schedule = ScheduleSection(days = counts.mapIndexed { index, count ->
            val date = today.plusDays(index - 1L)
            ScheduleDay(date.toString(), List(count) {
                val state = if (date > today) EntryState.UPCOMING else EntryState.entries[(it + index) % 4]
                ScheduleEntry(
                    title = if (it % 3 == 1) "A Series With a Remarkably Long Name That Keeps Going" else "Series ${it + 1}",
                    airsAt = millis(date, 8 + it),
                    total = if (it == 2) 3 else 1,
                    downloaded = if (it == 2) 1 else 0,
                    state = state
                )
            })
        }),
        storage = StorageSection(volumes = listOf(
            StorageVolume("Media server", 23_845_026_136_064, 32_985_281_724_416),
            StorageVolume("App server", 73_168_715_776, 5_815_065_772_032)
        )),
        services = ServicesSection(running = 41, total = 41)
    )

    private class Page(private val snapshot: WidgetSnapshot, private val now: Long, private val status: Boolean) : GlanceAppWidget() {
        override val sizeMode = SizeMode.Exact
        override suspend fun provideGlance(context: Context, id: GlanceId) =
            provideContent { if (status) StatusStrip(snapshot) else SchedulePage(snapshot, now) }
    }

    private fun render(name: String, snapshot: WidgetSnapshot, size: DpSize, status: Boolean = false): View = runBlocking {
        val density = context.resources.displayMetrics.density
        val views = Page(snapshot, noon, status).compose(context, size = size)
        // Not a plain FrameLayout: RemoteViews only fills lists inside a real widget host.
        val host = AppWidgetHostView(context)
        val root = views.apply(context, host)
        host.addView(root)
        val width = (size.width.value * density).toInt()
        val height = (size.height.value * density).toInt()
        host.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        host.layout(0, 0, width, height)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { drawColor(Color.rgb(18, 59, 51)) }.also(host::draw)
        File("build/widget-renders").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        host
    }

    private fun View.descendants(): List<View> =
        listOf(this) + if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).descendants() } else emptyList()

    private fun assertFits(name: String, root: View, scrolls: Boolean = false) {
        val all = root.descendants().filter { it.isShown || it.visibility == View.VISIBLE }
        assertEquals("$name: number of scrolling lists", if (scrolls) 1 else 0, all.count { it is ListView })
        all.filterIsInstance<TextView>().filter { it.text.isNotEmpty() }.forEach { text ->
            var top = 0
            var view: View = text
            while (view !== root && view.parent !is ListView) {
                val parent = view.parent as ViewGroup
                top += view.top
                assertTrue(
                    "$name: \"${text.text}\" is cut off",
                    top >= 0 && top + text.height <= parent.height
                )
                view = parent
            }
            assertTrue("$name: \"${text.text}\" has no height", text.height >= text.layout.height)
            if (text.text.endsWith(" used") || text.text.endsWith(" free")) {
                assertEquals("$name: \"${text.text}\" is shortened", 0, text.layout.getEllipsisCount(0))
            }
        }
    }

    private fun check(name: String, size: DpSize, vararg counts: Int, scrolls: Boolean = false) {
        val root = render(name, WidgetSnapshot(data(*counts), null), size)
        assertFits(name, root, scrolls)
        val titles = root.descendants().filterIsInstance<TextView>()
            .count { it.text.startsWith("Series ") || it.text.startsWith("A Series ") }
        assertEquals("$name: shows listed", counts.sum(), titles)
    }

    @Test fun phone() = check("phone", DpSize(380.dp, 640.dp), 1, 4, 3, 3, 4, 2, 1)

    @Test fun `folded cover`() = check("cover", DpSize(406.dp, 418.dp), 1, 4, 3, 3, 4, 2, 1, scrolls = true)

    @Test fun `unfolded inner`() = check("inner", DpSize(680.dp, 500.dp), 1, 4, 3, 3, 4, 2, 1)

    @Test fun `smallest allowed size`() = check("smallest", DpSize(250.dp, 200.dp), 1, 4, 3, 3, 4, 2, 1, scrolls = true)

    @Test fun `very busy week`() = check("busy", DpSize(380.dp, 640.dp), 2, 13, 6, 8, 12, 5, 7, scrolls = true)

    @Test fun `very busy week unfolded`() = check("busy-inner", DpSize(680.dp, 500.dp), 2, 13, 6, 8, 12, 5, 7, scrolls = true)

    @Test
    @Config(fontScale = 1.3f)
    fun `large system font`() = check("large-font", DpSize(380.dp, 640.dp), 1, 4, 3, 3, 4, 2, 1)

    private fun checkStatus(name: String, size: DpSize, snapshot: WidgetSnapshot = WidgetSnapshot(data(1), null)): List<String> {
        val root = render(name, snapshot, size, status = true)
        assertFits(name, root)
        return root.descendants().filterIsInstance<TextView>().map { it.text.toString() }
    }

    @Test
    fun `status strip`() {
        val oneRow = checkStatus("status-one-row", DpSize(406.dp, 68.dp))
        assertTrue("● 41/41" in oneRow && "21.7 TB" in oneRow && "68 GB" in oneRow)
        assertTrue("● 41/41 containers" in checkStatus("status-two-rows", DpSize(406.dp, 136.dp)))
        assertTrue("● 41/41 containers" in checkStatus("status-inner", DpSize(680.dp, 68.dp)))
        checkStatus("status-smallest", DpSize(300.dp, 60.dp))
    }

    @Test
    @Config(fontScale = 1.3f)
    fun `status strip with a large system font`() {
        checkStatus("status-large-font", DpSize(406.dp, 68.dp))
    }

    @Test
    fun `status strip says when its numbers are old`() {
        val offline = WidgetSnapshot(data(1), "Can't reach server")
        assertTrue("Can't reach server" in checkStatus("status-offline", DpSize(406.dp, 68.dp), offline))
        assertTrue("● 41/41 containers · Can't reach server" in checkStatus("status-offline-tall", DpSize(406.dp, 136.dp), offline))
    }

    @Test
    fun `status strip with problems and missing sections`() {
        val broken = data(1).copy(
            storage = null,
            services = ServicesSection(running = 39, total = 41, problems = listOf("web", "worker"))
        )
        assertTrue("web, worker" in checkStatus("status-problems", DpSize(406.dp, 68.dp), WidgetSnapshot(broken, null)))
        checkStatus("status-not-set-up", DpSize(406.dp, 68.dp), WidgetSnapshot(null, DashboardRefreshWorker.NOT_SET_UP))
    }

    @Test
    fun `schedule header shows a failed refresh`() {
        val root = render("problems", WidgetSnapshot(data(1, 4, 3, 3, 4, 2, 1), "Can't reach server"), DpSize(380.dp, 640.dp))
        assertFits("problems", root)
        assertTrue(root.descendants().filterIsInstance<TextView>().any { it.text.startsWith("Can't reach server") })
    }

    @Test
    fun `not set up`() {
        val root = render("not-set-up", WidgetSnapshot(null, DashboardRefreshWorker.NOT_SET_UP), DpSize(380.dp, 640.dp))
        assertEquals(1, root.descendants().filterIsInstance<TextView>().count { it.text.contains("Settings") })
    }
}
