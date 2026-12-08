package art.calebstew.launcher.data

import android.content.ComponentName
import android.os.UserHandle

/** Identifies a shortcut pinned by another app (for example Chrome's *Add to home screen*). */
data class ShortcutKey(val packageName: String, val id: String, val user: UserHandle)

/**
 * What can be placed on the home pages or in the dock.
 *
 * Apps and shortcuts take one cell; widgets cover several. A widget's span belongs with its
 * placement ([PlacedItem.span]), not here: resizing it doesn't change what it is. Entries
 * this build can't read carry their span with them ([Spanned]).
 */
sealed interface WorkspaceItem {
    /** An item this build understands, in a profile that exists. */
    sealed interface Resolved : WorkspaceItem {
        /** Package the item belongs to: removed with it, and used for notification dots. */
        val packageName: String
        val user: UserHandle
    }

    /** An app's launcher activity. */
    data class App(val key: AppKey) : Resolved {
        override val packageName: String get() = key.packageName
        override val user: UserHandle get() = key.user
    }

    /** A pinned shortcut from another app. */
    data class Shortcut(val key: ShortcutKey) : Resolved {
        override val packageName: String get() = key.packageName
        override val user: UserHandle get() = key.user
    }

    /**
     * An app widget. [appWidgetId] is allocated from Hearth's `AppWidgetHost` and bound to
     * [provider] in [user]'s profile; the id is what identifies it. [provider] is kept so the
     * widget goes when its app is uninstalled.
     */
    data class Widget(val appWidgetId: Int, val provider: ComponentName, override val user: UserHandle) : Resolved {
        override val packageName: String get() = provider.packageName
    }

    /**
     * A stored entry that can't be interpreted right now: its user profile doesn't resolve
     * (e.g. briefly unavailable at startup), or it is of a kind this build doesn't know (e.g.
     * written by a newer version). It is kept as stored, written back on save, keeps its
     * cells occupied, and shows as a placeholder. See [reconcileProfiles] for when it goes.
     */
    data class Unresolved(val stored: StoredItem) : WorkspaceItem, Spanned {
        override val spanX: Int get() = (stored as? Spanned)?.spanX ?: 1
        override val spanY: Int get() = (stored as? Spanned)?.spanY ?: 1
    }
}

/**
 * A workspace item as it is stored: plain values only (user profiles as serial numbers),
 * so the stored format and its migrations can be unit-tested without Android.
 */
sealed interface StoredItem {
    /** [component] is a flattened `ComponentName` ("package/class"). */
    data class App(val component: String, val userSerial: Long) : StoredItem

    data class Shortcut(val packageName: String, val id: String, val userSerial: Long) : StoredItem

    /** [provider] is a flattened `ComponentName`. Its span is the placement's ([PlacedItem.span]). */
    data class Widget(val appWidgetId: Int, val provider: String, val userSerial: Long) : StoredItem

    /**
     * A stored line with a valid position whose item this build can't read: an unknown kind
     * (a newer version's widget, say) or values it doesn't accept. [line] is kept verbatim
     * and written back unchanged while the item stays where it was (see
     * [WorkspaceFormat.encode]). [spanX] and [spanY] come from the line's optional
     * `spanX`/`spanY` fields (1 when absent), so a multi-cell item keeps its whole footprint.
     */
    data class Opaque(val line: String, override val spanX: Int = 1, override val spanY: Int = 1) : StoredItem, Spanned
}

/** The user profile a stored entry belongs to, or null if that can't be told ([StoredItem.Opaque]). */
val StoredItem.userSerial: Long?
    get() = when (this) {
        is StoredItem.App -> userSerial
        is StoredItem.Shortcut -> userSerial
        is StoredItem.Widget -> userSerial
        is StoredItem.Opaque -> null
    }

