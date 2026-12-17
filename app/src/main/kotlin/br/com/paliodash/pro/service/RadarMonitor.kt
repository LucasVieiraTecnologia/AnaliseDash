package br.com.paliodash.pro.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.location.LocationManagerCompat
import br.com.paliodash.pro.data.radar.RadarCatalog
import br.com.paliodash.pro.data.mirror.HealthMirror
import br.com.paliodash.pro.data.mirror.RadarMirrorReading
import br.com.paliodash.pro.data.mirror.RadarFixIssue
import br.com.paliodash.pro.domain.RADAR_FIX_MAX_AGE_MS
import br.com.paliodash.pro.domain.RadarFixQuality
import br.com.paliodash.pro.domain.assessRadarFix
import br.com.paliodash.pro.domain.RadarPoint
import br.com.paliodash.pro.domain.RadarApproach
import br.com.paliodash.pro.domain.RadarFix
import br.com.paliodash.pro.domain.RadarTracker
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal enum class RadarStatus(val label: String) {
    SEARCHING("Aguardando sinal do GPS"),
    GALAXY_LINK("Sem dados do Galaxy · confira o Wi-Fi e a chave"),
    GALAXY_WAIT("Galaxy conectado · buscando localização"),
    GPS_IMPRECISE("Localização imprecisa · aguardando sinal melhor"),
    ACTIVE("Monitorando radares à frente"),
    GPS_OFF("Ligue a localização do aparelho"),
    GPS_UNAVAILABLE("GPS indisponível neste aparelho"),
    NO_PERMISSION("Permita a localização precisa"),
    CATALOG_ERROR("Base de radares indisponível"),
}

internal enum class RadarCorner(val label: String) {
    TOP_LEFT("Superior esquerdo"),
    TOP_RIGHT("Superior direito"),
    BOTTOM_LEFT("Inferior esquerdo"),
    BOTTOM_RIGHT("Inferior direito"),
}

internal data class RadarUiState(
    val enabled: Boolean,
    val voice: Boolean,
    val count: Int? = null,
    val published: String? = null,
    val status: RadarStatus = RadarStatus.SEARCHING,
    val approach: RadarApproach? = null,
    val gpsSpeedKmh: Int? = null,
    val voiceAvailable: Boolean? = null,
    val overlayActive: Boolean = false,
    val overlayCorner: RadarCorner = RadarCorner.TOP_RIGHT,
    val overlayMessage: String? = null,
    val appVisible: Boolean = false,
    val galaxyGps: Boolean = false,
    val sharingGps: Boolean = false,
)

