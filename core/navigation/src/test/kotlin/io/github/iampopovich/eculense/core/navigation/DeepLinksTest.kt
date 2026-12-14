package io.github.iampopovich.eculense.core.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinksTest {
    private val adapter = HubEntry(Hub.SETTINGS, ConnectDestination, titleRes = 1, subtitleRes = 0, icon = 0, order = 10)
    private val analysis = HubEntry(Hub.PITSTOP, AnalysisDestination, titleRes = 2, subtitleRes = 0, icon = 0, order = 10)
    private val tabs = listOf(DashboardDestination, StatsDestination, PitstopDestination, SettingsDestination)

    @Test
    fun `connect link opens the adapter screen on top of Settings`() {
        assertEquals(ConnectDestination, DeepLinks.destination(DeepLinks.CONNECT))
        assertEquals(listOf(SettingsDestination, ConnectDestination), DeepLinks.backStack(ConnectDestination, listOf(adapter, analysis), tabs))
    }

    @Test
    fun `pit-stop links keep landing on top of Pit-stop`() {
        assertEquals(listOf(PitstopDestination, AnalysisDestination), DeepLinks.backStack(AnalysisDestination, listOf(adapter, analysis), tabs))
    }

    @Test
    fun `missing feature or tab gives no back stack`() {
        assertNull(DeepLinks.backStack(ConnectDestination, listOf(analysis), tabs))
        assertNull(DeepLinks.backStack(ConnectDestination, listOf(adapter), tabs - SettingsDestination))
        assertNull(DeepLinks.destination("unknown"))
    }

    private val backup = HubEntry(Hub.SETTINGS, BackupDestination, titleRes = 3, subtitleRes = 0, icon = 0, order = 25)
    private val packs = HubEntry(Hub.SETTINGS, DataPacksDestination, titleRes = 4, subtitleRes = 0, icon = 0, order = 30)

    @Test
    fun `backup not finished opens the Backup screen on top of Settings`() {
        assertEquals(BackupDestination, DeepLinks.destination(DeepLinks.BACKUP))
        assertEquals(listOf(SettingsDestination, BackupDestination), DeepLinks.backStack(BackupDestination, listOf(analysis, backup, packs), tabs))
    }

    @Test
    fun `download not finished opens the Data packs screen on top of Settings`() {
        assertEquals(DataPacksDestination, DeepLinks.destination(DeepLinks.DATA_PACKS))
        assertEquals(listOf(SettingsDestination, DataPacksDestination), DeepLinks.backStack(DataPacksDestination, listOf(backup, packs), tabs))
        // :feature:datapacks removed from the build: the app just opens
        assertNull(DeepLinks.backStack(DataPacksDestination, listOf(backup), tabs))
    }
}
