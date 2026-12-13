package app.embr

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import app.embr.watch.Watch
import android.view.Choreographer

/** Embr's home screen. */
class HomeActivity : Activity() {

    private lateinit var home: HomeView
    private val onApps = { home.bind() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Apps.init(this)
        home = HomeView(this)
        setContentView(home)
        Apps.addListener(onApps)
        Watch.permissionHost = { startActivityForResult(it, REQ_VPN) }
    }

    @Deprecated("Fine on API 28")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == app.embr.watch.FilesPage.REQ_FILES) home.filesPermissionAnswered()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_VPN) Watch.onPermissionResult(resultCode == RESULT_OK)
    }

    override fun onDestroy() {
        Apps.removeListener(onApps)
        Watch.permissionHost = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        HomeGuard.checkSoon(this)
        home.refreshHomeBanner()
        home.restoreFocus()
        Choreographer.getInstance().postFrameCallback {
            Choreographer.getInstance().postFrameCallback {
                HomeKeyService.instance?.hideOverlay("HomeActivity shown")
                home.postDelayed({ home.startEmbers() }, 250)
                home.postDelayed({ if (hasWindowFocus()) Cleaner.run(this) }, 3000)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        Embers.pause()
    }

    @Deprecated("Home has nowhere to go back to")
    override fun onBackPressed() = Unit

    companion object {
        private const val REQ_VPN = 7
    }
}
