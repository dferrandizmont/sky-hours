package es.skyhours.app.sky

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import es.skyhours.app.data.AppSettings

internal data class SkyMotion(
    val halos: Boolean = false,
    val stars: Boolean = false,
    val shootingStars: Boolean = false,
    val clouds: Boolean = false,
    val unlockFade: Boolean = false,
) {
    val pulses: Boolean get() = halos || stars

    companion object {
        fun resolve(
            settings: AppSettings,
            state: SkyState,
            renderer: SkyRenderer,
            visible: Boolean,
            powerSave: Boolean,
            animationsEnabled: Boolean,
            allowShootingStars: Boolean = true,
        ): SkyMotion {
            if (!visible || powerSave || !animationsEnabled || settings.fixed) return SkyMotion()
            return SkyMotion(
                halos = settings.liveSky && settings.sunMoon && renderer.hasPulsingHalos(state),
                stars = settings.liveSky && settings.stars && renderer.hasPulsingStars(state, settings.oledNight),
                shootingStars = settings.stars && settings.shootingStars && state.isShootingStarNight && allowShootingStars,
                clouds = settings.liveSky && settings.clouds && renderer.hasVisibleClouds(state, settings.oledNight),
                unlockFade = settings.unlockFade,
            )
        }
    }
}

internal data class MotionScene(val layers: SkyMotion, val showerSeed: Int? = null)

internal data class ShootingStarConditions(val eligible: Boolean, val showerSeed: Int? = null)

internal data class MotionFrame(
    val animT: Double? = null,
    val cloudT: Double? = null,
    val shootingStars: ShootingStarFrame = ShootingStarFrame.EMPTY,
) {
    val usesGradientCache: Boolean get() = animT != null || cloudT != null
}

/** Watches the setting itself so a visible surface can stop as soon as the user changes it. */
internal class AnimatorScaleObserver(context: Context, onChange: (Boolean) -> Unit) {
    private val resolver = context.contentResolver
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = onChange(enabled)
    }

    val enabled: Boolean
        get() = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

    fun register() = resolver.registerContentObserver(
        Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer,
    )

    fun unregister() = resolver.unregisterContentObserver(observer)
}
