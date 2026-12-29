package de.gpssightseeing.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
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
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import de.gpssightseeing.app.data.GeoPointData
import de.gpssightseeing.app.data.GeoUtils
import de.gpssightseeing.app.data.OverpassRepository
import de.gpssightseeing.app.data.PoiCategory
import de.gpssightseeing.app.data.PoiItem
import de.gpssightseeing.app.data.PoiSource
import de.gpssightseeing.app.databinding.ActivityMainBinding
import de.gpssightseeing.app.databinding.BottomSheetPoiBinding
import de.gpssightseeing.app.ui.MarkerIconFactory
import de.gpssightseeing.app.ui.PoiAdapter
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var locationManager: LocationManager
    private lateinit var poiAdapter: PoiAdapter
    private val repository = OverpassRepository()
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val loadGeneration = AtomicInteger(0)

    private var currentRadiusMeters: Int = DEFAULT_RADIUS_METERS
    private var currentLocation: GeoPointData? = null
    private var lastLoadedLocation: GeoPointData? = null
    private var allPois: List<PoiItem> = emptyList()
    private val selectedCategories = mutableSetOf<PoiCategory>() // empty = "Alle"
    private var isListMode = false
    private var hasLoadedOnce = false
    private var lastWarningMessage: String? = null
    private var lastErrorMessage: String? = null

    private var radiusCircleOverlay: Polygon? = null
    private var userMarkerOverlay: Marker? = null
    private val poiMarkerOverlays = mutableListOf<Marker>()

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fineGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseGranted = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineGranted || coarseGranted) {
            hideStateOverlay()
            startLocationUpdates()
        } else {
            showPermissionDeniedState()
        }
    }

    companion object {
        private const val DEFAULT_RADIUS_METERS = 500
        private const val AUTO_RELOAD_DISTANCE_METERS = 75.0
        private const val DEMO_LAT = 49.8917
        private const val DEMO_LON = 10.8865
        private const val DEMO_LABEL = "Bamberg Altstadt (Beispiel)"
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
        buildCategoryChips()
        ensureLocationPermissionAndStart()
    }

    private fun configureOsmdroid() {
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = "GpsSightseeingApp/1.0 (Android; de.gpssightseeing.app)"
        val osmBase = File(cacheDir, "osmdroid").apply { mkdirs() }
        cfg.osmdroidBasePath = osmBase
        cfg.osmdroidTileCache = File(osmBase, "tiles").apply { mkdirs() }
    }

    private fun setupMap() {
        binding.mapView.apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(16.0)
            // Center on Bamberg initially until real GPS fix arrives
            controller.setCenter(GeoPoint(DEMO_LAT, DEMO_LON))
        }
    }

    private fun setupList() {
        poiAdapter = PoiAdapter(
            onItemClick = { showPoiBottomSheet(it) },
            onRouteClick = { openGoogleMapsDirections(it.lat, it.lon) }
        )
        binding.recyclerPois.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = poiAdapter
        }
        binding.swipeRefreshList.setColorSchemeColors(
            ContextCompat.getColor(this, R.color.brand_primary)
        )
        binding.swipeRefreshList.setOnRefreshListener {
            val loc = currentLocation
            if (loc != null) {
                fetchPoisFor(loc, currentRadiusMeters, forceRefresh = true)
            } else {
                binding.swipeRefreshList.isRefreshing = false
                ensureLocationPermissionAndStart()
            }
        }
    }

    private fun setupControls() {
        binding.btnRefresh.setOnClickListener {
            val loc = currentLocation
            if (loc != null && !loc.isDemo) {
                fetchPoisFor(loc, currentRadiusMeters, forceRefresh = true)
            } else if (loc != null && loc.isDemo) {
                if (hasLocationPermission() && isAnyLocationProviderEnabled()) {
                    startLocationUpdates()
                } else {
                    fetchPoisFor(loc, currentRadiusMeters, forceRefresh = true)
                }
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
                centerMapOn(loc, currentRadiusMeters)
            } else {
                ensureLocationPermissionAndStart()
            }
        }

        binding.chipGroupRadius.setOnCheckedStateChangeListener { _, checkedIds ->
            val newRadius = when (checkedIds.firstOrNull()) {
                R.id.chipRadius250 -> 250
                R.id.chipRadius1000 -> 1000
                else -> 500
            }
            if (newRadius != currentRadiusMeters) {
                currentRadiusMeters = newRadius
                currentLocation?.let { loc ->
                    drawRadiusCircle(loc, currentRadiusMeters)
                    centerMapOn(loc, currentRadiusMeters)
                    fetchPoisFor(loc, currentRadiusMeters, forceRefresh = true)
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

    private fun buildCategoryChips() {
        val group = binding.chipGroupCategories
        group.removeAllViews()

        val allCount = allPois.size
        val allChip = Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
            text = if (hasLoadedOnce) "Alle ($allCount)" else "Alle"
            isCheckable = true
            isCheckedIconVisible = false
            isChecked = selectedCategories.isEmpty()
            applyChipColors(this, ContextCompat.getColor(this@MainActivity, R.color.brand_primary))
            setOnClickListener {
                selectedCategories.clear()
                buildCategoryChips()
                applyFilterAndRender()
            }
        }
        group.addView(allChip)

        for (cat in PoiCategory.entries) {
            val count = allPois.count { it.category == cat }
            val chip = Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                text = if (hasLoadedOnce) "${cat.displayName} ($count)" else cat.displayName
                isCheckable = true
                isCheckedIconVisible = false
                isChecked = cat in selectedCategories
                applyChipColors(this, cat.colorInt)
                setOnClickListener {
                    if (cat in selectedCategories) {
                        selectedCategories.remove(cat)
                    } else {
                        selectedCategories.add(cat)
                    }
                    buildCategoryChips()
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

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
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

        // Immediately check cached last known location for fast startup
        val bestCached = getBestLastKnownLocation()
        if (bestCached != null) {
            handleNewLocation(bestCached)
        }

        try {
            locationManager.removeUpdates(this)
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    4000L,
                    15f,
                    this
                )
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    5000L,
                    25f,
                    this
                )
            }
        } catch (e: SecurityException) {
            showPermissionDeniedState()
        } catch (_: Exception) {
            if (currentLocation == null) {
                showGpsDisabledState()
            }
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
        handleNewLocation(location)
    }

    override fun onProviderEnabled(provider: String) {
        if (currentLocation == null || currentLocation?.isDemo == true) {
            startLocationUpdates()
        }
    }

    override fun onProviderDisabled(provider: String) {
        if (!isAnyLocationProviderEnabled() && currentLocation == null) {
            showGpsDisabledState()
        }
    }

    private fun handleNewLocation(location: Location) {
        val newPoint = GeoPointData(
            lat = location.latitude,
            lon = location.longitude,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
            isDemo = false
        )

        val previous = currentLocation
        currentLocation = newPoint
        updateUserMarkerAndCircle(newPoint, currentRadiusMeters)

        if (previous == null || previous.isDemo) {
            centerMapOn(newPoint, currentRadiusMeters)
        }

        val lastLoaded = lastLoadedLocation
        val movedMeters = if (lastLoaded != null && !lastLoaded.isDemo) {
            GeoUtils.haversineMeters(lastLoaded.lat, lastLoaded.lon, newPoint.lat, newPoint.lon)
        } else {
            Double.MAX_VALUE
        }

        if (movedMeters >= AUTO_RELOAD_DISTANCE_METERS) {
            fetchPoisFor(newPoint, currentRadiusMeters, forceRefresh = false)
        } else {
            updateStatusText()
        }
    }

    private fun activateDemoLocation() {
        val demoPoint = GeoPointData(
            lat = DEMO_LAT,
            lon = DEMO_LON,
            isDemo = true,
            label = DEMO_LABEL
        )
        currentLocation = demoPoint
        hideStateOverlay()
        updateUserMarkerAndCircle(demoPoint, currentRadiusMeters)
        centerMapOn(demoPoint, currentRadiusMeters)
        fetchPoisFor(demoPoint, currentRadiusMeters, forceRefresh = true)
    }

    private fun fetchPoisFor(location: GeoPointData, radiusMeters: Int, forceRefresh: Boolean) {
        val gen = loadGeneration.incrementAndGet()
        lastLoadedLocation = location
        lastErrorMessage = null
        lastWarningMessage = null

        binding.progressLoading.visibility = View.VISIBLE
        binding.tvBannerWarning.visibility = View.GONE
        binding.tvStatus.text = getString(R.string.status_loading_pois, formatRadius(radiusMeters))
        if (forceRefresh) {
            hideStateOverlay()
        }

        executor.execute {
            try {
                val result = repository.loadNearbyPois(location.lat, location.lon, radiusMeters)
                mainHandler.post {
                    if (gen != loadGeneration.get() || isFinishing || isDestroyed) return@post
                    binding.progressLoading.visibility = View.GONE
                    binding.swipeRefreshList.isRefreshing = false
                    allPois = result.items
                    hasLoadedOnce = true
                    lastWarningMessage = result.warningMessage
                    if (!result.warningMessage.isNullOrBlank()) {
                        binding.tvBannerWarning.text = result.warningMessage
                        binding.tvBannerWarning.visibility = View.VISIBLE
                    }
                    buildCategoryChips()
                    applyFilterAndRender()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (gen != loadGeneration.get() || isFinishing || isDestroyed) return@post
                    binding.progressLoading.visibility = View.GONE
                    binding.swipeRefreshList.isRefreshing = false
                    lastErrorMessage = e.message ?: "Verbindungsfehler beim Laden der Daten."
                    if (allPois.isEmpty()) {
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

    private fun getFilteredPois(): List<PoiItem> {
        return if (selectedCategories.isEmpty()) {
            allPois
        } else {
            allPois.filter { it.category in selectedCategories }
        }
    }

    private fun applyFilterAndRender() {
        val filtered = getFilteredPois()
        poiAdapter.submitList(filtered)
        renderPoiMarkers(filtered)
        updateStatusText()
        updateOverlayVisibilityForFilteredList()
    }

    private fun updateOverlayVisibilityForFilteredList() {
        if (!hasLoadedOnce) return
        val filtered = getFilteredPois()
        if (filtered.isEmpty() && lastErrorMessage == null) {
            showEmptyState()
        } else {
            hideStateOverlay()
        }
    }

    private fun updateStatusText() {
        val loc = currentLocation
        val radiusLabel = formatRadius(currentRadiusMeters)
        val count = getFilteredPois().size
        val base = when {
            loc == null -> getString(R.string.status_waiting_gps)
            !hasLoadedOnce -> getString(R.string.status_loading_pois, radiusLabel)
            loc.isDemo -> "${getString(R.string.status_demo_prefix)} · $count Orte ($radiusLabel)"
            else -> {
                val accText = loc.accuracyMeters?.let { " · ±${it.toInt()} m" }.orEmpty()
                "$count Orte im Umkreis von $radiusLabel$accText"
            }
        }
        binding.tvStatus.text = base
    }

    private fun formatRadius(radiusMeters: Int): String {
        return if (radiusMeters >= 1000) "1 km" else "$radiusMeters m"
    }

    private fun updateUserMarkerAndCircle(point: GeoPointData, radiusMeters: Int) {
        val geo = GeoPoint(point.lat, point.lon)

        drawRadiusCircle(point, radiusMeters)

        userMarkerOverlay?.let { binding.mapView.overlays.remove(it) }
        val marker = Marker(binding.mapView).apply {
            position = geo
            title = if (point.isDemo) DEMO_LABEL else "Dein Standort"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            icon = MarkerIconFactory.createUserLocationMarker(this@MainActivity)
        }
        userMarkerOverlay = marker
        binding.mapView.overlays.add(marker)
        binding.mapView.invalidate()
    }

    private fun drawRadiusCircle(point: GeoPointData, radiusMeters: Int) {
        radiusCircleOverlay?.let { binding.mapView.overlays.remove(it) }
        val geo = GeoPoint(point.lat, point.lon)
        val circlePoints = Polygon.pointsAsCircle(geo, radiusMeters.toDouble())
        val circle = Polygon(binding.mapView).apply {
            points = circlePoints
            fillPaint.color = ContextCompat.getColor(this@MainActivity, R.color.radius_fill)
            outlinePaint.color = ContextCompat.getColor(this@MainActivity, R.color.radius_stroke)
            outlinePaint.strokeWidth = resources.displayMetrics.density * 2f
            isEnabled = false
        }
        radiusCircleOverlay = circle
        binding.mapView.overlays.add(0, circle)
        binding.mapView.invalidate()
    }

    private fun renderPoiMarkers(items: List<PoiItem>) {
        for (m in poiMarkerOverlays) {
            binding.mapView.overlays.remove(m)
        }
        poiMarkerOverlays.clear()

        for (item in items) {
            val marker = Marker(binding.mapView).apply {
                position = GeoPoint(item.lat, item.lon)
                title = item.name
                snippet = "${item.category.singularName} · ${GeoUtils.formatWalkingSummary(item)}"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                icon = MarkerIconFactory.createCategoryMarker(this@MainActivity, item.category)
                setOnMarkerClickListener { _, _ ->
                    showPoiBottomSheet(item)
                    true
                }
            }
            poiMarkerOverlays.add(marker)
            binding.mapView.overlays.add(marker)
        }

        // Keep user marker on top
        userMarkerOverlay?.let { user ->
            binding.mapView.overlays.remove(user)
            binding.mapView.overlays.add(user)
        }
        binding.mapView.invalidate()
    }

    private fun centerMapOn(point: GeoPointData, radiusMeters: Int) {
        val zoom = when {
            radiusMeters <= 250 -> 17.2
            radiusMeters <= 500 -> 16.0
            else -> 15.0
        }
        binding.mapView.controller.animateTo(GeoPoint(point.lat, point.lon), zoom, 450L)
    }

    private fun showPoiBottomSheet(item: PoiItem) {
        val dialog = BottomSheetDialog(this)
        val sheetBinding = BottomSheetPoiBinding.inflate(layoutInflater)
        dialog.setContentView(sheetBinding.root)

        sheetBinding.tvSheetCategory.text = item.category.singularName
        sheetBinding.tvSheetCategory.backgroundTintList = ColorStateList.valueOf(item.category.colorInt)
        sheetBinding.tvSheetSource.text = when (item.source) {
            PoiSource.OPENSTREETMAP -> "OpenStreetMap"
            PoiSource.WIKIPEDIA -> "Wikipedia"
        }

        sheetBinding.tvSheetTitle.text = item.name
        sheetBinding.tvSheetDistance.text = GeoUtils.formatWalkingSummary(item)

        val heritageText = buildList {
            if (!item.heritageInfo.isNullOrBlank()) add(item.heritageInfo)
            if (!item.startDate.isNullOrBlank()) add("Erbaut: ${item.startDate}")
        }.joinToString(" · ")
        setOptionalText(sheetBinding.tvSheetHeritage, heritageText)
        setOptionalText(sheetBinding.tvSheetDescription, item.description)
        setOptionalText(sheetBinding.tvSheetAddress, item.address?.let { "Adresse: $it" })
        setOptionalText(sheetBinding.tvSheetHours, item.openingHours?.let { "Öffnungszeiten: $it" })
        setOptionalText(sheetBinding.tvSheetCuisine, item.cuisine?.let { "Küche: $it" })
        setOptionalText(sheetBinding.tvSheetPhone, item.phone?.let { "Tel.: $it" })

        sheetBinding.btnSheetRoute.setOnClickListener {
            openGoogleMapsDirections(item.lat, item.lon)
        }
        sheetBinding.btnSheetShowMap.setOnClickListener {
            openPlaceInGoogleMaps(item.lat, item.lon, item.name)
        }

        if (!item.wikipediaUrl.isNullOrBlank()) {
            sheetBinding.btnSheetWiki.visibility = View.VISIBLE
            sheetBinding.btnSheetWiki.setOnClickListener {
                openUrl(item.wikipediaUrl)
            }
        }
        if (!item.website.isNullOrBlank()) {
            sheetBinding.btnSheetWebsite.visibility = View.VISIBLE
            sheetBinding.btnSheetWebsite.setOnClickListener {
                val safeUrl = if (item.website.startsWith("http://") || item.website.startsWith("https://")) {
                    item.website
                } else {
                    "https://${item.website}"
                }
                openUrl(safeUrl)
            }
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
            openUrl(GeoUtils.googleMapsPlaceUrl(lat, lon, label))
        }
    }

    private fun openCurrentAreaInGoogleMaps() {
        val loc = currentLocation
        val lat = loc?.lat ?: DEMO_LAT
        val lon = loc?.lon ?: DEMO_LON
        val url = GeoUtils.googleMapsNearbyUrl(lat, lon)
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
        binding.btnStatePrimary.text = getString(R.string.action_retry)
        binding.btnStatePrimary.setOnClickListener { ensureLocationPermissionAndStart() }
        binding.btnStateSecondary.visibility = View.VISIBLE
        binding.btnStateSecondary.text = getString(R.string.action_open_settings)
        binding.btnStateSecondary.setOnClickListener {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            }
            startActivity(intent)
        }
        binding.btnStateDemo.visibility = View.VISIBLE
        binding.btnStateDemo.setOnClickListener { activateDemoLocation() }
    }

    private fun showGpsDisabledState() {
        binding.stateOverlay.visibility = View.VISIBLE
        binding.tvStateTitle.text = getString(R.string.gps_off_title)
        binding.tvStateMessage.text = getString(R.string.gps_off_message)
        binding.btnStatePrimary.text = getString(R.string.action_open_settings)
        binding.btnStatePrimary.setOnClickListener {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
        binding.btnStateSecondary.visibility = View.VISIBLE
        binding.btnStateSecondary.text = getString(R.string.action_retry)
        binding.btnStateSecondary.setOnClickListener { startLocationUpdates() }
        binding.btnStateDemo.visibility = View.VISIBLE
        binding.btnStateDemo.setOnClickListener { activateDemoLocation() }
    }

    private fun showErrorState(message: String) {
        binding.stateOverlay.visibility = View.VISIBLE
        binding.tvStateTitle.text = getString(R.string.error_title)
        binding.tvStateMessage.text = message
        binding.btnStatePrimary.text = getString(R.string.action_retry)
        binding.btnStatePrimary.setOnClickListener {
            currentLocation?.let { fetchPoisFor(it, currentRadiusMeters, forceRefresh = true) }
                ?: ensureLocationPermissionAndStart()
        }
        binding.btnStateSecondary.visibility = View.GONE
        binding.btnStateDemo.visibility = View.GONE
    }

    private fun showEmptyState() {
        binding.stateOverlay.visibility = View.VISIBLE
        binding.tvStateTitle.text = getString(R.string.empty_title)
        binding.tvStateMessage.text = getString(R.string.empty_message)
        binding.btnStatePrimary.text = "Alle Kategorien anzeigen"
        binding.btnStatePrimary.setOnClickListener {
            selectedCategories.clear()
            buildCategoryChips()
            applyFilterAndRender()
        }
        binding.btnStateSecondary.visibility = View.VISIBLE
        binding.btnStateSecondary.text = "Auf 1 km erweitern"
        binding.btnStateSecondary.setOnClickListener {
            binding.chipRadius1000.isChecked = true
        }
        binding.btnStateDemo.visibility = View.GONE
    }

    private fun hideStateOverlay() {
        binding.stateOverlay.visibility = View.GONE
    }

    override fun onResume() {
        super.onResume()
        binding.mapView.onResume()
        if (hasLocationPermission() && isAnyLocationProviderEnabled() && currentLocation?.isDemo != true) {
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
