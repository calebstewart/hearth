package art.calebstew.launcher.backup

import org.json.JSONArray
import org.json.JSONObject

/**
 * The file Settings > *Export layout and settings* writes and *Import* reads: a JSON object
 * with the home layout in its stored text format (`WorkspaceFormat`), the main profile's
 * serial number when it was written, and the backed-up settings files' values. Free of
 * Android types so it can be unit-tested.
 *
 * ```
 * {"format": "hearth-layout", "version": 1, "mainUser": 0, "install": "<install id>", "layout": "<stored layout>",
 *  "prefs": {"settings": {"grid": {"type": "string", "value": "G5x5"}, ...}, "glance": {...}}}
 * ```
 *
 * Values keep their SharedPreferences type (boolean, int, long, float, string, string set),
 * so a number stored as a long (a coordinate's bits) doesn't come back as an int.
 */
object LayoutFile {
    private const val FORMAT = "hearth-layout"
    private const val VERSION = 1

    /**
     * An export: [layout] in the stored format, [mainUser] its main profile's serial, prefs file
     * name → values, and [install], the install that wrote it (`InstallId`; null if not recorded).
     */
    data class Contents(val layout: String, val mainUser: Long?, val prefs: Map<String, Map<String, Any>>, val install: String? = null)

    fun encode(contents: Contents): String = JSONObject()
        .put("format", FORMAT)
        .put("version", VERSION)
        .apply { contents.mainUser?.let { put("mainUser", it) } }
        .apply { contents.install?.let { put("install", it) } }
        .put("layout", contents.layout)
        .put("prefs", JSONObject().apply { contents.prefs.forEach { (file, values) -> put(file, encodePrefs(values)) } })
        .toString(2)

    /**
     * Read a file written by [encode], or null if it isn't one (or is from a newer, different
     * version of the format). Values it can't read are left out.
     */
    fun decode(text: String): Contents? {
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (obj.opt("format") != FORMAT || obj.opt("version") != VERSION) return null
        val layout = obj.opt("layout") as? String ?: return null
        val mainUser = when (val v = obj.opt("mainUser")) {
            is Int -> v.toLong()
            is Long -> v
            else -> null
        }
        val prefs = (obj.opt("prefs") as? JSONObject)?.let { all ->
            all.keys().asSequence().mapNotNull { file -> (all.opt(file) as? JSONObject)?.let { file to decodePrefs(it) } }.toMap()
        }.orEmpty()
        return Contents(layout, mainUser, prefs, install = obj.opt("install") as? String)
    }

    private fun encodePrefs(values: Map<String, Any>): JSONObject = JSONObject().apply {
        values.forEach { (key, value) ->
            val entry = when (value) {
                is Boolean -> typed("boolean", value)
                is Int -> typed("int", value)
                is Long -> typed("long", value)
                // As a string: JSON numbers would round-trip through double.
                is Float -> typed("float", value.toString())
                is String -> typed("string", value)
                is Set<*> -> typed("stringSet", JSONArray(value.filterIsInstance<String>().sorted()))
                else -> null
            }
            entry?.let { put(key, it) }
        }
    }

    private fun typed(type: String, value: Any) = JSONObject().put("type", type).put("value", value)

    private fun decodePrefs(obj: JSONObject): Map<String, Any> =
        obj.keys().asSequence().mapNotNull { key ->
            val entry = obj.opt(key) as? JSONObject ?: return@mapNotNull null
            val value = entry.opt("value")
            val decoded: Any? = when (entry.opt("type")) {
                "boolean" -> value as? Boolean
                "int" -> (value as? Int)
                "long" -> when (value) {
                    is Int -> value.toLong()
                    is Long -> value
                    else -> null
                }
                "float" -> (value as? String)?.toFloatOrNull()
                "string" -> value as? String
                "stringSet" -> (value as? JSONArray)?.let { array -> (0 until array.length()).mapNotNull { array.opt(it) as? String }.toSet() }
                else -> null
            }
            decoded?.let { key to it }
        }.toMap()
}
