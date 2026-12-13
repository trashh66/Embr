package app.embr.watch

import android.Manifest
import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import app.embr.Ui
import app.embr.dp
import java.io.File
import java.text.DateFormat
import java.util.Date

/** embr's file browser: internal storage and USB drives. */
class FilesPage(context: Context) : Page(context, "files") {
    private val title = context.text("Files", 30f, bold = true).apply { setPadding(context.dp(12), 0, 0, context.dp(4)) }
    private val where = context.text("", 15f, Ui.TEXT_DIM).apply { setPadding(context.dp(12), 0, 0, context.dp(14)) }
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(list) }
    private var first: View? = null
    /** Null = the list of drives. */
    private var dir: File? = null
    /** Which entry had focus in each folder, so going back up lands where you were. */
    private val focusIn = HashMap<String, String>()
    /** The file picked: its Open / Delete choice is showing. */
    private var picked: File? = null
    private var confirmDelete = false

    init {
        val c = context
        setBackgroundColor(0x99000000.toInt())
        val panel = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(c.dp(28), c.dp(32), c.dp(28), c.dp(28))
            background = GradientDrawable().apply { cornerRadius = c.dp(28).toFloat(); setColor(0xF0181210.toInt()) }
            addView(title)
            addView(where)
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val m = c.dp(28)
        addView(panel, LayoutParams(c.dp(640), -1, Gravity.CENTER_HORIZONTAL).apply { setMargins(m, m, m, m) })
        show(null)
    }

    override fun focusFirst() { first?.requestFocus() }

    override fun refresh() {}

    /** Called by HomeActivity once Android answers the storage permission prompt. */
    fun permissionAnswered() = show(dir)

    override fun onBack(): Boolean {
        picked?.let { f ->
            if (confirmDelete) choose(f) else { picked = null; focusIn[(dir ?: ROOT).path] = f.path; show(dir) }
            return true
        }
        val d = dir ?: return false
        val up = d.parentFile?.takeIf { p -> drives().none { it.path == d.path } }
        focusIn[(up ?: ROOT).path] = d.path
        show(up)
        return true
    }

    private fun hasAccess() =
        context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun drives(): List<File> {
        val internal = File("/storage/emulated/0")
        val usb = File("/storage").listFiles().orEmpty()
            .filter { it.name != "emulated" && it.name != "self" && it.isDirectory && it.canRead() }
        return listOf(internal) + usb.sortedBy { it.name }
    }

    private fun show(d: File?) {
        dir = d
        list.removeAllViews()
        first = null
        val c = context
        where.text = d?.path?.replace("/storage/emulated/0", "Internal storage") ?: "Internal storage and USB drives"

        if (!hasAccess()) {
            first = list.panelRow("Allow access to files", "embr needs this once to show what's on the stick") {
                (c as? Activity)?.requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_FILES)
            }
            post { first?.requestFocus() }
            return
        }

        val rows: List<Pair<File, LinearLayout>> = if (d == null) {
            drives().mapIndexed { i, f ->
                val name = if (i == 0) "Internal storage" else "USB drive  ·  ${f.name}"
                val free = runCatching { "${human(f.freeSpace)} free of ${human(f.totalSpace)}" }.getOrNull()
                f to list.panelRow(name, free) { show(f) }
            } + listOf(File("/storage/emulated/0/Download").let { f -> f to list.panelRow("Downloads", count(f)) { show(f) } })
        } else {
            val kids = d.listFiles().orEmpty().filter { !it.name.startsWith(".") }
                .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            if (kids.isEmpty()) list.panelRow("Empty folder", null, onClick = null)
            kids.map { f ->
                if (f.isDirectory) f to list.panelRow("▸  ${f.name}", count(f)) { show(f) }
                else f to list.panelRow(f.name, "${human(f.length())}  ·  ${DATE.format(Date(f.lastModified()))}") { choose(f) }
            }
        }
        val want = focusIn[(d ?: ROOT).path]
        first = rows.firstOrNull { it.first.path == want }?.second ?: rows.firstOrNull()?.second ?: list.getChildAt(0)
        scroll.scrollTo(0, 0)
        post { first?.requestFocus() }
    }

    /** Open or delete, for one file. */
    private fun choose(f: File, confirm: Boolean = false) {
        picked = f
        confirmDelete = confirm
        list.removeAllViews()
        where.text = f.path.replace("/storage/emulated/0", "Internal storage")
        val back = { picked = null; focusIn[(dir ?: ROOT).path] = f.path; show(dir) }
        first = if (!confirm) {
            list.panelRow("Open", if (f.extension.equals("apk", true)) "Install this app" else null) { back(); open(f) }.also {
                list.panelRow("Delete", "Remove it from the stick") { choose(f, confirm = true) }
                list.panelRow("Cancel", null) { back() }
            }
        } else {
            list.panelRow("Keep it", null) { choose(f) }.also {
                list.panelRow("Delete ${f.name}", "This can't be undone") { delete(f) }
            }
        }
        scroll.scrollTo(0, 0)
        post { first?.requestFocus() }
    }

    private fun delete(f: File) {
        val gone = f.delete()
        picked = null
        if (gone) {
            android.media.MediaScannerConnection.scanFile(context, arrayOf(f.path), null, null)
            val kids = dir?.listFiles().orEmpty().filter { !it.name.startsWith(".") }
                .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            kids.firstOrNull { !it.isDirectory && it.name.lowercase() > f.name.lowercase() }?.let { focusIn[(dir ?: ROOT).path] = it.path }
            Toast.makeText(context, "Deleted ${f.name}", Toast.LENGTH_SHORT).show()
        } else {
            focusIn[(dir ?: ROOT).path] = f.path
            Toast.makeText(context, "Couldn't delete ${f.name}", Toast.LENGTH_SHORT).show()
        }
        show(dir)
    }

    private fun open(f: File) {
        val ext = f.extension.lowercase()
        val mime = if (ext == "apk") "application/vnd.android.package-archive"
            else MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        val uri = FilesProvider.uri(f)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (ext == "apk") intent.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        runCatching { context.startActivity(intent) }.onFailure {
            Toast.makeText(context, "Nothing on this TV can open .$ext files", Toast.LENGTH_SHORT).show()
        }
    }

    private fun count(f: File): String {
        val n = f.list()?.count { !it.startsWith(".") } ?: return "Folder"
        return if (n == 1) "1 item" else "$n items"
    }

    companion object {
        const val REQ_FILES = 8
        private val ROOT = File("/")
        private val DATE = DateFormat.getDateInstance(DateFormat.MEDIUM)

        fun human(bytes: Long): String {
            if (bytes < 1024) return "$bytes B"
            val units = listOf("KB", "MB", "GB", "TB")
            var v = bytes / 1024.0
            var i = 0
            while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
            return if (v >= 100) "%.0f %s".format(v, units[i]) else "%.1f %s".format(v, units[i])
        }
    }
}

/** Hands single files to other apps (players, the package installer) as content:// links, read-only. */
class FilesProvider : ContentProvider() {
    override fun onCreate() = true

    private fun file(uri: Uri): File {
        val f = File(uri.path ?: "").canonicalFile
        require(f.path.startsWith("/storage/")) { "Only shared storage is served" }
        return f
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun getType(uri: Uri): String? = file(uri).extension.lowercase().let {
        if (it == "apk") "application/vnd.android.package-archive" else MimeTypeMap.getSingleton().getMimeTypeFromExtension(it)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        val f = file(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(cols, 1).apply {
            addRow(cols.map { if (it == OpenableColumns.SIZE) f.length() else if (it == OpenableColumns.DISPLAY_NAME) f.name else null })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        private const val AUTHORITY = "app.embr.files"
        fun uri(f: File): Uri = Uri.Builder().scheme("content").authority(AUTHORITY).path(f.absolutePath).build()
    }
}
