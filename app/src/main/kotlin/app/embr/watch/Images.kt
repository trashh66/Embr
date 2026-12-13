package app.embr.watch

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import app.anyware.core.net.Http
import okhttp3.Request
import java.util.concurrent.Executors

/** Loads TMDB posters and backdrops into ImageViews: small sizes, a memory cache, two threads. */
object Images {
    private val cache = object : LruCache<String, Bitmap>(20 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    /** Calls [done] on the main thread with the image (right away when cached). */
    fun get(url: String?, done: (Bitmap) -> Unit) {
        if (url == null) return
        cache.get(url)?.let { done(it); return }
        pool.execute {
            val bmp = fetch(url) ?: return@execute
            cache.put(url, bmp)
            main.post { done(bmp) }
        }
    }

    private fun fetch(url: String): Bitmap? = runCatching {
        Http.client.newCall(Request.Builder().url(url).header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) null
            else BitmapFactory.decodeStream(r.body.byteStream(), null, BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            })
        }
    }.getOrNull()

    fun load(url: String?, into: ImageView, fadeIn: Boolean = true) {
        into.tag = url
        if (url == null) { into.setImageDrawable(null); return }
        cache.get(url)?.let { into.setImageBitmap(it); into.alpha = 1f; return }
        into.setImageDrawable(null)
        pool.execute {
            val bmp = runCatching {
                Http.client.newCall(Request.Builder().url(url).header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
                    if (!r.isSuccessful) null
                    else BitmapFactory.decodeStream(r.body.byteStream(), null, BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.RGB_565
                    })
                }
            }.getOrNull() ?: return@execute
            cache.put(url, bmp)
            main.post {
                if (into.tag != url) return@post
                into.setImageBitmap(bmp)
                if (fadeIn) { into.alpha = 0f; into.animate().alpha(1f).setDuration(180).start() }
            }
        }
    }
}