internal class RadarMonitor(private val app: Application, private val mirror: HealthMirror) {
    private val prefs = app.getSharedPreferences("radar_bh", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(
        RadarUiState(
            enabled = prefs.getBoolean("enabled", false),
            voice = prefs.getBoolean("voice", true),
            overlayCorner = RadarCorner.entries.firstOrNull { it.name == prefs.getString("overlay_corner", null) }
                ?: RadarCorner.TOP_RIGHT,
        ),
    )
    val state = mutableState.asStateFlow()
    private val precisePermission = MutableStateFlow(hasPreciseLocation())
    private var tracker: RadarTracker? = null
    private var catalogFailed = false
    private var voice: TextToSpeech? = null
    @Volatile private var lastFixMillis = 0L
    private var activeProvider: String? = null
    private val points = MutableStateFlow<Map<String, RadarPoint>>(emptyMap())
    private var visibleActivities = 0

    init {
        scope.launch {
            val catalog = withContext(Dispatchers.IO) { runCatching { RadarCatalog.load(app) }.getOrNull() }
            if (catalog == null) {
                catalogFailed = true
                clearSignal(RadarStatus.CATALOG_ERROR)
            } else {
                tracker = RadarTracker(catalog.points)
                points.value = catalog.points.associateBy(RadarPoint::id)
                mutableState.update { it.copy(count = catalog.points.size, published = catalog.published) }
            }
        }
        scope.launch {
            state.map { it.enabled && !it.galaxyGps && (it.appVisible || it.overlayActive || it.sharingGps) }
                .combine(precisePermission) { active, precise -> active to precise }
                .distinctUntilChanged()
                .collectLatest { (active, precise) ->
                    if (active) {
                        if (precise) monitor() else clearSignal(RadarStatus.NO_PERMISSION)
                    }
                }
        }
        scope.launch {
            combine(mirror.receiving, mirror.remoteRadar, points) { receiving, reading, catalog ->
                Triple(receiving, reading, catalog)
            }.collect { (receiving, reading, catalog) ->
                val current = state.value
                if (receiving) {
                    val approach = reading?.pointId?.let(catalog::get)?.let { point ->
                        reading.distanceMeters?.let { RadarApproach(point, it, reading.speedKmh) }
                    }
                    mutableState.update { previous ->
                        previous.copy(
                            galaxyGps = true,
                            status = when {
                                catalogFailed -> RadarStatus.CATALOG_ERROR
                                reading == null -> RadarStatus.GALAXY_LINK
                                reading.gpsReady -> RadarStatus.ACTIVE
                                else -> reading.fixIssue?.toRadarStatus() ?: RadarStatus.GALAXY_WAIT
                            },
                            approach = approach.takeIf { previous.enabled },
                            gpsSpeedKmh = reading?.speedKmh.takeIf { previous.enabled },
                        )
                    }
                } else if (current.galaxyGps) {
                    mutableState.update { it.copy(galaxyGps = false, status = RadarStatus.SEARCHING, approach = null, gpsSpeedKmh = null) }
                }
            }
        }
    }

    fun setSharingGps(sharing: Boolean) {
        mutableState.update { it.copy(sharingGps = sharing) }
    }

    fun wifiSnapshot(): RadarMirrorReading {
        val current = state.value
        val fix = lastFixMillis
        if (!current.sharingGps || current.galaxyGps || !current.enabled) return RadarMirrorReading(false)
        if (current.status != RadarStatus.ACTIVE || fix == 0L ||
            SystemClock.elapsedRealtime() - fix !in 0..RADAR_FIX_MAX_AGE_MS) {
            val issue = when (current.status) {
                RadarStatus.GPS_OFF -> RadarFixIssue.LOCATION_OFF
                RadarStatus.NO_PERMISSION -> RadarFixIssue.PERMISSION
                RadarStatus.GPS_IMPRECISE -> RadarFixIssue.IMPRECISE
                RadarStatus.GPS_UNAVAILABLE -> RadarFixIssue.UNAVAILABLE
                RadarStatus.CATALOG_ERROR -> RadarFixIssue.CATALOG
                else -> RadarFixIssue.SEARCHING
            }
            return RadarMirrorReading(false, fixIssue = issue)
        }
        return RadarMirrorReading(true, current.gpsSpeedKmh, current.approach?.point?.id, current.approach?.distanceMeters)
    }

    suspend fun whileAppVisible() {
        visibleActivities += 1
        precisePermission.value = hasPreciseLocation()
        mutableState.update { it.copy(appVisible = true) }
        try {
            awaitCancellation()
        } finally {
            visibleActivities -= 1
            mutableState.update { it.copy(appVisible = visibleActivities > 0) }
        }
    }

    fun setOverlayActive(active: Boolean) {
        mutableState.update { it.copy(overlayActive = active) }
    }

    fun setOverlayCorner(corner: RadarCorner) {
        prefs.edit { putString("overlay_corner", corner.name) }
        mutableState.update { it.copy(overlayCorner = corner) }
    }

    fun showOverlayMessage(message: String?) {
        mutableState.update { it.copy(overlayMessage = message) }
    }

    fun hasPreciseLocation(): Boolean =
        ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun setEnabled(enabled: Boolean) {
        precisePermission.value = hasPreciseLocation()
        prefs.edit { putBoolean("enabled", enabled) }
        mutableState.update { it.copy(enabled = enabled) }
        if (!enabled) {
            if (state.value.galaxyGps) mirror.stop()
            clearSignal()
            voice?.stop()
        }
    }

    fun setVoice(enabled: Boolean) {
        prefs.edit { putBoolean("voice", enabled) }
        mutableState.update { it.copy(voice = enabled) }
        if (!enabled) voice?.stop()
    }

    private fun initializeVoice() {
        if (voice != null) return
        voice = TextToSpeech(app) { result ->
            // Some engines report initialization failure before the constructor returns.
            scope.launch(Dispatchers.Main) {
                if (result != TextToSpeech.SUCCESS) {
                    mutableState.update { it.copy(voiceAvailable = false) }
                    return@launch
                }
                val engine = voice ?: return@launch
                val locale = Locale.forLanguageTag("pt-BR")
                val available = engine.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE
                val offlineVoice = if (available) engine.voices?.firstOrNull {
                    it.locale.language == locale.language && it.locale.country == locale.country &&
                        !it.isNetworkConnectionRequired
                } else null
                val ready = offlineVoice != null && engine.setVoice(offlineVoice) == TextToSpeech.SUCCESS
                engine.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                )
                mutableState.update { it.copy(voiceAvailable = ready) }
            }
        }
    }

