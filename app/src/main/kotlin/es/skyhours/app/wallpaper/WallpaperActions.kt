package es.skyhours.app.wallpaper

import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.provider.DocumentsContract
import android.view.WindowManager
import android.widget.Toast
import androidx.core.graphics.createBitmap
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.SkyState
import java.io.OutputStream
import java.text.Normalizer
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

enum class StaticImageResult {
    FAILED,
    APPLIED,
    APPLIED_WITH_UNSAVED_LOCK_CHOICE;

    val imageApplied get() = this != FAILED
}

/**
 * Where the Sky Hours live wallpaper is applied right now. [known] is false when the system
 * would not say (so the screen can tell "unknown" from "not applied"). [lockKnown] tracks
 * the lock destination separately, since Android can answer for only one screen.
 */
data class AppliedState(
    val home: Boolean,
    val lock: Boolean,
    val known: Boolean = true,
    val lockKnown: Boolean = known,
) {
    val any get() = home || lock

    internal fun lockModeAfterPicker(previous: LockMode): LockMode = when {
        lock -> LockMode.ANIMATED
        lockKnown && previous == LockMode.ANIMATED -> LockMode.NONE
        else -> previous
    }
}

object WallpaperActions {
    private val lockImageWrite = Mutex()

    fun component(context: Context) = ComponentName(context, SkyWallpaperService::class.java)

