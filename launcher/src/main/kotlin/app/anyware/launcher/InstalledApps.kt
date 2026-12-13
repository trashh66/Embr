package app.anyware.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import app.anyware.core.services.ServiceRegistry
import app.anyware.core.services.StreamingService

data class InstalledApp(val packageName: String, val label: String, val leanback: Boolean)

class InstalledApps(context: Context) {

    private val pm: PackageManager = context.applicationContext.packageManager

    /** Every app with a TV (leanback) or regular launcher entry. */
    fun all(): List<InstalledApp> {
        fun query(category: String) = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        val tv = query(Intent.CATEGORY_LEANBACK_LAUNCHER).toMap()
        val phone = query(Intent.CATEGORY_LAUNCHER).toMap()
        return (tv.keys + phone.keys).distinct()
            .map { InstalledApp(it, tv[it] ?: phone[it] ?: it, it in tv) }
            .sortedBy { it.label.lowercase() }
    }

    fun isInstalled(pkg: String): Boolean =
        runCatching { pm.getPackageInfo(pkg, 0); true }.getOrDefault(false)

    /** The installed package for [service], or null if none of its known packages is installed. */
    fun packageFor(service: StreamingService): String? = service.packages.firstOrNull(::isInstalled)

    /** Service id → installed package. */
    fun installedServices(): Map<String, String> =
        ServiceRegistry.all.mapNotNull { s -> packageFor(s)?.let { s.id to it } }.toMap()
}
