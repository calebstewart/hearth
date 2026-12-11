package art.calebstew.launcher.data

import android.content.ComponentName
import android.os.UserHandle

/** Identifies a shortcut pinned by another app (for example Chrome's *Add to home screen*). */
data class ShortcutKey(val packageName: String, val id: String, val user: UserHandle)

/**
 * What can be placed on the home pages or in the dock.
 *
 * Apps, shortcuts and folders take one cell; widgets cover several. A widget's span belongs
 * with its placement ([PlacedItem.span]), not here: resizing it doesn't change what it is.
 * Entries this build can't read carry their span with them ([Spanned]).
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
     * A folder of apps and shortcuts, in [children] order. One level deep: [children] are
     * [App]s, [Shortcut]s, or [Unresolved] entries (of either, or of something this build
     * can't read), never folders or widgets. [name] is the user's; empty means unnamed
     * (shown as "Folder"). [id] identifies it while it moves; unique within the layout. A
     * folder holds at least two items: with one left it turns back into that item
     * ([collapseFolders]).
     */
    data class Folder(val id: Long, val name: String, val children: List<WorkspaceItem>) : WorkspaceItem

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
     * A widget to add again: its place and [provider] (a flattened `ComponentName`) came from
     * another device or install (a restored backup or an imported layout, see
     * [LayoutRestore]), but not its id, since widget ids belong to the widget host that
     * allocated them. It never resolves: it stays a [WorkspaceItem.Unresolved] placeholder
     * offering *Re-add widget* until the user re-adds or removes it, or its profile is gone.
     * Its span is the placement's, as for [Widget].
     */
    data class PendingWidget(val provider: String, val userSerial: Long) : StoredItem

    /**
     * A folder ([WorkspaceItem.Folder]). An item in it that this build can't read is an
     * [Opaque] whose line is `{"item": <the item as stored>}`: it is written back unchanged,
     * and if the folder collapses around it, it becomes an ordinary unreadable line.
     */
    data class Folder(val id: Long, val name: String, val children: List<StoredItem>) : StoredItem

    /**
     * A stored line with a valid position whose item this build can't read: an unknown kind
     * (a newer version's widget, say) or values it doesn't accept. [line] is kept verbatim
     * and written back unchanged while the item stays where it was (see
     * [WorkspaceFormat.encode]). [spanX] and [spanY] come from the line's optional
     * `spanX`/`spanY` fields (1 when absent), so a multi-cell item keeps its whole footprint.
     */
    data class Opaque(val line: String, override val spanX: Int = 1, override val spanY: Int = 1) : StoredItem, Spanned
}

/**
 * Whether this entry may be in the dock, which only takes icons: not a widget, a widget to
 * add again, or an unreadable widget line, nor an unreadable entry bigger than one cell. In
 * the dock a widget can't be shown, moved or removed, and its line isn't read back.
 */
val StoredItem.mayDock: Boolean
    get() = when (this) {
        is StoredItem.Widget, is StoredItem.PendingWidget -> false
        is StoredItem.Opaque -> spanX <= 1 && spanY <= 1 && !WorkspaceFormat.isWidgetLine(line)
        is StoredItem.App, is StoredItem.Shortcut, is StoredItem.Folder -> true
    }

/** Whether this item may be in the dock ([StoredItem.mayDock]): anything but a widget, resolved or not. */
val WorkspaceItem.mayDock: Boolean
    get() = when (this) {
        is WorkspaceItem.Widget -> false
        is WorkspaceItem.Unresolved -> stored.mayDock
        is WorkspaceItem.App, is WorkspaceItem.Shortcut, is WorkspaceItem.Folder -> true
    }

/** The user profile a stored entry belongs to, or null if that can't be told ([StoredItem.Opaque]). */
val StoredItem.userSerial: Long?
    get() = when (this) {
        is StoredItem.App -> userSerial
        is StoredItem.Shortcut -> userSerial
        is StoredItem.Widget -> userSerial
        is StoredItem.PendingWidget -> userSerial
        is StoredItem.Folder, is StoredItem.Opaque -> null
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
 * Items in folders follow the same rules; a folder left with one item becomes that item
 * ([collapseFolders]).
 *
 * @param unresolved the stored entry of an unresolved key, or null for a resolved one.
 * @param resolve the key for a stored entry, or null if it still can't be resolved.
 */
fun <K> Workspace<K>.reconcileProfiles(
    liveSerials: Set<Long>,
    unresolved: (K) -> StoredItem?,
    resolve: (StoredItem) -> K?,
    isRemoved: (K) -> Boolean,
    folders: FolderRules<K> = noFolders(),
): Workspace<K> = mapDeep(folders) { key ->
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
 * placeholder shows gives two copies once the placeholder resolves. An item in a folder
 * counts as placed in the folder's container.
 *
 * @param unresolved the stored entry of an unresolved key, or null for a resolved one.
 */
fun <K> Workspace<K>.holds(
    key: K,
    stored: StoredItem,
    container: Container? = null,
    folders: FolderRules<K> = noFolders(),
    unresolved: (K) -> StoredItem?,
): Boolean = entries(folders).any { entry ->
    (container == null || entry.container == container) &&
        (entry.key == key || unresolved(entry.key)?.isSameItem(stored) == true)
}

/**
 * Whether going from this layout to [after] puts a second copy of something in the dock:
 * an item is in the dock more than once in [after], and more often than before. Items in
 * dock folders count as in the dock, and unresolved entries as the item they will turn
 * into ([FolderRules.isSame]).
 *
 * Checking the outcome rather than the gesture covers every way a copy can get there: a new
 * item from the drawer or a suggestion (even dropped onto its own slot), a home copy moved
 * into the dock (unless it swaps with the dock's own copy, which leaves one in each), a
 * stale drag origin (dropped as a new item), an item dragged out of a home folder, a folder
 * whose items are already in the dock, and an item added to a dock folder or made into a
 * folder with a dock item. Moves within the dock and drops at home never add one.
 */
fun <K> Workspace<K>.addsDockDuplicate(after: Workspace<K>, folders: FolderRules<K>): Boolean {
    val docked = after.entries(folders).filter { it.container == Container.Dock }.map { it.key }
    if (docked.size < 2) return false
    val before = entries(folders).filter { it.container == Container.Dock }.map { it.key }
    return docked.any { key ->
        val copies = docked.count { folders.isSame(it, key) }
        copies > 1 && copies > before.count { folders.isSame(it, key) }
    }
}
