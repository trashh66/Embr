package app.embr

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors

/** Frees RAM and CPU by closing background apps when you land on Home. */
object Cleaner {
    private const val TAG = "EmbrCleaner"
    private const val PREFS = "embr"
    private const val KEY_ON = "free_memory"
    private const val MIN_GAP_MS = 60_000L

    private val KEEP = setOf(
        "com.spotify.tv.android",
        "com.firevisuals.app",
        "ch.protonvpn.android",
        "app.anyware",
    )
    private val NOT_AN_APP = setOf("com.amazon.tv.launcher", "com.android.systemui", "android")

    private val io = Executors.newSingleThreadExecutor()
    @Volatile var lastApp: String? = null
        private set
    private var lastRun = 0L

    fun isOn(c: Context) = c.getSharedPreferences(PREFS, 0).getBoolean(KEY_ON, true)
    fun setOn(c: Context, on: Boolean) = c.getSharedPreferences(PREFS, 0).edit().putBoolean(KEY_ON, on).apply()

    /** Called with each app that comes to the front. */
    fun noteForeground(c: Context, pkg: String) {
        if (pkg != c.packageName && pkg !in NOT_AN_APP) {
            lastApp = pkg
            Recents.used(c, pkg)
        }
    }

    /** Closes background apps, at most once a minute. */
    fun run(c: Context) {
        val ctx = c.applicationContext
        if (!isOn(ctx)) return
        val now = SystemClock.uptimeMillis()
        if (now - lastRun < MIN_GAP_MS) return
        lastRun = now
        val keepLast = lastApp
        io.execute {
            val am = ctx.getSystemService(ActivityManager::class.java)
            val before = availMb(am)
            val t = System.nanoTime()
            var n = 0
            for (app in ctx.packageManager.getInstalledApplications(0)) {
                val pkg = app.packageName
                if (app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) continue
                if (pkg == ctx.packageName || pkg == keepLast || pkg in KEEP) continue
                am.killBackgroundProcesses(pkg)
                n++
            }
            Thread.sleep(500)
            Log.i(TAG, "closed background apps ($n checked, kept $keepLast) in ${(System.nanoTime() - t) / 1_000_000}ms: " +
                "free RAM ${before}MB -> ${availMb(am)}MB")
        }
    }

    private fun availMb(am: ActivityManager) =
        ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem / (1024 * 1024)
}
