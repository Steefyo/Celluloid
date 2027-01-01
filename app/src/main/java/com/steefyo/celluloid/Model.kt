package com.steefyo.celluloid

import android.content.Context
import android.content.SharedPreferences
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

enum class Status { Queued, Fetching, Saving, Done, Failed }

/** One download, in progress or finished. [file] is a local copy of a shared stream, used in place of [url]. */
data class Item(
    val id: String = UUID.randomUUID().toString(),
    val url: String = "",
    val file: String? = null,
    val source: String = "",
    val title: String = "",
    val status: Status = Status.Queued,
    val progress: Float = -1f,
    val detail: String = "",
    val uri: String? = null,
    val mime: String? = null,
    val bytes: Long = 0,
    val duration: Int = 0,
    val added: Long = System.currentTimeMillis(),
    /** What to do: "save" a link or file, or make a "gif" or "resize" from the saved file at [from]. */
    val op: String = "save",
    val param: Int = 0,
    val from: String? = null,
) {
    val active get() = status != Status.Done && status != Status.Failed
    val isGif get() = mime == "image/gif"
}

/** The library: in memory for the screens, on disk as one JSON file. */
object Store {
    private lateinit var disk: File
    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items: StateFlow<List<Item>> = _items.asStateFlow()

    fun init(context: Context) {
        disk = File(context.filesDir, "library.json")
        if (!disk.exists()) return
        val list = runCatching { JSONArray(disk.readText()) }.getOrNull() ?: return
        _items.value = (0 until list.length()).map { read(list.getJSONObject(it)) }
            // Anything still running when the app died did not finish.
            .map { if (it.active) it.copy(status = Status.Failed, detail = "Interrupted") else it }
    }

    fun get(id: String) = _items.value.firstOrNull { it.id == id }
    fun add(item: Item) = change { listOf(item) + it }
    fun remove(id: String) = change { list -> list.filterNot { it.id == id } }
    fun update(id: String, fn: (Item) -> Item) = change { list -> list.map { if (it.id == id) fn(it) else it } }

    @Synchronized
    private fun change(fn: (List<Item>) -> List<Item>) {
        _items.update(fn)
        val out = JSONArray()
        _items.value.forEach { out.put(write(it)) }
        runCatching { disk.writeText(out.toString()) }
    }

    private fun write(i: Item) = JSONObject().apply {
        put("id", i.id); put("url", i.url); put("file", i.file); put("source", i.source); put("title", i.title)
        put("status", i.status.name); put("detail", i.detail); put("uri", i.uri); put("mime", i.mime)
        put("bytes", i.bytes); put("duration", i.duration); put("added", i.added)
        put("op", i.op); put("param", i.param); put("from", i.from)
    }

    private fun read(o: JSONObject) = Item(
        id = o.getString("id"), url = o.optString("url"), file = o.optString("file").ifEmpty { null },
        source = o.optString("source"), title = o.optString("title"),
        status = runCatching { Status.valueOf(o.optString("status")) }.getOrDefault(Status.Failed),
        detail = o.optString("detail"), uri = o.optString("uri").ifEmpty { null }, mime = o.optString("mime").ifEmpty { null },
        bytes = o.optLong("bytes"), duration = o.optInt("duration"), added = o.optLong("added"),
        op = o.optString("op").ifEmpty { "save" }, param = o.optInt("param"), from = o.optString("from").ifEmpty { null },
    )
}

data class Settings(
    /** Show the sheet with a Download button, instead of saving the moment something is shared. */
    val askFirst: Boolean = false,
    /** 0 is best available; otherwise the tallest picture to accept, in pixels. */
    val maxHeight: Int = 0,
    val grain: Boolean = true,
    /** Posts that are GIFs on X or Reddit arrive as silent mp4; make real .gif files of them. */
    val gifAsGif: Boolean = true,
    val gifWidth: Int = 480,
    val autoUpdate: Boolean = true,
)

object Prefs {
    private lateinit var sp: SharedPreferences
    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()
    val now get() = _settings.value

    fun init(context: Context) {
        sp = context.getSharedPreferences("celluloid", Context.MODE_PRIVATE)
        _settings.value = Settings(sp.getBoolean("askFirst", false), sp.getInt("maxHeight", 0), sp.getBoolean("grain", true),
            sp.getBoolean("gifAsGif", true), sp.getInt("gifWidth", 480), sp.getBoolean("autoUpdate", true))
    }
    var lastUpdate: Long
        get() = sp.getLong("lastUpdate", 0L)
        set(v) = sp.edit().putLong("lastUpdate", v).apply()

    fun set(fn: (Settings) -> Settings) {
        val s = fn(_settings.value)
        _settings.value = s
        sp.edit().putBoolean("askFirst", s.askFirst).putInt("maxHeight", s.maxHeight).putBoolean("grain", s.grain)
            .putBoolean("gifAsGif", s.gifAsGif).putInt("gifWidth", s.gifWidth).putBoolean("autoUpdate", s.autoUpdate).apply()
    }
}

/** State of the bundled yt-dlp. */
object Engine {
    data class State(val ready: Boolean = false, val version: String = "", val error: String? = null, val updating: Boolean = false)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun ready(version: String) = _state.update { it.copy(ready = true, version = version, error = null) }
    fun failed(message: String) = _state.update { it.copy(ready = false, error = message) }

    /** Fetches the newest yt-dlp release; sites change often and this is what keeps them working. */
    fun update(context: Context): String {
        _state.update { it.copy(updating = true) }
        return try {
            val status = YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
            val version = YoutubeDL.getInstance().version(context) ?: ""
            Prefs.lastUpdate = System.currentTimeMillis()
            _state.update { it.copy(version = version, updating = false, ready = true, error = null) }
            if (status == YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE) "yt-dlp is already up to date" else "yt-dlp updated to $version"
        } catch (e: Exception) {
            _state.update { it.copy(updating = false) }
            "Update failed: ${e.message ?: "no connection"}"
        }
    }
}
