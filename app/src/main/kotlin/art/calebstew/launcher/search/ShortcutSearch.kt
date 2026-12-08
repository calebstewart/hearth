package art.calebstew.launcher.search

/** App shortcuts in drawer search: what matches, and how many are shown. */
object ShortcutSearch {
    /** Shortcuts are only searched from this many characters (after trimming). */
    const val MIN_QUERY_LENGTH = 2

    /** At most this many shortcut rows. */
    const val MAX_RESULTS = 5

    /**
     * Shortcuts among [items] whose label matches [query], best first: a label starting with
     * it, then a label with a word starting with it. Matches in the middle of a word don't
     * count (too noisy among dozens of shortcuts). [labels] gives each item's labels already
     * in [normalizeForSearch] form (short and long); the best of them decides its rank.
     * Ties keep [items]' order.
     */
    fun <T> match(items: List<T>, query: String, labels: (T) -> List<String>, limit: Int = MAX_RESULTS): List<T> {
        val q = normalizeForSearch(query.trim())
        if (q.length < MIN_QUERY_LENGTH) return emptyList()
        return items
            .mapNotNull { item ->
                val rank = labels(item).minOfOrNull { label ->
                    when {
                        label.startsWith(q) -> 0
                        label.split(*WORD_SEPARATORS).any { it.startsWith(q) } -> 1
                        else -> Int.MAX_VALUE
                    }
                } ?: Int.MAX_VALUE
                if (rank == Int.MAX_VALUE) null else rank to item
            }
            .sortedBy { it.first }
            .take(limit)
            .map { it.second }
    }
}
