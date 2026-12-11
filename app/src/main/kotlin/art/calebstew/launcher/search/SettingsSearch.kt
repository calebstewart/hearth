package art.calebstew.launcher.search

/**
 * Settings screens in drawer search (#119): what matches, and how many are shown.
 *
 * Pixel searches the Settings app's own index, which needs a system permission; Hearth has a
 * curated list of public Settings screens instead (`system/SettingsScreens.kt`), each with a
 * localised title and keywords from string resources.
 */
object SettingsSearch {
    /** Settings are only searched from this many characters (after trimming), like shortcuts. */
    const val MIN_QUERY_LENGTH = 2

    /** At most this many Settings rows. */
    const val MAX_RESULTS = 3

    /**
     * Screens among [items] matching [query], best first: a title starting with it, then a
     * title with a word starting with it, then a keyword (or a word in one) starting with it.
     * Matches in the middle of a word never count. [title] and [keywords] give each item's
     * text already in [normalizeForSearch] form, so case and accents don't matter, in any
     * locale. Ties keep [items]' order.
     */
    fun <T> match(
        items: List<T>,
        query: String,
        title: (T) -> String,
        keywords: (T) -> List<String>,
        limit: Int = MAX_RESULTS,
    ): List<T> {
        val q = normalizeForSearch(query.trim())
        if (q.length < MIN_QUERY_LENGTH) return emptyList()
        return items
            .mapNotNull { item -> rank(title(item), keywords(item), q)?.let { it to item } }
            .sortedBy { it.first } // stable
            .take(limit)
            .map { it.second }
    }

    private fun rank(title: String, keywords: List<String>, q: String): Int? = when {
        title.startsWith(q) -> 0
        wordStartsWith(title, q) -> 1
        keywords.any { it.startsWith(q) || wordStartsWith(it, q) } -> 2
        else -> null
    }

    private fun wordStartsWith(text: String, q: String) = text.split(*WORD_SEPARATORS).any { it.startsWith(q) }
}
