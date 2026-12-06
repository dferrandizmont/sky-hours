package es.skyhours.app.ui

import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.City
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.wallpaper.AppliedState
import es.skyhours.app.wallpaper.Target
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules behind the first-day screens, without any screen. */
class FirstDayLogicTest {
    // ---- the day demo ----

    @Test fun theDemoStartsAndEndsOnTheRealHour() {
        val now = 17 * 60 + 48.0
        assertEquals(now, dayDemoMinutes(now, 0f), 1e-9)
        assertEquals(now, dayDemoMinutes(now, 1f), 1e-9)
    }

    @Test fun theDemoGoesRoundTheWholeClockOnce() {
        val now = 18 * 60.0
        assertEquals(0.0, dayDemoMinutes(now, 0.25f), 1e-9) // a quarter of a day after 18:00 is midnight
        assertEquals(12 * 60.0, dayDemoMinutes(now, 0.75f), 1e-9)
        // Monotonic round the dial: every step is forward (or the single wrap to 00:00).
        var wraps = 0
        var last = dayDemoMinutes(now, 0f)
        for (i in 1..100) {
            val m = dayDemoMinutes(now, i / 100f)
            if (m < last) wraps++
            last = m
        }
        assertEquals(1, wraps)
    }

    @Test fun theDemoProgressIsClamped() {
        assertEquals(60.0, dayDemoMinutes(60.0, -3f), 1e-9)
        assertEquals(60.0, dayDemoMinutes(60.0, 9f), 1e-9)
    }

    // ---- coming back from Android's wallpaper screen ----

    @Test fun backFromAndroidTheWelcomeKnowsWhatHappened() {
        assertEquals(OnboardingOutcome.APPLIED, onboardingOutcome(AppliedState(home = true, lock = false)))
        assertEquals(OnboardingOutcome.APPLIED, onboardingOutcome(AppliedState(home = false, lock = true)))
        assertEquals(OnboardingOutcome.NOT_APPLIED, onboardingOutcome(AppliedState(home = false, lock = false)))
        // The system would not say: never claim it was not applied.
        assertEquals(OnboardingOutcome.UNKNOWN, onboardingOutcome(AppliedState(home = false, lock = false, known = false)))
        assertEquals(OnboardingOutcome.APPLIED, onboardingOutcome(AppliedState(home = true, lock = false, known = false)))
    }

    // ---- Still wallpaper ----

    @Test fun aStillImageGoesToTheLockScreenUnlessTheUserPicksElse() {
        assertEquals(Target.LOCK, DEFAULT_IMAGE_TARGET)
    }

    @Test fun aStillImageAsksOnlyWhereTheAnimatedWallpaperIs() {
        val onHome = AppliedState(home = true, lock = false)
        assertTrue(replacedLive(onHome, Target.HOME).any)
        assertFalse(replacedLive(onHome, Target.LOCK).any)
        assertEquals(AppliedState(home = true, lock = false), replacedLive(onHome, Target.BOTH))

        val both = AppliedState(home = true, lock = true)
        assertEquals(AppliedState(home = true, lock = false), replacedLive(both, Target.HOME))
        assertEquals(AppliedState(home = false, lock = true), replacedLive(both, Target.LOCK))
        assertEquals(both, replacedLive(both, Target.BOTH))

        assertFalse(replacedLive(AppliedState(home = false, lock = false), Target.BOTH).any)
    }

    // ---- the phone also took the lock screen ----

    @Test fun theLockNoticeIsForALockScreenThatCameAlongWithHome() {
        val homeOnly = AppliedState(home = true, lock = false)
        val both = AppliedState(home = true, lock = true)
        assertTrue(lockAlsoTaken(false, both))
        // Home only, as asked: nothing to say.
        assertFalse(lockAlsoTaken(false, homeOnly))
        // The lock screen was already ours before: the phone did not take it now.
        assertFalse(lockAlsoTaken(true, both))
        assertFalse(lockAlsoTaken(null, both))
        // Lock only: the user got what they asked for.
        assertFalse(lockAlsoTaken(false, AppliedState(home = false, lock = true)))
    }

    @Test fun theLockNoticeGoesWhenTheLockScreenStopsBeingOurs() {
        val both = AppliedState(home = true, lock = true)
        assertTrue(showLockAlsoNotice(true, both))
        assertFalse(showLockAlsoNotice(false, both))
        assertFalse(showLockAlsoNotice(true, AppliedState(home = true, lock = false)))
    }

    // ---- Fixed mode and undo ----

    private val auto = AppSettings(
        onboarded = true, schedule = ScheduleKind.SUN, latitude = 39.47, longitude = -0.38,
        placeName = "@city:ES:Valencia", placeAuto = true, placeZone = "Europe/Madrid", scheduleChosen = false,
    )

    @Test fun pinningStopsTheSkyAndUndoPutsEverythingBack() {
        val pinned = auto.pinned("sky-1204")
        assertTrue(pinned.fixed)
        assertEquals("sky-1204", pinned.fixedSkyId)
        assertFalse(pinned.placeAuto) // pinning counts as a choice
        assertEquals(auto, pinned.unpinned(auto, "sky-1204"))
    }

    @Test fun undoDoesNothingOnceTheUserMovedOn() {
        val pinned = auto.pinned("sky-1204")
        val other = pinned.copy(fixedSkyId = "sky-0830")
        assertSame(other, other.unpinned(auto, "sky-1204"))
        val leftPinned = pinned.backToAutomatic()
        assertSame(leftPinned, leftPinned.unpinned(auto, "sky-1204"))
    }

    @Test fun backToAutomaticKeepsTheSkyForNextTime() {
        val pinned = auto.pinned("sky-1204")
        val back = pinned.backToAutomatic()
        assertFalse(back.fixed)
        assertEquals("sky-1204", back.fixedSkyId)
        assertEquals(ScheduleKind.SUN, back.schedule)
    }

    // ---- results of the city search ----

    private fun city(name: String, country: String, admin1: String) =
        City(name, name, country, admin1, 0.0, 0.0, "UTC", 1000)

    @Test fun twoSpringfieldsAreToldApartByState() {
        val en = Locale.US
        assertEquals("Illinois, United States", city("Springfield", "US", "IL").regionAndCountry(en))
        assertEquals("Massachusetts, United States", city("Springfield", "US", "MA").regionAndCountry(en))
        assertNotEquals(
            city("Springfield", "US", "IL").regionAndCountry(en),
            city("Springfield", "US", "MO").regionAndCountry(en),
        )
    }

    @Test fun britishCitiesNameTheirNationInTheAppLanguage() {
        assertEquals("Scotland, United Kingdom", city("Glasgow", "GB", "SCT").regionAndCountry(Locale.UK))
        assertEquals("Escocia, Reino Unido", city("Glasgow", "GB", "SCT").regionAndCountry(Locale.forLanguageTag("es-ES")))
    }

    @Test fun numericRegionCodesAreNeverShown() {
        val madrid = city("Madrid", "ES", "29")
        assertNull(madrid.regionName(Locale.US))
        assertEquals("Spain", madrid.regionAndCountry(Locale.US))
        assertNull(city("Shanghai", "CN", "23").regionName(Locale.US))
    }
}
