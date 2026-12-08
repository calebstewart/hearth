package art.calebstew.launcher.ui

import android.content.ComponentName
import android.os.Process
import art.calebstew.launcher.data.AppKey
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.ShortcutKey
import art.calebstew.launcher.data.WorkspaceItem
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Which targets show at the top while something is dragged (issue #71). */
@RunWith(RobolectricTestRunner::class)
class DropTargetsTest {
    private val user = Process.myUserHandle()
    private val app = WorkspaceItem.App(AppKey(ComponentName("p", "p.Main"), user))
    private val shortcut = WorkspaceItem.Shortcut(ShortcutKey("p", "compose", user))
    private val widget = WorkspaceItem.Widget(7, ComponentName("p", "p.W"), user)
    private val folder = WorkspaceItem.Folder(1, "", listOf(app, shortcut))

    private val home = DragSource.Placed(ItemPos(Container.Home, 0, 0, 0))
    private val dock = DragSource.Placed(ItemPos(Container.Dock, 1, 0, 0))
    private val inFolder = DragSource.InFolder(ItemPos(Container.Home, 2, 0, 0), 1, 0)

    @Test
    fun `a placed app gets Remove, App info and Uninstall`() {
        val all = listOf(TopTarget.Remove, TopTarget.AppInfo, TopTarget.Uninstall)
        assertEquals(all, topTargets(app, home, canUninstall = true))
        assertEquals(all, topTargets(app, dock, canUninstall = true))
        assertEquals(all, topTargets(app, inFolder, canUninstall = true))
    }

    @Test
    fun `an app that can't be uninstalled gets no Uninstall`() {
        assertEquals(listOf(TopTarget.Remove, TopTarget.AppInfo), topTargets(app, home, canUninstall = false))
    }

    @Test
    fun `an app from the drawer or a suggestion gets Cancel in place of Remove`() {
        assertEquals(listOf(TopTarget.Cancel, TopTarget.AppInfo, TopTarget.Uninstall), topTargets(app, DragSource.New, canUninstall = true))
        assertEquals(listOf(TopTarget.Cancel, TopTarget.AppInfo), topTargets(app, DragSource.New, canUninstall = false))
    }

    @Test
    fun `shortcuts, widgets and folders only get Remove`() {
        // canUninstall is about apps; it never adds anything for the others.
        assertEquals(listOf(TopTarget.Remove), topTargets(shortcut, home, canUninstall = true))
        assertEquals(listOf(TopTarget.Remove), topTargets(shortcut, inFolder, canUninstall = true))
        assertEquals(listOf(TopTarget.Remove), topTargets(widget, home, canUninstall = true))
        assertEquals(listOf(TopTarget.Remove), topTargets(folder, dock, canUninstall = true))
    }

    @Test
    fun `a shortcut dragged out of an app's menu only gets Cancel`() {
        assertEquals(listOf(TopTarget.Cancel), topTargets(shortcut, DragSource.New, canUninstall = true))
    }

    @Test
    fun `Remove and Cancel are the same drop target`() {
        assertEquals(DropTarget.Remove, TopTarget.Remove.dropTarget)
        assertEquals(DropTarget.Remove, TopTarget.Cancel.dropTarget)
        assertEquals(DropTarget.AppInfo, TopTarget.AppInfo.dropTarget)
        assertEquals(DropTarget.Uninstall, TopTarget.Uninstall.dropTarget)
    }
}
