package app.embr

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log

/** Keeps embr's Home-button service running. */
object HomeGuard {
    private const val DELAY_MS = 4000L
    private val main = Handler(Looper.getMainLooper())

    fun checkSoon(context: Context) {
        val app = context.applicationContext
        main.postDelayed({ check(app) }, DELAY_MS)
    }

    private fun check(c: Context) {
        if (HomeKeyService.instance != null) return
        if (c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) return
        val me = ComponentName(c, HomeKeyService::class.java).flattenToString()
        val cr = c.contentResolver
        val others = (Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .split(':').filter { it.isNotBlank() && !it.equals(me, ignoreCase = true) }
        runCatching {
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others.joinToString(":"))
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (others + me).joinToString(":"))
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            Log.i(HomeKeyService.TAG, "home guard: service wasn't running, restarted it")
        }.onFailure { Log.w(HomeKeyService.TAG, "home guard: couldn't restart the service", it) }
    }
}

/** Runs [HomeGuard] after an update to embr and after the stick boots. */
class HomeGuardReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = HomeGuard.checkSoon(context)
}
