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
 *    build can't read lose their id too ([WorkspaceFormat.withoutWidgetId]).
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
     */
    fun adopt(layout: StoredLayout, from: Long?, to: Long): StoredLayout {
        val serials = SerialMap(from ?: DEFAULT_MAIN_SERIAL, to)
        return StoredLayout(
            workspace = layout.workspace.mapKeysNotNull { adoptItem(it, serials) },
            unplaced = layout.unplaced.map(WorkspaceFormat::withoutWidgetId),
        )
    }

    /** A single entry, as in [adopt]: for layouts stored in older formats. */
    fun adoptItem(item: StoredItem, from: Long?, to: Long): StoredItem = adoptItem(item, SerialMap(from ?: DEFAULT_MAIN_SERIAL, to))

    private fun adoptItem(item: StoredItem, serials: SerialMap): StoredItem = when (item) {
        is StoredItem.App -> item.copy(userSerial = serials(item.userSerial))
        is StoredItem.Shortcut -> item.copy(userSerial = serials(item.userSerial))
        is StoredItem.Widget -> StoredItem.PendingWidget(item.provider, serials(item.userSerial))
        is StoredItem.PendingWidget -> item.copy(userSerial = serials(item.userSerial))
        is StoredItem.Folder -> item.copy(children = item.children.map { adoptItem(it, serials) })
        is StoredItem.Opaque -> item.copy(line = WorkspaceFormat.withoutWidgetId(item.line))
    }

    private class SerialMap(private val from: Long, private val to: Long) {
        operator fun invoke(serial: Long): Long = when (serial) {
            from -> to
            to -> NO_PROFILE
            else -> serial
        }
    }
}
