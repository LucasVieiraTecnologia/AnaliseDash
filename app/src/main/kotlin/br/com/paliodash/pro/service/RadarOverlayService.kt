package br.com.paliodash.pro.service

import android.app.AppOpsManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import br.com.paliodash.pro.PalioDashApp
import br.com.paliodash.pro.R
import br.com.paliodash.pro.presentation.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class RadarOverlayService : Service() {
    private val radar get() = (application as PalioDashApp).radar
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var window: RadarOverlayWindow? = null
    private var watchingOverlay = false
    private val appOps by lazy { getSystemService(AppOpsManager::class.java) }
    private val overlayListener = AppOpsManager.OnOpChangedListener { _, _ ->
        scope.launch {
            if (!Settings.canDrawOverlays(this@RadarOverlayService)) {
                finish("A central retirou a permissão para sobrepor outros apps.")
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (window != null) return START_NOT_STICKY
        try {
            val galaxy = radar.state.value.galaxyGps
            showNotification(galaxy)
            if (!radar.state.value.enabled) {
                stopSelf()
                return START_NOT_STICKY
            }
            val error = setupError(this)
            if (error != null) {
                finish(error)
                return START_NOT_STICKY
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                stopSelf()
                return START_NOT_STICKY
            }
            val overlay = RadarOverlayWindow(this)
            window = overlay
            overlay.render(radar.state.value)
            appOps.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, overlayListener)
            watchingOverlay = true
            radar.showOverlayMessage(null)
            radar.setOverlayActive(true)
            scope.launch {
                radar.state.collect { state ->
                    if (state.galaxyGps != galaxy) {
                        finish("A fonte do GPS mudou. Ative o painel para usar a nova fonte.")
                        return@collect
                    }
                    if (!state.enabled || (!galaxy && !radar.hasPreciseLocation())) {
                        if (state.enabled) finish("Permita a localização precisa para voltar a usar o painel.")
                        else stopSelf()
                        return@collect
                    }
                    try {
                        overlay.render(state)
                    } catch (_: WindowManager.BadTokenException) {
                        finish("A central não permitiu exibir o painel sobre os outros apps.")
                    } catch (_: SecurityException) {
                        finish("Permita a sobreposição para voltar a exibir o painel.")
                    }
                }
            }
        } catch (_: RuntimeException) {
            finish("O Android não conseguiu iniciar o painel flutuante.")
        }
        return START_NOT_STICKY
    }

    private fun showNotification(galaxy: Boolean) {
        val notifications = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, "Painel de radares", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val pendingFlags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val configure = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.OPEN_RADARS, true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(this, NOTIFICATION_ID, configure, pendingFlags)
        val stop = PendingIntent.getService(
            this, NOTIFICATION_ID, Intent(this, RadarOverlayService::class.java).setAction(ACTION_STOP), pendingFlags,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_radar_notification)
            .setContentTitle("Painel de radares ativo")
            .setContentText(if (galaxy) "Recebendo alertas de radar do Galaxy." else "O Dado Inteligente Dash está usando o GPS.")
            .setContentIntent(open)
            .addAction(0, "Desligar painel", stop)
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        val type = when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> 0
            galaxy -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun finish(message: String) {
        radar.showOverlayMessage(message)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        if (watchingOverlay) appOps.stopWatchingMode(overlayListener)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) window?.close()
        window = null
        radar.setOverlayActive(false)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "radar_overlay"
        private const val NOTIFICATION_ID = 82
        private const val ACTION_START = "br.com.paliodash.pro.radar.START_OVERLAY"
        private const val ACTION_STOP = "br.com.paliodash.pro.radar.STOP_OVERLAY"

        private fun setupError(context: Context): String? {
            val manager = context.getSystemService(LocationManager::class.java)
            val radar = (context.applicationContext as PalioDashApp).radar
            return when {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.O -> "O painel flutuante requer Android 8 ou mais recente."
                !Settings.canDrawOverlays(context) -> "Permita a sobreposição para abrir o painel."
                radar.state.value.galaxyGps -> null
                !radar.hasPreciseLocation() -> "Permita a localização precisa para abrir o painel."
                manager == null || manager.radarLocationProviders().isEmpty() -> "GPS indisponível nesta central."
                !LocationManagerCompat.isLocationEnabled(manager) -> "Ligue a localização da central e tente novamente."
                else -> null
            }
        }

        fun start(context: Context): String? {
            val error = setupError(context)
            if (error != null) return error
            return runCatching {
                ContextCompat.startForegroundService(
                    context, Intent(context, RadarOverlayService::class.java).setAction(ACTION_START),
                )
                null
            }.getOrElse { "O Android não conseguiu iniciar o painel flutuante." }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RadarOverlayService::class.java))
        }
    }
}
