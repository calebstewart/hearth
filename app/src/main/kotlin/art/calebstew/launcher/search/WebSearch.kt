package art.calebstew.launcher.search

import org.json.JSONArray
import org.json.JSONException
import java.net.URLEncoder

/**
 * The web half of the drawer's search: Google's query suggestions and search URLs.
 *
 * There's no public API for the Google app's own suggestions, so suggestions come from
 * Google's autocomplete endpoint (the one browsers use). It's opt-in (Home settings →
 * *Web suggestions*) because every typed query is sent to Google.
 */
object WebSearch {
    /** Queries shorter than this (after trimming) are never sent. */
    const val MIN_QUERY_LENGTH = 2

    /** At most this many suggestion rows. */
    const val MAX_SUGGESTIONS = 4

    /** Longer queries aren't sent: nobody types this much into a launcher, but they might paste it. */
    const val MAX_QUERY_LENGTH = 200

    /** Whether [query] may be sent for suggestions at all. */
    fun maySuggest(query: String): Boolean = query.trim().length in MIN_QUERY_LENGTH..MAX_QUERY_LENGTH

    /**
     * Autocomplete URL for [query]. `client=firefox` gets plain JSON:
     * `["query", ["suggestion", …], [], {…}]`, UTF-8 with `ie`/`oe`.
     */
    fun suggestUrl(query: String, language: String): String =
        "https://suggestqueries.google.com/complete/search?client=firefox&ie=UTF-8&oe=UTF-8" +
            "&hl=${encode(language)}&q=${encode(query.trim())}"

    /** Google search results page for [query]: the last resort when no app handles a web search. */
    fun searchUrl(query: String): String = "https://www.google.com/search?q=${encode(query.trim())}"

    /**
     * Suggestions from an autocomplete response, without blanks, duplicates or the query itself
     * (the "Search on Google" row already covers that). Anything malformed gives an empty list.
     */
    fun parseSuggestions(json: String, query: String, limit: Int = MAX_SUGGESTIONS): List<String> {
        val list = try {
            JSONArray(json).optJSONArray(1) ?: return emptyList()
        } catch (_: JSONException) {
            return emptyList()
        }
        val typed = query.trim().lowercase()
        val seen = mutableSetOf(typed)
        return (0 until list.length())
            .mapNotNull { (list.opt(it) as? String)?.trim() }
            .filter { it.isNotEmpty() && seen.add(it.lowercase()) }
            .take(limit)
    }

    /** The Play Store app's search for [query] (apps only), for the "Search in Play Store" row. */
    fun playStoreUri(query: String): String = "market://search?q=${encode(query.trim())}&c=apps"

    /** Google Play's search page for [query], in the browser when the Play Store app isn't there. */
    fun playStoreWebUrl(query: String): String = "https://play.google.com/store/search?q=${encode(query.trim())}&c=apps"

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")
}

/** What pressing the keyboard's search key does. */
sealed interface SubmitAction<out T> {
    data class LaunchApp<T>(val app: T) : SubmitAction<T>
    data object SearchWeb : SubmitAction<Nothing>
    data object None : SubmitAction<Nothing>
}

/**
 * The keyboard's search key launches the top app only when it's a clear match, as on Pixel;
 * otherwise it searches Google for what was typed.
 *
 * Matches are tiered, ignoring case and accents: labels equal to the query, else labels
 * starting with it, else labels with a word starting with it. The best tier that has any
 * apps decides, and it's a clear match only if it has exactly one. So "chr" opens Chrome if
 * nothing else starts with "chr", "maps" opens Maps even with "Maps.me" installed (or Google
 * Maps, if that's the only one), but "c" or "weather tomorrow" searches the web. Matches in
 * the middle of a word never count. Two different apps with the same label aren't a clear
 * match either. [results] are the drawer's app results.
 *
 * When the best tier has several apps, [breakTie] may still pick one of them (see
 * [personalCopyOfSameApp]: the personal copy of an app that is also in the work profile).
 *
 * Only apps count: shortcut, contact, Settings and Play Store rows are never opened by the
 * search key, however well they match (they're tapped instead).
 */
fun <T> submitAction(
    results: List<T>,
    query: String,
    label: (T) -> String,
    breakTie: (List<T>) -> T? = { null },
): SubmitAction<T> {
    val q = normalizeForSearch(query.trim())
    if (q.isEmpty()) return SubmitAction.None
    val labels = results.map { it to normalizeForSearch(label(it).trim()) }
    val tiers = sequenceOf<(String) -> Boolean>(
        { it == q },
        { it.startsWith(q) },
        { l -> l.split(*WORD_SEPARATORS).any { it.startsWith(q) } },
    )
    val best = tiers.map { matches -> labels.filter { matches(it.second) } }.firstOrNull { it.isNotEmpty() }
    val winner = best?.let { tier -> tier.singleOrNull()?.first ?: breakTie(tier.map { it.first }) }
    return winner?.let { SubmitAction.LaunchApp(it) } ?: SubmitAction.SearchWeb
}

/**
 * Of apps tied for the search key, the personal copy, but only when the tie is exactly one
 * app (the same [identity], e.g. its activity) in several profiles: personal and work Chrome
 * open the personal Chrome. Any other tie, or no single personal copy, gives null.
 */
fun <T> personalCopyOfSameApp(tied: List<T>, identity: (T) -> Any, isPersonal: (T) -> Boolean): T? {
    if (tied.size < 2 || tied.distinctBy(identity).size != 1) return null
    return tied.singleOrNull(isPersonal)
}

/** Where a word starts in an app label, for word-prefix matches ("maps" in "Google Maps"). */
internal val WORD_SEPARATORS = charArrayOf(' ', '-', '.')

/** Combining marks (accents), dropped by [normalizeForSearch]. Built once: it runs per label per keystroke. */
private val COMBINING_MARKS = Regex("\\p{Mn}+")

/** Case- and accent-insensitive form used for matching app labels. */
internal fun normalizeForSearch(s: String): String =
    java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
        .replace(COMBINING_MARKS, "")
        .lowercase()
