package app.embr

import android.content.Context
import android.content.SharedPreferences

/** Your choices for the home screen, from Settings › Home screen. */
object HomePrefs {
    private lateinit var p: SharedPreferences

    fun init(c: Context) { if (!::p.isInitialized) p = c.applicationContext.getSharedPreferences("home", Context.MODE_PRIVATE) }

    var keepWatching: Boolean
        get() = p.getBoolean("keepWatching", true)
        set(v) = p.edit().putBoolean("keepWatching", v).apply()

    var embers: Boolean
        get() = p.getBoolean("embers", true)
        set(v) = p.edit().putBoolean("embers", v).apply()

    /** 0 = 24-hour, 1 = 12-hour, 2 = hidden. */
    var clock: Int
        get() = p.getInt("clock", 0)
        set(v) = p.edit().putInt("clock", v).apply()

    val hidden: Set<String> get() = p.getStringSet("hidden", emptySet())!!
    fun setHidden(pkg: String, hide: Boolean) = edit("hidden", pkg, hide)

    /** Apps you moved into the Apps row, and ones you moved out of it into Streaming. */
    val toApps: Set<String> get() = p.getStringSet("toApps", emptySet())!!
    val toStreaming: Set<String> get() = p.getStringSet("toStreaming", emptySet())!!

    fun moveTo(pkg: String, apps: Boolean) {
        edit("toApps", pkg, apps)
        edit("toStreaming", pkg, !apps)
    }

    private fun edit(key: String, pkg: String, add: Boolean) {
        val s = (p.getStringSet(key, emptySet()) ?: emptySet()).toMutableSet()
        if (add) s += pkg else s -= pkg
        p.edit().putStringSet(key, s).apply()
    }
}
