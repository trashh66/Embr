package app.embr.watch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps embr's process alive. */
class TunnelKeepAliveService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var timer: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val c = Watch.also { it.init(this) }
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val country = intent?.getStringExtra(EXTRA_COUNTRY)?.also { prefs.edit().putString("country", it).apply() }
            ?: prefs.getString("country", null) ?: "?"

        Idle.touch()
        val minutes = c.settings.vpnTimerMinutes

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "VPN tunnel", NotificationManager.IMPORTANCE_LOW))
        val until = if (minutes > 0) " · turns off after ${idleLabel(minutes)} idle" else ""
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("embr VPN on")
            .setContentText("Connected via $country$until")
            .setOngoing(true)
            .build()
        startForeground(1, n)
        c.peers.start()

        timer?.cancel()
        if (minutes > 0) timer = scope.launch {
            val audio = getSystemService(android.media.AudioManager::class.java)
            while (true) {
                if (audio.isMusicActive) Idle.touch()
                val limit = c.settings.vpnTimerMinutes * 60_000L
                if (limit > 0 && System.currentTimeMillis() - Idle.last >= limit) break
                delay(30_000L)
            }
            runCatching { c.vpn.disconnect() }
            stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun idleLabel(m: Int) = if (m % 60 == 0) "${m / 60} h" else "$m min"
        private const val CHANNEL = "tunnel"
        private const val EXTRA_COUNTRY = "country"
        private const val PREFS = "tunnel"

        fun start(context: Context, country: String) {
            context.startForegroundService(Intent(context, TunnelKeepAliveService::class.java).putExtra(EXTRA_COUNTRY, country))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TunnelKeepAliveService::class.java))
        }
    }
}

/** When the TV was last in use: a remote press (seen by HomeKeyService) or sound playing. */
object Idle {
    @Volatile var last = System.currentTimeMillis()
        private set
    fun touch() { last = System.currentTimeMillis() }
}
