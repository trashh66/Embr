package app.embr

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/** Replaces Amazon's launcher with Embr. */
class HomeKeyService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private var overlayView: HomeView? = null
    private var overlayShown = false
    private var takeoverAt = 0L
    private val failSafe = Runnable { hideOverlay("timeout") }
    private val onApps = { overlayView?.bind(); Unit }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = Apps.refresh(c)
    }

    override fun onServiceConnected() {
        instance = this
        serviceInfo = serviceInfo.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_VIEW_FOCUSED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            notificationTimeout = 0
        }
        Apps.init(this)
        Apps.addListener(onApps)
        registerReceiver(packageReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        })
        overlayView = HomeView(this)
        main.postDelayed({
            if (rootInActiveWindow?.packageName == AMAZON_LAUNCHER) {
                frontPkg = AMAZON_LAUNCHER; frontCls = AMAZON_HOME
                Log.i(TAG, "started on Amazon's home")
                takeOver()
            }
        }, 2000)
        Log.i(TAG, "service connected")
    }

    override fun onDestroy() {
        hideOverlay("service destroyed")
        Apps.removeListener(onApps)
        runCatching { unregisterReceiver(packageReceiver) }
        instance = null
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        app.embr.watch.Idle.touch()
        if (!overlayShown) return false
        if (event.keyCode !in ROUTED) return false
        if (event.action == KeyEvent.ACTION_DOWN) Log.i(TAG, "overlay key ${KeyEvent.keyCodeToString(event.keyCode)}")
        overlayView?.routeKey(event)
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED) {
            if (pkg == AMAZON_LAUNCHER && frontPkg == AMAZON_LAUNCHER && frontCls == AMAZON_HOME) takeOver()
            return
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val cls = event.className?.toString()
        if (pkg == AMAZON_LAUNCHER || (pkg == packageName && cls?.startsWith(pkg) == true) || isActivity(pkg, event.className)) { frontPkg = pkg; frontCls = cls }
        when {
            pkg == AMAZON_LAUNCHER -> takeOver()
            pkg == packageName -> Unit
            isActivity(pkg, event.className) -> {
                Cleaner.noteForeground(this, pkg)
                if (overlayShown) hideOverlay("$pkg opened")
            }
        }
    }

    override fun onInterrupt() = Unit

    /** The last full-screen window: Amazon's home, its other screens, embr or an app. */
    private var frontPkg: String? = null
    private var frontCls: String? = null

    private fun takeOver() {
        val now = SystemClock.uptimeMillis()
        if (overlayShown || now - takeoverAt < 1500) return
        takeoverAt = now
        HomeState.focusedKey = null
        HomeState.homePressedAt = now
        HomeState.rowPos.clear()
        HomeState.pages.clear()
        Embers.pause()
        showOverlay(now)
        startActivity(
            Intent(this, HomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        )
    }

    private fun showOverlay(t0: Long) {
        val view = overlayView ?: HomeView(this).also { overlayView = it }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.OPAQUE
        )
        HomeState.held = true
        HomeState.pendingLaunch = null
        view.showPending(null)
        getSystemService(WindowManager::class.java).addView(view, lp)
        overlayShown = true
        view.restoreFocus()
        main.postDelayed(failSafe, FAILSAFE_MS)
        Choreographer.getInstance().postFrameCallback {
            Choreographer.getInstance().postFrameCallback {
                Log.i(TAG, "overlay drawn ${SystemClock.uptimeMillis() - t0}ms after Amazon's launcher")
            }
        }
    }

    /** Removes the overlay; HomeActivity calls this once it's drawn. */
    fun hideOverlay(reason: String) {
        main.removeCallbacks(failSafe)
        if (!overlayShown) return
        overlayShown = false
        HomeState.held = false
        overlayView?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        Log.i(TAG, "overlay hidden: $reason, ${SystemClock.uptimeMillis() - takeoverAt}ms after takeover")
        HomeState.pendingLaunch?.let { (intent, key) ->
            HomeState.pendingLaunch = null
            overlayView?.showPending(null)
            Log.i(TAG, "opening picked $key")
            Apps.start(this, intent, key)
        }
    }

    private fun isActivity(pkg: String, cls: CharSequence?): Boolean {
        if (cls == null) return false
        return runCatching { packageManager.getActivityInfo(ComponentName(pkg, cls.toString()), 0) }.isSuccess
    }

    companion object {
        private const val AMAZON_HOME = "com.amazon.tv.launcher.ui.HomeActivity_vNext"
        const val TAG = "EmbrHome"
        private const val AMAZON_LAUNCHER = "com.amazon.tv.launcher"
        private const val FAILSAFE_MS = 9000L
        private val ROUTED = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU,
        )

        var instance: HomeKeyService? = null
            private set
    }
}
