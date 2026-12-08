package art.calebstew.launcher.safemode

import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.PlacedItem
import art.calebstew.launcher.data.StoredItem
import art.calebstew.launcher.data.Workspace
import art.calebstew.launcher.data.WorkspaceFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeModeLayoutTest {
    @Test
    fun `resetting home pages keeps only the dock, dropping unreadable lines`() {
        val dock = PlacedItem<StoredItem>(StoredItem.App("a/.Dock", 0), ItemPos(Container.Dock, 0))
        val home = PlacedItem<StoredItem>(StoredItem.App("a/.Home", 0), ItemPos(Container.Home, 1, 2, page = 1))
        val text = WorkspaceFormat.encode(Workspace(listOf(home, dock)), unplaced = listOf("not json"))
        val kept = SafeModeLayout.dockOnly(text)
        assertEquals(listOf(dock), WorkspaceFormat.decode(kept, WorkspaceFormat.CURRENT).workspace.items)
        assertEquals(emptyList<String>(), WorkspaceFormat.decode(kept, WorkspaceFormat.CURRENT).unplaced)
    }

    @Test
    fun `a reset replaces the backup only when that loses nothing`() {
        assertFalse("no backup yet", SafeModeLayout.keepsBackup("a\nb", null))
        assertTrue("dock-only after reset pages", SafeModeLayout.keepsBackup("b", "a\nb"))
        assertTrue("empty after reset all", SafeModeLayout.keepsBackup("", "a\nb"))
        assertFalse("changed since", SafeModeLayout.keepsBackup("a\nc", "a\nb"))
    }

    @Test
    fun `the keys are LauncherPrefs' current layout key and a separate backup`() {
        assertEquals("workspace_v3", SafeModeLayout.KEY_LAYOUT)
        assertEquals("workspace_v3_backup", SafeModeLayout.KEY_BACKUP)
    }
}
