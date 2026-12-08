package art.calebstew.launcher.search

import java.util.Locale

/**
 * A contact the contacts provider matched, as drawer search sees it. Plain values only (no
 * Android types), so ranking is unit-testable. [id] and [lookupKey] are the provider's; for
 * a work contact (found through the enterprise filter) they are its enterprise forms.
 */
data class ContactCandidate(
    val id: Long,
    val lookupKey: String,
    val name: String,
    val photoUri: String? = null,
    val starred: Boolean = false,
    val hasNumber: Boolean = false,
    val work: Boolean = false,
)

/** One of a contact's phone numbers, for picking the one call and message use. */
data class PhoneRow(val contactId: Long, val number: String, val superPrimary: Boolean, val primary: Boolean)

/** Contacts in drawer search (opt-in): what's queried, how matches rank, monograms. */
object ContactSearch {
    /** Contacts are only searched from this many characters (after trimming), like shortcuts. */
    const val MIN_QUERY_LENGTH = 2

    /** Longer queries aren't sent to the provider: nobody's name is this long. */
    const val MAX_QUERY_LENGTH = 100

    /** At most this many contact rows, as on Pixel. */
    const val MAX_RESULTS = 3

    /** How many rows to ask each provider query for before ranking our own way. */
    const val CANDIDATE_LIMIT = 20

    /** Whether [query] is searched for contacts at all. */
    fun maySearch(query: String): Boolean = query.trim().length in MIN_QUERY_LENGTH..MAX_QUERY_LENGTH

    /**
     * The contacts to show for [query], best first, at most [limit]. The provider's filter
     * already decided what matches (name parts, nicknames, numbers and so on); this only
     * orders them, ignoring case and accents: a name starting with the query, then a name
     * with a word starting with it, then a name containing it, then anything else the
     * provider matched (say, a nickname or number). Within a rank, starred contacts come
     * first, then personal before work; otherwise the provider's order is kept. A contact
     * listed twice (same profile and lookup key) shows once. Blank names are dropped.
     */
    fun rank(candidates: List<ContactCandidate>, query: String, limit: Int = MAX_RESULTS): List<ContactCandidate> {
        val q = normalizeForSearch(query.trim())
        if (q.isEmpty()) return emptyList()
        return candidates
            .asSequence()
            .filter { it.name.isNotBlank() }
            .distinctBy { it.work to it.lookupKey }
            .map { contact -> nameRank(normalizeForSearch(contact.name.trim()), q) to contact }
            .sortedWith(compareBy({ it.first }, { !it.second.starred }, { it.second.work })) // stable
            .take(limit)
            .map { it.second }
            .toList()
    }

    private fun nameRank(name: String, q: String): Int = when {
        name.startsWith(q) -> 0
        name.split(*NAME_SEPARATORS).any { it.startsWith(q) } -> 1
        name.contains(q) -> 2
        else -> 3
    }

    /**
     * The letter shown in place of a missing photo: the first letter or digit of [name],
     * upper-cased (a whole code point, so letters outside the BMP survive). Null when there
     * is none, such as a name of only symbols or emoji; a generic person icon shows then.
     */
    fun monogram(name: String, locale: Locale = Locale.getDefault()): String? {
        var i = 0
        while (i < name.length) {
            val cp = name.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) return String(Character.toChars(cp)).uppercase(locale)
            i += Character.charCount(cp)
        }
        return null
    }

    /** A stable pick among [count] monogram colours for the contact with [lookupKey]. */
    fun colorIndex(lookupKey: String, count: Int): Int = Math.floorMod(lookupKey.hashCode(), count)

    /**
     * The number call and message use for each contact: its default (super-primary) number,
     * else its primary one for that account, else the first listed. Blank numbers don't count.
     */
    fun bestNumbers(rows: List<PhoneRow>): Map<Long, String> =
        rows.asSequence()
            .filter { it.number.isNotBlank() }
            .groupBy { it.contactId }
            .mapValues { (_, numbers) ->
                (numbers.firstOrNull { it.superPrimary } ?: numbers.firstOrNull { it.primary } ?: numbers.first()).number.trim()
            }
}

/** Where a word starts in a contact name ("smi" in "Jane Smith", "ann" in "Mary-Ann"). */
private val NAME_SEPARATORS = charArrayOf(' ', '-', '.', ',', '(', ')', '\'')
