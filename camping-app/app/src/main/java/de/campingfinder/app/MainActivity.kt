package de.campingfinder.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import de.campingfinder.app.data.AmenityFilter
import de.campingfinder.app.data.CampingCategory
import de.campingfinder.app.data.CampingItem
import de.campingfinder.app.data.CampingRepository
import de.campingfinder.app.data.GeoUtils
import de.campingfinder.app.data.SearchLocation
import de.campingfinder.app.databinding.ActivityMainBinding
import de.campingfinder.app.databinding.BottomSheetCampingBinding
import de.campingfinder.app.databinding.BottomSheetLocationBinding
import de.campingfinder.app.ui.CampingAdapter
import de.campingfinder.app.ui.GeocodingAdapter
import de.campingfinder.app.ui.MarkerIconFactory
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var locationManager: LocationManager
    private lateinit var campingAdapter: CampingAdapter
    private val repository = CampingRepository()
    private val executor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val loadGeneration = AtomicInteger(0)

    private var currentRadiusKm: Int = DEFAULT_RADIUS_KM
    private var currentLocation: SearchLocation? = null
    private var lastLoadedLocation: SearchLocation? = null
    private var useManualMode = false
    private var allItems: List<CampingItem> = emptyList()
    private val selectedCategories = mutableSetOf<CampingCategory>()
    private val selectedAmenities = mutableSetOf<AmenityFilter>()
    private var isListMode = false
    private var hasLoadedOnce = false
    private var lastErrorMessage: String? = null

    private var radiusCircleOverlay: Polygon? = null
    private var centerMarkerOverlay: Marker? = null
    private val poiMarkerOverlays = mutableListOf<Marker>()

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fineGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseGranted = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineGranted || coarseGranted) {
            useManualMode = false
            hideStateOverlay()
            startLocationUpdates()
        } else if (!useManualMode && currentLocation == null) {
            showPermissionDeniedState()
        }
    }

    companion object {
        private const val DEFAULT_RADIUS_KM = 60
        private const val AUTO_RELOAD_DISTANCE_METERS = 2500.0
        private const val MAX_MAP_MARKERS = 400
        private const val PREFS_NAME = "camping_finder_prefs"
        private const val KEY_LAST_MANUAL_LAT = "last_manual_lat"
        private const val KEY_LAST_MANUAL_LON = "last_manual_lon"
        private const val KEY_LAST_MANUAL_LABEL = "last_manual_label"
        private const val DEFAULT_MAP_LAT = 50.1109 // Frankfurt center of Germany
        private const val DEFAULT_MAP_LON = 8.6821
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureOsmdroid()

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager

        setupMap()
        setupList()
        setupControls()
        buildFilterChips()

        // Try GPS automatically; user can switch to manual location anytime
        ensureLocationPermissionAndStart()
    }

    private fun configureOsmdroid() {
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = "CampingFinderApp/1.0 (Android; de.campingfinder.app)"
        val osmBase = File(cacheDir, "osmdroid").apply { mkdirs() }
        cfg.osmdroidBasePath = osmBase
        cfg.osmdroidTileCache = File(osmBase, "tiles").apply { mkdirs() }
    }

    private fun setupMap() {
        binding.mapView.apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(7.0)
            controller.setCenter(GeoPoint(DEFAULT_MAP_LAT, DEFAULT_MAP_LON))
        }

        val longPressOverlay = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean = false

            override fun longPressHelper(p: GeoPoint?): Boolean {
                p ?: return false
                val label = String.format(Locale.US, "%.4f, %.4f", p.latitude, p.longitude)
                setManualLocation(
                    SearchLocation(
                        lat = p.latitude,
                        lon = p.longitude,
                        label = label,
                        isManual = true
                    ),
                    fetchReverseLabel = true
                )
                Toast.makeText(
                    this@MainActivity,
                    "Suchstandort gesetzt ($currentRadiusKm km Umkreis)",
                    Toast.LENGTH_SHORT
                ).show()
                return true
            }
        })
        binding.mapView.overlays.add(0, longPressOverlay)
    }

    private fun setupList() {
        campingAdapter = CampingAdapter(
            onItemClick = { showCampingBottomSheet(it) },
            onRouteClick = { openGoogleMapsDirections(it.lat, it.lon) }
        )
        binding.recyclerItems.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = campingAdapter
        }
        binding.swipeRefreshList.setColorSchemeColors(
            ContextCompat.getColor(this, R.color.brand_primary)
        )
        binding.swipeRefreshList.setOnRefreshListener {
            val loc = currentLocation
            if (loc != null) {
                fetchCampsitesFor(loc, currentRadiusKm)
            } else {
                binding.swipeRefreshList.isRefreshing = false
                showLocationPickerDialog()
            }
        }
    }

    private fun setupControls() {
        binding.cardLocationSelector.setOnClickListener {
            showLocationPickerDialog()
        }

        binding.btnRefresh.setOnClickListener {
            val loc = currentLocation
            if (loc != null) {
                fetchCampsitesFor(loc, currentRadiusKm)
            } else {
                ensureLocationPermissionAndStart()
            }
        }

        binding.btnHeaderGoogleMaps.setOnClickListener {
            openCurrentAreaInGoogleMaps()
        }

        binding.fabGoogleMaps.setOnClickListener {
            openCurrentAreaInGoogleMaps()
        }

        binding.fabMyLocation.setOnClickListener {
            val loc = currentLocation
            if (loc != null) {
                fitMapToRadius(loc, currentRadiusKm)
            } else {
                showLocationPickerDialog()
            }
        }

        binding.chipGroupRadius.setOnCheckedStateChangeListener { _, checkedIds ->
            val newRadius = when (checkedIds.firstOrNull()) {
                R.id.chipRadius120 -> 120
                R.id.chipRadius180 -> 180
                else -> 60
            }
            if (newRadius != currentRadiusKm) {
                currentRadiusKm = newRadius
                currentLocation?.let { loc ->
                    drawRadiusCircle(loc, currentRadiusKm)
                    fitMapToRadius(loc, currentRadiusKm)
                    fetchCampsitesFor(loc, currentRadiusKm)
                }
            }
        }

        binding.toggleViewMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            isListMode = checkedId == R.id.btnToggleList
            binding.mapContainer.visibility = if (isListMode) View.GONE else View.VISIBLE
            binding.swipeRefreshList.visibility = if (isListMode) View.VISIBLE else View.GONE
            updateOverlayVisibilityForFilteredList()
        }
    }

    private fun buildFilterChips() {
        val group = binding.chipGroupFilters
        group.removeAllViews()

        val allChip = Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
            text = if (hasLoadedOnce) "Alle (${allItems.size})" else "Alle"
            isCheckable = true
            isCheckedIconVisible = false
            isChecked = selectedCategories.isEmpty() && selectedAmenities.isEmpty()
            applyChipColors(this, ContextCompat.getColor(this@MainActivity, R.color.brand_primary))
            setOnClickListener {
                selectedCategories.clear()
                selectedAmenities.clear()
                buildFilterChips()
                applyFilterAndRender()
            }
        }
        group.addView(allChip)

        for (cat in CampingCategory.entries) {
            val count = allItems.count { it.category == cat }
            val chip = Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                text = if (hasLoadedOnce) "${cat.displayName} ($count)" else cat.displayName
                isCheckable = true
                isCheckedIconVisible = false
                isChecked = cat in selectedCategories
                applyChipColors(this, cat.colorInt)
                setOnClickListener {
                    if (cat in selectedCategories) selectedCategories.remove(cat) else selectedCategories.add(cat)
                    buildFilterChips()
                    applyFilterAndRender()
                }
            }
            group.addView(chip)
        }

        val amenityAccent = Color.parseColor("#E65100")
        for (amenity in AmenityFilter.entries) {
            val count = allItems.count { it.matchesAmenity(amenity) }
            val chip = Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                text = if (hasLoadedOnce) "${amenity.displayName} ($count)" else amenity.displayName
                isCheckable = true
                isCheckedIconVisible = false
                isChecked = amenity in selectedAmenities
                applyChipColors(this, amenityAccent)
                setOnClickListener {
                    if (amenity in selectedAmenities) selectedAmenities.remove(amenity) else selectedAmenities.add(amenity)
                    buildFilterChips()
                    applyFilterAndRender()
                }
            }
            group.addView(chip)
        }
    }

    private fun applyChipColors(chip: Chip, accentColor: Int) {
        val checkedStates = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        chip.chipBackgroundColor = ColorStateList(
            checkedStates,
            intArrayOf(accentColor, ContextCompat.getColor(this, R.color.surface_bg))
        )
        chip.chipStrokeWidth = resources.displayMetrics.density * 1f
        chip.chipStrokeColor = ColorStateList(
            checkedStates,
            intArrayOf(accentColor, accentColor)
        )
        chip.setTextColor(
            ColorStateList(
                checkedStates,
                intArrayOf(Color.WHITE, ContextCompat.getColor(this, R.color.text_primary))
            )
        )
    }

    private fun showLocationPickerDialog() {
        val dialog = BottomSheetDialog(this)
        val sheetBinding = BottomSheetLocationBinding.inflate(layoutInflater)
        dialog.setContentView(sheetBinding.root)

        val geoAdapter = GeocodingAdapter { selected ->
            dialog.dismiss()
            setManualLocation(
                SearchLocation(
                    lat = selected.lat,
                    lon = selected.lon,
                    label = selected.name,
                    isManual = true
                ),
                fetchReverseLabel = false
            )
        }
        sheetBinding.recyclerGeocodingResults.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = geoAdapter
        }

        // Pre-fill last manual location quick button if available
        loadLastManualLocation()?.let { saved ->
            sheetBinding.btnUseLastManual.visibility = View.VISIBLE
            sheetBinding.btnUseLastManual.text = "Zuletzt verwendet: ${saved.label}"
            sheetBinding.btnUseLastManual.setOnClickListener {
                dialog.dismiss()
                setManualLocation(saved, fetchReverseLabel = false)
            }
        }

        fun runSearch() {
            val query = sheetBinding.etLocationQuery.text?.toString()?.trim().orEmpty()
            if (query.length < 2) {
                sheetBinding.tilLocationQuery.error = "Bitte Ort, PLZ oder Koordinaten eingeben"
                return
            }
            sheetBinding.tilLocationQuery.error = null
            hideKeyboard(sheetBinding.etLocationQuery)

            // Instant offline match if user typed direct coordinates
            GeoUtils.parseCoordinatesInput(query)?.let { coordsLoc ->
                dialog.dismiss()
                setManualLocation(coordsLoc, fetchReverseLabel = true)
                return
            }

            sheetBinding.progressGeocoding.visibility = View.VISIBLE
            sheetBinding.tvGeocodingStatus.visibility = View.VISIBLE
            sheetBinding.tvGeocodingStatus.text = "Suche „$query“…"
            geoAdapter.submitList(emptyList())

            executor.execute {
                try {
                    val results = repository.geocodePlace(query)
                    mainHandler.post {
                        if (!dialog.isShowing || isFinishing || isDestroyed) return@post
                        sheetBinding.progressGeocoding.visibility = View.GONE
                        if (results.isEmpty()) {
                            sheetBinding.tvGeocodingStatus.text = "Kein Ort für „$query“ gefunden."
                        } else {
                            sheetBinding.tvGeocodingStatus.text = "Ort auswählen:"
                            geoAdapter.submitList(results)
                        }
                    }
                } catch (_: Exception) {
                    mainHandler.post {
                        if (!dialog.isShowing || isFinishing || isDestroyed) return@post
                        sheetBinding.progressGeocoding.visibility = View.GONE
                        sheetBinding.tvGeocodingStatus.text =
                            "Ortssuche fehlgeschlagen. Prüfe die Internetverbindung oder gib Koordinaten ein (z. B. 48.1351, 11.5820)."
                    }
                }
            }
        }

        sheetBinding.btnSearchLocation.setOnClickListener { runSearch() }
        sheetBinding.etLocationQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                runSearch()
                true
            } else {
                false
            }
        }

        sheetBinding.btnUseGpsLocation.setOnClickListener {
            dialog.dismiss()
            useManualMode = false
            ensureLocationPermissionAndStart()
        }

        dialog.show()
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun setManualLocation(loc: SearchLocation, fetchReverseLabel: Boolean) {
        useManualMode = true
        try {
            locationManager.removeUpdates(this)
        } catch (_: Exception) {
        }

        currentLocation = loc
        saveLastManualLocation(loc)
        hideStateOverlay()
        updateLocationHeader()
        updateCenterMarkerAndCircle(loc, currentRadiusKm)
        fitMapToRadius(loc, currentRadiusKm)
        fetchCampsitesFor(loc, currentRadiusKm)

        if (fetchReverseLabel) {
            executor.execute {
                val resolved = repository.reverseGeocode(loc.lat, loc.lon) ?: return@execute
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    val curr = currentLocation ?: return@post
                    if (curr.isManual && GeoUtils.haversineMeters(curr.lat, curr.lon, loc.lat, loc.lon) < 50.0) {
                        val updated = curr.copy(label = resolved)
                        currentLocation = updated
                        saveLastManualLocation(updated)
                        updateLocationHeader()
                    }
                }
            }
        }
    }

    private fun saveLastManualLocation(loc: SearchLocation) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putString(KEY_LAST_MANUAL_LAT, loc.lat.toString())
            .putString(KEY_LAST_MANUAL_LON, loc.lon.toString())
            .putString(KEY_LAST_MANUAL_LABEL, loc.label)
            .apply()
    }

    private fun loadLastManualLocation(): SearchLocation? {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val lat = prefs.getString(KEY_LAST_MANUAL_LAT, null)?.toDoubleOrNull() ?: return null
        val lon = prefs.getString(KEY_LAST_MANUAL_LON, null)?.toDoubleOrNull() ?: return null
        val label = prefs.getString(KEY_LAST_MANUAL_LABEL, null)?.takeIf { it.isNotBlank() } ?: return null
        return SearchLocation(lat = lat, lon = lon, label = label, isManual = true)
    }

    private fun updateLocationHeader() {
        val loc = currentLocation
        if (loc == null) {
            binding.tvActiveLocation.text = getString(R.string.location_chip_placeholder)
            binding.tvLocationModeBadge.text = "Eingeben"
        } else if (loc.isManual) {
            binding.tvActiveLocation.text = "Manuell: ${loc.label}"
            binding.tvLocationModeBadge.text = "Ändern"
        } else {
            val acc = loc.accuracyMeters?.let { " (±${it.toInt()} m)" }.orEmpty()
            binding.tvActiveLocation.text = "GPS: ${loc.label}$acc"
            binding.tvLocationModeBadge.text = "Ändern"
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun isAnyLocationProviderEnabled(): Boolean {
        val gps = try {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (_: Exception) {
            false
        }
        val net = try {
            locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            false
        }
        return gps || net
    }

    private fun ensureLocationPermissionAndStart() {
        if (useManualMode) return
        if (hasLocationPermission()) {
            startLocationUpdates()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (useManualMode) return
        if (!hasLocationPermission()) {
            showPermissionDeniedState()
            return
        }
        if (!isAnyLocationProviderEnabled()) {
            showGpsDisabledState()
            return
        }

        hideStateOverlay()
        binding.tvStatus.text = getString(R.string.status_waiting_gps)

        val bestCached = getBestLastKnownLocation()
        if (bestCached != null) {
            handleNewGpsLocation(bestCached)
        }

        try {
            locationManager.removeUpdates(this)
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, 10_000L, 100f, this
                )
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER, 10_000L, 200f, this
                )
            }
        } catch (_: SecurityException) {
            showPermissionDeniedState()
        }
    }

    @SuppressLint("MissingPermission")
    private fun getBestLastKnownLocation(): Location? {
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        var best: Location? = null
        for (p in providers) {
            val loc = try {
                locationManager.getLastKnownLocation(p)
            } catch (_: Exception) {
                null
            } ?: continue
            if (best == null || (loc.accuracy < best.accuracy && loc.time >= best.time - 120_000L) || loc.time > best.time + 120_000L) {
                best = loc
            }
        }
        return best
    }

    override fun onLocationChanged(location: Location) {
        if (!useManualMode) {
            handleNewGpsLocation(location)
        }
    }

    override fun onProviderEnabled(provider: String) {
        if (!useManualMode && currentLocation == null) {
            startLocationUpdates()
        }
    }

    override fun onProviderDisabled(provider: String) {
        if (!useManualMode && !isAnyLocationProviderEnabled() && currentLocation == null) {
            showGpsDisabledState()
        }
    }

    private fun handleNewGpsLocation(location: Location) {
        val previous = currentLocation
        val coordLabel = String.format(Locale.US, "%.4f, %.4f", location.latitude, location.longitude)
        val newPoint = SearchLocation(
            lat = location.latitude,
            lon = location.longitude,
            label = if (previous != null && !previous.isManual && GeoUtils.haversineMeters(previous.lat, previous.lon, location.latitude, location.longitude) < 1000.0) {
                previous.label
            } else {
                coordLabel
            },
            isManual = false,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else null
        )

        currentLocation = newPoint
        updateLocationHeader()
        updateCenterMarkerAndCircle(newPoint, currentRadiusKm)

        val shouldFetch = lastLoadedLocation == null ||
            lastLoadedLocation?.isManual == true ||
            GeoUtils.haversineMeters(
                lastLoadedLocation!!.lat, lastLoadedLocation!!.lon,
                newPoint.lat, newPoint.lon
            ) >= AUTO_RELOAD_DISTANCE_METERS

        if (previous == null || previous.isManual) {
            fitMapToRadius(newPoint, currentRadiusKm)
        }

        if (shouldFetch) {
            fetchCampsitesFor(newPoint, currentRadiusKm)
            executor.execute {
                val city = repository.reverseGeocode(newPoint.lat, newPoint.lon) ?: return@execute
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    val curr = currentLocation ?: return@post
                    if (!curr.isManual) {
                        currentLocation = curr.copy(label = city)
                        updateLocationHeader()
                    }
                }
            }
        } else {
            updateStatusText()
        }
    }

    private fun fetchCampsitesFor(location: SearchLocation, radiusKm: Int) {
        val gen = loadGeneration.incrementAndGet()
        lastLoadedLocation = location
        lastErrorMessage = null

        binding.progressLoading.visibility = View.VISIBLE
        binding.tvBannerWarning.visibility = View.GONE
        binding.tvStatus.text = getString(R.string.status_loading, radiusKm)
        hideStateOverlay()

        executor.execute {
            try {
                val items = repository.loadNearbyCampsites(location.lat, location.lon, radiusKm)
                mainHandler.post {
                    if (gen != loadGeneration.get() || isFinishing || isDestroyed) return@post
                    binding.progressLoading.visibility = View.GONE
                    binding.swipeRefreshList.isRefreshing = false
                    allItems = items
                    hasLoadedOnce = true
                    buildFilterChips()
                    applyFilterAndRender()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (gen != loadGeneration.get() || isFinishing || isDestroyed) return@post
                    binding.progressLoading.visibility = View.GONE
                    binding.swipeRefreshList.isRefreshing = false
                    lastErrorMessage = e.message ?: "Verbindungsfehler beim Laden der Campingplätze."
                    if (allItems.isEmpty()) {
                        showErrorState(lastErrorMessage!!)
                    } else {
                        binding.tvBannerWarning.text = lastErrorMessage
                        binding.tvBannerWarning.visibility = View.VISIBLE
                    }
                    updateStatusText()
                }
            }
        }
    }

    private fun getFilteredItems(): List<CampingItem> {
        return allItems.filter { item ->
            val catOk = selectedCategories.isEmpty() || item.category in selectedCategories
            val amenityOk = selectedAmenities.all { item.matchesAmenity(it) }
            catOk && amenityOk
        }
    }

    private fun applyFilterAndRender() {
        val filtered = getFilteredItems()
        campingAdapter.submitList(filtered)
        renderMarkers(filtered)
        updateStatusText()
        updateOverlayVisibilityForFilteredList()

        if (filtered.size > MAX_MAP_MARKERS && !isListMode) {
            binding.tvBannerWarning.text =
                "Auf der Karte werden die $MAX_MAP_MARKERS nächsten von ${filtered.size} Treffern gezeigt – in der Liste siehst du alle."
            binding.tvBannerWarning.visibility = View.VISIBLE
        } else if (lastErrorMessage == null) {
            binding.tvBannerWarning.visibility = View.GONE
        }
    }

    private fun updateOverlayVisibilityForFilteredList() {
        if (!hasLoadedOnce) return
        val filtered = getFilteredItems()
        if (filtered.isEmpty() && lastErrorMessage == null) {
            showEmptyState()
        } else {
            hideStateOverlay()
        }
    }

    private fun updateStatusText() {
        val loc = currentLocation
        val count = getFilteredItems().size
        binding.tvStatus.text = when {
            loc == null -> getString(R.string.status_waiting_gps)
            !hasLoadedOnce -> getString(R.string.status_loading, currentRadiusKm)
            else -> "$count Plätze im Umkreis von $currentRadiusKm km"
        }
    }

    private fun updateCenterMarkerAndCircle(point: SearchLocation, radiusKm: Int) {
        drawRadiusCircle(point, radiusKm)

        centerMarkerOverlay?.let { binding.mapView.overlays.remove(it) }
        val marker = Marker(binding.mapView).apply {
            position = GeoPoint(point.lat, point.lon)
            title = if (point.isManual) "Suchstandort: ${point.label}" else "Dein GPS-Standort"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            icon = MarkerIconFactory.createCenterMarker(this@MainActivity, point.isManual)
        }
        centerMarkerOverlay = marker
        binding.mapView.overlays.add(marker)
        binding.mapView.invalidate()
    }

    private fun drawRadiusCircle(point: SearchLocation, radiusKm: Int) {
        radiusCircleOverlay?.let { binding.mapView.overlays.remove(it) }
        val geo = GeoPoint(point.lat, point.lon)
        val circle = Polygon(binding.mapView).apply {
            points = Polygon.pointsAsCircle(geo, radiusKm * 1000.0)
            fillPaint.color = ContextCompat.getColor(this@MainActivity, R.color.radius_fill)
            outlinePaint.color = ContextCompat.getColor(this@MainActivity, R.color.radius_stroke)
            outlinePaint.strokeWidth = resources.displayMetrics.density * 2f
            isEnabled = false
        }
        radiusCircleOverlay = circle
        binding.mapView.overlays.add(1.coerceAtMost(binding.mapView.overlays.size), circle)
        binding.mapView.invalidate()
    }

    private fun fitMapToRadius(point: SearchLocation, radiusKm: Int) {
        val bounds = radiusCircleOverlay?.bounds ?: return
        binding.mapView.post {
            try {
                val pad = (resources.displayMetrics.density * 36f).toInt()
                binding.mapView.zoomToBoundingBox(bounds, true, pad)
            } catch (_: Exception) {
                val fallbackZoom = when (radiusKm) {
                    60 -> 9.2
                    120 -> 8.2
                    else -> 7.5
                }
                binding.mapView.controller.animateTo(GeoPoint(point.lat, point.lon), fallbackZoom, 400L)
            }
        }
    }

    private fun renderMarkers(items: List<CampingItem>) {
        for (m in poiMarkerOverlays) {
            binding.mapView.overlays.remove(m)
        }
        poiMarkerOverlays.clear()

        for (item in items.take(MAX_MAP_MARKERS)) {
            val marker = Marker(binding.mapView).apply {
                position = GeoPoint(item.lat, item.lon)
                title = item.name
                snippet = "${item.category.singularName} · ${GeoUtils.formatDistanceAndDrive(item)}"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                icon = MarkerIconFactory.createCategoryMarker(this@MainActivity, item.category)
                setOnMarkerClickListener { _, _ ->
                    showCampingBottomSheet(item)
                    true
                }
            }
            poiMarkerOverlays.add(marker)
            binding.mapView.overlays.add(marker)
        }

        centerMarkerOverlay?.let { center ->
            binding.mapView.overlays.remove(center)
            binding.mapView.overlays.add(center)
        }
        binding.mapView.invalidate()
    }

    private fun showCampingBottomSheet(item: CampingItem) {
        val dialog = BottomSheetDialog(this)
        val sb = BottomSheetCampingBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)

        sb.tvSheetCategory.text = item.category.singularName
        sb.tvSheetCategory.backgroundTintList = ColorStateList.valueOf(item.category.colorInt)

        if (!item.stars.isNullOrBlank()) {
            sb.tvSheetStars.text = "${item.stars} Sterne"
            sb.tvSheetStars.visibility = View.VISIBLE
        }

        sb.tvSheetTitle.text = item.name
        sb.tvSheetDistance.text = GeoUtils.formatDistanceAndDrive(item)

        val amenities = buildList {
            addAll(item.amenityBadges())
            when (item.tentsAllowed) {
                true -> add("Zelte ✓")
                false -> add("Keine Zelte")
                null -> Unit
            }
            when (item.caravansAllowed) {
                true -> add("Wohnmobile/Caravans ✓")
                false -> add("Keine Caravans")
                null -> Unit
            }
        }
        setOptionalText(sb.tvSheetAmenities, amenities.joinToString("  ·  ").ifBlank { null })

        val capFee = buildList {
            if (!item.capacity.isNullOrBlank()) add("Stellplätze: ${item.capacity}")
            if (!item.feeInfo.isNullOrBlank()) add("Gebühr: ${item.feeInfo}")
        }.joinToString("  ·  ")
        setOptionalText(sb.tvSheetCapacityFee, capFee)
        setOptionalText(sb.tvSheetDescription, item.description)
        setOptionalText(sb.tvSheetAddress, item.address?.let { "Adresse: $it" })
        setOptionalText(sb.tvSheetHours, item.openingHours?.let { "Öffnungszeiten: $it" })
        setOptionalText(sb.tvSheetPhone, item.phone?.let { "Tel.: $it" })
        setOptionalText(sb.tvSheetEmail, item.email?.let { "E-Mail: $it" })

        sb.btnSheetRoute.setOnClickListener { openGoogleMapsDirections(item.lat, item.lon) }
        sb.btnSheetShowMap.setOnClickListener { openPlaceInGoogleMaps(item.lat, item.lon, item.name) }

        if (!item.website.isNullOrBlank()) {
            sb.btnSheetWebsite.visibility = View.VISIBLE
            sb.btnSheetWebsite.setOnClickListener {
                val safeUrl = if (item.website.startsWith("http://") || item.website.startsWith("https://")) {
                    item.website
                } else {
                    "https://${item.website}"
                }
                openUrl(safeUrl)
            }
        }
        if (!item.wikipediaUrl.isNullOrBlank()) {
            sb.btnSheetWiki.visibility = View.VISIBLE
            sb.btnSheetWiki.setOnClickListener { openUrl(item.wikipediaUrl) }
        }

        dialog.show()
    }

    private fun setOptionalText(view: android.widget.TextView, text: String?) {
        if (!text.isNullOrBlank()) {
            view.text = text
            view.visibility = View.VISIBLE
        } else {
            view.visibility = View.GONE
        }
    }

    private fun openGoogleMapsDirections(lat: Double, lon: Double) {
        val url = GeoUtils.googleMapsDirectionsUrl(lat, lon)
        val mapsIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage("com.google.android.apps.maps")
        }
        try {
            startActivity(mapsIntent)
        } catch (_: ActivityNotFoundException) {
            openUrl(url)
        }
    }

    private fun openPlaceInGoogleMaps(lat: Double, lon: Double, label: String) {
        val geoUri = Uri.parse(GeoUtils.googleMapsGeoUri(lat, lon, label))
        val geoIntent = Intent(Intent.ACTION_VIEW, geoUri).apply {
            setPackage("com.google.android.apps.maps")
        }
        try {
            startActivity(geoIntent)
        } catch (_: ActivityNotFoundException) {
            openUrl(GeoUtils.googleMapsPlaceUrl(lat, lon))
        }
    }

    private fun openCurrentAreaInGoogleMaps() {
        val loc = currentLocation
        val lat = loc?.lat ?: DEFAULT_MAP_LAT
        val lon = loc?.lon ?: DEFAULT_MAP_LON
        val url = GeoUtils.googleMapsNearbyCampingUrl(lat, lon)
        val mapsIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage("com.google.android.apps.maps")
        }
        try {
            startActivity(mapsIntent)
        } catch (_: ActivityNotFoundException) {
            openUrl(url)
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "Link konnte nicht geöffnet werden.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showPermissionDeniedState() {
        binding.stateOverlay.visibility = View.VISIBLE
        binding.tvStateTitle.text = getString(R.string.perm_title)
        binding.tvStateMessage.text = getString(R.string.perm_message)
        binding.btnStatePrimary.text = getString(R.string.action_enter_location)
        binding.btnStatePrimary.setOnClickListener { showLocationPickerDialog() }
        binding.btnStateSecondary.visibility = View.VISIBLE
        binding.btnStateSecondary.text = getString(R.string.action_retry)
        binding.btnStateSecondary.setOnClickListener {
            useManualMode = false
            ensureLocationPermissionAndStart()
        }
        binding.btnStateTertiary.visibility = View.VISIBLE
        binding.btnStateTertiary.text = getString(R.string.action_open_settings)
        binding.btnStateTertiary.setOnClickListener {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            }
            startActivity(intent)
        }
    }

    private fun showGpsDisabledState() {
        binding.stateOverlay.visibility = View.VISIBLE
        binding.tvStateTitle.text = getString(R.string.gps_off_title)
        binding.tvStateMessage.text = getString(R.string.gps_off_message)
        binding.btnStatePrimary.text = getString(R.string.action_enter_location)
        binding.btnStatePrimary.setOnClickListener { showLocationPickerDialog() }
        binding.btnStateSecondary.visibility = View.VISIBLE
        binding.btnStateSecondary.text = getString(R.string.action_open_settings)
        binding.btnStateSecondary.setOnClickListener {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
        binding.btnStateTertiary.visibility = View.VISIBLE
        binding.btnStateTertiary.text = getString(R.string.action_retry)
        binding.btnStateTertiary.setOnClickListener {
            useManualMode = false
            startLocationUpdates()
        }
    }

    private fun showErrorState(message: String) {
        binding.stateOverlay.visibility = View.VISIBLE
        binding.tvStateTitle.text = getString(R.string.error_title)
        binding.tvStateMessage.text = message
        binding.btnStatePrimary.text = getString(R.string.action_retry)
        binding.btnStatePrimary.setOnClickListener {
            currentLocation?.let { fetchCampsitesFor(it, currentRadiusKm) }
                ?: showLocationPickerDialog()
        }
        binding.btnStateSecondary.visibility = View.VISIBLE
        binding.btnStateSecondary.text = getString(R.string.action_enter_location)
        binding.btnStateSecondary.setOnClickListener { showLocationPickerDialog() }
        binding.btnStateTertiary.visibility = View.GONE
    }

    private fun showEmptyState() {
        binding.stateOverlay.visibility = View.VISIBLE
        binding.tvStateTitle.text = getString(R.string.empty_title)
        binding.tvStateMessage.text = getString(R.string.empty_message)
        binding.btnStatePrimary.text = "Alle Filter zurücksetzen"
        binding.btnStatePrimary.setOnClickListener {
            selectedCategories.clear()
            selectedAmenities.clear()
            buildFilterChips()
            applyFilterAndRender()
        }
        binding.btnStateSecondary.visibility = if (currentRadiusKm < 180) View.VISIBLE else View.GONE
        binding.btnStateSecondary.text = if (currentRadiusKm < 120) "Auf 120 km erweitern" else "Auf 180 km erweitern"
        binding.btnStateSecondary.setOnClickListener {
            if (currentRadiusKm < 120) binding.chipRadius120.isChecked = true
            else binding.chipRadius180.isChecked = true
        }
        binding.btnStateTertiary.visibility = View.GONE
    }

    private fun hideStateOverlay() {
        binding.stateOverlay.visibility = View.GONE
    }

    override fun onResume() {
        super.onResume()
        binding.mapView.onResume()
        if (!useManualMode && hasLocationPermission() && isAnyLocationProviderEnabled()) {
            startLocationUpdates()
        }
    }

    override fun onPause() {
        super.onPause()
        binding.mapView.onPause()
        try {
            locationManager.removeUpdates(this)
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        loadGeneration.incrementAndGet()
        executor.shutdownNow()
        MarkerIconFactory.clearCache()
    }
}
