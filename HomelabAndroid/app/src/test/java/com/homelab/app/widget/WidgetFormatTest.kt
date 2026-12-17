package com.homelab.app.widget

import com.homelab.app.domain.model.ServicesSection
import com.homelab.app.domain.model.StorageSection
import com.homelab.app.domain.model.StorageVolume
import com.homelab.app.domain.model.WidgetData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetFormatTest {

    private val gb = 1024L * 1024 * 1024

    @Test
    fun `bytes switch to terabytes before reaching four digits`() {
        assertEquals("68 GB", formatBytes(68 * gb))
        assertEquals("30.0 TB", formatBytes(30 * 1024 * gb))
        assertEquals("1.0 TB", formatBytes(1010 * gb))
    }

    @Test
    fun `storage colour follows how full the disk is`() {
        assertEquals(Severity.GOOD, storageSeverity(StorageVolume("a", 74, 100)))
        assertEquals(Severity.WARNING, storageSeverity(StorageVolume("a", 75, 100)))
        assertEquals(Severity.DANGER, storageSeverity(StorageVolume("a", 90, 100)))
        assertEquals(Severity.GOOD, storageSeverity(StorageVolume("a", 0, 0)))
    }

    @Test
    fun `an unreachable host is never green, even with matching counts`() {
        val services = ServicesSection(running = 22, total = 22, hostsDown = listOf("host-b"))
        assertEquals(Severity.DANGER, servicesSeverity(services))
        assertEquals("host-b offline", servicesDetail(services))
    }

    @Test
    fun `one stopped container warns and is named`() {
        val services = ServicesSection(running = 9, total = 10, problems = listOf("web"))
        assertEquals(Severity.WARNING, servicesSeverity(services))
        assertEquals("web", servicesDetail(services))
    }

    @Test
    fun `only sections that stopped updating are called out`() {
        val data = WidgetData("t", 0, storage = StorageSection(stale = true, volumes = emptyList()))
        assertEquals("Storage is old", statusNotice(data))
        assertNull(scheduleNotice(data))
        assertNull(statusNotice(data.copy(storage = null)))
    }
}
