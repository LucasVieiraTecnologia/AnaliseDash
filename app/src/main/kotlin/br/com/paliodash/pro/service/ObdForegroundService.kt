package br.com.paliodash.pro.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.sqlite.SQLiteException
import android.os.Build
import android.os.SystemClock
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import br.com.paliodash.pro.PalioDashApp
import br.com.paliodash.pro.data.obd.ObdConnectionStopped
import br.com.paliodash.pro.data.obd.ProObdHooks
import br.com.paliodash.pro.domain.ObdEvidence
import br.com.paliodash.pro.R
import br.com.paliodash.pro.data.bluetooth.hasPermission
import br.com.paliodash.pro.domain.AdapterTarget
import br.com.paliodash.pro.domain.MonitorState
import br.com.paliodash.pro.domain.Stage
import br.com.paliodash.pro.presentation.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class ObdForegroundService : Service() {
    private val monitor get() = (application as PalioDashApp).monitor
    private val notifications get() = getSystemService(NotificationManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var connectionJob: Job? = null
    private var notificationJob: Job? = null
    private var session: Long? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val target = intent?.takeIf { it.action == ACTION_START }?.adapterTarget()
        val canConnect = monitor.bluetooth.canConnect()
        if (intent?.action == ACTION_START && canConnect) {
            try {
                createNotificationChannel()
                val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(getString(R.string.service_connecting)), type)
            } catch (error: RuntimeException) {
                val owner = monitor.telemetry.begin(MonitorState(stage = Stage.CONNECTING, detail = target?.label))
                session = owner
                finishWithError(owner, error.message ?: "O Android recusou iniciar o serviço de conexão.")
                return START_NOT_STICKY
            }
        }
        if (target == null || monitor.settings.value.simulation) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val owner = monitor.telemetry.begin(MonitorState(stage = Stage.CONNECTING, detail = target.label))
        session = owner
        if (!canConnect) {
            finishWithError(owner, "Permita o acesso a dispositivos próximos para iniciar o serviço.")
            return START_NOT_STICKY
        }

        val previous = connectionJob
        connectionJob = scope.launch {
            previous?.cancelAndJoin()
            monitor.vehicle.begin()
            monitor.evidence.value = ObdEvidence()
            monitor.inspectionRequest.value = null
            monitor.requestedPid.value = null
            try {
                monitor.liveObd.run(
                    target,
                    state = {
                        if (it.stage == Stage.CONNECTING || it.stage == Stage.RETRY) {
                            monitor.evidence.value = ObdEvidence()
                            if (it.stage == Stage.CONNECTING) monitor.vehicle.begin()
                        }
                        monitor.telemetry.publish(owner, it)
                    },
                    telemetry = {
                        monitor.telemetry.updateDriving(owner, it, SystemClock.elapsedRealtime())
                        monitor.telemetry.publishTelemetry(owner, it)
                    },
                    codes = { monitor.telemetry.publishCodes(owner, it) },
                    requestedPid = { monitor.requestedPid.value },
                    diagnostics = { monitor.telemetry.publishDiagnostics(owner, it) },
                    hooks = ProObdHooks(
                        identity = monitor.vehicle::identify,
                        request = { monitor.inspectionRequest.value },
                        evidence = { monitor.evidence.value = it },
                    ),
                    protocolMode = { monitor.settings.value.protocolMode },
                    preferLegacyFirst = { monitor.computer.selectedId.value in setOf(1, 2) },
                    onTrace = { monitor.telemetry.appendTrace(owner, it) },
                )
            } catch (stopped: ObdConnectionStopped) {
                finishWithError(owner, stopped.message ?: "O scanner encerrou a sessão de leitura.")
            } catch (denied: SecurityException) {
                finishWithError(owner, denied.message ?: "O Android retirou a permissão de Bluetooth.")
            } catch (_: SQLiteException) {
                finishWithError(owner, "Não foi possível carregar o perfil do veículo.")
            }
        }
        if (notificationJob == null) {
            notificationJob = scope.launch {
                monitor.telemetry.state.combine(monitor.computer.state) { state, computer ->
                    state.stage to if (state.stage == Stage.LIVE) computer.health.level.label else null
                }.distinctUntilChanged().collect { (stage, healthLabel) ->
                    val message = when (stage) {
                        Stage.CONNECTING -> R.string.service_connecting
                        Stage.NEGOTIATING -> R.string.service_negotiating
                        Stage.LIVE -> R.string.service_live
                        Stage.RETRY -> R.string.service_retrying
                        else -> return@collect
                    }
                    if (Build.VERSION.SDK_INT < 33 || hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
                        notifications.notify(NOTIFICATION_ID, notification(healthLabel ?: getString(message)))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun finishWithError(owner: Long, message: String) {
        monitor.telemetry.publish(owner, MonitorState(stage = Stage.ERROR, detail = message))
        if (session == owner) {
            session = null
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        session?.let(monitor.telemetry::end)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannel(NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_channel),
                NotificationManager.IMPORTANCE_LOW,
            ))
        }
    }

    private fun notification(message: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(this, 2, Intent(this, javaClass).setAction(ACTION_STOP), flags)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.service_stop), stop)
            .build()
    }

    private fun Intent.adapterTarget(): AdapterTarget? {
        val ble = getStringExtra(EXTRA_BLE)?.takeIf(BluetoothAdapter::checkBluetoothAddress)
        val classic = getStringExtra(EXTRA_CLASSIC)?.takeIf(BluetoothAdapter::checkBluetoothAddress)
        if (ble == null && classic == null) return null
        return AdapterTarget(getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { "Adaptador OBD" }, ble, classic)
    }

    companion object {
        private const val ACTION_START = "br.com.paliodash.pro.action.CONNECT"
        private const val ACTION_STOP = "br.com.paliodash.pro.action.DISCONNECT"
        private const val EXTRA_LABEL = "adapter_label"
        private const val EXTRA_BLE = "ble_address"
        private const val EXTRA_CLASSIC = "classic_address"
        private const val CHANNEL_ID = "obd_connection"
        private const val NOTIFICATION_ID = 42

        fun start(context: Context, target: AdapterTarget) {
            val intent = Intent(context, ObdForegroundService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_LABEL, target.label)
                .putExtra(EXTRA_BLE, target.bleAddress)
                .putExtra(EXTRA_CLASSIC, target.classicAddress)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ObdForegroundService::class.java))
        }
    }
}
