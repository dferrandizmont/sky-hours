package es.skyhours.app.wallpaper

import android.app.Application
import android.app.WallpaperInfo
import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.provider.DocumentsContract
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.SkySchedule
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-xxhdpi")
class WallpaperActionsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private val state get() = SkySchedule.fixedState(app.celestial, app.palette.require("sky-1204"))

    private fun export(target: Target, setter: (Bitmap, Int) -> Int) =
        runBlocking { WallpaperActions.setStaticImage(app, state, RenderOptions(), target, setter) }

    private fun png(open: () -> OutputStream?) =
        runBlocking { WallpaperActions.writePng(app, state, RenderOptions(grain = false), open = open) }

    @Test fun aSavedPngDecodesAtTheScreenSizeWithTheSkyCorners() {
        val out = ByteArrayOutputStream()
        assertTrue(png { out })
        val decoded = BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
        val (w, h) = WallpaperActions.imageSize(app)
        assertEquals(w, decoded.width)
        assertEquals(h, decoded.height)
        val expected = createBitmap(w, h)
        app.renderer.draw(Canvas(expected), w.toFloat(), h.toFloat(), state, RenderOptions(grain = false))
        for ((x, y) in listOf(0 to 0, w - 1 to 0, 0 to h - 1, w - 1 to h - 1)) {
            assertEquals("corner $x,$y", expected.getPixel(x, y), decoded.getPixel(x, y))
            assertEquals(255, decoded.getPixel(x, y) ushr 24)
        }
    }

    @Test fun aMissingStreamIsAFailureWithoutAnException() {
        assertFalse(png { null })
    }

    @Test fun aStreamThatThrowsIsAFailureWithoutAnException() {
        assertFalse(png { throw IOException("no space") })
        assertFalse(png {
            object : OutputStream() {
                override fun write(b: Int) = throw IOException("disk full")
            }
        })
    }

    @Test fun cancellingWhileTheStreamOpensPropagates() {
        assertThrows(CancellationException::class.java) { png { throw CancellationException("cancelled") } }
    }

    @Test fun theStreamIsClosedAfterWriting() {
        var closed = false
        assertTrue(png { object : ByteArrayOutputStream() { override fun close() { closed = true } } })
        assertTrue(closed)
    }

    @Test fun aDocumentIsDeletedWhenRenderingCannotAllocateTheBitmap() {
        val provider = pngProvider { error("The renderer must fail before opening the document") }
        assertFalse(runBlocking { WallpaperActions.savePng(app, state, RenderOptions(), provider.uri, 0 to 160) })
        assertEquals(listOf(provider.uri), provider.deleted)
    }

    @Test fun aDocumentIsDeletedWhenTheProviderRefusesToOpenIt() {
        val provider = pngProvider { throw FileNotFoundException("Cannot open the document") }
        assertFalse(runBlocking { WallpaperActions.savePng(app, state, RenderOptions(), provider.uri) })
        assertEquals(listOf(provider.uri), provider.deleted)
    }

    @Test fun aDocumentIsDeletedWhenSavingIsCancelled() = runBlocking {
        val opening = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val file = File.createTempFile("cancelled-sky", ".png", app.cacheDir)
        val provider = pngProvider {
            opening.complete(Unit)
            check(release.await(10, TimeUnit.SECONDS))
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_WRITE_ONLY)
        }
        try {
            val action = launch { WallpaperActions.savePng(app, state, RenderOptions(), provider.uri) }
            try {
                withTimeout(5_000) { opening.await() }
                action.cancel()
            } finally {
                release.countDown()
            }
            action.join()
            assertTrue(action.isCancelled)
            assertEquals(listOf(provider.uri), provider.deleted)
        } finally {
            file.delete()
        }
    }

    @Test fun savingUsesTheRequestedSizeInPlaceOfCurrentWindowMetrics() {
        val file = File.createTempFile("saved-sky", ".png", app.cacheDir)
        val provider = pngProvider { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_WRITE_ONLY) }
        try {
            val size = 160 to 256
            assertTrue(size != WallpaperActions.imageSize(app))
            assertTrue(runBlocking { WallpaperActions.savePng(app, state, RenderOptions(), provider.uri, size) })
            val image = BitmapFactory.decodeFile(file.path)
            assertEquals(size, image.width to image.height)
            assertTrue(provider.deleted.isEmpty())
        } finally {
            file.delete()
        }
    }

    private fun pngProvider(open: () -> ParcelFileDescriptor): RecordingPngProvider =
        RecordingPngProvider(open).also {
            val info = ProviderInfo().apply { authority = it.uri.authority }
            it.attachInfo(app, info)
            ShadowContentResolver.registerProviderInternal(info.authority, it)
        }

    private class RecordingPngProvider(private val open: () -> ParcelFileDescriptor) : ContentProvider() {
        val uri: Uri = DocumentsContract.buildDocumentUri("es.skyhours.test", "sky.png")
        val deleted = mutableListOf<Uri?>()

        override fun onCreate() = true
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = open()
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            check(method == "android:deleteDocument")
            deleted += extras?.getParcelable("uri", Uri::class.java)
            return Bundle()
        }

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? = null
        override fun getType(uri: Uri) = "image/png"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    }

    @Test fun theProposedFileNameIsPlainAsciiWithoutSpacesAndWithTheSize() {
        assertEquals("sky-hours-golden-hour-1080x2400.png", WallpaperActions.pngFileName("Golden Hour", 1080, 2400))
        assertEquals("sky-hours-amanecer-astronomico-720x1600.png", WallpaperActions.pngFileName("  Amanecer  Astronómico ", 720, 1600))
        val (w, h) = WallpaperActions.imageSize(app)
        val real = WallpaperActions.pngFileName(app.palette.require("sky-1204").name, w, h)
        assertTrue(real, real.matches(Regex("sky-hours-[a-z0-9-]+-${w}x$h[.]png")))
        for (sky in app.palette.skies) assertFalse(WallpaperActions.pngFileName(sky.name, w, h).any { it == ' ' || it.code > 127 })
    }

    @Test fun theGenericPickerOpensIfTheLivePreviewIsUnavailable() {
        val actions = mutableListOf<String?>()
        WallpaperActions.openPicker(app) { intent ->
            actions += intent.action
            if (intent.action == WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER) throw ActivityNotFoundException()
        }
        assertEquals(listOf(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER, Intent.ACTION_SET_WALLPAPER), actions)
    }

    @Test fun aZeroIdIsAFailure() {
        assertEquals(StaticImageResult.FAILED, export(Target.HOME) { _, _ -> 0 })
    }

    @Test fun aPositiveIdIsSuccess() {
        assertEquals(StaticImageResult.APPLIED, export(Target.HOME) { _, _ -> 7 })
    }

    @Test fun eachTargetPassesItsOwnFlags() {
        val seen = mutableMapOf<Target, Int>()
        for (t in Target.entries) export(t) { _, flags -> seen[t] = flags; 1 }
        assertEquals(WallpaperManager.FLAG_SYSTEM, seen.getValue(Target.HOME))
        assertEquals(WallpaperManager.FLAG_LOCK, seen.getValue(Target.LOCK))
        assertEquals(WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK, seen.getValue(Target.BOTH))
    }

    @Test fun theBitmapIsTheScreenSize() {
        var size = 0 to 0
        export(Target.BOTH) { b, _ -> size = b.width to b.height; 1 }
        assertTrue(size.first > 100 && size.second > size.first)
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-xxhdpi")
    fun anImageForALandscapePhoneIsPortrait() {
        assertEquals(StaticImageResult.APPLIED, export(Target.HOME) { image, _ ->
            assertTrue(image.height > image.width)
            1
        })
    }

    @Test fun anExceptionIsAFailure() {
        assertEquals(StaticImageResult.FAILED, export(Target.LOCK) { _, _ -> throw IllegalStateException("boom") })
    }

    @Test fun cancellationPropagatesInsteadOfBeingReportedAsFailure() {
        assertThrows(CancellationException::class.java) { export(Target.HOME) { _, _ -> throw CancellationException("cancelled") } }
    }

    @Test fun theLockSkyAndModeAreSavedTogetherOnlyAfterAndroidAcceptsTheImage() {
        runBlocking {
            val original = app.settings.update { it.copy(lockMode = LockMode.ANIMATED, lockSkyId = "sky-2330") }
            assertEquals(StaticImageResult.FAILED, WallpaperActions.setStaticImage(app, state, RenderOptions(grain = false), Target.LOCK) { _, flags ->
                assertEquals(WallpaperManager.FLAG_LOCK, flags)
                0
            })
            assertEquals(original, app.settings.flow.first())
            assertEquals(StaticImageResult.APPLIED, WallpaperActions.setStaticImage(app, state, RenderOptions(grain = false), Target.LOCK) { _, _ ->
                assertEquals(original, runBlocking { app.settings.flow.first() })
                1
            })
            val saved = app.settings.flow.first()
            assertEquals(LockMode.STATIC, saved.lockMode)
            assertEquals(state.dominant.id, saved.lockSkyId)
        }
    }

    @Test fun settingBothScreensFromTheDetailUpdatesTheLockChoice() {
        runBlocking {
            app.settings.update { it.copy(lockMode = LockMode.NONE, lockSkyId = "sky-2330") }
            assertEquals(StaticImageResult.APPLIED, export(Target.BOTH) { _, _ -> 1 })
            val saved = app.settings.flow.first()
            assertEquals(LockMode.STATIC, saved.lockMode)
            assertEquals(state.dominant.id, saved.lockSkyId)
        }
    }

    @Test fun cancellingWhileAndroidSetsTheLockImageStillSavesTheAcceptedChoice() {
        runBlocking {
            app.settings.update { it.copy(lockMode = LockMode.ANIMATED, lockSkyId = "sky-2330") }
            val settingBitmap = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val action = launch {
                WallpaperActions.setStaticImage(app, state, RenderOptions(grain = false), Target.LOCK) { _, flags ->
                    assertEquals(WallpaperManager.FLAG_LOCK, flags)
                    settingBitmap.complete(Unit)
                    assertTrue(release.await(10, TimeUnit.SECONDS))
                    7
                }
            }
            try {
                withTimeout(5_000) { settingBitmap.await() }
                action.cancel()
            } finally {
                release.countDown()
            }
            action.join()
            assertTrue(action.isCancelled)
            val saved = app.settings.flow.first()
            assertEquals(LockMode.STATIC, saved.lockMode)
            assertEquals(state.dominant.id, saved.lockSkyId)
        }
    }

    @Test
    @Config(shadows = [EngineWithoutSystemConnection::class])
    fun aVisibleEngineReceivesTheResolvedZoneForALegacySavedCity() = runBlocking {
        app.settings.update { it.withChosenPlace(-36.849, 174.763, "@city:NZ:Auckland") }
        assertEquals(null, app.settings.flow.first().placeZone)
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        val service = Robolectric.buildService(SkyWallpaperService::class.java).create()
        val engine = service.get().onCreateEngine()
        try {
            engine.onCreate(engine.surfaceHolder)
            engine.onVisibilityChanged(true)
            val configured = withTimeout(5_000) {
                var settings: AppSettings?
                do {
                    shadowOf(Looper.getMainLooper()).idle()
                    settings = ReflectionHelpers.getField(engine, "settings")
                    if (settings == null) delay(1)
                } while (settings == null)
                settings
            }
            assertEquals(ZoneId.of("Pacific/Auckland"), configured.cityZone)
        } finally {
            engine.onDestroy()
            service.destroy()
        }
    }

    @Test
    @Config(shadows = [EngineWithoutSystemConnection::class])
    fun aHiddenEngineReturnsCurrentColorsBeforeDrawingAndAfterASettingsChange() {
        runBlocking {
            val night = app.palette.require("sky-2330")
            val noon = app.palette.require("sky-1204")
            app.settings.update { it.withManualScheduleChoice().copy(fixed = true, fixedSkyId = night.id) }
            val service = Robolectric.buildService(SkyWallpaperService::class.java).create()
            val engine = service.get().onCreateEngine()
            engine.onCreate(engine.surfaceHolder)
            suspend fun awaitColors(expected: Int) = withTimeout(5_000) {
                while (true) {
                    shadowOf(Looper.getMainLooper()).idle()
                    if (engine.onComputeColors()?.primaryColor?.toArgb() == expected) break
                    delay(1)
                }
            }

            try {
                awaitColors(night.colors[1])
                val original = engine.onComputeColors()!!
                engine.onVisibilityChanged(true)
                engine.onVisibilityChanged(false)
                app.settings.update { it.copy(fixedSkyId = noon.id) }
                awaitColors(noon.colors[1])
                app.settings.update { it.copy(fixedSkyId = night.id, oledNight = true) }
                awaitColors(night.colors[1])
                val oled = engine.onComputeColors()!!
                assertEquals(original.primaryColor, oled.primaryColor)
                assertEquals(original.secondaryColor, oled.secondaryColor)
                assertEquals(original.tertiaryColor, oled.tertiaryColor)
                assertEquals(original.colorHints, oled.colorHints)
            } finally {
                engine.onDestroy()
                service.destroy()
            }
        }
    }

    @Implements(WallpaperService.Engine::class)
    class EngineWithoutSystemConnection {
        @Implementation
        protected fun isPreview() = false

        @Implementation
        protected fun getWallpaperFlags() = WallpaperManager.FLAG_SYSTEM
    }

    @Test fun drawingAnErrorReleasesTheCanvasAndPropagatesTheOriginalError() {
        val canvas = Canvas()
        val original = AssertionError("drawing failed")
        val postFailure = AssertionError("posting failed")
        var posts = 0
        val holder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SurfaceHolder::class.java)) { _, method, args ->
            when (method.name) {
                "lockHardwareCanvas" -> canvas
                "unlockCanvasAndPost" -> {
                    assertSame(canvas, args.single())
                    posts++
                    throw postFailure
                }
                else -> error("unexpected call ${method.name}")
            }
        } as SurfaceHolder
        val thrown = assertThrows(AssertionError::class.java) { drawAndPostCanvas(holder) { throw original } }
        assertSame(original, thrown)
        assertSame(postFailure, thrown.suppressed.single())
        assertEquals(1, posts)
    }

    @Test fun aFailedHardwareLockPostsTheFrameOnTheSoftwareCanvas() {
        val canvas = Canvas()
        val calls = mutableListOf<String>()
        val holder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SurfaceHolder::class.java)) { _, method, args ->
            calls += method.name
            when (method.name) {
                "lockHardwareCanvas" -> throw IllegalStateException("Hardware canvas unavailable")
                "lockCanvas" -> canvas
                "unlockCanvasAndPost" -> assertSame(canvas, args.single())
                else -> error("unexpected call ${method.name}")
            }
        } as SurfaceHolder
        assertTrue(drawAndPostCanvas(holder) { assertSame(canvas, it) })
        assertEquals(listOf("lockHardwareCanvas", "lockCanvas", "unlockCanvasAndPost"), calls)
    }

    // ---- where it is applied --------------------------------------------------------------------

    @Test fun theLockModeAfterThePickerUsesTheActualLockDestination() {
        assertEquals(LockMode.ANIMATED, AppliedState(false, true).lockModeAfterPicker(LockMode.STATIC))
        assertEquals(LockMode.ANIMATED, AppliedState(true, true).lockModeAfterPicker(LockMode.NONE))
        assertEquals(LockMode.STATIC, AppliedState(true, false).lockModeAfterPicker(LockMode.STATIC))
        assertEquals(LockMode.NONE, AppliedState(false, false).lockModeAfterPicker(LockMode.NONE))
        assertEquals(LockMode.NONE, AppliedState(true, false).lockModeAfterPicker(LockMode.ANIMATED))
        assertEquals(LockMode.ANIMATED, AppliedState(false, false, known = false).lockModeAfterPicker(LockMode.ANIMATED))
    }

    @Test
    @Config(shadows = [LockQueryFailingWallpaperManager::class])
    fun aSuccessfulHomeQueryDoesNotMakeAFailedLockQueryKnown() {
        val applied = WallpaperActions.applied(app)
        assertTrue(applied.known)
        assertFalse(applied.lockKnown)
        assertEquals(LockMode.ANIMATED, applied.lockModeAfterPicker(LockMode.ANIMATED))
    }

    @Test fun aLiveEngineOnBothScreensMeansBoth() {
        val engine = Any()
        LiveEngines.set(engine, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
        try {
            val a = WallpaperActions.applied(app)
            assertTrue(a.home)
            assertTrue("the lock screen shares the home engine", a.lock)
        } finally {
            LiveEngines.remove(engine)
        }
    }

    @Test fun aLiveEngineOnlyOnTheLockScreen() {
        val engine = Any()
        LiveEngines.set(engine, WallpaperManager.FLAG_LOCK)
        try {
            val a = WallpaperActions.applied(app)
            assertFalse(a.home)
            assertTrue(a.lock)
        } finally {
            LiveEngines.remove(engine)
        }
    }

    @Test fun noEngineAndNoInfoMeansNotApplied() {
        assertFalse(WallpaperActions.applied(app).any)
    }
}

@Implements(WallpaperManager::class)
class LockQueryFailingWallpaperManager {
    @Implementation
    protected fun getWallpaperInfo(which: Int): WallpaperInfo? {
        if (which == WallpaperManager.FLAG_LOCK) throw SecurityException()
        return null
    }
}
