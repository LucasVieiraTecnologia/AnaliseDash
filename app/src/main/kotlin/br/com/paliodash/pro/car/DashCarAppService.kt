package br.com.paliodash.pro.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import br.com.paliodash.pro.BuildConfig
import br.com.paliodash.pro.PalioDashApp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class DashCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        if (BuildConfig.DEBUG) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }

    override fun onCreateSession(): Session = DashCarSession()
}

private class DashCarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen = DashCarScreen(carContext)
}

private class DashCarScreen(carContext: CarContext) : Screen(carContext) {
    private val app = carContext.applicationContext as PalioDashApp
    private var lastRows: List<CarRowData> = emptyList()

    init {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var lastRefreshAt = 0L
                combine(
                    app.monitor.telemetry.state,
                    app.monitor.computer.state,
                    app.monitor.mirror.remote,
                    app.radar.state,
                ) { telemetry, computer, remote, radar ->
                    CarTelemetryFormatter.dashboardRows(
                        stage = telemetry.stage,
                        health = remote ?: computer.health,
                        gpsSpeedKmh = radar.gpsSpeedKmh,
                        approach = radar.approach,
                        mirrored = remote != null,
                    )
                }.collect { rows ->
                    if (rows != lastRows) {
                        val now = System.currentTimeMillis()
                        val waitMs = REFRESH_MIN_INTERVAL_MS - (now - lastRefreshAt)
                        if (waitMs > 0) delay(waitMs)
                        lastRows = rows
                        lastRefreshAt = System.currentTimeMillis()
                        invalidate()
                    }
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val telemetry = app.monitor.telemetry.state.value
        val remote = app.monitor.mirror.remote.value
        val health = remote ?: app.monitor.computer.state.value.health
        val radar = app.radar.state.value
        val rows = CarTelemetryFormatter.dashboardRows(
            stage = telemetry.stage,
            health = health,
            gpsSpeedKmh = radar.gpsSpeedKmh,
            approach = radar.approach,
            mirrored = remote != null,
        )
        val pane = Pane.Builder().apply {
            rows.take(4).forEach { addRow(it.toCarRow()) }
        }.build()
        val actions = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle("Radares")
                    .setOnClickListener { screenManager.push(RadarCarScreen(carContext)) }
                    .build(),
            )
            .addAction(
                Action.Builder()
                    .setTitle("Atualizar")
                    .setOnClickListener { invalidate() }
                    .build(),
            )
            .build()
        return PaneTemplate.Builder(pane)
            .setTitle("Dado Inteligente Dash")
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(actions)
            .build()
    }

    private companion object {
        const val REFRESH_MIN_INTERVAL_MS = 1_500L
    }
}

private class RadarCarScreen(carContext: CarContext) : Screen(carContext) {
    private val app = carContext.applicationContext as PalioDashApp
    private var lastRows: List<CarRowData> = emptyList()

    init {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.radar.whileAppVisible()
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var lastRefreshAt = 0L
                app.radar.state.collect { radar ->
                    val rows = CarTelemetryFormatter.radarRows(
                        statusLabel = radar.status.label,
                        gpsSpeedKmh = radar.gpsSpeedKmh,
                        approach = radar.approach,
                        pointCount = radar.count,
                    )
                    if (rows != lastRows) {
                        val now = System.currentTimeMillis()
                        val waitMs = REFRESH_MIN_INTERVAL_MS - (now - lastRefreshAt)
                        if (waitMs > 0) delay(waitMs)
                        lastRows = rows
                        lastRefreshAt = System.currentTimeMillis()
                        invalidate()
                    }
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val radar = app.radar.state.value
        val rows = CarTelemetryFormatter.radarRows(
            statusLabel = radar.status.label,
            gpsSpeedKmh = radar.gpsSpeedKmh,
            approach = radar.approach,
            pointCount = radar.count,
        )
        val pane = Pane.Builder().apply {
            rows.take(4).forEach { addRow(it.toCarRow()) }
        }.build()
        val actions = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle("Atualizar")
                    .setOnClickListener { invalidate() }
                    .build(),
            )
            .build()
        return PaneTemplate.Builder(pane)
            .setTitle("Radares de BH")
            .setHeaderAction(Action.BACK)
            .setActionStrip(actions)
            .build()
    }

    private companion object {
        const val REFRESH_MIN_INTERVAL_MS = 1_500L
    }
}

private fun CarRowData.toCarRow(): Row = Row.Builder()
    .setTitle(title)
    .apply { detail?.takeIf { it.isNotBlank() }?.let(::addText) }
    .build()
