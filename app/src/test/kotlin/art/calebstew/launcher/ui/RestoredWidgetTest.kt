package art.calebstew.launcher.ui

import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.os.Process
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.R
import art.calebstew.launcher.Tile
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.UnavailableReason
import art.calebstew.launcher.data.WorkspaceItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** The *Re-add widget* placeholder of a restored widget (#103). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RestoredWidgetTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun `a tap re-adds the widget once its app is installed, without recreating home`() {
        val item = WorkspaceItem.Widget(7, ComponentName("p", "p.W"), Process.myUserHandle())
        val pos = ItemPos(Container.Home, 1, 2)
        val missing = Tile.Unavailable(item, UnavailableReason.RestoredWidget, spanX = 2, spanY = 2)
        val tile = mutableStateOf(missing)
        val reAdded = mutableListOf<ItemPos>()
        val drag = DragController(GridSize(homeColumns = 4, homeRows = 5, dockSlots = 4)) { _, _ -> false }

        rule.setContent {
            CompositionLocalProvider(
                LocalDragController provides drag,
                LocalReAddWidget provides { reAdded += it },
            ) {
                Box(Modifier.size(200.dp)) {
                    RestoredWidget(tile.value, pos, menuActions = emptyList())
                }
            }
        }

        // Its app isn't installed yet: a tap says so.
        rule.onRoot().performTouchInput { click(center) }
        rule.waitForIdle()
        assertTrue(reAdded.isEmpty())
        assertEquals(RuntimeEnvironment.getApplication().getString(R.string.restored_widget_unavailable), ShadowToast.getTextOfLatestToast())

        // The app is installed: the same placeholder (same item) now has a provider.
        tile.value = missing.copy(widget = AppWidgetProviderInfo().apply { provider = item.provider })
        rule.waitForIdle()
        rule.onRoot().performTouchInput { click(center) }
        rule.waitForIdle()
        assertEquals(listOf(pos), reAdded)
    }
}