/**
 * Bring a layout up to date with the user's profiles, once they are known (the app list has
 * loaded, or a profile was added or removed):
 *  - an unresolved entry whose profile now resolves becomes a normal item again, even if
 *    that profile isn't among [liveSerials] (a hidden profile may be left out of the lists);
 *  - an unresolved entry that still doesn't resolve and whose profile isn't among
 *    [liveSerials] is dropped: that profile was removed. Entries that don't say whose they
 *    are ([StoredItem.Opaque]) are kept;
 *  - a resolved item for which [isRemoved] is true (its profile is gone) is dropped;
 *  - everything else is unchanged.
 *
 * @param unresolved the stored entry of an unresolved key, or null for a resolved one.
 * @param resolve the key for a stored entry, or null if it still can't be resolved.
 */
fun <K> Workspace<K>.reconcileProfiles(
    liveSerials: Set<Long>,
    unresolved: (K) -> StoredItem?,
    resolve: (StoredItem) -> K?,
    isRemoved: (K) -> Boolean,
): Workspace<K> = mapKeysNotNull { key ->
    val stored = unresolved(key)
    when {
        stored == null -> key.takeUnless(isRemoved)
        // Resolve first: an entry is dropped only when its profile neither resolves nor is listed.
        else -> resolve(stored) ?: key.takeUnless { stored.userSerial.let { it != null && it !in liveSerials } }
    }
}

/**
 * Whether two stored entries are the same item: the same app activity (whether its component
 * was written in full or in short form) or the same shortcut, in the same profile. Widgets
 * match only with the same id; unreadable entries never match anything.
 */
fun StoredItem.isSameItem(other: StoredItem): Boolean = when {
    this is StoredItem.Opaque || other is StoredItem.Opaque -> false
    this is StoredItem.App && other is StoredItem.App ->
        userSerial == other.userSerial && normalizeComponent(component) == normalizeComponent(other.component)
    else -> this == other
}

/** `pkg/.Cls` → `pkg/pkg.Cls`, as `ComponentName.unflattenFromString` reads it. */
internal fun normalizeComponent(flat: String): String {
    val pkg = flat.substringBefore('/')
    val cls = flat.substringAfter('/', "")
    return if (cls.startsWith('.')) "$pkg/$pkg$cls" else flat
}

/**
 * Whether [key] is already placed (in [container], or anywhere if null), counting an
 * unresolved entry that will turn into it once it resolves (its profile wasn't available
 * at start-up, say): one stored as [stored]. Without that, adding the item again while its
 * placeholder shows gives two copies once the placeholder resolves.
 *
 * @param unresolved the stored entry of an unresolved key, or null for a resolved one.
 */
fun <K> Workspace<K>.holds(
    key: K,
    stored: StoredItem,
    container: Container? = null,
    unresolved: (K) -> StoredItem?,
): Boolean = items.any { placed ->
    (container == null || placed.pos.container == container) &&
        (placed.key == key || unresolved(placed.key)?.isSameItem(stored) == true)
}

/**
 * Whether dropping [key] at [to] would put a second copy of it in the dock, counting
 * unresolved entries that will turn into it ([holds]):
 *  - a new item ([from] is null: dragged from the drawer or a suggestion; or a [from] that
 *    doesn't hold [key], which [Workspace.drop] also treats as new) dropped into the dock
 *    while it is already there, even onto its own slot;
 *  - a home copy moved into the dock while the dock holds it at any other slot. Dropped onto
 *    the dock's own copy it is allowed: [Workspace.drop] swaps the two, leaving one copy in
 *    the dock and one at home.
 *
 * Moves within the dock, and drops onto home, never add a dock copy and are never refused.
 */
fun <K> Workspace<K>.wouldDuplicateInDock(
    key: K,
    stored: StoredItem,
    from: ItemPos?,
    to: ItemPos,
    unresolved: (K) -> StoredItem?,
): Boolean {
    if (to.container != Container.Dock) return false
    val source = from?.let { f -> items.firstOrNull { it.pos == f && it.key == key } }
        ?: return holds(key, stored, Container.Dock, unresolved)
    if (source.pos.container == Container.Dock) return false
    // Only a swap with that very copy keeps the dock at one. Workspace.drop swaps only items
    // of the same span; otherwise it would put the home copy in a free slot beside it.
    return inContainer(Container.Dock).any { placed ->
        (placed.key == key || unresolved(placed.key)?.isSameItem(stored) == true) &&
            (placed.pos != to || placed.span != source.span)
    }
}
