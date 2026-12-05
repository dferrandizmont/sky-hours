package es.skyhours.app.wallpaper

import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkyState
import kotlin.math.roundToInt

private const val DARK_TEXT_WEIGHT = 0.85f

/** Keep light text until the light sky dominates almost all of the transition. */
internal fun launcherColorSky(state: SkyState): Sky {
    if (state.a.darkText == state.b.darkText) return state.dominant
    val darkText = state.darkTextWeight() >= DARK_TEXT_WEIGHT
    return if (state.a.darkText == darkText) state.a else state.b
}

internal fun launcherColorSky(frame: WallpaperFrame): Sky = when (frame) {
    is WallpaperFrame.Still -> launcherColorSky(frame.state)
    is WallpaperFrame.Blend -> {
        val from = when (val source = frame.from) {
            is WallpaperFrame.Still -> source.state
        }
        val to = frame.to.state
        val progress = (frame.progress * 255f).roundToInt() / 255f
        val fromSky = launcherColorSky(from)
        val toSky = launcherColorSky(to)
        if (fromSky.darkText == toSky.darkText) {
            if (progress < 0.5f) fromSky else toSky
        } else {
            val darkTextWeight = from.darkTextWeight() * (1f - progress) + to.darkTextWeight() * progress
            if (toSky.darkText == (darkTextWeight >= DARK_TEXT_WEIGHT)) toSky else fromSky
        }
    }
}

private fun SkyState.darkTextWeight(): Float = when {
    a.darkText == b.darkText -> if (a.darkText) 1f else 0f
    b.darkText -> mix
    else -> 1f - mix
}
