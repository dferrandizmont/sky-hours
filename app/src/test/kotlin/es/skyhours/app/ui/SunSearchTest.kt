package es.skyhours.app.ui

import android.app.Application
import android.content.res.Configuration
import android.os.LocaleList
import android.view.ContextThemeWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.SavedPlace
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.ui.theme.SkyHoursTheme
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The city search of the «Real sun» screen. It used to crash as soon as it expanded (a full-screen
 * SearchBar measured inside a vertically scrolling Column: "Can't represent a width of 1080 and
 * height of 2147483647 in Constraints"). The viewport is a real phone size, not the tall one of the
 * screenshot tests, because the crash does not depend on it.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-port-xxhdpi")
class SunSearchTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private fun str(id: Int) = rule.activity.getString(id)
    private val backs = AtomicInteger()

    private fun configureValencia() = runBlocking {
        app.settings.update {
            AppSettings(
                onboarded = true, schedule = ScheduleKind.SUN, latitude = 39.4699, longitude = -0.3763,
                placeName = "Valencia, Spain", placeAuto = true, placeZone = java.time.ZoneId.systemDefault().id,
                scheduleChosen = false,
            )
        }
    }

    private fun show(): SkyViewModel {
        configureValencia()
        lateinit var vm: SkyViewModel
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            SkyHoursTheme { SunScreen(vm) { backs.incrementAndGet() } }
        }
        await { vm.settings.value != null }
        rule.waitForIdle()
        return vm
    }

    /** The loaders answer from their own threads and the main looper is paused: idle it while polling. */
    private fun await(timeoutMs: Long = 20_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "condition not met in $timeoutMs ms" }
            rule.waitForIdle()
            Thread.sleep(25)
        }
    }

    private fun malaga() = hasText("Málaga").and(hasText("Andalusia, Spain"))
    private fun placeName() = runBlocking { app.settings.flow.first().placeName }
    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun typeInSearch(text: String) {
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput(text)
        rule.waitForIdle()
        await(90_000) {
            rule.onAllNodes(hasText(str(R.string.sun_search_loading))).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun savePng(name: String) {
        val dir = File("build/preview").apply { mkdirs() }
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, name).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun tappingTheSearchFieldExpandsItAndAMalagaSearchPicksMalaga() {
        show()
        rule.onNodeWithText(str(R.string.sun_search_hint)).performClick()
        rule.waitForIdle()
        typeInSearch("Malaga")
        rule.onAllNodes(malaga()).onFirst().assertIsDisplayed()
        savePng("sun-search-expanded.png")

        rule.onAllNodes(malaga()).onFirst().performClick()
        await { placeName() == "@city:ES:Málaga" }
        rule.waitForIdle()
        // Collapsed again: no result list, the summary shows the new place and its three sun rows.
        rule.onAllNodes(malaga()).assertCountEquals(0)
        rule.onNodeWithTag(CITY_RESULTS_TAG).assertDoesNotExist()
        rule.onNodeWithText("Málaga, Spain").assertIsDisplayed()
        rule.onNodeWithText(str(R.string.sun_sunrise)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.sun_sunset)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.sun_noon)).assertIsDisplayed()
        assertEquals(0, backs.get())
    }

    @Test fun theChangeLineOnTheAutoPlaceOpensTheSearchAndFocusesTheField() {
        show()
        rule.onNodeWithTag(CITY_RESULTS_TAG).assertDoesNotExist()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.place_auto_using_cd, "Valencia")).performClick()
        rule.waitForIdle()
        // Open and focused by the click alone, before anything is typed.
        rule.onNodeWithTag(CITY_RESULTS_TAG).assertExists()
        rule.onAllNodes(hasSetTextAction()).onFirst().assertIsFocused()
        typeInSearch("Malaga")
        rule.onAllNodes(malaga()).onFirst().assertIsDisplayed()
    }

    @Test fun backWhileExpandedCollapsesTheSearchInsteadOfLeavingTheScreen() {
        show()
        rule.onNodeWithText(str(R.string.sun_search_hint)).performClick()
        rule.waitForIdle()
        typeInSearch("Malaga")
        rule.onAllNodes(malaga()).onFirst().assertIsDisplayed()

        pressBack()
        rule.onAllNodes(malaga()).assertCountEquals(0)
        rule.onNodeWithTag(CITY_RESULTS_TAG).assertDoesNotExist()
        assertEquals(0, backs.get())
        // The place was not changed by closing the search.
        assertEquals("Valencia, Spain", placeName())
    }

    @Test fun theTopBarBackButtonClosesTheSearchFirstAndLeavesOnlyWhenCollapsed() {
        show()
        rule.onNodeWithText(str(R.string.sun_search_hint)).performClick()
        rule.waitForIdle()
        typeInSearch("Malaga")
        rule.onAllNodes(malaga()).onFirst().assertIsDisplayed()

        rule.onNodeWithContentDescription(str(R.string.action_back)).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(CITY_RESULTS_TAG).assertDoesNotExist()
        assertEquals(0, backs.get())

        rule.onNodeWithContentDescription(str(R.string.action_back)).performClick()
        rule.waitForIdle()
        assertEquals(1, backs.get())
    }

    @Test fun anUnknownCityShowsTheEmptyMessage() {
        show()
        rule.onNodeWithText(str(R.string.sun_search_hint)).performClick()
        rule.waitForIdle()
        typeInSearch("Zzxqwv")
        rule.onNodeWithText(rule.activity.getString(R.string.sun_search_empty, "Zzxqwv")).assertIsDisplayed()
        // A way out, in the empty panel itself: the button above and this one.
        rule.onAllNodes(hasText(str(R.string.sun_use_location))).assertCountEquals(2)
        assertEquals("Valencia, Spain", placeName())
    }

    @Test fun resultsShowTheStateSoTwoSpringfieldsDiffer() {
        show()
        rule.onNodeWithText(str(R.string.sun_search_hint)).performClick()
        rule.waitForIdle()
        typeInSearch("Springfield")
        rule.onAllNodes(hasText("Illinois, United States")).onFirst().assertIsDisplayed()
        rule.onAllNodes(hasText("Massachusetts, United States")).onFirst().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "+es-rES")
    fun spanishSearchShowsTranslatedCitiesAndRegionsFromTheAssets() {
        show()
        assertEquals("Buscar una ciudad", str(R.string.sun_search_hint))
        rule.onNodeWithText(str(R.string.sun_search_hint)).performClick()
        typeInSearch("london")
        val result = hasText("Londres").and(hasText("Inglaterra, Reino Unido"))
        rule.onAllNodes(result).onFirst().assertIsDisplayed().performClick()
        rule.waitUntil(20_000) {
            rule.onAllNodes(hasText("Londres, Reino Unido")).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("@city:GB:London", placeName())
    }

    @Test fun homeModeAndSunUseTheLocaleOfTheAppResources() {
        runBlocking {
            app.settings.update {
                AppSettings(
                    onboarded = true, schedule = ScheduleKind.SUN, latitude = 51.509, longitude = -0.126,
                    placeName = "@city:GB:London", placeAuto = true, placeZone = java.time.ZoneId.systemDefault().id,
                    scheduleChosen = true,
                )
            }
        }
        fun configuration(tags: String) = Configuration().apply { setLocales(LocaleList.forLanguageTags(tags)) }
        val english = configuration("de-DE")
        val spanish = configuration("fr-FR,es-ES")
        fun context(configuration: Configuration) = ContextThemeWrapper(rule.activity, 0).apply {
            applyOverrideConfiguration(Configuration(configuration))
        }
        val englishContext = context(english)
        // Model the resource locale Android resolves for the two system preferences above.
        val spanishContext = context(configuration("es-ES"))
        val useSpanish = mutableStateOf(false)
        val screen = mutableStateOf(0)
        lateinit var vm: SkyViewModel
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            val localized = if (useSpanish.value) spanishContext else englishContext
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalResources provides localized.resources,
                LocalConfiguration provides if (useSpanish.value) spanish else english,
            ) {
                SkyHoursTheme {
                    when (screen.value) {
                        0 -> HomeScreen(vm, {}, {}, {})
                        1 -> ModeScreen(vm, {}, {}, {})
                        else -> SunScreen(vm) {}
                    }
                }
            }
        }
        await { vm.settings.value != null }
        fun description(locale: ContextThemeWrapper, city: String) =
            locale.getString(R.string.place_auto_using_cd, city)
        await { app.savedCities.cached(SavedPlace("@city:GB:London", 51.509, -0.126)) != null }
        rule.onNodeWithContentDescription(description(englishContext, "London")).assertExists()
        rule.runOnIdle { useSpanish.value = true }
        val londonEs = "Londres. Ciudad elegida según tu zona horaria. Cambiar de lugar."
        rule.onNodeWithContentDescription(londonEs).assertExists()
        rule.runOnIdle { screen.value = 1 }
        rule.onNodeWithText("Salida y puesta del sol en Londres, Reino Unido.").assertIsDisplayed()
        rule.runOnIdle { useSpanish.value = false }
        rule.onNodeWithText("Sunrise and sunset in London, United Kingdom.").assertIsDisplayed()
        rule.runOnIdle {
            useSpanish.value = true
            screen.value = 2
        }
        rule.onNodeWithContentDescription(londonEs).assertIsDisplayed()
        rule.onNodeWithText("Londres, Reino Unido").assertIsDisplayed()
        rule.runOnIdle { useSpanish.value = false }
        rule.onNodeWithText("London, United Kingdom").assertIsDisplayed()
        assertEquals(null, vm.cities.value)
    }

    @Test fun theChangeLineKeepsCommasInsideTheCityName() {
        val city = "Mianzhu, Deyang, Sichuan"
        runBlocking {
            app.settings.update {
                AppSettings(
                    onboarded = true, schedule = ScheduleKind.SUN, latitude = 31.338, longitude = 104.221,
                    placeName = "@city:CN:$city", placeAuto = true, placeZone = java.time.ZoneId.systemDefault().id,
                    scheduleChosen = true,
                )
            }
        }
        lateinit var vm: SkyViewModel
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            SkyHoursTheme { SunScreen(vm) {} }
        }
        await { vm.settings.value != null }
        await { app.savedCities.cached(SavedPlace("@city:CN:$city", 31.338, 104.221)) != null }
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.place_auto_using_cd, city)).assertIsDisplayed()
        rule.onNodeWithText("$city, China").assertIsDisplayed()
    }

    @Test fun forgettingThePlaceSaysTheScheduleChanged() {
        show()
        rule.onNodeWithText(str(R.string.sun_forget_place)).performScrollTo().performClick()
        await { placeName() == null }
        rule.onNodeWithText(str(R.string.sun_forgotten_schedule)).assertIsDisplayed()
    }
}
