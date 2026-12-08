package art.calebstew.launcher.ui

import art.calebstew.launcher.data.WorkspaceItem

/** A target shown at the top of home while something is dragged, as on Pixel. */
enum class TopTarget {
    /** Takes an already-placed item off the workspace. */
    Remove,

    /** Shown in Remove's place for a new placement (from the drawer, a suggestion or an app's menu): dropping there places nothing. */
    Cancel,

    /** Opens the dragged app's details; the icon goes back to its place. */
    AppInfo,

    /** Starts the system's uninstall of the dragged app; the icon goes back to its place. */
    Uninstall,
}

/** The drop target each [TopTarget] stands for. */
val TopTarget.dropTarget: DropTarget
    get() = when (this) {
        TopTarget.Remove, TopTarget.Cancel -> DropTarget.Remove
        TopTarget.AppInfo -> DropTarget.AppInfo
        TopTarget.Uninstall -> DropTarget.Uninstall
    }

/**
 * The targets shown, left to right, while [item] is dragged from [source]. Every drag gets
 * *Remove* (or *Cancel* when nothing is placed yet). Apps also get *App info*, and *Uninstall*
 * when [canUninstall] (not a system app, and the profile allows it). Shortcuts, widgets and
 * folders only get *Remove*: they aren't apps.
 */
fun topTargets(item: WorkspaceItem, source: DragSource, canUninstall: Boolean): List<TopTarget> = buildList {
    add(if (source is DragSource.New) TopTarget.Cancel else TopTarget.Remove)
    if (item is WorkspaceItem.App) {
        add(TopTarget.AppInfo)
        if (canUninstall) add(TopTarget.Uninstall)
    }
}
