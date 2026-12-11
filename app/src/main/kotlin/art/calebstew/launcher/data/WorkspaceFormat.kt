package art.calebstew.launcher.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * A decoded layout: the placed items, plus stored lines that couldn't even be placed (no
 * valid position). Those are kept so that saving writes them back: they may be from a
 * newer version of Hearth that a later upgrade will understand again.
 */
data class StoredLayout(val workspace: Workspace<StoredItem> = Workspace(), val unplaced: List<String> = emptyList())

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
 *    Optional `spanX`/`spanY` next to `x`/`y` give a multi-cell item's size (1 when absent),
 *    i.e. a widget (`"kind":"widget"`). Both were added without a version bump: older v3
 *    builds keep a line of a kind they don't know, with its footprint, as an opaque entry,
 *    and every line they could read means the same to them as before (spans are only
 *    written for items bigger than one cell).
 *    Folders (`"kind":"folder"`, with `id`, `name` and an `items` array of app and shortcut
 *    items in order) were added the same way. Every v3 build keeps a folder line as an
 *    opaque entry: it has no `user`, which their item decoder requires, and its kind is
 *    unknown to them. Items in a folder this build can't read are kept as they are (see
 *    [StoredItem.Folder]); a folder in a folder, a widget in a folder, or a folder with a
 *    span is not something this build writes, so it reads such an item as unreadable.
 *    A widget without an `id` is one to add again ([StoredItem.PendingWidget]: its layout
 *    came from another device). Older v3 builds keep it as an opaque entry, since they
 *    require the id.
 *
 * In versions 1 and 2 the key is `<flattened component>#<user serial>`.
 *
 * Decoding never throws away what it can't read, so a downgrade (or a bug) doesn't destroy a
 * newer layout. A v3 line with a valid position but an item this build can't read (unknown
 * kind, bad values) becomes a [StoredItem.Opaque] that keeps its cells; any other line it
 * can't read is kept in [StoredLayout.unplaced]. Both are written back by [encode]. (Lines of
 * versions 1 and 2 that don't parse are dropped: no build will ever read those formats again.)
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
    private const val KIND_WIDGET = "widget"
    private const val KIND_FOLDER = "folder"

    /** How deep [shortcutsIn] looks into a line. */
    private const val MAX_NESTING = 16

    /** Encode [ws] in the current format, then the [unplaced] lines exactly as they were. */
    fun encode(ws: Workspace<StoredItem>, unplaced: List<String> = emptyList()): String =
        (ws.items.map { placed -> encodeLine(placed.key, placed.pos, placed.span) } + unplaced).joinToString("\n")

    fun encode(layout: StoredLayout): String = encode(layout.workspace, layout.unplaced)

    /** Decode text stored in format [version]. */
    fun decode(text: String, version: Int): StoredLayout {
        require(version in 1..CURRENT) { "Unknown workspace format $version" }
        val items = ArrayList<PlacedItem<StoredItem>>()
        val unplaced = ArrayList<String>()
        text.lineSequence().filter { it.isNotBlank() }.forEach { line ->
            val placed = decodeLine(line, version)
            when {
                placed != null -> items += placed
                version >= 3 -> unplaced += line
            }
        }
        return StoredLayout(Workspace(items), unplaced)
    }

    /**
     * The widget id in a v3 [line] that otherwise couldn't be read (bad position, a widget
     * where this build doesn't accept one), or null if it isn't a widget line. Such ids are
     * still in use and must not be freed.
     */
    fun widgetIdIn(line: String): Int? {
        val item = runCatching { JSONObject(line).opt("item") as? JSONObject }.getOrNull() ?: return null
        if (item.string("kind") != KIND_WIDGET) return null
        return item.int("id")?.takeIf { it > 0 }
    }

    /**
     * Whether a v3 [line] (or a folder item kept as `{"item": ...}`) that couldn't be read is
     * a widget's, with or without its id: a widget where this build doesn't accept one, or a
     * restored widget line. False for anything else, including lines that aren't JSON.
     */
    fun isWidgetLine(line: String): Boolean =
        runCatching { (JSONObject(line).opt("item") as? JSONObject)?.string("kind") == KIND_WIDGET }.getOrDefault(false)

    /**
     * A v3 [line] (or a folder item kept as `{"item": ...}`) with its widget id removed, so
     * a widget line this build can't read no longer claims an id of this device's widget
     * host ([LayoutRestore]). Any other line is returned unchanged.
     */
    fun withoutWidgetId(line: String): String {
        if (widgetIdIn(line) == null) return line
        return runCatching {
            val obj = JSONObject(line)
            (obj.opt("item") as JSONObject).remove("id")
            obj.toString()
        }.getOrDefault(line)
    }

    /**
     * Every widget id in [line], however deep: each object in it with `"kind":"widget"` and
     * a positive whole `id`. For lines of a newer format than this build reads (left by a
     * downgrade), whose layout isn't known: their widgets must stay bound. Nothing for a line
     * that isn't JSON.
     */
    fun widgetIdsIn(line: String): List<Int> {
        val root = runCatching { JSONObject(line) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Int>()
        fun visit(value: Any?, depth: Int) {
            if (depth > MAX_NESTING) return
            when (value) {
                is JSONObject -> {
                    if (value.string("kind") == KIND_WIDGET) value.int("id")?.takeIf { it > 0 }?.let(out::add)
                    value.keys().forEach { visit(value.opt(it), depth + 1) }
                }
                is JSONArray -> for (i in 0 until value.length()) visit(value.opt(i), depth + 1)
            }
        }
        visit(root, 0)
        return out
    }

    /**
     * The pinned shortcuts in a [line] this build couldn't read, however deep (in a newer
     * version's kind of folder, say): every object in it that reads as a shortcut. They are
     * still placed, so they must stay pinned, or they'd be gone when a build that can read
     * the line comes back. Nothing for a line that isn't JSON.
     */
    fun shortcutsIn(line: String): List<StoredItem.Shortcut> {
        val root = runCatching { JSONObject(line) }.getOrNull() ?: return emptyList()
        val out = ArrayList<StoredItem.Shortcut>()
        fun visit(value: Any?, depth: Int) {
            if (depth > MAX_NESTING) return
            when (value) {
                is JSONObject -> {
                    if (value.string("kind") == KIND_SHORTCUT) (decodeItem(value) as? StoredItem.Shortcut)?.let(out::add)
                    value.keys().forEach { visit(value.opt(it), depth + 1) }
                }
                is JSONArray -> for (i in 0 until value.length()) visit(value.opt(i), depth + 1)
            }
        }
        visit(root, 0)
        return out
    }

    /** The app key used by versions 1 and 2 (and the pre-v1 dock list). */
    fun decodeLegacyKey(key: String): StoredItem.App? {
        if ('#' !in key) return null
        val component = key.substringBeforeLast('#').takeIf { '/' in it } ?: return null
        val serial = key.substringAfterLast('#').toLongOrNull() ?: return null
        return StoredItem.App(component, serial)
    }

    private fun encodeLine(item: StoredItem, pos: ItemPos, span: Span): String {
        if (item is StoredItem.Opaque) return encodeOpaque(item, pos, span)
        return JSONObject()
            .put("container", pos.container.name)
            .put("page", pos.page)
            .put("x", pos.x)
            .put("y", pos.y)
            .apply {
                // Only for items bigger than a cell, so other lines read as before.
                if (span != Span.ONE) put("spanX", span.x).put("spanY", span.y)
            }
            .put("item", encodeItem(item))
            .toString()
    }

    /**
     * An unreadable line goes back exactly as it was, unless the item has moved (a page
     * before it was removed, say) or been resized (shrunk to fit a smaller grid): then only
     * its position and span fields change. A span of one cell is written as no span fields,
     * as for every other item.
     */
    private fun encodeOpaque(item: StoredItem.Opaque, pos: ItemPos, span: Span): String {
        val obj = try {
            JSONObject(item.line)
        } catch (_: JSONException) {
            return item.line
        }
        val moved = decodePos(obj) != pos
        val resized = Span(obj.span("spanX"), obj.span("spanY")) != span
        if (!moved && !resized) return item.line
        if (moved) obj.put("container", pos.container.name).put("page", pos.page).put("x", pos.x).put("y", pos.y)
        if (resized) {
            if (span == Span.ONE) {
                obj.remove("spanX")
                obj.remove("spanY")
            } else {
                obj.put("spanX", span.x).put("spanY", span.y)
            }
        }
        return obj.toString()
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
        return position(container, page, x, y)?.let { PlacedItem(key, it) }
    }

    private fun decodeJsonLine(line: String): PlacedItem<StoredItem>? {
        val obj = try {
            JSONObject(line)
        } catch (_: JSONException) {
            return null
        }
        val pos = decodePos(obj) ?: return null
        val span = Span(obj.span("spanX"), obj.span("spanY"))
        val item = (obj.opt("item") as? JSONObject)?.let(::decodeItem)
            // Spans that are there but not valid, or a widget in the dock: not something this
            // build would write, so keep the line as it is.
            ?.takeIf { obj.validSpan("spanX") && obj.validSpan("spanY") }
            ?.takeUnless { (it is StoredItem.Widget || it is StoredItem.PendingWidget) && pos.container == Container.Dock }
            ?.takeUnless { it is StoredItem.Folder && span != Span.ONE }
            ?: StoredItem.Opaque(line, spanX = span.x, spanY = span.y)
        return PlacedItem(item, pos, span)
    }

    private fun decodePos(obj: JSONObject): ItemPos? {
        val container = obj.string("container")?.let { name -> Container.entries.firstOrNull { it.name == name } } ?: return null
        val page = obj.int("page") ?: return null
        val x = obj.int("x") ?: return null
        val y = obj.int("y") ?: return null
        return position(container, page, x, y)
    }

    private fun position(container: Container, page: Int, x: Int, y: Int): ItemPos? {
        if (page < 0) return null
        // The dock is shared by all pages.
        return ItemPos(container, x, y, if (container == Container.Dock) 0 else page)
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
        is StoredItem.Widget -> JSONObject()
            .put("kind", KIND_WIDGET)
            .put("id", item.appWidgetId)
            .put("provider", item.provider)
            .put("user", item.userSerial)
        // A widget without an id: one to add again.
        is StoredItem.PendingWidget -> JSONObject()
            .put("kind", KIND_WIDGET)
            .put("provider", item.provider)
            .put("user", item.userSerial)
        is StoredItem.Folder -> JSONObject()
            .put("kind", KIND_FOLDER)
            .put("id", item.id)
            .put("name", item.name)
            .put("items", JSONArray().apply { item.children.forEach { child -> encodeChild(child)?.let(::put) } })
        is StoredItem.Opaque -> error("Opaque items are encoded as their whole line")
    }

    /** An item in a folder: an unreadable one goes back exactly as it was read. */
    private fun encodeChild(child: StoredItem): Any? = when (child) {
        is StoredItem.Opaque -> runCatching { JSONObject(child.line).opt("item") }.getOrNull()
        is StoredItem.App, is StoredItem.Shortcut -> encodeItem(child)
        // Never put in a folder; if one is, it can't be written there.
        is StoredItem.Widget, is StoredItem.PendingWidget, is StoredItem.Folder -> null
    }

    private fun decodeItem(obj: JSONObject): StoredItem? {
        if (obj.string("kind") == KIND_FOLDER) return decodeFolder(obj)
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
            KIND_WIDGET -> {
                val provider = obj.string("provider")?.takeIf { '/' in it } ?: return null
                // No id: a widget to add again (restored from another device).
                if (!obj.has("id")) return StoredItem.PendingWidget(provider, user)
                // AppWidgetManager.INVALID_APPWIDGET_ID is 0; real ids are positive.
                val id = obj.int("id")?.takeIf { it > 0 } ?: return null
                StoredItem.Widget(id, provider, user)
            }
            else -> null
        }
    }

    /**
     * A folder: its id, its name (empty if absent) and its items. An item it can't read
     * (malformed, of an unknown kind, or not an app or shortcut) is kept as it is.
     */
    private fun decodeFolder(obj: JSONObject): StoredItem.Folder? {
        val id = obj.long("id") ?: return null
        val name = when (val n = obj.opt("name")) {
            null -> ""
            is String -> n
            else -> return null
        }
        val array = obj.opt("items") as? JSONArray ?: return null
        val children = (0 until array.length()).map { i ->
            val raw = array.opt(i)
            (raw as? JSONObject)?.let(::decodeItem)?.takeIf { it is StoredItem.App || it is StoredItem.Shortcut }
                ?: StoredItem.Opaque(JSONObject().put("item", raw).toString())
        }
        return StoredItem.Folder(id, name, children)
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

    /** An optional span: 1 when absent or not a positive whole number. */
    private fun JSONObject.span(name: String): Int = int(name)?.takeIf { it >= 1 } ?: 1

    /** Whether an optional span field is absent or a positive whole number. */
    private fun JSONObject.validSpan(name: String): Boolean = !has(name) || (int(name) ?: 0) >= 1
}
