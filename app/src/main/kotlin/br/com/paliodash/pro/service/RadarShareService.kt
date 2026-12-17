package br.com.paliodash.pro.service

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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class RadarShareService : Service() {
    private val app get() = application as PalioDashApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var ownsShare = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != START) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (ownsShare) return START_NOT_STICKY
        try {
            val manager = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "Radar via Wi-Fi", NotificationManager.IMPORTANCE_LOW))
            }
            val pendingFlags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val open = PendingIntent.getActivity(this, ID, Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.OPEN_RADARS, true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), pendingFlags)
            val stop = PendingIntent.getService(this, ID,
                Intent(this, RadarShareService::class.java).setAction(STOP), pendingFlags)
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_radar_notification)
                .setContentTitle("Compartilhando radar via Wi-Fi")
                .setContentText("O Galaxy usa o GPS para enviar alertas à central.")
                .setContentIntent(open)
                .addAction(0, "Encerrar", stop)
                .setOngoing(true).setSilent(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .build()
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
            ServiceCompat.startForeground(this, ID, notification, type)
            if (app.radarMirror.receiving.value) {
                stopSelf()
                return START_NOT_STICKY
            }
            ownsShare = true
            app.radar.setEnabled(true)
            app.radar.setSharingGps(true)
            app.radarMirror.startSharing()
            scope.launch {
                val started = withTimeoutOrNull(4_000) {
                    combine(app.radarMirror.share, app.radarMirror.message) { share, error -> (share != null) to error }
                        .first { (ready, error) -> ready || error != null }
                }
                if (started?.first != true) {
                    app.radar.showOverlayMessage(started?.second ?: "Não foi possível abrir a sessão de radar no Wi-Fi.")
                } else {
                    combine(app.radarMirror.share, app.radar.state) { share, state -> share == null || !state.enabled }
                        .first { it }
                    app.radarMirror.message.value?.let(app.radar::showOverlayMessage)
                }
                stopSelf()
            }
        } catch (_: RuntimeException) {
            app.radar.showOverlayMessage("O Android não conseguiu iniciar o compartilhamento de radar.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        if (ownsShare) {
            app.radar.setSharingGps(false)
            app.radarMirror.stop()
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "radar_wifi"
        private const val START = "br.com.paliodash.pro.radar.SHARE"
        private const val STOP = "br.com.paliodash.pro.radar.STOP_SHARING"
        private const val ID = 83

        fun start(context: Context): String? {
            val radar = (context.applicationContext as PalioDashApp).radar
            val location = context.getSystemService(LocationManager::class.java)
            if (!radar.hasPreciseLocation()) return "Permita a localização precisa no Galaxy."
            if (location == null || location.radarLocationProviders().isEmpty() ||
                !LocationManagerCompat.isLocationEnabled(location)) return "Ative a localização no Galaxy."
            return runCatching {
                ContextCompat.startForegroundService(context, Intent(context, RadarShareService::class.java).setAction(START))
                null
            }.getOrElse { "O Android não conseguiu iniciar o compartilhamento de radar." }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RadarShareService::class.java))
        }
    }
}
