package art.calebstew.launcher.data

import art.calebstew.launcher.search.WORD_SEPARATORS
import art.calebstew.launcher.search.normalizeForSearch

/**
 * The widget picker's search and suggestions, kept free of Android types so the rules can be
 * unit-tested. Generic in the group (an app's widgets in one profile) and the widget.
 */
object WidgetCatalog {
    /**
     * Groups matching [query], ignoring case and accents as drawer search does. A group whose
     * app name matches keeps all its widgets; otherwise it keeps only the widgets whose own
     * label matches, and goes if none does. Groups with a prefix match (of the app name or a
     * widget label, or of a word in one) come first, then those matching only mid-word; the
     * order is otherwise kept. A blank query matches everything.
     *
     * @param withWidgets the group with only the given widgets.
     */
    fun <G, W> filter(
        groups: List<G>,
        query: String,
        appLabel: (G) -> String,
        widgets: (G) -> List<W>,
        widgetLabel: (W) -> String,
        withWidgets: (G, List<W>) -> G,
    ): List<G> {
        val q = normalizeForSearch(query.trim())
        if (q.isEmpty()) return groups
        return groups
            .mapNotNull { group ->
                val appRank = rank(appLabel(group), q)
                if (appRank != null) {
                    val best = widgets(group).mapNotNull { rank(widgetLabel(it), q) }.minOrNull()
                    return@mapNotNull minOf(appRank, best ?: appRank) to group
                }
                val ranked = widgets(group).mapNotNull { w -> rank(widgetLabel(w), q)?.let { it to w } }
                if (ranked.isEmpty()) return@mapNotNull null
                ranked.minOf { it.first } to withWidgets(group, ranked.map { it.second })
            }
            .sortedBy { it.first } // stable: keeps alphabetical order within a rank
            .map { it.second }
    }

    /**
     * The groups of one app in one profile ([pkg] and [owner]), for the picker opened from
     * that app's *Widgets* menu entry: never another profile's copy of the same app. Null
     * [pkg] keeps every group.
     */
    fun <G, U> forApp(groups: List<G>, pkg: String?, owner: U?, packageName: (G) -> String, user: (G) -> U): List<G> =
        if (pkg == null) groups else groups.filter { packageName(it) == pkg && user(it) == owner }

    /** 0: starts with [q]; 1: a word starts with it; 2: contains it; null: no match. */
    private fun rank(label: String, q: String): Int? {
        val l = normalizeForSearch(label)
        return when {
            l.startsWith(q) -> 0
            l.split(*WORD_SEPARATORS).any { it.startsWith(q) } -> 1
            l.contains(q) -> 2
            else -> null
        }
    }

    /**
     * The picker's *Suggested* widgets: one from each of the apps the predictor ranks highest
     * ([ranked], package names best first), then from [CURATED] apps (clock, calendar,
     * weather, …) to fill up, at most [limit] in all and never two from the same app. Only
     * [eligible] groups (the personal profile's, as app suggestions are) are considered.
     * Each app's widget is its first one ([widgets] order).
     */
    fun <G, W> suggest(
        groups: List<G>,
        ranked: List<String>,
        packageName: (G) -> String,
        eligible: (G) -> Boolean,
        widgets: (G) -> List<W>,
        limit: Int = SUGGESTION_LIMIT,
        curated: List<String> = CURATED,
    ): List<Pair<G, W>> {
        if (limit <= 0) return emptyList()
        val byPackage = groups.filter(eligible).groupBy(packageName).mapValues { it.value.first() }
        return (ranked.asSequence() + curated.asSequence())
            .distinct()
            .mapNotNull { pkg -> byPackage[pkg]?.let { group -> widgets(group).firstOrNull()?.let { group to it } } }
            .take(limit)
            .toList()
    }

    const val SUGGESTION_LIMIT = 4

    /** Apps whose widgets are commonly wanted, used when there aren't enough predictions. */
    val CURATED = listOf(
        "com.google.android.deskclock",
        "com.android.deskclock",
        "com.google.android.calendar",
        "com.android.calendar",
        "com.google.android.apps.weather",
        "com.google.android.googlequicksearchbox",
        "com.google.android.keep",
        "com.google.android.apps.photos",
    )
}
