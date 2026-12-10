package es.skyhours.app.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import es.skyhours.app.sky.ScheduleKind
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoPlaceTest {
    private val tsv = listOf(
        "Madrid		ES	29	40.4165	-3.7026	Europe/Madrid	3255944",
        "Barcelona		ES	56	41.3888	2.159	Europe/Madrid	1686208",
        "Las Palmas		ES	53	28.1	-15.4	Atlantic/Canary	378000",
        "Kyiv	Kyiv	UA	12	50.45	30.52	Europe/Kyiv	2797553",
    ).joinToString("\n")

    private fun city(zone: String, canonical: (String) -> String = { it }) = AutoPlace.cityFor(zone, canonical) { tsv.byteInputStream() }

    private val madrid = City("Madrid", "Madrid", "ES", "29", 40.4165, -3.7026, "Europe/Madrid", 3255944)
    private val canarias = City("Las Palmas", "Las Palmas", "ES", "53", 28.1, -15.4, "Atlantic/Canary", 378000)

    // ---- the city of a zone --------------------------------------------------------------------

    @Test fun theMostPopulatedCityOfTheZoneWins() {
        assertEquals("Madrid", city("Europe/Madrid")?.name)
        assertEquals("Las Palmas", city("Atlantic/Canary")?.name)
    }

    @Test fun aZoneWithoutCitiesGivesNothing() {
        assertNull(city("UTC"))
        assertNull(city("Etc/GMT+5"))
    }

    @Test fun aliasesOfAZoneFindItsCity() {
        val canon = { id: String -> if (id == "Europe/Kiev") "Europe/Kyiv" else id }
        assertEquals("Kyiv", city("Europe/Kiev", canon)?.name)
        assertNull(city("Europe/Kiev"))
    }

    @Test fun theRealCityBaseKnowsTheBigZones() {
        val f = File("src/main/assets/cities.tsv")
        fun top(z: String) = AutoPlace.cityFor(z) { f.inputStream() }?.name
        assertEquals("Madrid", top("Europe/Madrid"))
        assertEquals("London", top("Europe/London"))
        assertEquals("Tokyo", top("Asia/Tokyo"))
        assertEquals("Mexico City", top("America/Mexico_City"))
        assertNotNull(top("America/New_York"))
        assertNotNull(top("Australia/Sydney"))
        assertNotNull(top("Atlantic/Canary"))
        assertNull(top("UTC"))
    }

    // ---- first run ------------------------------------------------------------------------------

    @Test fun firstRunUsesTheRealSunInTheZonesCityMarkedAutomatic() {
        val s = AutoPlace.resolve(AppSettings(), "Europe/Madrid", madrid)
        assertEquals(ScheduleKind.SUN, s.schedule)
        assertTrue(s.placeAuto)
        assertEquals("Europe/Madrid", s.placeZone)
        assertEquals(40.4165, s.latitude!!, 1e-6)
        assertEquals(madrid.storageLabel, s.placeName)
        assertFalse("choosing nothing is not choosing", s.scheduleChosen)
        assertFalse(s.fixed)
    }

    @Test fun aZoneWithoutACityKeepsTheOriginalSchedule() {
        val before = AppSettings()
        assertSame(before, AutoPlace.resolve(before, "UTC", null))
    }

    @Test fun nothingToDoOnceTheZoneIsAlreadyServed() {
        val s = AutoPlace.resolve(AppSettings(), "Europe/Madrid", madrid)
        assertFalse(AutoPlace.needed(s, "Europe/Madrid"))
        assertSame(s, AutoPlace.resolve(s, "Europe/Madrid", madrid))
    }

    // ---- following the zone ---------------------------------------------------------------------

    @Test fun anAutomaticPlaceFollowsAChangeOfZone() {
        val s = AutoPlace.resolve(AppSettings(), "Europe/Madrid", madrid)
        assertTrue(AutoPlace.needed(s, "Atlantic/Canary"))
        val moved = AutoPlace.resolve(s, "Atlantic/Canary", canarias)
        assertEquals(canarias.storageLabel, moved.placeName)
        assertEquals("Atlantic/Canary", moved.placeZone)
        assertTrue(moved.placeAuto)
        assertEquals(ScheduleKind.SUN, moved.schedule)
    }

    @Test fun anAutomaticPlaceInAZoneWithoutCitiesIsLetGo() {
        val s = AutoPlace.resolve(AppSettings(), "Europe/Madrid", madrid)
        val lost = AutoPlace.resolve(s, "UTC", null)
        assertFalse(lost.hasPlace)
        assertFalse(lost.placeAuto)
        assertEquals(ScheduleKind.ORIGINAL, lost.schedule)
        // and the first-run rule applies again when the phone goes back to a zone with a city
        assertTrue(AutoPlace.needed(lost, "Europe/Madrid"))
    }

    // ---- the user's choices end it --------------------------------------------------------------

    @Test fun aPlaceTheUserPickedIsNeverTouched() {
        val own = AppSettings().withChosenPlace(39.47, -0.38, "Valencia, Spain")
        assertFalse(own.placeAuto)
        assertTrue(own.scheduleChosen)
        assertFalse(AutoPlace.needed(own, "Atlantic/Canary"))
        assertSame(own, AutoPlace.resolve(own, "Atlantic/Canary", canarias))
    }

    @Test fun pickingAScheduleOrAModeEndsTheAutomaticPlaceRule() {
        val automatic = AutoPlace.resolve(AppSettings(), madrid.timezone, madrid)
        val chosen = automatic.withManualScheduleChoice().copy(schedule = ScheduleKind.SUN)
        assertTrue(chosen.scheduleChosen)
        assertFalse(chosen.placeAuto)
        assertNull(chosen.placeZone)
        assertEquals(automatic.latitude, chosen.latitude)
        assertEquals(automatic.longitude, chosen.longitude)
        assertEquals(automatic.placeName, chosen.placeName)
        assertSame(chosen, AutoPlace.resolve(chosen, canarias.timezone, canarias))
        assertFalse(AutoPlace.needed(automatic.copy(scheduleChosen = true), canarias.timezone))
    }

    @Test fun forgettingTheLocationDoesNotBringTheAutomaticPlaceBack() {
        val auto = AutoPlace.resolve(AppSettings(), "Europe/Madrid", madrid)
        val forgot = auto.forgetPlace()
        assertFalse(forgot.hasPlace)
        assertEquals(ScheduleKind.ORIGINAL, forgot.schedule)
        assertFalse(AutoPlace.needed(forgot, "Europe/Madrid"))
        assertSame(forgot, AutoPlace.resolve(forgot, "Europe/Madrid", madrid))
    }

    @Test fun migrationOnlyAddsTheChosenFlagToExplicitLegacySettings() = runBlocking {
        val migration = SettingsRepository.legacyScheduleMigration
        val chosen = booleanPreferencesKey("schedule_chosen")
        val fixed = booleanPreferencesKey("fixed")
        val schedule = stringPreferencesKey("schedule")
        val custom = stringPreferencesKey("custom_minutes")
        val explicit = listOf(
            preferencesOf(fixed to true, stringPreferencesKey("fixed_sky") to "sky-1204"),
            preferencesOf(schedule to "CUSTOM", custom to "sky-1204=730"),
            preferencesOf(schedule to "ORIGINAL", custom to "sky-1204=730"),
            preferencesOf(schedule to "SUN"),
            preferencesOf(doublePreferencesKey("lat") to 40.41, doublePreferencesKey("lon") to -3.70),
        )
        for (old in explicit) {
            assertTrue(migration.shouldMigrate(old))
            val migrated = migration.migrate(old)
            assertEquals(old.asMap() + Pair(chosen, true), migrated.asMap())
            assertFalse(migration.shouldMigrate(migrated))
        }
        assertFalse(migration.shouldMigrate(emptyPreferences()))
        assertFalse(migration.shouldMigrate(preferencesOf(schedule to "ORIGINAL", fixed to false)))
        assertFalse(migration.shouldMigrate(preferencesOf(schedule to "SUN", chosen to false)))
        assertFalse(migration.shouldMigrate(preferencesOf(
            schedule to "SUN", chosen to false, booleanPreferencesKey("place_auto") to true,
            doublePreferencesKey("lat") to madrid.latitude, doublePreferencesKey("lon") to madrid.longitude,
        )))
    }

    @Test fun legacyChoicesSavedAsUnchosenInUtcSurviveMovingToMadrid() = runBlocking {
        val migration = SettingsRepository.legacyScheduleMigration
        val chosen = booleanPreferencesKey("schedule_chosen")
        val fixed = booleanPreferencesKey("fixed")
        val schedule = stringPreferencesKey("schedule")
        val lat = doublePreferencesKey("lat")
        val lon = doublePreferencesKey("lon")
        val originalSettings = listOf(
            preferencesOf(chosen to false, fixed to true),
            preferencesOf(chosen to false, schedule to "CUSTOM"),
            preferencesOf(chosen to false, schedule to "SUN", lat to canarias.latitude, lon to canarias.longitude),
        )
        for (old in originalSettings) {
            assertTrue(migration.shouldMigrate(old))
            val migrated = migration.migrate(old)
            assertEquals(old.asMap() + Pair(chosen, true), migrated.asMap())
            val settings = AppSettings(
                fixed = migrated[fixed] ?: false,
                schedule = migrated[schedule]?.let(ScheduleKind::valueOf) ?: ScheduleKind.ORIGINAL,
                latitude = migrated[lat],
                longitude = migrated[lon],
                scheduleChosen = migrated[chosen] ?: false,
            )
            assertSame(settings, AutoPlace.resolve(settings, "UTC", null))
            assertSame(settings, AutoPlace.resolve(settings, madrid.timezone, madrid))
        }
    }

    @Test fun migrationClearsAutomaticMarkersButKeepsTheChosenPlace() = runBlocking {
        val migration = SettingsRepository.legacyScheduleMigration
        val automatic = booleanPreferencesKey("place_auto")
        val zone = stringPreferencesKey("place_zone")
        val old = preferencesOf(
            booleanPreferencesKey("schedule_chosen") to true,
            stringPreferencesKey("schedule") to "SUN",
            automatic to true,
            zone to madrid.timezone,
            stringPreferencesKey("place_name") to madrid.label(java.util.Locale.ENGLISH),
            doublePreferencesKey("lat") to madrid.latitude,
            doublePreferencesKey("lon") to madrid.longitude,
        )
        assertTrue(migration.shouldMigrate(old))
        val migrated = migration.migrate(old)
        assertEquals(old.asMap() - zone + Pair(automatic, false), migrated.asMap())
        assertFalse(migration.shouldMigrate(migrated))
    }

    @Test fun androidPreviewUsesTheSameResolvedSkyWithoutWritingIt() = runBlocking {
        val original = AppSettings()
        var stored = original
        val resolver = AutoPlaceResolver(this, { madrid.timezone }, { madrid }) { change ->
            change(stored).also { stored = it }
        }
        val preview = resolver.resolveAndSave(original, preview = true)
        assertSame(original, stored)
        assertEquals(ScheduleKind.SUN, preview.schedule)
        assertEquals(madrid.storageLabel, preview.placeName)
        assertEquals(preview, resolver.resolveAndSave(stored))
        assertEquals(preview, stored)
    }

    @Test fun lateResultForThePreviousZoneCannotOverwriteTheCurrentPlace() = runBlocking {
        var zone = madrid.timezone
        var stored = AppSettings()
        val oldLookupStarted = CompletableDeferred<Unit>()
        val releaseOld = CountDownLatch(1)
        val resolver = AutoPlaceResolver(CoroutineScope(coroutineContext + Dispatchers.IO), { zone }, { id ->
            if (id == madrid.timezone) {
                oldLookupStarted.complete(Unit)
                check(releaseOld.await(5, TimeUnit.SECONDS))
                madrid
            } else canarias
        }) { change -> change(stored).also { stored = it } }
        val old = async { resolver.resolveAndSave(stored) }
        try {
            oldLookupStarted.await()
            zone = canarias.timezone
            resolver.resolveAndSave(stored)
        } finally {
            releaseOld.countDown()
        }
        old.await()
        assertEquals(canarias.timezone, stored.placeZone)
        assertEquals(canarias.storageLabel, stored.placeName)
    }

    @Test fun theZoneAndManualChoiceAreCheckedInsideTheWrite() = runBlocking {
        val original = AppSettings()
        var zone = madrid.timezone
        var stored = original
        val resolver = AutoPlaceResolver(this, { zone }, { madrid }) { change ->
            zone = canarias.timezone // the zone changes while the store queues the write
            change(stored).also { stored = it }
        }
        assertSame(original, resolver.resolveAndSave(original))

        zone = madrid.timezone
        val manual = original.withManualScheduleChoice().copy(fixed = true)
        val chosenWhileWaiting = AutoPlaceResolver(this, { zone }, { madrid }) { change ->
            stored = manual
            change(stored).also { stored = it }
        }
        assertSame(manual, chosenWhileWaiting.resolveAndSave(original))
    }

    @Test fun searchesShareAnInFlightLookupAndCacheAnEmptyResult() = runBlocking {
        val initial = AppSettings()
        val lookups = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val resolver = AutoPlaceResolver(CoroutineScope(coroutineContext + Dispatchers.IO), { "UTC" }, {
            lookups.incrementAndGet()
            started.complete(Unit)
            check(release.await(5, TimeUnit.SECONDS))
            null
        }) { error("a missing city on first run needs no write") }
        val first = async { resolver.resolveAndSave(initial) }
        started.await()
        val second = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            resolver.resolveAndSave(initial, preview = true)
        }
        release.countDown()
        assertSame(initial, first.await())
        assertSame(initial, second.await())
        assertSame(initial, resolver.resolveAndSave(initial))
        assertEquals(1, lookups.get())
    }
}
