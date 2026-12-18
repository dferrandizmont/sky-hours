package es.skyhours.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.NavBackStackEntry
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController

object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val MODE = "mode"
    const val CUSTOM = "custom"
    const val SUN = "sun"
    const val CHOOSE_CITY = "chooseCity"
    const val SETTINGS = "settings"
    const val CALENDAR = "calendar"
}

@Composable
fun SkyHoursNav(vm: SkyViewModel = viewModel()) {
    val settings by vm.settings.collectAsState()
    val s = settings ?: return // DataStore answers in a few ms; nothing to show before that
    val nav = rememberNavController()
    val context = LocalContext.current

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshApplied() }
    LifecycleStartEffect(vm, context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                vm.syncAutoPlace()
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_TIMEZONE_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        vm.syncAutoPlace()
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }

    val start = rememberSaveable { if (s.onboarded) Routes.HOME else Routes.ONBOARDING }
    fun backFrom(entry: NavBackStackEntry) {
        if (nav.currentBackStackEntry == entry && nav.previousBackStackEntry != null) {
            nav.popBackStack()
        }
    }

    NavHost(navController = nav, startDestination = start) {
        composable(Routes.ONBOARDING) {
            OnboardingScreen(
                vm = vm,
                onDone = {
                    vm.update { it.copy(onboarded = true) }
                    nav.navigate(Routes.HOME) {
                        popUpTo(Routes.ONBOARDING) { inclusive = true }
                        launchSingleTop = true
                    }
                },
            )
        }
        composable(Routes.HOME) {
            HomeScreen(
                vm = vm,
                onOpenSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                onOpenMode = { nav.navigate(Routes.MODE) { launchSingleTop = true } },
                onOpenSun = { nav.navigate(Routes.SUN) { launchSingleTop = true } },
                onOpenCalendar = { nav.navigate(Routes.CALENDAR) { launchSingleTop = true } },
            )
        }
        composable(Routes.MODE) { entry ->
            ModeScreen(
                vm = vm,
                onBack = { backFrom(entry) },
                onOpenCustom = { nav.navigate(Routes.CUSTOM) { launchSingleTop = true } },
                onOpenSun = { nav.navigate(Routes.SUN) { launchSingleTop = true } },
            )
        }
        composable(Routes.CUSTOM) { entry -> CustomScreen(vm = vm, onBack = { backFrom(entry) }) }
        composable(
            "${Routes.SUN}?${Routes.CHOOSE_CITY}={${Routes.CHOOSE_CITY}}",
            arguments = listOf(navArgument(Routes.CHOOSE_CITY) {
                type = NavType.BoolType
                defaultValue = false
            }),
        ) { entry ->
            SunScreen(vm = vm, chooseCity = entry.arguments?.getBoolean(Routes.CHOOSE_CITY) == true, onBack = { backFrom(entry) })
        }
        composable(Routes.SETTINGS) { entry ->
            SettingsScreen(
                vm = vm,
                onChooseCity = { nav.navigate("${Routes.SUN}?${Routes.CHOOSE_CITY}=true") { launchSingleTop = true } },
                onOpenCalendar = { nav.navigate(Routes.CALENDAR) { launchSingleTop = true } },
                onBack = { backFrom(entry) },
            )
        }
        composable(Routes.CALENDAR) { entry ->
            SkyCalendarScreen(
                vm = vm,
                onChooseCity = { nav.navigate("${Routes.SUN}?${Routes.CHOOSE_CITY}=true") { launchSingleTop = true } },
                onBack = { backFrom(entry) },
            )
        }
    }
}
