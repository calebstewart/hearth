package art.calebstew.launcher.predict

/**
 * Where suggestions show (#159): the apps filling the dock's free slots, best first, and the
 * drawer's suggestion row.
 */
data class SuggestionRows<T>(val dock: List<T>, val drawer: List<T>)

/**
 * Split one ranking snapshot between the dock and the drawer.
 *
 * [suggestions] are the apps that may be suggested, best first: hidden apps, private space
 * and apps the user said not to suggest are already left out (see `rankedSuggestions`).
 *
 * - **Dock**: with [dockSuggestions] on, the best apps not already pinned in the dock
 *   ([dockPinned], by package), one per free slot ([freeDockSlots]).
 * - **Drawer**: up to [rowLength] apps. Apps pinned in the dock are always in view on home,
 *   so the row leaves them out in every mode (#161). The user has also already seen (and
 *   passed over) the dock's suggestions on the way into the drawer, so the row skips them
 *   and shows the next best. If too few apps are left, the row is filled up with the dock's
 *   suggestions, best first, so it stays full. With dock suggestions off, or no free dock
 *   slot, that's just the top-ranked apps not pinned in the dock.
 */
fun <T> splitSuggestions(
    suggestions: List<T>,
    packageOf: (T) -> String,
    dockPinned: Set<String>,
    freeDockSlots: Int,
    dockSuggestions: Boolean,
    rowLength: Int,
): SuggestionRows<T> {
    val unpinned = suggestions.filterNot { packageOf(it) in dockPinned }
    val dock = if (dockSuggestions && freeDockSlots > 0) unpinned.take(freeDockSlots) else emptyList()
    val inDock = dock.mapTo(HashSet(), packageOf)
    val (seen, next) = unpinned.partition { packageOf(it) in inDock }
    return SuggestionRows(dock, (next + seen).take(rowLength.coerceAtLeast(0)))
}
