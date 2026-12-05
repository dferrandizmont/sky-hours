package es.skyhours.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsDefaultsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun versionOnePreferencesGetNewDefaultsWithoutMigratingAndPersistEachToggle() = runBlocking {
        val file = File(folder.root, "settings.preferences_pb")
        val oldJob = SupervisorJob()
        val oldStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + oldJob)) { file }
        try {
            oldStore.edit {
                it[booleanPreferencesKey("onboarded")] = true
                it[stringPreferencesKey("schedule")] = "ORIGINAL"
                it[booleanPreferencesKey("sun_moon")] = false
            }
        } finally {
            oldJob.cancelAndJoin()
        }

        val migration = SettingsRepository.legacyScheduleMigration
        val job = SupervisorJob()
        val store = PreferenceDataStoreFactory.create(
            migrations = listOf(migration), scope = CoroutineScope(Dispatchers.IO + job),
        ) { file }
        try {
            val repository = SettingsRepository(store)
            val defaults = repository.flow.first()
            assertTrue(defaults.onboarded)
            assertFalse(defaults.sunMoon)
            assertTrue(defaults.sunArc)
            assertTrue(defaults.moonReal)
            assertTrue(defaults.skyEvents)
            assertFalse(defaults.oledNight)
            assertFalse(defaults.liveSky)
            val prefs = store.data.first()
            assertNull(prefs[booleanPreferencesKey("schedule_chosen")])
            assertNull(prefs[booleanPreferencesKey("sun_arc")])
            assertNull(prefs[booleanPreferencesKey("moon_real")])
            assertNull(prefs[booleanPreferencesKey("sky_events")])
            assertNull(prefs[booleanPreferencesKey("oled_night")])
            assertNull(prefs[booleanPreferencesKey("live_sky")])
            assertFalse(migration.shouldMigrate(prefs))

            repository.setSunArc(false)
            repository.setMoonReal(false)
            repository.setSkyEvents(false)
            repository.setOledNight(true)
            repository.setLiveSky(true)
            val updated = repository.flow.first()
            assertEquals(defaults.copy(sunArc = false, moonReal = false, oledNight = true, skyEvents = false, liveSky = true), updated)
            assertEquals(true, store.data.first()[booleanPreferencesKey("live_sky")])
            assertFalse(updated.toConfig().sunArc)
            assertFalse(updated.toConfig().moonReal)
            assertFalse(updated.toConfig().skyEvents)
            assertTrue(updated.renderOptions().oledNight)
            assertFalse(migration.shouldMigrate(store.data.first()))
        } finally {
            job.cancelAndJoin()
        }
    }
}
