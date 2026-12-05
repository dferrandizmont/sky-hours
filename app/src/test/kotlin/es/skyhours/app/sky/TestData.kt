package es.skyhours.app.sky

import java.io.File

object TestData {
    private val assets = File("src/main/assets")

    val palette: SkyPalette by lazy { SkyPalette.parse(File(assets, "sky-hours.json").readText()) }
    val celestial: Celestial by lazy { Celestial.parse(File(assets, "celestial.json").readText()) }
    val skyEvents: SkyEvents by lazy { SkyEvents.parse(File(assets, "sky-events.json").readText()) }
}
