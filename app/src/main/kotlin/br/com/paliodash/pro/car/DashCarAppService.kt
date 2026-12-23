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
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import br.com.paliodash.pro.PalioDashApp
import br.com.paliodash.pro.domain.Stage
import br.com.paliodash.pro.service.ObdForegroundService
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class DashCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = DashCarSession()

    companion object {
        private val activeSessions = AtomicInteger(0)
        private val mutableProjecting = MutableStateFlow(false)
        val projecting: StateFlow<Boolean> = mutableProjecting.asStateFlow()

        internal fun onSessionStarted() {
            mutableProjecting.value = activeSessions.incrementAndGet() > 0
        }

        internal fun onSessionStopped() {
            mutableProjecting.value = activeSessions.updateAndGet { (it - 1).coerceAtLeast(0) } > 0
        }
    }
}

private class DashCarSession : Session() {
    init {
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> DashCarAppService.onSessionStarted()
                Lifecycle.Event.ON_STOP -> DashCarAppService.onSessionStopped()
                else -> Unit
            }
        })
    }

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
        val savedTarget = app.monitor.settings.value.target
        val secondAction = if (
            telemetry.stage !in listOf(Stage.LIVE, Stage.CONNECTING, Stage.NEGOTIATING) &&
            savedTarget != null
        ) {
            Action.Builder()
                .setTitle("Conectar")
                .setOnClickListener {
                    if (app.monitor.settings.value.simulation) app.monitor.setSimulation(false)
                    if (app.monitor.bluetooth.canConnect()) {
                        runCatching { ObdForegroundService.start(carContext, savedTarget) }
                    }
                    invalidate()
                }
                .build()
        } else {
            Action.Builder()
                .setTitle("Atualizar")
                .setOnClickListener { invalidate() }
                .build()
        }
        val actions = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle("Radares")
                    .setOnClickListener { screenManager.push(RadarCarScreen(carContext)) }
                    .build(),
            )
            .addAction(secondAction)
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
