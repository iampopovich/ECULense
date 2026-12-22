package io.github.iampopovich.eculense.core.ai

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings of older versions and of older backups keep working. */
class LegacyPrefsTest {
    private val provider = stringPreferencesKey("provider")
    private val url = stringPreferencesKey("base_url")
    private val key = stringPreferencesKey("api_key")
    private val oldConsent = stringSetPreferencesKey("car_data_consent")
    private val oldUse = booleanPreferencesKey("use_car_data")
    private val consent = stringSetPreferencesKey("data_consent")
    private val use = booleanPreferencesKey("use_context")

    @Test
    fun `the former custom server becomes Other with its unwritten default address`() = runTest {
        val old = mutablePreferencesOf(provider to "OPENAI_COMPATIBLE", key to "encrypted")
        assertTrue(LegacyPrefs.connection.shouldMigrate(old))
        val new = LegacyPrefs.connection.migrate(old)
        assertEquals("OTHER", new[provider])
        assertEquals("http://192.168.1.10:1234/v1", new[url])
        assertEquals("encrypted", new[key])
        assertEquals("http://10.0.0.2/v1", LegacyPrefs.connection.migrate(mutablePreferencesOf(provider to "OPENAI_COMPATIBLE", url to "http://10.0.0.2/v1"))[url])
        assertFalse(LegacyPrefs.connection.shouldMigrate(mutablePreferencesOf(provider to "DEEPSEEK")))
        assertFalse(LegacyPrefs.connection.shouldMigrate(new))
    }

    @Test
    fun `consents and the data switch move to the new names once`() = runTest {
        val new = LegacyPrefs.chat.migrate(mutablePreferencesOf(oldConsent to setOf("DEEPSEEK"), oldUse to false))
        assertEquals(setOf("DEEPSEEK"), new[consent])
        assertEquals(false, new[use])
        assertFalse(LegacyPrefs.chat.shouldMigrate(new))
        // A choice made in the new version is not overwritten.
        assertEquals(true, LegacyPrefs.chat.migrate(mutablePreferencesOf(oldUse to false, use to true))[use])
    }
}
