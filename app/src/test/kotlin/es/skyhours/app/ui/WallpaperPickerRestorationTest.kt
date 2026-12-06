package es.skyhours.app.ui

import android.app.Activity
import android.app.WallpaperManager
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.LockMode
import es.skyhours.app.wallpaper.LiveEngines
import es.skyhours.app.wallpaper.WallpaperActions
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WallpaperPickerRestorationTest {
    private val settings get() = (RuntimeEnvironment.getApplication() as SkyHoursApp).settings
    private val main get() = shadowOf(Looper.getMainLooper())
    private val both = WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK

    private fun await(condition: () -> Boolean) {
        repeat(500) {
            main.idle()
            if (condition()) return
            Thread.sleep(10)
        }
        assertTrue("Timed out waiting for the picker state", condition())
    }

    private fun openPicker(activity: ComponentActivity, vm: SkyViewModel) {
        var launched = false
        vm.openWallpaperPicker(activity, watchLock = true) { intent ->
            activity.startActivity(intent)
            launched = true
        }
        await { launched }
    }

    private fun reconciliation() = runBlocking { settings.readWallpaperPicker().reconciliation }

    @Test fun reconciliationResumesAfterProcessDeathImmediatelyAfterThePickerResult() {
        val resultState = Bundle()
        lateinit var beforeDeath: SkyViewModel
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            beforeDeath = ViewModelProvider(activity)[SkyViewModel::class.java]
            openPicker(activity, beforeDeath)
            beforeDeath.finishWallpaperPicker(Activity.RESULT_OK)
            assertFalse(beforeDeath.lockAlsoNotice.value)
            controller.saveInstanceState(resultState)
            await { reconciliation()?.deadline != null }
        }

        val engine = Any()
        LiveEngines.set(engine, both)
        try {
            Robolectric.buildActivity(ComponentActivity::class.java).setup(resultState).use { controller ->
                val restored = ViewModelProvider(controller.get())[SkyViewModel::class.java]
                assertNotSame(beforeDeath, restored)
                assertFalse(restored.lockAlsoNotice.value)
                await { restored.applied.value.lock }
                main.idleFor(1_500, TimeUnit.MILLISECONDS)
                await { restored.lockAlsoNotice.value }
                assertTrue(showLockAlsoNotice(restored.lockAlsoNotice.value, restored.applied.value))
            }
        } finally {
            LiveEngines.remove(engine)
        }
    }

    @Test fun aDeliveredResultSurvivesProcessDeathBeforeItsDeadlineIsWritten() {
        val resultState = Bundle()
        val writeStarted = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        runBlocking {
            try {
                Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                    val activity = controller.get()
                    val vm = ViewModelProvider(activity)[SkyViewModel::class.java]
                    openPicker(activity, vm)
                    // Hold an earlier transaction until the old ViewModel has been destroyed.
                    launch(Dispatchers.IO) {
                        settings.editWallpaperPicker {
                            writeStarted.countDown()
                            check(releaseWrite.await(5, TimeUnit.SECONDS))
                            it
                        }
                    }
                    assertTrue(writeStarted.await(5, TimeUnit.SECONDS))
                    vm.finishWallpaperPicker(Activity.RESULT_OK)
                    controller.saveInstanceState(resultState)
                }
            } finally {
                releaseWrite.countDown()
            }
        }
        assertNull(checkNotNull(reconciliation()).deadline)

        val engine = Any()
        LiveEngines.set(engine, both)
        try {
            Robolectric.buildActivity(ComponentActivity::class.java).setup(resultState).use { controller ->
                val restored = ViewModelProvider(controller.get())[SkyViewModel::class.java]
                await { reconciliation()?.deadline != null }
                main.idleFor(1_500, TimeUnit.MILLISECONDS)
                await { restored.lockAlsoNotice.value }
                assertEquals(LockMode.ANIMATED, runBlocking { settings.flow.first().lockMode })
            }
        } finally {
            LiveEngines.remove(engine)
        }
    }

    @Test fun thePickerBaselineAndPendingNoticeSurviveProcessDeath() {
        val pickerState = Bundle()
        lateinit var beforePicker: SkyViewModel
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            beforePicker = ViewModelProvider(activity)[SkyViewModel::class.java]
            val applied = WallpaperActions.applied(activity)
            assertTrue(applied.lockKnown)
            assertFalse(applied.lock)
            openPicker(activity, beforePicker)
            controller.saveInstanceState(pickerState)
        }

        val pendingNoticeState = Bundle()
        val engine = Any()
        LiveEngines.set(engine, both)
        try {
            lateinit var afterPicker: SkyViewModel
            Robolectric.buildActivity(ComponentActivity::class.java).setup(pickerState).use { controller ->
                afterPicker = ViewModelProvider(controller.get())[SkyViewModel::class.java]
                assertNotSame(beforePicker, afterPicker)
                assertFalse(afterPicker.lockAlsoNotice.value)

                afterPicker.finishWallpaperPicker(Activity.RESULT_OK)
                await { reconciliation()?.deadline != null }
                main.idleFor(1_500, TimeUnit.MILLISECONDS)
                await { afterPicker.lockAlsoNotice.value }
                assertTrue(afterPicker.lockAlsoNotice.value)
                controller.saveInstanceState(pendingNoticeState)
            }

            Robolectric.buildActivity(ComponentActivity::class.java).setup(pendingNoticeState).use { controller ->
                val restored = ViewModelProvider(controller.get())[SkyViewModel::class.java]
                assertNotSame(afterPicker, restored)
                await { restored.lockAlsoNotice.value }
                assertTrue(showLockAlsoNotice(restored.lockAlsoNotice.value, restored.refreshApplied()))
            }
        } finally {
            LiveEngines.remove(engine)
        }
    }

    @Test fun aNoticeEarnedWhileStoppedSurvivesRestorationAfterTheDeadline() {
        val resultState = Bundle()
        val engine = Any()
        try {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                val vm = ViewModelProvider(activity)[SkyViewModel::class.java]
                openPicker(activity, vm)
                vm.finishWallpaperPicker(Activity.RESULT_OK)
                controller.pause().stop().saveInstanceState(resultState)
                assertFalse(vm.lockAlsoNotice.value)

                await { reconciliation()?.deadline != null }
                LiveEngines.set(engine, both)
                main.idleFor(1_500, TimeUnit.MILLISECONDS)
                await { vm.lockAlsoNotice.value }
                assertTrue(reconciliation()?.noticeEarned == true)
            }

            ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(6))
            Robolectric.buildActivity(ComponentActivity::class.java).setup(resultState).use { controller ->
                val restored = ViewModelProvider(controller.get())[SkyViewModel::class.java]
                await { restored.lockAlsoNotice.value && reconciliation() == null }
                assertTrue(showLockAlsoNotice(restored.lockAlsoNotice.value, restored.applied.value))
            }
        } finally {
            LiveEngines.remove(engine)
        }
    }

    @Test fun restoringACompletedHomeOnlyUpdateDoesNotApplyAnExternalLockChange() {
        val resultState = Bundle()
        val engine = Any()
        runBlocking { settings.update { it.copy(lockMode = LockMode.ANIMATED) } }
        try {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                val vm = ViewModelProvider(activity)[SkyViewModel::class.java]
                openPicker(activity, vm)
                LiveEngines.set(engine, WallpaperManager.FLAG_SYSTEM)
                vm.finishWallpaperPicker(Activity.RESULT_OK)
                controller.pause().stop().saveInstanceState(resultState)

                await { reconciliation()?.deadline != null }
                main.idleFor(1_500, TimeUnit.MILLISECONDS)
                await { reconciliation()?.settingsUpdated == true }
                assertEquals(LockMode.NONE, runBlocking { settings.flow.first().lockMode })
            }

            ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(6))
            LiveEngines.set(engine, both)
            Robolectric.buildActivity(ComponentActivity::class.java).setup(resultState).use { controller ->
                val restored = ViewModelProvider(controller.get())[SkyViewModel::class.java]
                await { restored.applied.value.lock && reconciliation() == null }
                assertEquals(LockMode.NONE, runBlocking { settings.flow.first().lockMode })
                assertFalse(restored.lockAlsoNotice.value)
                assertNull(reconciliation())
            }
        } finally {
            LiveEngines.remove(engine)
        }
    }

    @Test fun restoringWithinTheWindowReconcilesALockChangeThatHappenedWhileDead() {
        val resultState = Bundle()
        val engine = Any()
        try {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                val vm = ViewModelProvider(activity)[SkyViewModel::class.java]
                openPicker(activity, vm)
                LiveEngines.set(engine, WallpaperManager.FLAG_SYSTEM)
                vm.finishWallpaperPicker(Activity.RESULT_OK)

                await { reconciliation()?.deadline != null }
                main.idleFor(1_500, TimeUnit.MILLISECONDS)
                await { reconciliation()?.settingsUpdated == true }
                assertEquals(LockMode.NONE, runBlocking { settings.flow.first().lockMode })
                controller.saveInstanceState(resultState)
            }

            LiveEngines.set(engine, both)
            Robolectric.buildActivity(ComponentActivity::class.java).setup(resultState).use { controller ->
                val restored = ViewModelProvider(controller.get())[SkyViewModel::class.java]
                await { restored.lockAlsoNotice.value }
                assertEquals(LockMode.ANIMATED, runBlocking { settings.flow.first().lockMode })
            }
        } finally {
            LiveEngines.remove(engine)
        }
    }
}