    /** Opens Android's live wallpaper preview, where the user picks Home / Lock / Both (Android 14+). */
    fun pickerIntent(context: Context): Intent =
        Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component(context))

    fun openPicker(context: Context, launch: (Intent) -> Unit) {
        if (tryLaunch(pickerIntent(context), launch)) return
        if (tryLaunch(Intent(Intent.ACTION_SET_WALLPAPER), launch)) return
        Toast.makeText(context, R.string.picker_unavailable, Toast.LENGTH_LONG).show()
    }

    private fun tryLaunch(intent: Intent, launch: (Intent) -> Unit): Boolean = try {
        launch(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    /**
     * Android answers per screen, but a lock screen that simply shares the home wallpaper has no
     * entry of its own (the answer is null). So the answer is completed with what the live
     * (non-preview) engines of this process say they serve, and with the shared-lock case.
     */
    fun applied(context: Context): AppliedState {
        val wm = WallpaperManager.getInstance(context)
        fun isOurs(which: Int): Boolean? = try {
            wm.getWallpaperInfo(which)?.component?.className == SkyWallpaperService::class.java.name
        } catch (_: Exception) {
            null
        }
        val homeInfo = isOurs(WallpaperManager.FLAG_SYSTEM)
        val lockInfo = isOurs(WallpaperManager.FLAG_LOCK)
        val live = LiveEngines.union()
        val lockShared = runCatching { wm.getWallpaperId(WallpaperManager.FLAG_LOCK) < 0 }.getOrNull()
        val home = homeInfo == true || (live and WallpaperManager.FLAG_SYSTEM) != 0
        val lock = lockInfo == true || (live and WallpaperManager.FLAG_LOCK) != 0 ||
            (lockShared == true && homeInfo == true)
        return AppliedState(
            home = home,
            lock = lock,
            known = homeInfo != null || lockInfo != null || home || lock,
            lockKnown = lock || (lockInfo != null && (lockShared == false || homeInfo == false)),
        )
    }

    /**
     * Renders [state] at the screen size, applies it to [target] and saves the lock choice when
     * applicable. A zero bitmap ID means Android refused the image. Cancellation propagates.
     */
    suspend fun setStaticImage(
        context: Context,
        state: SkyState,
        options: RenderOptions,
        target: Target,
        setBitmap: (Bitmap, Int) -> Int = systemSetBitmap(context),
    ): StaticImageResult = withRenderedImage(context, state, options) { bitmap ->
        if (target == Target.HOME) {
            withContext(Dispatchers.IO) {
                if (bitmapAccepted(bitmap, target, setBitmap)) StaticImageResult.APPLIED else StaticImageResult.FAILED
            }
        } else {
            val app = context.applicationContext as SkyHoursApp
            lockImageWrite.withLock {
                currentCoroutineContext().ensureActive()
                // Once Android can change the wallpaper, finish saving its matching settings even if the UI closes.
                withContext(Dispatchers.IO + NonCancellable) {
                    if (!bitmapAccepted(bitmap, target, setBitmap)) return@withContext StaticImageResult.FAILED
                    val saved = app.settings.updateOrNull {
                        it.copy(lockMode = LockMode.STATIC, lockSkyId = state.dominant.id)
                    }
                    if (saved != null) StaticImageResult.APPLIED else StaticImageResult.APPLIED_WITH_UNSAVED_LOCK_CHOICE
                }
            }
        }
    }

    /** The size of every still image: the screen's, upright on a phone. */
    internal fun imageSize(context: Context): Pair<Int, Int> {
        val bounds = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val phone = context.resources.configuration.smallestScreenWidthDp < 600
        val w = if (phone) minOf(bounds.width(), bounds.height()) else bounds.width()
        val h = if (phone) maxOf(bounds.width(), bounds.height()) else bounds.height()
        return w to h
    }

    /** The proposed name when saving a sky as PNG: plain ASCII, no spaces, with the image size. */
    internal fun pngFileName(skyName: String, width: Int, height: Int): String {
        val slug = Normalizer.normalize(skyName, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
        return "sky-hours-${slug.ifEmpty { "sky" }}-${width}x$height.png"
    }

    /**
     * Renders [state] like [setStaticImage] does and writes it as a PNG to the stream [open] returns.
     * False when there is no stream or writing fails; cancellation propagates.
     */
    suspend fun writePng(
        context: Context,
        state: SkyState,
        options: RenderOptions,
        size: Pair<Int, Int>? = null,
        open: () -> OutputStream?,
    ): Boolean = withRenderedImage(context, state, options, size) { bitmap ->
        withContext(Dispatchers.IO) {
            val written = try {
                open()?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (written) StaticImageResult.APPLIED else StaticImageResult.FAILED
        }
    }.imageApplied

    /**
     * Writes the PNG into the document the user just created at [uri]. If that fails (or is cancelled)
     * the empty or half-written document is deleted, as far as the provider allows it.
     */
    internal suspend fun savePng(
        context: Context, state: SkyState, options: RenderOptions, uri: Uri, size: Pair<Int, Int>? = null,
    ): Boolean {
        var saved = false
        try {
            saved = writePng(context, state, options, size) { context.contentResolver.openOutputStream(uri, "wt") }
            return saved
        } finally {
            if (!saved) discard(context, uri)
        }
    }

    private suspend fun discard(context: Context, uri: Uri) = withContext(NonCancellable + Dispatchers.IO) {
        try {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        } catch (_: Exception) {
        }
    }

    private suspend fun withRenderedImage(
        context: Context,
        state: SkyState,
        options: RenderOptions,
        size: Pair<Int, Int>? = null,
        applyImage: suspend (Bitmap) -> StaticImageResult,
    ): StaticImageResult = withContext(Dispatchers.Default) {
        var allocated: Bitmap? = null
        try {
            val bitmap = try {
                val app = context.applicationContext as SkyHoursApp
                val (w, h) = size ?: imageSize(context)
                val image = createBitmap(w, h).also { allocated = it }
                app.renderer.draw(Canvas(image), w.toFloat(), h.toFloat(), state, options)
                image
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@withContext StaticImageResult.FAILED
            } catch (_: OutOfMemoryError) {
                return@withContext StaticImageResult.FAILED
            }
            applyImage(bitmap)
        } finally {
            allocated?.recycle()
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
    ): StaticImageResult {
        val app = context.applicationContext as SkyHoursApp
        return setStaticImage(context, stateOf(app, sky), options, Target.LOCK, setBitmap)
    }

    private fun systemSetBitmap(context: Context): (Bitmap, Int) -> Int = { bitmap, flags ->
        WallpaperManager.getInstance(context).setBitmap(bitmap, null, true, flags)
    }

    fun stateOf(app: SkyHoursApp, sky: Sky): SkyState = SkySchedule.fixedState(app.celestial, sky)
}
