package es.skyhours.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import es.skyhours.app.ui.ProvideClockFormat
import es.skyhours.app.ui.SkyHoursNav
import es.skyhours.app.ui.theme.SkyHoursTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            SkyHoursTheme { ProvideClockFormat { SkyHoursNav() } }
        }
    }
}
