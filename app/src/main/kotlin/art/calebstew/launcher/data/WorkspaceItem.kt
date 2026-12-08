package art.calebstew.launcher.data

import android.os.UserHandle

/** Identifies a shortcut pinned by another app (for example Chrome's *Add to home screen*). */
data class ShortcutKey(val packageName: String, val id: String, val user: UserHandle)

/**
 * What can be placed on the home pages or in the dock.
 *
 * Every kind takes one cell for now. Widgets (#2) will add a kind with a span of several
 * cells; the span belongs with the item's position, so [Workspace] and [WorkspaceFormat]
 * are where that will need to grow.
 */
sealed interface WorkspaceItem {
    /** Package the item belongs to: removed with it, and used for notification dots. */
    val packageName: String
    val user: UserHandle

    /** An app's launcher activity. */
    data class App(val key: AppKey) : WorkspaceItem {
        override val packageName: String get() = key.packageName
        override val user: UserHandle get() = key.user
    }

    /** A pinned shortcut from another app. */
    data class Shortcut(val key: ShortcutKey) : WorkspaceItem {
        override val packageName: String get() = key.packageName
        override val user: UserHandle get() = key.user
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
}
