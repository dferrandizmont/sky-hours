package es.skyhours.app.data

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsRecoveryTest {
    @Test fun readAndWriteIoFailuresReturnDefaults() = runBlocking {
        val unavailable = object : DataStore<Preferences> {
            override val data = flow<Preferences> { throw IOException("Read failed") }
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                throw IOException("Write failed")
            }
        }
        val repository = SettingsRepository(unavailable)
        assertEquals(AppSettings(), repository.flow.first())
        assertEquals(AppSettings(), repository.update { it.copy(fixed = true) })
        assertNull(repository.updateOrNull { it.copy(fixed = true) })
    }

    @Test fun theSameCollectorRecoversFromATransientReadFailure() = runBlocking {
        var reads = 0
        val store = object : DataStore<Preferences> {
            override val data = flow {
                if (reads++ == 0) throw IOException("Read failed")
                emit(preferencesOf(booleanPreferencesKey("onboarded") to true))
            }

            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                error("Unexpected write")
        }
        val repository = SettingsRepository(store)
        val settings = withTimeout(5_000) { repository.flow.take(2).toList() }
        assertEquals(listOf(AppSettings(), AppSettings(onboarded = true)), settings)
        assertEquals(2, reads)
    }

    @Test fun pickerRestorationWaitsForASuccessfulRead() = runBlocking {
        var reads = 0
        val store = object : DataStore<Preferences> {
            override val data = flow {
                if (reads++ == 0) throw IOException("Read failed")
                emit(preferencesOf(booleanPreferencesKey("lock_also_notice") to true))
            }

            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                error("Unexpected write")
        }
        val restored = withTimeout(5_000) { SettingsRepository(store).readWallpaperPicker() }
        assertTrue(restored.noticePending)
        assertEquals(2, reads)
    }

    @Test fun readRetriesBackOffToFiveMinutesAndResetAfterSuccess() {
        val readsAt = mutableListOf<Long>()
        val start = SystemClock.uptimeMillis()
        val store = object : DataStore<Preferences> {
            override val data = flow {
                readsAt += SystemClock.uptimeMillis() - start
                // A successful read of the same defaults still resets the delay.
                if (readsAt.size == 12) emit(emptyPreferences())
                if (readsAt.size <= 12) throw IOException("Read failed")
                emit(preferencesOf(booleanPreferencesKey("onboarded") to true))
            }

            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                error("Unexpected write")
        }
        val looper = Looper.getMainLooper()
        val settings = mutableListOf<AppSettings>()
        val collection = CoroutineScope(Handler(looper).asCoroutineDispatcher()).launch {
            SettingsRepository(store).flow.toList(settings)
        }
        try {
            shadowOf(looper).idleFor(1_112, TimeUnit.SECONDS)
            assertEquals(
                listOf(
                    0L, 1_000L, 3_000L, 7_000L, 15_000L, 31_000L, 63_000L, 127_000L,
                    255_000L, 511_000L, 811_000L, 1_111_000L, 1_112_000L,
                ),
                readsAt,
            )
            assertEquals(listOf(AppSettings(), AppSettings(onboarded = true)), settings)
        } finally {
            collection.cancel()
        }
    }

    @Test fun corruptPreferencesAreReplacedWithDefaults() = runBlocking {
        val dir = Files.createTempDirectory("sky-settings").toFile()
        val file = File(dir, "settings.preferences_pb")
        val corrupted = byteArrayOf(0xff.toByte(), 0xff.toByte())
        file.writeBytes(corrupted)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(
                corruptionHandler = settingsCorruptionHandler,
                scope = scope,
                produceFile = { file },
            )
            val repository = SettingsRepository(store)
            assertEquals(AppSettings(), repository.flow.first())
            assertFalse(file.readBytes().contentEquals(corrupted))
            assertEquals(true, repository.update { it.copy(onboarded = true) }.onboarded)
            assertEquals(true, repository.flow.first().onboarded)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
