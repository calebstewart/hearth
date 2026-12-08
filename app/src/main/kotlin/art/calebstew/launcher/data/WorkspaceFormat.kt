package art.calebstew.launcher.data

/**
 * Text encoding of the stored layout: one item per line, tab-separated fields. Kept free of
 * Android types (keys are encoded by the caller) so migrations can be unit-tested.
 *
 * Versions:
 *  - 1: `container, x, y, key`. Single home page.
 *  - 2: `container, page, x, y, key`. Multiple home pages; v1 items move to page 0.
 *
 * To change the format, bump [CURRENT], add the new line layout to [decodeLine] and
 * [encode], and keep decoding every older version so stored layouts migrate on load.
 */
object WorkspaceFormat {
    const val CURRENT = 2

    fun <K> encode(ws: Workspace<K>, encodeKey: (K) -> String): String =
        ws.items.joinToString("\n") { item ->
            val p = item.pos
            listOf(p.container.name, p.page, p.x, p.y, encodeKey(item.key)).joinToString("\t")
        }

    /** Decode text stored in format [version]. Lines that don't parse are skipped. */
    fun <K> decode(text: String, version: Int, decodeKey: (String) -> K?): Workspace<K> {
        require(version in 1..CURRENT) { "Unknown workspace format $version" }
        val items = text.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { decodeLine(it.split('\t'), version, decodeKey) }
            .toList()
        return Workspace(items)
    }

    private fun <K> decodeLine(parts: List<String>, version: Int, decodeKey: (String) -> K?): PlacedItem<K>? {
        val fields = when (version) {
            1 -> if (parts.size == 4) listOf(parts[0], "0", parts[1], parts[2], parts[3]) else return null
            else -> if (parts.size == 5) parts else return null
        }
        val container = runCatching { Container.valueOf(fields[0]) }.getOrNull() ?: return null
        val page = fields[1].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val x = fields[2].toIntOrNull() ?: return null
        val y = fields[3].toIntOrNull() ?: return null
        val key = decodeKey(fields[4]) ?: return null
        // The dock is shared by all pages.
        return PlacedItem(key, ItemPos(container, x, y, if (container == Container.Dock) 0 else page))
    }
}
