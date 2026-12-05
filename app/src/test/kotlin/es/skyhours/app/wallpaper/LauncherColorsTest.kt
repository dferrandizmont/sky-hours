package es.skyhours.app.wallpaper

import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherColorsTest {
    @Test fun darkTextWaitsUntilTheLightSkyAlmostFillsTheFade() {
        val dark = TestData.palette.require("sky-0612")
        val light = TestData.palette.require("sky-0647")
        fun state(mix: Float) = SkySchedule.fixedState(TestData.celestial, dark).copy(b = light, mix = mix)
        assertFalse(launcherColorSky(state(0.5f)).darkText)
        assertFalse(launcherColorSky(state(0.84f)).darkText)
        assertTrue(launcherColorSky(state(0.86f)).darkText)
        val selections = (0..100).map { launcherColorSky(state(it / 100f)).id }.distinct()
        assertEquals(listOf(dark.id, light.id), selections)
        val reverse = state(0.16f).copy(a = light, b = dark)
        assertFalse(launcherColorSky(reverse).darkText)
    }

    @Test fun anUnlockFadeUsesTheLightSkyWeightInThePublishedBlend() {
        val dark = TestData.palette.require("sky-0612")
        val light = TestData.palette.require("sky-0647")
        val fixed = SkySchedule.fixedState(TestData.celestial, dark)
        val from = WallpaperFrame.Still(fixed, RenderOptions())
        val to = WallpaperFrame.Still(fixed.copy(b = light, mix = 0.9f), RenderOptions())
        assertEquals(dark, launcherColorSky(WallpaperFrame.blend(from, to, 0.9f)))
        assertEquals(light, launcherColorSky(WallpaperFrame.blend(from, to, 0.96f)))
    }
}
