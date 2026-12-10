package es.skyhours.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DockedSearchBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import es.skyhours.app.R
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.City
import es.skyhours.app.data.LocationReader
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.sky.SkySchedule
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Test tag of the results panel of the city search. */
internal const val CITY_RESULTS_TAG = "city-search-results"

/** Real-sun schedule: pick where you are (device location once, or an offline city search). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SunScreen(vm: SkyViewModel, chooseCity: Boolean = false, onBack: () -> Unit) {
    val s = vm.settings.collectAsState().value ?: return
    val index = vm.cities.collectAsState().value
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var expanded by rememberSaveable { mutableStateOf(chooseCity) }
    val searchFocus = remember { FocusRequester() }
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val locale = appTextLocale()
    var locating by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Int?>(null) }

    // The one pending device fix. It must never outlive what the user did after asking for it
    // (picked a city, left the screen), or it would overwrite that later choice.
    var locationJob by remember { mutableStateOf<Job?>(null) }

    fun cancelLocation() {
        locationJob?.cancel()
        locationJob = null
        if (locating) {
            locating = false
            status = null
        }
    }

    fun useDeviceLocation() {
        locationJob?.cancel()
        locating = true
        status = R.string.sun_locating
        locationJob = scope.launch {
            val fix = LocationReader.current(context)
            ensureActive()
            locating = false
            locationJob = null
            if (fix == null) {
                status = R.string.sun_location_failed
            } else {
                status = null
                vm.update { it.withChosenPlace(fix.latitude, fix.longitude, AppSettings.PLACE_MINE, keepSchedule = chooseCity) }
            }
        }
    }

    // Whatever opens the search (the field, «Change»), the field gets focus so the keyboard is up at once.
    LaunchedEffect(expanded) {
        if (expanded) {
            vm.loadCities()
            searchFocus.requestFocus()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { cancelLocation() }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) useDeviceLocation() else status = R.string.sun_location_denied
    }

    fun locate() {
        if (LocationReader.hasPermission(context)) useDeviceLocation()
        else permission.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    fun choose(city: City) {
        cancelLocation()
        vm.rememberCity(city)
        vm.update {
            it.withChosenPlace(city.latitude, city.longitude, city.storageLabel, keepSchedule = chooseCity, zoneId = city.timezone)
        }
        expanded = false
        query = ""
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.sun_title)) }, navigationIcon = {
                // With the search open, Back closes it first; the screen is left only from the collapsed state.
                BackButton { if (expanded) expanded = false else onBack() }
            })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val locatingDescription = stringResource(R.string.sun_locating)
                FilledTonalButton(
                    onClick = ::locate,
                    enabled = !locating,
                    modifier = Modifier.fillMaxWidth().semantics { if (locating) stateDescription = locatingDescription },
                ) {
                    if (locating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Filled.MyLocation, contentDescription = null)
                    Text(stringResource(R.string.sun_use_location), modifier = Modifier.padding(start = 8.dp))
                }
                // Always visible, so it is on screen before the permission is asked for.
                Text(
                    stringResource(R.string.sun_use_location_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                status?.let {
                    Text(
                        stringResource(it),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }

            val searchQuery = query
            val results = key(searchQuery, index, expanded) {
                produceState<List<City>?>(null) {
                    if (expanded && index != null) {
                        value = withContext(Dispatchers.Default) { index.search(searchQuery) }
                    }
                }.value
            }
            DockedSearchBar(
                inputField = {
                    SearchBarDefaults.InputField(
                        query = query,
                        onQueryChange = { query = it },
                        onSearch = { expanded = true },
                        expanded = expanded,
                        onExpandedChange = { expanded = it },
                        modifier = Modifier.focusRequester(searchFocus),
                        placeholder = { Text(stringResource(R.string.sun_search_hint)) },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    )
                },
                expanded = expanded,
                onExpandedChange = { expanded = it },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Box(Modifier.testTag(CITY_RESULTS_TAG)) {
                    when {
                        results == null -> Text(
                            stringResource(R.string.sun_search_loading),
                            modifier = Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        query.isNotBlank() && results.isEmpty() -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Says what was searched and what to do next, with the way out one tap away.
                            Text(
                                stringResource(R.string.sun_search_empty, query),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = {
                                    expanded = false
                                    locate()
                                },
                                enabled = !locating,
                            ) {
                                Icon(Icons.Filled.MyLocation, contentDescription = null)
                                Text(stringResource(R.string.sun_use_location), modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                        else -> LazyColumn {
                            items(results) { city ->
                                ListItem(
                                    modifier = Modifier.clickable(role = Role.Button) { choose(city) },
                                    headlineContent = { Text(city.displayName(locale)) },
                                    // The state or nation when the base has a readable one: two Springfields differ there.
                                    supportingContent = { Text(city.regionAndCountry(locale)) },
                                    leadingContent = { Icon(Icons.Filled.Place, contentDescription = null) },
                                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                                )
                            }
                        }
                    }
                }
            }

            if (s.placeAuto) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    placeLabel(s, cityOnly = true)?.let {
                        AutoPlaceLine(it, onChange = { expanded = true }, Modifier.offset(x = (-8).dp))
                    }
                    Text(
                        stringResource(R.string.place_auto_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            PlaceSummary(s)
            if (s.hasPlace || s.placeName != null) {
                TextButton(
                    onClick = {
                        cancelLocation()
                        // Forgetting also drops the real-sun schedule back to the fixed one: say so.
                        val wasRealSun = s.schedule == ScheduleKind.SUN
                        vm.update { it.forgetPlace() }
                        scope.launch {
                            snackbar.showSnackbar(
                                resources.getString(if (wasRealSun) R.string.sun_forgotten_schedule else R.string.sun_forgotten),
                            )
                        }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) { Text(stringResource(R.string.sun_forget_place)) }
            }
        }
    }
}

@Composable
private fun PlaceSummary(s: AppSettings) {
    val label = placeLabel(s)
    val locale = appTextLocale()
    val shape = MaterialTheme.shapes.large
    val colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ListItem(
            modifier = Modifier.clip(shape),
            colors = colors,
            leadingContent = { Icon(Icons.Filled.Place, contentDescription = null) },
            overlineContent = { Text(stringResource(R.string.sun_place)) },
            headlineContent = { if (label != null) Text(label) else if (s.placeName == null) Text(stringResource(R.string.sun_place_none)) },
            supportingContent = {
                val lat = s.latitude
                val lon = s.longitude
                if (lat != null && lon != null) {
                    Text(stringResource(R.string.sun_coordinates, "%.2f°".format(locale, lat), "%.2f°".format(locale, lon)))
                } else {
                    Text(stringResource(R.string.sun_none_hint))
                }
            },
        )
        val lat = s.latitude
        val lon = s.longitude
        if (lat != null && lon != null) {
            val now by rememberNow()
            val date = now.toLocalDate()
            val zone = now.zone
            val config = remember(s) { s.toConfig() }
            val sunDay = SkySchedule.selectSunDay(config, now)
            val day = remember(config, sunDay, date, zone) {
                requireNotNull(SkySchedule.sunDay(config, sunDay, date, zone))
            }
            if (showPhoneTimeZone(now, sunDay.zone)) {
                val phoneZone = android.icu.text.TimeZoneNames.getInstance(locale)
                    .getExemplarLocationName(android.icu.util.TimeZone.getCanonicalID(zone.id) ?: zone.id) ?: zone.id
                Text(
                    stringResource(R.string.sun_phone_zone, phoneZone),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val rise = day.sunriseEpochMinutes
            val set = day.sunsetEpochMinutes
            val sunrise = when {
                rise != null -> formatEventTime(datedTime(rise, zone), date, sunDay.isDistant)
                day.isPolarNight() -> stringResource(R.string.sun_polar_night)
                else -> "—"
            }
            val sunset = when {
                set != null -> formatEventTime(datedTime(set, zone), date, sunDay.isDistant)
                day.isPolarDay() -> stringResource(R.string.sun_polar_day)
                else -> "—"
            }
            SunRow(R.drawable.ic_sunrise, R.string.sun_sunrise, sunrise, colors, shape)
            SunRow(R.drawable.ic_sunset, R.string.sun_sunset, sunset, colors, shape)
            val noon = formatEventTime(datedTime(day.noonEpochMinutes, zone), date, sunDay.isDistant)
            SunRow(R.drawable.ic_noon, R.string.sun_noon, noon, colors, shape)
        }
    }
}

internal fun showPhoneTimeZone(now: ZonedDateTime, cityZone: ZoneId): Boolean =
    now.offset != cityZone.rules.getOffset(now.toInstant())

@Composable
private fun SunRow(
    @androidx.annotation.DrawableRes icon: Int,
    @androidx.annotation.StringRes label: Int,
    value: String,
    colors: androidx.compose.material3.ListItemColors,
    shape: androidx.compose.ui.graphics.Shape,
) {
    ListItem(
        modifier = Modifier.clip(shape),
        colors = colors,
        leadingContent = { Icon(painterResource(icon), contentDescription = null) },
        headlineContent = { Text(stringResource(label)) },
        trailingContent = { Text(value, style = MaterialTheme.typography.titleMedium) },
    )
}
