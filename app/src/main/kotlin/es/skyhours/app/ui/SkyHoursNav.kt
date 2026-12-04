package es.skyhours.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController

object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val MODE = "mode"
    const val CUSTOM = "custom"
    const val SUN = "sun"
    const val SETTINGS = "settings"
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

    NavHost(navController = nav, startDestination = if (s.onboarded) Routes.HOME else Routes.ONBOARDING) {
        composable(Routes.ONBOARDING) {
            OnboardingScreen(
                vm = vm,
                onDone = {
                    vm.update { it.copy(onboarded = true) }
                    nav.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
                },
            )
        }
        composable(Routes.HOME) {
            HomeScreen(
                vm = vm,
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenMode = { nav.navigate(Routes.MODE) },
                onOpenSun = { nav.navigate(Routes.SUN) },
            )
        }
        composable(Routes.MODE) {
            ModeScreen(
                vm = vm,
                onBack = { nav.popBackStack() },
                onOpenCustom = { nav.navigate(Routes.CUSTOM) },
                onOpenSun = { nav.navigate(Routes.SUN) },
            )
        }
        composable(Routes.CUSTOM) { CustomScreen(vm = vm, onBack = { nav.popBackStack() }) }
        composable(Routes.SUN) { SunScreen(vm = vm, onBack = { nav.popBackStack() }) }
        composable(Routes.SETTINGS) { SettingsScreen(vm = vm, onBack = { nav.popBackStack() }) }
    }
}