    private suspend fun monitor() {
        if (!hasPreciseLocation()) {
            clearSignal(RadarStatus.NO_PERMISSION)
            return
        }
        val manager = app.getSystemService(LocationManager::class.java)
        val providers = manager?.radarLocationProviders().orEmpty()
        if (manager == null || providers.isEmpty()) {
            clearSignal(RadarStatus.GPS_UNAVAILABLE)
            return
        }
        if (mutableState.value.voice) initializeVoice()
        clearSignal()
        try {
            coroutineScope {
                launch {
                    while (true) {
                        delay(1_000)
                        if (lastFixMillis != 0L && SystemClock.elapsedRealtime() - lastFixMillis > RADAR_FIX_MAX_AGE_MS) {
                            clearSignal()
                        }
                    }
                }
                locationUpdates(manager, providers).collect { event ->
                    if (event == null) {
                        when {
                            !LocationManagerCompat.isLocationEnabled(manager) ||
                                providers.none(manager::isProviderEnabled) -> clearSignal(RadarStatus.GPS_OFF)
                            activeProvider?.let { !manager.isProviderEnabled(it) } == true ||
                                state.value.status == RadarStatus.GPS_OFF -> clearSignal()
                        }
                    } else if (manager.isProviderEnabled(event.first)) {
                        accept(event.first, event.second)
                    }
                }
            }
        } catch (_: SecurityException) {
            clearSignal(RadarStatus.NO_PERMISSION)
        } catch (_: IllegalArgumentException) {
            clearSignal(RadarStatus.GPS_UNAVAILABLE)
        } finally {
            if (!state.value.galaxyGps && state.value.status == RadarStatus.ACTIVE) clearSignal()
            voice?.stop()
        }
    }

