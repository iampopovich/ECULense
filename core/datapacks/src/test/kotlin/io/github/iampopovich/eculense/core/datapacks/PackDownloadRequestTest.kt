package io.github.iampopovich.eculense.core.datapacks

import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackDownloadRequestTest {
    @Test
    fun `a pack is a regular work that needs a network`() {
        val r = DataPacks.downloadRequest("vehicles", "v1")
        assertFalse(r.workSpec.expedited)
        assertEquals(NetworkType.CONNECTED, r.workSpec.constraints.requiredNetworkType)
        assertTrue("datapack:vehicles" in r.tags)
        assertEquals("vehicles", r.workSpec.input.getString("id"))
    }
}
