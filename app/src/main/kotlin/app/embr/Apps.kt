package app.embr

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.util.concurrent.Executors

data class AppEntry(val pkg: String, val activity: String, val label: String)

/** Installed TV apps and their tile images, kept in memory for the life of the process and on disk. */
object Apps {
    private const val TAG = "EmbrApps"
    private const val TILE_W = 320
    private const val TILE_H = 180

    @Volatile var entries: List<AppEntry> = emptyList()
        private set
    private val tiles = HashMap<String, Bitmap>()
    private val listeners = LinkedHashSet<() -> Unit>()
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var loaded = false

    fun tile(pkg: String): Bitmap? = synchronized(tiles) { tiles[pkg] }

    /** Tiles for embr's own built-in tools (Files), drawn in the embr style. */
    fun builtinTile(c: Context, key: String, name: String): Bitmap =
        synchronized(tiles) { tiles.getOrPut(key) { embrTile(c, name) } }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    /** Loads the disk cache synchronously (first call only), then refreshes in the background. */
    fun init(c: Context) {
        val ctx = c.applicationContext
        if (!loaded) {
            loaded = true
            val t = System.nanoTime()
            loadCache(ctx)
            Log.i(TAG, "cache: ${entries.size} apps in ${(System.nanoTime() - t) / 1_000_000}ms")
        }
        refresh(ctx)
    }

    fun refresh(c: Context) {
        val ctx = c.applicationContext
        io.execute {
            try {
                refreshNow(ctx)
            } catch (e: Exception) {
                Log.e(TAG, "refresh failed", e)
            }
        }
    }

    private var lastLaunchAt = 0L
    private var lastLaunchPkg = ""

    fun intentFor(app: AppEntry): Intent = Intent(Intent.ACTION_MAIN)
        .setComponent(ComponentName(app.pkg, app.activity))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)

    /** An installed app's TV launch intent, or null. */
    fun intentFor(c: Context, pkg: String): Intent? =
        (c.packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: c.packageManager.getLaunchIntentForPackage(pkg))
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Starts [intent]; [key] names what's opening. */
    fun start(c: Context, intent: Intent, key: String) {
        val now = android.os.SystemClock.uptimeMillis()
        val gap = now - lastLaunchAt
        if (gap < 700 || (key == lastLaunchPkg && gap < 3000)) return
        lastLaunchAt = now
        lastLaunchPkg = key
        try {
            c.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.e(TAG, "start $key failed", e)
        }
    }

    private fun listFile(c: Context) = File(c.filesDir, "apps.tsv")
    private fun tileFile(c: Context, pkg: String) =
        File(File(c.cacheDir, "tiles").apply { mkdirs() }, pkg + (RESKIN[pkg]?.let { "-embr$TILE_STYLE" } ?: "") + ".png")

    /** Apps whose tile embr draws itself (name in embr's font and flame gradient), by package. */
    private val RESKIN = mapOf("com.amazon.venezia" to "appstore")
    /** Bump to redraw reskinned tiles. */
    private const val TILE_STYLE = 1

    private fun loadCache(c: Context) {
        val f = listFile(c)
        if (!f.exists()) return
        val list = f.readLines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size == 3) AppEntry(p[0], p[1], p[2]) else null
        }
        val bitmaps = HashMap<String, Bitmap>()
        for (app in list) {
            BitmapFactory.decodeFile(tileFile(c, app.pkg).path)?.let { bitmaps[app.pkg] = it }
        }
        synchronized(tiles) { tiles.putAll(bitmaps) }
        entries = list
    }

    private fun refreshNow(c: Context) {
        val t = System.nanoTime()
        val pm = c.packageManager
        val found = LinkedHashMap<String, ResolveInfo>()
        for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            for (ri in pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(cat), 0)) {
                val pkg = ri.activityInfo.packageName
                if (pkg != c.packageName && pkg !in found) found[pkg] = ri
            }
        }
        val list = found.values.map {
            AppEntry(it.activityInfo.packageName, it.activityInfo.name, it.loadLabel(pm).toString().trim())
        }
        if (list == entries && list.all { tile(it.pkg) != null }) return

        val newTiles = HashMap<String, Bitmap>()
        for ((pkg, ri) in found) {
            val bmp = tile(pkg) ?: renderTile(c, ri).also { bmp ->
                tileFile(c, pkg).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            newTiles[pkg] = bmp
        }
        listFile(c).writeText(list.joinToString("\n") { "${it.pkg}\t${it.activity}\t${it.label.replace('\t', ' ')}" })
        Log.i(TAG, "refresh: ${list.size} apps in ${(System.nanoTime() - t) / 1_000_000}ms")
        main.post {
            synchronized(tiles) { tiles.clear(); tiles.putAll(newTiles) }
            entries = list
            listeners.toList().forEach { it() }
        }
    }

    /** The app's TV banner, or its icon and name on a dark card. */
    private fun renderTile(c: Context, ri: ResolveInfo): Bitmap {
        RESKIN[ri.activityInfo.packageName]?.let { return embrTile(c, it) }
        val pm = c.packageManager
        val bmp = Bitmap.createBitmap(TILE_W, TILE_H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val banner: Drawable? = ri.activityInfo.loadBanner(pm) ?: ri.activityInfo.applicationInfo.loadBanner(pm)
        if (banner != null) {
            banner.setBounds(0, 0, TILE_W, TILE_H)
            banner.draw(canvas)
            return bmp
        }
        canvas.drawColor(Ui.TILE_BG)
        val icon = ri.loadIcon(pm)
        val s = 88
        val left = (TILE_W - s) / 2
        icon.setBounds(left, 30, left + s, 30 + s)
        icon.draw(canvas)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Ui.TEXT
            textSize = 26f
            textAlign = Paint.Align.CENTER
            typeface = Ui.medium(c)
        }
        val label = ri.loadLabel(pm).toString()
        canvas.drawText(label, TILE_W / 2f, 155f, paint)
        return bmp
    }

    /** A simple embr-style tile: dark ember card, the name in embr's bold font with the flame gradient. */
    private fun embrTile(c: Context, name: String): Bitmap {
        val bmp = Bitmap.createBitmap(TILE_W, TILE_H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bg = Paint().apply {
            shader = android.graphics.LinearGradient(0f, 0f, 0f, TILE_H.toFloat(), Ui.BG_TOP, Ui.BG_BOTTOM, android.graphics.Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, TILE_W.toFloat(), TILE_H.toFloat(), bg)
        val glow = Paint().apply {
            shader = android.graphics.RadialGradient(0f, TILE_H.toFloat(), TILE_W * 0.8f, 0x40FF8A1F, 0, android.graphics.Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, TILE_W.toFloat(), TILE_H.toFloat(), glow)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Ui.bold(c)
            textSize = 58f
            letterSpacing = -0.03f
        }
        val w = text.measureText(name)
        val x = (TILE_W - w) / 2f
        text.shader = android.graphics.LinearGradient(x, 0f, x + w, 0f, Ui.FLAME, null, android.graphics.Shader.TileMode.CLAMP)
        val y = TILE_H / 2f - (text.ascent() + text.descent()) / 2f
        canvas.drawText(name, x, y, text)
        return bmp
    }
}