    @SuppressLint("MissingPermission")
    private fun locationUpdates(manager: LocationManager, providers: List<String>) = callbackFlow<Pair<String, Location>?> {
        val listeners = mutableListOf<LocationListener>()
        try {
            trySend(null)
            for (provider in providers) {
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) { trySend(provider to location) }
                    override fun onProviderEnabled(provider: String) { trySend(null) }
                    override fun onProviderDisabled(provider: String) { trySend(null) }
                    @Deprecated("Required by older Android versions")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                }
                try {
                    val intervalMs = if (provider == LocationManager.GPS_PROVIDER) 750L else 2_000L
                    manager.requestLocationUpdates(provider, intervalMs, 0f, listener, Looper.getMainLooper())
                    listeners += listener
                    if (manager.isProviderEnabled(provider)) {
                        manager.getLastKnownLocation(provider)?.let { trySend(provider to it) }
                    }
                } catch (_: IllegalArgumentException) {
                    // A vendor provider can disappear while the location mode changes.
                }
            }
            require(listeners.isNotEmpty())
            awaitClose()
        } finally {
            listeners.forEach(manager::removeUpdates)
        }
    }

    private fun accept(provider: String, location: Location) {
        val current = mutableState.value
        if (!current.enabled || current.galaxyGps) return
        val timestamp = location.elapsedRealtimeNanos / 1_000_000
        val quality = assessRadarFix(
            SystemClock.elapsedRealtime(), timestamp, location.accuracy.takeIf { location.hasAccuracy() },
            provider, activeProvider, lastFixMillis, isSatelliteProvider = provider == LocationManager.GPS_PROVIDER,
        )
        when (quality) {
            RadarFixQuality.IGNORE -> return
            RadarFixQuality.IMPRECISE -> {
                clearSignal(RadarStatus.GPS_IMPRECISE)
                return
            }
            RadarFixQuality.USABLE -> Unit
        }
        if (activeProvider != provider) {
            tracker?.clearTrack()
            activeProvider = provider
        }
        val speed = location.speed.toDouble().takeIf { location.hasSpeed() && it.isFinite() && it >= 0 }
        val heading = location.bearing.toDouble().takeIf {
            location.hasBearing() && it.isFinite() && speed != null && speed >= 2.5 &&
                (Build.VERSION.SDK_INT < 26 || !location.hasBearingAccuracy() || location.bearingAccuracyDegrees <= 35f)
        }
        lastFixMillis = timestamp
        // A fused fix without measured speed can come from Wi-Fi while stationary.
        // It can show readiness, but it must not generate a radar approach on its own.
        val approach = if (provider == LocationManager.GPS_PROVIDER || speed != null) {
            tracker?.update(RadarFix(location.latitude, location.longitude, location.accuracy.toDouble(), speed, heading, timestamp))
        } else {
            tracker?.clearTrack()
            null
        }
        mutableState.update {
            it.copy(
                status = if (catalogFailed) RadarStatus.CATALOG_ERROR else RadarStatus.ACTIVE,
                approach = approach,
                gpsSpeedKmh = speed?.times(3.6)?.roundToInt(),
            )
        }
        if (current.voice) {
            initializeVoice()
            if (approach != null && current.voiceAvailable == true &&
                tracker?.shouldAnnounce(approach, timestamp) == true) {
                val limit = approach.point.limitKmh?.let { ". Limite de $it quilômetros por hora" }.orEmpty()
                voice?.speak(approach.point.type.voiceLabel + limit, TextToSpeech.QUEUE_FLUSH, null,
                    "radar-${approach.point.id}")
            }
        }
    }

    private fun clearSignal(status: RadarStatus = RadarStatus.SEARCHING) {
        tracker?.clearTrack()
        lastFixMillis = 0L
        activeProvider = null
        mutableState.update {
            it.copy(status = if (catalogFailed) RadarStatus.CATALOG_ERROR else status, approach = null, gpsSpeedKmh = null)
        }
    }

}

internal fun LocationManager.radarLocationProviders(): List<String> = buildList {
    val available = allProviders
    if (LocationManager.GPS_PROVIDER in available) add(LocationManager.GPS_PROVIDER)
    if (Build.VERSION.SDK_INT >= 31 && LocationManager.FUSED_PROVIDER in available) add(LocationManager.FUSED_PROVIDER)
}

private fun RadarFixIssue.toRadarStatus(): RadarStatus = when (this) {
    RadarFixIssue.SEARCHING -> RadarStatus.GALAXY_WAIT
    RadarFixIssue.IMPRECISE -> RadarStatus.GPS_IMPRECISE
    RadarFixIssue.LOCATION_OFF -> RadarStatus.GPS_OFF
    RadarFixIssue.PERMISSION -> RadarStatus.NO_PERMISSION
    RadarFixIssue.UNAVAILABLE -> RadarStatus.GPS_UNAVAILABLE
    RadarFixIssue.CATALOG -> RadarStatus.CATALOG_ERROR
}
