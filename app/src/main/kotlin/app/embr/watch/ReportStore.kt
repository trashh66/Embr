package app.embr.watch

import android.content.Context
import android.os.Build
import app.anyware.core.net.Http
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File

/** One test result. */
@Serializable
data class LabEntry(val time: Long, val lab: String, val summary: String, val data: Map<String, String>)

/** Collects every M0 test result on the device. */
class ReportStore(context: Context) {
    private val file = File(context.filesDir, "m0-report.jsonl")
    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<LabEntry>> = _entries.asStateFlow()

    private fun load(): List<LabEntry> = if (!file.exists()) emptyList() else
        file.readLines().mapNotNull { runCatching { Http.json.decodeFromString(LabEntry.serializer(), it) }.getOrNull() }

    @Synchronized
    fun add(lab: String, summary: String, data: Map<String, String> = emptyMap()) {
        val e = LabEntry(System.currentTimeMillis(), lab, summary, data)
        file.appendText(Http.json.encodeToString(LabEntry.serializer(), e) + "\n")
        _entries.value = _entries.value + e
    }

    @Synchronized
    fun clear() {
        file.delete()
        _entries.value = emptyList()
    }

    fun exportJson(appVersion: String): String {
        val obj: JsonObject = buildJsonObject {
            put("app", appVersion)
            put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("androidSdk", Build.VERSION.SDK_INT)
            put("build", Build.DISPLAY)
            put("exportedAt", System.currentTimeMillis())
            putJsonArray("entries") {
                _entries.value.forEach { add(Http.json.encodeToJsonElement(LabEntry.serializer(), it)) }
            }
        }
        return Http.json.encodeToString(JsonObject.serializer(), obj)
    }
}
