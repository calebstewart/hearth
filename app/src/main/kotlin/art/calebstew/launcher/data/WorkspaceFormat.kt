package art.calebstew.launcher.data

import org.json.JSONException
import org.json.JSONObject

/**
 * Text encoding of the stored layout, one item per line. Free of Android types (users are
 * serial numbers, see [StoredItem]) so the format and its migrations can be unit-tested.
 *
 * Versions:
 *  - 1: tab-separated `container, x, y, key`. Single home page. Apps only.
 *  - 2: tab-separated `container, page, x, y, key`. Multiple home pages; v1 items move to
 *    page 0. Apps only.
 *  - 3: one JSON object per line, self-describing, so new kinds of item need no new format:
 *    `{"container":"Home","page":0,"x":1,"y":2,"item":{"kind":"app",...}}`. The position
 *    fields are shared by every kind; `item` holds the kind and its own fields (see
 *    [encodeItem]). JSON escapes line breaks, so free text (shortcut ids) can't split a line.
 *
 * In versions 1 and 2 the key is `<flattened component>#<user serial>`.
 *
 * Decoding is lenient: a line that doesn't parse, or an item of a kind this build doesn't
 * know (for example from a newer version), is skipped rather than failing the whole layout.
 *
 * To change the format: if a new kind or an optional field is enough, add it to
 * [encodeItem]/[decodeItem] without a new version. Otherwise bump [CURRENT], add the new
 * layout to [decodeLine] and [encode], and keep decoding every older version so stored
 * layouts migrate on load.
 */
object WorkspaceFormat {
    const val CURRENT = 3

    private const val KIND_APP = "app"
    private const val KIND_SHORTCUT = "shortcut"

    fun encode(ws: Workspace<StoredItem>): String =
        ws.items.joinToString("\n") { placed ->
            val p = placed.pos
            JSONObject()
                .put("container", p.container.name)
                .put("page", p.page)
                .put("x", p.x)
                .put("y", p.y)
                .put("item", encodeItem(placed.key))
                .toString()
        }

    /** Decode text stored in format [version]. Lines that don't parse are skipped. */
    fun decode(text: String, version: Int): Workspace<StoredItem> {
        require(version in 1..CURRENT) { "Unknown workspace format $version" }
        val items = text.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { decodeLine(it, version) }
            .toList()
        return Workspace(items)
    }

    /** The app key used by versions 1 and 2 (and the pre-v1 dock list). */
    fun decodeLegacyKey(key: String): StoredItem.App? {
        if ('#' !in key) return null
        val component = key.substringBeforeLast('#').takeIf { '/' in it } ?: return null
        val serial = key.substringAfterLast('#').toLongOrNull() ?: return null
        return StoredItem.App(component, serial)
    }

    private fun decodeLine(line: String, version: Int): PlacedItem<StoredItem>? {
        if (version >= 3) return decodeJsonLine(line)
        val parts = line.split('\t')
        val fields = when (version) {
            1 -> if (parts.size == 4) listOf(parts[0], "0", parts[1], parts[2], parts[3]) else return null
            else -> if (parts.size == 5) parts else return null
        }
        val container = runCatching { Container.valueOf(fields[0]) }.getOrNull() ?: return null
        val page = fields[1].toIntOrNull() ?: return null
        val x = fields[2].toIntOrNull() ?: return null
        val y = fields[3].toIntOrNull() ?: return null
        val key = decodeLegacyKey(fields[4]) ?: return null
        return placed(key, container, page, x, y)
    }

    private fun decodeJsonLine(line: String): PlacedItem<StoredItem>? {
        val obj = try {
            JSONObject(line)
        } catch (_: JSONException) {
            return null
        }
        val container = obj.string("container")?.let { name -> Container.entries.firstOrNull { it.name == name } } ?: return null
        val page = obj.int("page") ?: return null
        val x = obj.int("x") ?: return null
        val y = obj.int("y") ?: return null
        val item = (obj.opt("item") as? JSONObject)?.let(::decodeItem) ?: return null
        return placed(item, container, page, x, y)
    }

    private fun placed(item: StoredItem, container: Container, page: Int, x: Int, y: Int): PlacedItem<StoredItem>? {
        if (page < 0) return null
        // The dock is shared by all pages.
        return PlacedItem(item, ItemPos(container, x, y, if (container == Container.Dock) 0 else page))
    }

    private fun encodeItem(item: StoredItem): JSONObject = when (item) {
        is StoredItem.App -> JSONObject()
            .put("kind", KIND_APP)
            .put("component", item.component)
            .put("user", item.userSerial)
        is StoredItem.Shortcut -> JSONObject()
            .put("kind", KIND_SHORTCUT)
            .put("package", item.packageName)
            .put("id", item.id)
            .put("user", item.userSerial)
    }

    private fun decodeItem(obj: JSONObject): StoredItem? {
        val user = obj.long("user") ?: return null
        return when (obj.string("kind")) {
            KIND_APP -> {
                val component = obj.string("component")?.takeIf { '/' in it } ?: return null
                StoredItem.App(component, user)
            }
            KIND_SHORTCUT -> {
                val packageName = obj.string("package")?.takeIf { it.isNotEmpty() } ?: return null
                val id = obj.string("id")?.takeIf { it.isNotEmpty() } ?: return null
                StoredItem.Shortcut(packageName, id, user)
            }
            else -> null
        }
    }

    // Strict accessors: org.json's getters coerce between strings and numbers (differently
    // on Android and the JVM), which would let a malformed entry through.
    private fun JSONObject.string(name: String): String? = opt(name) as? String

    private fun JSONObject.long(name: String): Long? = when (val v = opt(name)) {
        is Int -> v.toLong()
        is Long -> v
        else -> null
    }

    private fun JSONObject.int(name: String): Int? = long(name)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
}
