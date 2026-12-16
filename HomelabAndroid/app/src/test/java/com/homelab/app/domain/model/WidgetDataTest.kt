package com.homelab.app.domain.model

import com.homelab.app.data.remote.parseServiceUrl
import com.homelab.app.di.NetworkModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetDataTest {

    @Test
    fun `reads the widget service's response`() {
        val body = """
            {"title":"example.test","generatedAt":1700000000000,
             "schedule":{"stale":false,"days":[{"date":"2030-01-01","entries":[
               {"title":"Show","airsAt":1700000000000,"total":2,"downloaded":1,"state":"downloading"}]}]},
             "storage":{"stale":true,"volumes":[{"name":"Media","usedBytes":32985281724416,"totalBytes":42985281724416}]},
             "services":null}
        """
        val data = NetworkModule.provideJson().decodeFromString(WidgetData.serializer(), body)
        assertEquals(EntryState.DOWNLOADING, data.schedule!!.days.single().entries.single().state)
        assertEquals(32985281724416, data.storage!!.volumes.single().usedBytes)
        assertNull(data.services)
    }

    @Test
    fun `service address needs https but not a typed scheme`() {
        assertEquals("https://widget.example.test/", parseServiceUrl(" widget.example.test/ ").toString())
        assertEquals("https://example.test/dash", parseServiceUrl("https://example.test/dash/").toString())
        assertNull(parseServiceUrl("http://widget.example.test"))
        assertNull(parseServiceUrl(""))
    }
}
