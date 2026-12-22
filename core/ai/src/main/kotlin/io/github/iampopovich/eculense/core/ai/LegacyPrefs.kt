package io.github.iampopovich.eculense.core.ai

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey

/**
 * Settings written before the assistant moved to android-ai-kit, also inside older `.eculense` backups: a restored file
 * is migrated the next time it is opened.
 */
internal object LegacyPrefs {
    /** The former «custom server» provider; its default address was never written to the file. */
    val connection: DataMigration<Preferences> = migration({ it[PROVIDER] == LEGACY_CUSTOM }) { p ->
        p[PROVIDER] = "OTHER"
        if (p[BASE_URL] == null) p[BASE_URL] = LEGACY_CUSTOM_URL
    }

    /** Consents and the «my car data» switch under the key names of the kit. A newer choice wins. */
    val chat: DataMigration<Preferences> = migration({ CAR_CONSENT in it || USE_CAR_DATA in it }) { p ->
        p[CAR_CONSENT]?.let { p[CONSENT] = p[CONSENT].orEmpty() + it }
        p[USE_CAR_DATA]?.let { if (USE_CONTEXT !in p) p[USE_CONTEXT] = it }
        p.remove(CAR_CONSENT)
        p.remove(USE_CAR_DATA)
    }

    private fun migration(needed: (Preferences) -> Boolean, change: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) =
        object : DataMigration<Preferences> {
            override suspend fun shouldMigrate(currentData: Preferences) = needed(currentData)
            override suspend fun migrate(currentData: Preferences): Preferences = currentData.toMutablePreferences().also(change)
            override suspend fun cleanUp() = Unit
        }

    private val PROVIDER = stringPreferencesKey("provider")
    private val BASE_URL = stringPreferencesKey("base_url")
    private const val LEGACY_CUSTOM = "OPENAI_COMPATIBLE"
    private const val LEGACY_CUSTOM_URL = "http://192.168.1.10:1234/v1"

    private val CAR_CONSENT = stringSetPreferencesKey("car_data_consent")
    private val USE_CAR_DATA = booleanPreferencesKey("use_car_data")
    private val CONSENT = stringSetPreferencesKey("data_consent")
    private val USE_CONTEXT = booleanPreferencesKey("use_context")
}
