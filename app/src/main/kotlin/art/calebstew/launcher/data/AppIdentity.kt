package art.calebstew.launcher.data

/**
 * Keeping placed apps pointing at an activity that exists (#107). A placed app is one
 * launcher activity of a package; an update can rename that activity, and apps that let the
 * user pick their icon switch between activity-aliases. The package is still installed, so
 * its entries aren't pruned, but the activity they name is gone. As Launcher3 does
 * (`PackageUpdatedTask`), such an entry is pointed at the package's launcher activity
 * instead. Free of Android types so the rules can be unit-tested.
 */
object AppIdentity {
    /**
     * One launcher activity of a package, as listed now: its fully qualified [className],
     * and for an activity-alias, the activity it stands for ([targetClass]; null otherwise).
     */
    data class LauncherActivity(val className: String, val targetClass: String? = null)

    /**
     * The launcher activity to use instead of the vanished [staleClass], from those its
     * package lists now ([activities], in the drawer's order: by label). Null if it lists none.
     *  - With one, that one.
     *  - With several, an alias of the vanished activity (the app now shows it through an
     *    alias), else the first: as with Launcher3, which takes the package's first launch
     *    activity.
     */
    fun replacementFor(staleClass: String, activities: List<LauncherActivity>): LauncherActivity? = when (activities.size) {
        0 -> null
        1 -> activities.single()
        else -> activities.firstOrNull { it.targetClass == staleClass } ?: activities.first()
    }

    /**
     * What a stored app entry should become, or null if it stays as it is: it does when its
     * package isn't listed in its profile ([listed] has no entry for it: uninstalled, its
     * profile paused or not listed, or it can't be told), or when the activity it names is
     * still listed. [listed] is keyed by package name and profile serial.
     */
    fun replacement(stale: StoredItem.App, listed: Map<Pair<String, Long>, List<LauncherActivity>>): StoredItem.App? =
        pick(stale, listed)?.key

    /**
     * As [replacement], and whether the pick is a guess ([Pick.sure] false): the package
     * lists several launcher activities and none is an alias of the vanished one, so the
     * first was taken. A guess may be another entry point of the app (its "Contacts" for a
     * vanished "Phone"), so it must never cost the user an icon: [replaceStale] leaves such
     * an entry as it is rather than remove it as a copy.
     */
    fun pick(stale: StoredItem.App, listed: Map<Pair<String, Long>, List<LauncherActivity>>): Pick<StoredItem.App>? {
        val flat = normalizeComponent(stale.component)
        val pkg = flat.substringBefore('/')
        val cls = flat.substringAfter('/', "")
        if (pkg.isEmpty() || cls.isEmpty()) return null
        val activities = listed[pkg to stale.userSerial]?.takeIf { it.isNotEmpty() } ?: return null
        if (activities.any { it.className == cls }) return null
        val pick = replacementFor(cls, activities) ?: return null
        val sure = activities.size == 1 || pick.targetClass == cls
        return Pick(StoredItem.App("$pkg/${pick.className}", stale.userSerial), sure)
    }

    /** What a stale entry becomes ([key]), and whether that is certain rather than a guess ([sure]). */
    data class Pick<out K>(val key: K, val sure: Boolean = true)
}

/**
 * The layout with each item for which [replacement] gives a new key (in folders too)
 * changed to it, without ever adding a copy: if the new key is already there
 * ([FolderRules.isSame]), the stale item is removed instead, or, if the new key is only a
 * guess ([AppIdentity.Pick.sure] false), left as it is (a placeholder the user can deal
 * with: a guess must never cost an icon). "There" is the dock for an item
 * in the dock (in a dock folder or not: the dock holds each item once), the same folder for
 * an item in a home folder, and the home pages' own cells for an item placed on home.
 * Stale items are handled in layout order, so two that become the same item leave one.
 * Items keep their place; a folder left with one item becomes that item ([collapseFolders]).
 * Returns this layout itself if nothing changes.
 */
fun <K> Workspace<K>.replaceStale(folders: FolderRules<K>, replacement: (K) -> AppIdentity.Pick<K>?): Workspace<K> {
    // Where an entry looks for copies: see above.
    fun scope(entry: LayoutEntry<K>): Any = when {
        entry.container == Container.Dock -> Container.Dock
        entry.index != null -> entry.pos
        else -> Container.Home
    }
    val entries = entries(folders)
    val replacements = entries.associateWith { replacement(it.key) }
    if (replacements.values.all { it == null }) return this
    // What each scope holds: first the items that stay as they are.
    val held = HashMap<Any, MutableList<K>>()
    entries.filter { replacements[it] == null }.forEach { held.getOrPut(scope(it)) { ArrayList() } += it.key }
    // Then the stale ones, in order: each becomes its replacement, unless that is there already.
    val outcome = HashMap<Pair<ItemPos, Int?>, K?>()
    entries.forEach { entry ->
        val (next, sure) = replacements[entry] ?: return@forEach
        val there = held.getOrPut(scope(entry)) { ArrayList() }
        outcome[entry.pos to entry.index] = when {
            there.none { folders.isSame(it, next) } -> next.also { there += it }
            sure -> null
            else -> entry.key.also { there += it }
        }
    }
    fun keyOf(pos: ItemPos, index: Int?, key: K): K? = if ((pos to index) in outcome) outcome[pos to index] else key
    return Workspace(
        items.mapNotNull { placed ->
            val children = folders.childrenOf(placed.key)
                ?: return@mapNotNull keyOf(placed.pos, null, placed.key)?.let { placed.copy(key = it) }
            val kept = children.mapIndexedNotNull { i, child -> keyOf(placed.pos, i, child) }
            if (kept == children) placed else placed.copy(key = folders.withChildren(placed.key, kept))
        },
    ).collapseFolders(folders)
}
