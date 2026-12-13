package art.calebstew.launcher.data

/*
 * Keeping pinned shortcuts on the workspace in step with their apps. Pure functions, generic
 * in the key (K), owner (O: package + user) and shortcut (S) types, so the rules can be
 * unit-tested without Android.
 */

/** What re-querying one placed shortcut found. */
sealed interface PinnedLookup<out S> {
    /** Still pinned. It may be disabled; that's for the caller to show. */
    data class Found<S>(val shortcut: S) : PinnedLookup<S>

    /** No longer pinned (the app removed it, or its data was cleared): drop it from the workspace. */
    data object Gone : PinnedLookup<Nothing>

    /**
     * The query couldn't be answered: locked or paused profile, Hearth isn't the default
     * home app, or the package is mid-update. Keep the item and what was known about it.
     */
    data object Unknown : PinnedLookup<Nothing>
}

/**
 * Look up [keys], querying each owner once.
 *
 * @param query the owner's pinned shortcuts among [ids], by id; null if the owner can't be
 *   queried right now (every key of that owner is then [PinnedLookup.Unknown]).
 */
fun <K, O, S> lookupPinned(
    keys: Collection<K>,
    ownerOf: (K) -> O,
    idOf: (K) -> String,
    query: (owner: O, ids: Set<String>) -> Map<String, S>?,
): Map<K, PinnedLookup<S>> =
    keys.groupBy(ownerOf).flatMap { (owner, ownerKeys) ->
        val found = query(owner, ownerKeys.mapTo(HashSet(), idOf))
        ownerKeys.map { key ->
            key to when {
                found == null -> PinnedLookup.Unknown
                else -> found[idOf(key)]?.let { PinnedLookup.Found(it) } ?: PinnedLookup.Gone
            }
        }
    }.toMap()

/** Known shortcuts after a lookup, and the keys found to be gone (to drop from the workspace). */
data class PinnedState<K, S>(val known: Map<K, S>, val gone: Set<K>)

/**
 * Merge [lookups] into what was [known]. Found shortcuts are updated, gone ones removed and
 * reported, unknown or not-looked-up ones keep their last known state. Entries for keys no
 * longer [placed] are forgotten.
 */
fun <K, S> mergePinned(known: Map<K, S>, placed: Set<K>, lookups: Map<K, PinnedLookup<S>>): PinnedState<K, S> {
    val next = known.filterKeys { it in placed }.toMutableMap()
    val gone = HashSet<K>()
    for ((key, lookup) in lookups) {
        if (key !in placed) continue
        when (lookup) {
            is PinnedLookup.Found -> next[key] = lookup.shortcut
            PinnedLookup.Gone -> {
                next.remove(key)
                gone += key
            }
            PinnedLookup.Unknown -> Unit
        }
    }
    return PinnedState(next, gone)
}

/**
 * Owners whose shortcuts were taken off the workspace between [before] and [after], each
 * with the ids it still has placed. A launcher's pins are set per package, as a whole
 * (`LauncherApps.pinShortcuts`), so unpinning means pinning the remaining ids. An id
 * placed twice stays pinned until both copies are gone.
 */
fun <K, O> unpinAfterChange(
    before: Collection<K>,
    after: Collection<K>,
    ownerOf: (K) -> O,
    idOf: (K) -> String,
): Map<O, Set<String>> {
    val beforeIds = before.groupBy(ownerOf).mapValues { (_, keys) -> keys.mapTo(HashSet(), idOf) }
    val afterIds = after.groupBy(ownerOf).mapValues { (_, keys) -> keys.mapTo(HashSet(), idOf) }
    return beforeIds.mapNotNull { (owner, ids) ->
        val remaining = afterIds[owner].orEmpty()
        if (ids.all { it in remaining }) null else owner to remaining
    }.toMap()
}

/**
 * The ids to pin for an app when one of its shortcuts, [id], is added to the workspace. A
 * launcher's pins are set per app as a whole, so this keeps what is pinned already: the ids
 * the system reports pinned by Hearth ([pinnedNow], null if they couldn't be read) and the
 * app's shortcuts still on the workspace ([placed]).
 */
fun idsToPin(pinnedNow: Set<String>?, placed: Set<String>, id: String): Set<String> = idsToPin(pinnedNow, placed, setOf(id))

/** [idsToPin] for several of an app's shortcuts at once, [ids]. */
fun idsToPin(pinnedNow: Set<String>?, placed: Set<String>, ids: Set<String>): Set<String> =
    pinnedNow.orEmpty() + placed + ids

/**
 * The ids to pin for an app when [ids], pinned for something that then wasn't placed after
 * all (an undo that was refused, #164), are unpinned again: as [idsToPin], what is pinned
 * now ([pinnedNow], null if unknown) and the app's shortcuts on the workspace ([placed]),
 * less [ids] unless one of them is still placed.
 */
fun idsAfterUnpin(pinnedNow: Set<String>?, placed: Set<String>, ids: Set<String>): Set<String> =
    idsToPin(pinnedNow?.minus(ids), placed, emptySet())

/**
 * The ids to pin for each owner of [keys] (shortcuts of a layout taken in from another
 * install, restored or imported, which this install never pinned), as [idsToPin]: what the
 * system reports pinned by Hearth for the owner ([pinnedNow], null if unknown), the owner's
 * shortcuts on the workspace ([placed]), and its ids among [keys].
 */
fun <K, O> repinIds(
    keys: Collection<K>,
    ownerOf: (K) -> O,
    idOf: (K) -> String,
    pinnedNow: (O) -> Set<String>?,
    placed: (O) -> Set<String>,
): Map<O, Set<String>> =
    keys.groupBy(ownerOf).mapValues { (owner, ownerKeys) -> idsToPin(pinnedNow(owner), placed(owner), ownerKeys.mapTo(HashSet(), idOf)) }

/**
 * What to do with placed shortcuts found [PinnedLookup.Gone]: [remove] them from the
 * workspace, [hold] them as placeholders, and [repin] (pin them again, then look again).
 */
data class GoneShortcuts<K>(val remove: Set<K>, val hold: Set<K>, val repin: Set<K>)

/**
 * What to do with [gone] shortcuts. Normally they go from the workspace. While a layout
 * taken in from another install (restored or imported) is [settling], they may be its
 * shortcuts, which this install never pinned, or whose apps are still being restored: they
 * stay, as placeholders, and each is pinned again ([repinIds]) unless that was already
 * tried ([repinTried]: since its app was last installed). Pinning brings back each one its
 * app still has; the rest stay placeholders until settling ends, then go as usual.
 */
fun <K> goneShortcuts(gone: Set<K>, settling: Boolean, repinTried: Set<K>): GoneShortcuts<K> =
    if (settling) GoneShortcuts(emptySet(), gone, gone - repinTried) else GoneShortcuts(gone, emptySet(), emptySet())
