package com.homelab.app.widget

import com.homelab.app.domain.model.ScheduleDay
import com.homelab.app.domain.model.ScheduleEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Glance clips overflow silently, so a plan must either fit or say that it scrolls. */
class SchedulePlannerTest {

    private fun week(vararg counts: Int) = counts.mapIndexed { index, count ->
        ScheduleDay("2030-01-0${index + 1}", List(count) { ScheduleEntry("Show $it", 0, 1, 0) })
    }

    @Test
    fun `every show is listed, and a plan that doesn't scroll fits`() {
        val weeks = listOf(
            week(0, 0, 0, 0, 0, 0, 0),
            week(1, 4, 3, 3, 4, 2, 1),
            week(0, 15, 2, 0, 11, 1, 1),
            week(9, 9, 9, 9, 9, 9, 9)
        )
        for (days in weeks) for (height in 60..900 step 15) for (columns in 1..2) for (scale in listOf(0.85f, 1f, 1.3f)) {
            val plan = SchedulePlanner.plan(days, height.toFloat(), columns, scale)
            val case = "height=$height columns=$columns scale=$scale"
            assertEquals(case, days, plan.columns.flatten())
            assertTrue(case, plan.columns.size <= columns)
            val fits = plan.columns.all { SchedulePlanner.heightDp(it, plan.textSp, scale) <= height }
            assertEquals(case, !fits, plan.scrolls)
        }
    }

    @Test
    fun `a quiet week uses the largest text in one column`() {
        val plan = SchedulePlanner.plan(week(1, 1, 1, 1, 1, 1, 1), 500f, 2, 1f)
        assertEquals(SchedulePlanner.MAX_TEXT_SP, plan.textSp)
        assertEquals(1, plan.columns.size)
    }

    @Test
    fun `a busy week prefers a second column over smaller text`() {
        val plan = SchedulePlanner.plan(week(1, 4, 3, 3, 4, 2, 1), 320f, 2, 1f)
        assertEquals(SchedulePlanner.MAX_TEXT_SP, plan.textSp)
        assertEquals(2, plan.columns.size)
    }

    @Test
    fun `text shrinks before the schedule scrolls`() {
        val days = week(1, 4, 3, 3, 4, 2, 1)
        val smallest = SchedulePlanner.heightDp(days, SchedulePlanner.MIN_TEXT_SP, 1f)
        assertFalse(SchedulePlanner.plan(days, smallest, 1, 1f).scrolls)
        assertTrue(SchedulePlanner.plan(days, smallest - 1, 1, 1f).scrolls)
    }
}
