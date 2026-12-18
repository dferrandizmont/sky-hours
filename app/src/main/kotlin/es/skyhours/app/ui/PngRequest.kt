package es.skyhours.app.ui

import android.os.Bundle
import androidx.compose.runtime.saveable.Saver
import es.skyhours.app.sky.DayMoonState
import es.skyhours.app.sky.MoonLook
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.SkyPalette
import es.skyhours.app.sky.SkyState
import java.time.Instant

/** The card and composition that were on screen when the document picker was launched. */
internal data class PngRequest(
    val skyId: String,
    val instant: Instant?,
    val state: SkyState,
    val options: RenderOptions,
    val size: Pair<Int, Int>,
) {
    companion object {
        fun saver(palette: SkyPalette) = Saver<PngRequest?, Bundle>(
            save = { request ->
                if (request == null) return@Saver null
                val sky = request.state
                val options = request.options
                Bundle().apply {
                    putString("skyId", request.skyId)
                    putString("instant", request.instant?.toString())
                    putInt("width", request.size.first)
                    putInt("height", request.size.second)
                    putString("a", sky.a.id)
                    putString("b", sky.b.id)
                    putFloat("mix", sky.mix)
                    putFloat("sunElevation", sky.sunElevation)
                    putFloat("sunOpacity", sky.sunOpacity)
                    putFloat("sunX", sky.sunX)
                    putFloat("moonOpacity", sky.moonOpacity)
                    putFloat("moonX", sky.moonX)
                    putFloat("moonY", sky.moonY)
                    sky.sunY?.let { putFloat("sunY", it) }
                    putFloat("moonlight", sky.moonlight)
                    putFloat("horizonGlow", sky.horizonGlow)
                    putInt("cloudSeed", sky.cloudSeed)
                    putFloat("sunWarmth", sky.sunWarmth)
                    putFloat("moonWarmth", sky.moonWarmth)
                    putBundle("moon", sky.moon.toBundle())
                    putFloat("starsOpacity", sky.starsOpacity)
                    sky.dayMoon?.let { moon ->
                        putBundle("dayMoon", Bundle().apply {
                            putFloat("x", moon.x)
                            putFloat("y", moon.y)
                            putFloat("alpha", moon.alpha)
                            putBundle("look", moon.look.toBundle())
                        })
                    }
                    putBoolean("sunMoon", options.sunMoon)
                    putBoolean("grain", options.grain)
                    putFloat("grainSigma", options.grainSigma)
                    putBoolean("stars", options.stars)
                    putBoolean("oledNight", options.oledNight)
                    putBoolean("skyEvents", options.skyEvents)
                    putBoolean("clouds", options.clouds)
                }
            },
            restore = { saved ->
                PngRequest(
                    skyId = checkNotNull(saved.getString("skyId")),
                    instant = saved.getString("instant")?.let(Instant::parse),
                    state = SkyState(
                        a = palette.require(checkNotNull(saved.getString("a"))),
                        b = palette.require(checkNotNull(saved.getString("b"))),
                        mix = saved.getFloat("mix"),
                        sunElevation = saved.getFloat("sunElevation"),
                        sunOpacity = saved.getFloat("sunOpacity"),
                        sunX = saved.getFloat("sunX"),
                        moonOpacity = saved.getFloat("moonOpacity"),
                        moonX = saved.getFloat("moonX"),
                        moonY = saved.getFloat("moonY"),
                        sunY = if (saved.containsKey("sunY")) saved.getFloat("sunY") else null,
                        moonlight = saved.getFloat("moonlight"),
                        horizonGlow = saved.getFloat("horizonGlow"),
                        cloudSeed = saved.getInt("cloudSeed"),
                        sunWarmth = saved.getFloat("sunWarmth"),
                        moonWarmth = saved.getFloat("moonWarmth"),
                        moon = checkNotNull(saved.getBundle("moon")).toMoonLook(),
                        starsOpacity = saved.getFloat("starsOpacity"),
                        dayMoon = saved.getBundle("dayMoon")?.let {
                            DayMoonState(it.getFloat("x"), it.getFloat("y"), it.getFloat("alpha"),
                                checkNotNull(it.getBundle("look")).toMoonLook())
                        },
                    ),
                    options = RenderOptions(
                        sunMoon = saved.getBoolean("sunMoon"),
                        grain = saved.getBoolean("grain"),
                        grainSigma = saved.getFloat("grainSigma"),
                        stars = saved.getBoolean("stars"),
                        oledNight = saved.getBoolean("oledNight"),
                        skyEvents = saved.getBoolean("skyEvents"),
                        clouds = saved.getBoolean("clouds"),
                    ),
                    size = saved.getInt("width") to saved.getInt("height"),
                )
            },
        )

        private fun MoonLook.toBundle() = Bundle().also {
            it.putFloat("illumination", illumination)
            it.putBoolean("waxing", waxing)
            it.putBoolean("north", north)
            it.putFloat("eclipse", eclipse)
            it.putFloat("tilt", tiltDegrees)
        }

        private fun Bundle.toMoonLook() =
            MoonLook(getFloat("illumination"), getBoolean("waxing"), getBoolean("north"), getFloat("eclipse"), getFloat("tilt"))
    }
}
