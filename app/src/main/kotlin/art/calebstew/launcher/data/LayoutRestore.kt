package art.calebstew.launcher.data

/**
 * Taking in a stored layout written by another install of Hearth: restored from a backup (a
 * new phone, or a reinstall) or imported from a file. Free of Android types so the rules
 * can be unit-tested.
 *
 * Two things in a stored layout only mean something to the install that wrote it:
 *  - **User serial numbers.** The main profile is mapped from its serial there ([from]) to
 *    its serial here ([to]). Other profiles (work, private space) can't be matched up, so
 *    their entries keep their serials and are left to `reconcileProfiles`: they resolve if
 *    a profile here has that serial, and are dropped once the profiles are known otherwise.
 *    An entry of another profile whose serial is this device's main profile's would turn
 *    into a main-profile item it never was, so it is given [NO_PROFILE] (and dropped).
 *  - **Widget ids.** They belong to the widget host that allocated them; here they are
 *    unknown, or another widget's. Every widget becomes a [StoredItem.PendingWidget] that
 *    keeps its place, span and provider, and the user can add it again. Widget lines this
 *    build can't read lose their id too ([WorkspaceFormat.withoutWidgetId]). The exception
 *    is a file this install exported itself: widgets still bound here keep their id.
 */
object LayoutRestore {
    /**
     * The main profile's serial in a layout that doesn't record it (written before it was
     * recorded): the system user's, which it is on phones.
     */
    const val DEFAULT_MAIN_SERIAL = 0L

    /** A serial number no profile has (`UserManager` returns it for none): never resolves. */
    const val NO_PROFILE = -1L

    /**
     * [layout] as written by an install whose main profile had serial [from] (null if not
     * recorded: [DEFAULT_MAIN_SERIAL]), for this one, whose main profile has serial [to].
     *
     * [keepWidget] says which widgets keep their id after all: only for a layout this very
     * install wrote (an import of its own export), and only widgets whose id is still bound
     * to the same provider and profile here. Every other widget becomes a placeholder.
     */
    fun adopt(layout: StoredLayout, from: Long?, to: Long, keepWidget: (StoredItem.Widget) -> Boolean = { false }): StoredLayout {
        val serials = SerialMap(from ?: DEFAULT_MAIN_SERIAL, to)
        // An id is only ever kept once: two entries must never share a widget.
        val kept = HashSet<Int>()
        val keepOnce = { widget: StoredItem.Widget -> widget.appWidgetId !in kept && keepWidget(widget) && kept.add(widget.appWidgetId) }
        return StoredLayout(
            workspace = layout.workspace.mapKeysNotNull { adoptItem(it, serials, keepOnce) },
            unplaced = layout.unplaced.map(WorkspaceFormat::withoutWidgetId),
        )
    }

    /**
     * A single profile serial, as in [adopt]: for other things stored by profile (apps hidden
     * from the drawer, [HiddenApp.adopt]). [NO_PROFILE] if it can't be any profile here.
     */
    fun adoptSerial(serial: Long, from: Long?, to: Long): Long = SerialMap(from ?: DEFAULT_MAIN_SERIAL, to)(serial)

    /** A single entry, as in [adopt]: for layouts stored in older formats. */
    fun adoptItem(item: StoredItem, from: Long?, to: Long): StoredItem =
        adoptItem(item, SerialMap(from ?: DEFAULT_MAIN_SERIAL, to)) { false }

    private fun adoptItem(item: StoredItem, serials: SerialMap, keepWidget: (StoredItem.Widget) -> Boolean): StoredItem = when (item) {
        is StoredItem.App -> item.copy(userSerial = serials(item.userSerial))
        is StoredItem.Shortcut -> item.copy(userSerial = serials(item.userSerial))
        // Asked about as written: for a layout of this install, its serials are this device's.
        is StoredItem.Widget -> if (keepWidget(item)) {
            item.copy(userSerial = serials(item.userSerial))
        } else {
            StoredItem.PendingWidget(item.provider, serials(item.userSerial))
        }
        is StoredItem.PendingWidget -> item.copy(userSerial = serials(item.userSerial))
        is StoredItem.Folder -> item.copy(children = item.children.map { adoptItem(it, serials, keepWidget) })
        is StoredItem.Opaque -> item.copy(line = WorkspaceFormat.withoutWidgetId(item.line))
    }

    // Settling: apps of a taken-in layout that aren't installed yet.

    /**
     * How long after a layout is taken in its apps may still be on their way: on a new
     * phone, Play restores apps for minutes to hours after setup.
     */
    const val SETTLE_MS = 72L * 60 * 60 * 1000

    /**
     * A layout taken in at [since] (ms since the epoch), and the packages of its items seen
     * installed since then ([packageKey]).
     */
    data class Settling(val since: Long, val seen: Set<String> = emptySet()) {
        /** Still settling at [now]: within [SETTLE_MS] of [since] (either way: the clock may have been changed). */
        fun isActive(now: Long): Boolean = now - since <= SETTLE_MS && since - now <= SETTLE_MS
    }

    /** The key of [packageName] in profile [userSerial], as kept in [Settling.seen]. */
    fun packageKey(packageName: String, userSerial: Long): String = "$packageName#$userSerial"

    /**
     * Whether an item of package [key] ([packageKey]) goes from the layout because its
     * package isn't installed, given whether it is [installed] and has an install in
     * progress ([installing]), and the [settling] of the last take-in, if any:
     *  - an installed package, or one being installed, stays;
     *  - otherwise it goes, unless a layout was taken in less than [SETTLE_MS] ago and the
     *    package hasn't been installed since: it may still be on its way (shown as missing
     *    meanwhile). One that was installed since and isn't any more was uninstalled, and
     *    goes as usual.
     */
    fun mayPrune(key: String, installed: Boolean, installing: Boolean, settling: Settling?, now: Long): Boolean = when {
        installed || installing -> false
        settling == null || !settling.isActive(now) -> true
        else -> key in settling.seen
    }

    private class SerialMap(private val from: Long, private val to: Long) {
        operator fun invoke(serial: Long): Long = when (serial) {
            from -> to
            to -> NO_PROFILE
            else -> serial
        }
    }
}
