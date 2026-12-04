package es.skyhours.app.wallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.WindowManager
import androidx.core.graphics.createBitmap
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.SkyState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class Target(val flags: Int) {
    HOME(WallpaperManager.FLAG_SYSTEM),
    LOCK(WallpaperManager.FLAG_LOCK),
    BOTH(WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK),
}

/**
 * Where the Sky Hours live wallpaper is applied right now. [known] is false when the system
 * would not say (so the screen can tell "unknown" from "not applied").
 */
data class AppliedState(val home: Boolean, val lock: Boolean, val known: Boolean = true) {
    val any get() = home || lock
}

object WallpaperActions {
    private val lockImageWrite = Mutex()

    fun component(context: Context) = ComponentName(context, SkyWallpaperService::class.java)

    /** Opens Android's live wallpaper preview, where the user picks Home / Lock / Both (Android 14+). */
    fun pickerIntent(context: Context): Intent =
        Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component(context))

    /**
     * Android answers per screen, but a lock screen that simply shares the home wallpaper has no
     * entry of its own (the answer is null). So the answer is completed with what the live
     * (non-preview) engines of this process say they serve, and with the shared-lock case.
     */
    fun applied(context: Context): AppliedState {
        val wm = WallpaperManager.getInstance(context)
        var failed = 0
        fun isOurs(which: Int): Boolean = try {
            wm.getWallpaperInfo(which)?.component?.className == SkyWallpaperService::class.java.name
        } catch (_: Exception) {
            failed++
            false
        }
        val homeInfo = isOurs(WallpaperManager.FLAG_SYSTEM)
        val lockInfo = isOurs(WallpaperManager.FLAG_LOCK)
        val live = LiveEngines.union()
        val lockShared = runCatching { wm.getWallpaperId(WallpaperManager.FLAG_LOCK) < 0 }.getOrDefault(false)
        val home = homeInfo || (live and WallpaperManager.FLAG_SYSTEM) != 0
        val lock = lockInfo || (live and WallpaperManager.FLAG_LOCK) != 0 || (lockShared && homeInfo)
        return AppliedState(home = home, lock = lock, known = failed < 2 || home || lock)
    }

    /**
     * Renders [state] at the screen size and sets it as a still image on [target]. Returns false on
     * failure (including the system refusing the image: setBitmap answers 0). Cancellation is not
     * a failure: it propagates. [setBitmap] is injectable for tests.
     */
    suspend fun setStaticImage(
        context: Context,
        state: SkyState,
        options: RenderOptions,
        target: Target,
        setBitmap: (Bitmap, Int) -> Int = systemSetBitmap(context),
    ): Boolean = withRenderedImage(context, state, options) { bitmap ->
        withContext(Dispatchers.IO) { bitmapAccepted(bitmap, target, setBitmap) }
    }

    private suspend fun withRenderedImage(
        context: Context,
        state: SkyState,
        options: RenderOptions,
        applyImage: suspend (Bitmap) -> Boolean,
    ): Boolean = withContext(Dispatchers.Default) {
        val app = context.applicationContext as SkyHoursApp
        val bounds = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val bitmap = createBitmap(bounds.width(), bounds.height())
        try {
            try {
                app.renderer.draw(Canvas(bitmap), bounds.width().toFloat(), bounds.height().toFloat(), state, options)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@withContext false
            }
            applyImage(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun bitmapAccepted(bitmap: Bitmap, target: Target, setBitmap: (Bitmap, Int) -> Int): Boolean = try {
        setBitmap(bitmap, target.flags) != 0
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** A lock-screen choice becomes active only after Android has accepted the image. */
    internal suspend fun setLockImage(
        context: Context,
        sky: Sky,
        options: RenderOptions,
        setBitmap: (Bitmap, Int) -> Int = systemSetBitmap(context),
    ): Boolean {
        val app = context.applicationContext as SkyHoursApp
        return withRenderedImage(context, stateOf(app, sky), options) { bitmap ->
            lockImageWrite.withLock {
                currentCoroutineContext().ensureActive()
                // Once Android can change the wallpaper, finish saving its matching settings even if the UI closes.
                withContext(Dispatchers.IO + NonCancellable) {
                    if (!bitmapAccepted(bitmap, Target.LOCK, setBitmap)) return@withContext false
                    app.settings.update { it.copy(lockMode = LockMode.STATIC, lockSkyId = sky.id) }
                    true
                }
            }
        }
    }

    private fun systemSetBitmap(context: Context): (Bitmap, Int) -> Int = { bitmap, flags ->
        WallpaperManager.getInstance(context).setBitmap(bitmap, null, true, flags)
    }

    fun stateOf(app: SkyHoursApp, sky: Sky): SkyState = SkySchedule.fixedState(app.celestial, sky)
}
