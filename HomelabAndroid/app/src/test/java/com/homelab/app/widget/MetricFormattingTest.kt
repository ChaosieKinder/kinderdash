package com.homelab.app.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * How a metric's number and its suffix are set.
 *
 * Both rules exist because the figures got big and mixed once library totals landed: a bare
 * "20999" has to be counted rather than read, and a unit set at the same weight as the number
 * competes with it.
 */
class MetricFormattingTest {

    private var original: Locale? = null

    private fun withLocale(locale: Locale, block: () -> Unit) {
        original = Locale.getDefault()
        Locale.setDefault(locale)
        try {
            block()
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `thousands are grouped`() = withLocale(Locale.US) {
        assertEquals("20,999", formatValue(20_999))
        assertEquals("1,284", formatValue(1_284))
    }

    @Test
    fun `numbers below a thousand are untouched`() = withLocale(Locale.US) {
        assertEquals("0", formatValue(0))
        assertEquals("212", formatValue(212))
        assertEquals("999", formatValue(999))
    }

    @Test
    fun `millions group at every step`() = withLocale(Locale.US) {
        assertEquals("1,000,000", formatValue(1_000_000))
    }

    @Test
    fun `grouping follows the locale, not a hardcoded comma`() = withLocale(Locale.GERMANY) {
        // German groups with a full stop. Hardcoding "," would be wrong here.
        assertEquals("20.999", formatValue(20_999))
    }

    @Test
    fun `negative values still group`() = withLocale(Locale.US) {
        // Not expected from any current metric, but the formatter must not mangle one.
        assertEquals("-1,500", formatValue(-1_500))
    }

    @Test
    fun `alphabetic suffixes are units and get raised`() {
        assertTrue(isRaisedUnit("GB"))
        assertTrue(isRaisedUnit("TB"))
        assertTrue(isRaisedUnit("MB"))
    }

    @Test
    fun `percent stays inline`() {
        // Not conventionally superscript, and it reads as part of the figure.
        assertFalse(isRaisedUnit("%"))
    }

    @Test
    fun `a denominator stays inline`() {
        // "20/20" is a ratio. Raising "/20" would make it look like a footnote marker.
        assertFalse(isRaisedUnit("/20"))
        assertFalse(isRaisedUnit("/5"))
    }

    @Test
    fun `no suffix is not a unit`() {
        assertFalse(isRaisedUnit(null))
        assertFalse(isRaisedUnit(""))
    }
}
