package art.calebstew.launcher.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.sectionAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The drawer's fast scroller ([FastScrollerBox]) under the root gesture handler
 * ([launcherGestures]), wired as home wires them: dragging along the end edge jumps the grid
 * to the letter under the finger and doesn't close the drawer; elsewhere a downward drag at
 * the top still closes it, and icons under the strip still take taps.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-mdpi")
class FastScrollerTest {
    @get:Rule val rule = createComposeRule()

    /** A1..A8, B1..B8, ... Z8: 8 apps a letter. */
    private val names = ('A'..'Z').flatMap { c -> (1..8).map { "$c$it" } }
    private val sections = names.indices
        .filter { it == 0 || names[it][0] != names[it - 1][0] }
        .map { ScrollSection(names[it].take(1), it) }

    private lateinit var grid: LazyGridState
    private lateinit var drawer: DrawerState
    private var touched = false
    private val clicked = mutableListOf<String>()

    private fun drawer() {
        rule.setContent {
            grid = rememberLazyGridState()
            drawer = rememberDrawerState()
            remember { drawer.snapTo(1f) }
            val drag = remember { DragController(GridSize(homeColumns = 4, homeRows = 4, dockSlots = 4)) { _, _ -> false } }
            CompositionLocalProvider(LocalDragController provides drag) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .launcherGestures(
                            drawer = drawer,
                            isListAtTop = { !grid.canScrollBackward },
                            isIconHeld = { drag.iconHeld || touched },
                            shadeTriggerPx = 16f,
                            onDrawerDragStart = {},
                            onShade = {},
                        ),
                ) {
                    FastScrollerBox(grid, sections, bottomPadding = 0.dp, onTouch = { touched = it }, modifier = Modifier.fillMaxSize().testTag("drawer")) {
                        LazyVerticalGrid(GridCells.Fixed(4), state = grid, modifier = Modifier.fillMaxSize()) {
                            items(names, key = { it }) { name ->
                                Text(name, Modifier.fillMaxWidth().height(80.dp).clickable { clicked += name })
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    /** Where on the track (y, px) the scroller points [fraction] of the way down. */
    private fun trackY(height: Float, fraction: Float): Float {
        val (top, thumb) = with(rule.density) { 8.dp.toPx() to 48.dp.toPx() }
        return top + thumb / 2 + fraction * (height - 2 * top - thumb)
    }

    @Test
    fun `dragging the scroller jumps to the letter and keeps the drawer open`() {
        drawer()
        // The middle of K's apps (80..87 of 208).
        val fraction = 84f / names.size
        val k = sectionAt(sections.map { it.start }, fraction, names.size)
        assertEquals("K", sections[k].label)

        rule.onNodeWithTag("drawer").performTouchInput {
            val x = width - 10f
            swipe(Offset(x, trackY(height.toFloat(), 0f)), Offset(x, trackY(height.toFloat(), fraction)), durationMillis = 400)
        }
        rule.waitForIdle()

        assertEquals(sections[k].start, grid.firstVisibleItemIndex)
        assertEquals("K1", names[grid.firstVisibleItemIndex])
        assertEquals(1f, drawer.progress)
        assertFalse("still touched after the finger lifted", touched)
    }

    @Test
    fun `back up to the top shows the first section from the very top`() {
        drawer()
        rule.onNodeWithTag("drawer").performTouchInput {
            val x = width - 10f
            swipe(Offset(x, trackY(height.toFloat(), 0.1f)), Offset(x, trackY(height.toFloat(), 0.9f)), durationMillis = 300)
        }
        rule.waitForIdle()
        assertTrue(grid.firstVisibleItemIndex > 100)

        rule.onNodeWithTag("drawer").performTouchInput {
            val x = width - 10f
            swipe(Offset(x, trackY(height.toFloat(), 0.9f)), Offset(x, 0f + trackY(height.toFloat(), 0f)), durationMillis = 300)
        }
        rule.waitForIdle()
        assertEquals(0, grid.firstVisibleItemIndex)
        assertEquals(0, grid.firstVisibleItemScrollOffset)
    }

    @Test
    fun `away from the edge, swiping down at the top still closes the drawer`() {
        drawer()
        rule.onNodeWithTag("drawer").performTouchInput {
            swipe(Offset(width / 4f, 100f), Offset(width / 4f, 400f), durationMillis = 300)
        }
        rule.waitForIdle()
        assertEquals(0, grid.firstVisibleItemIndex)
        assertTrue("drawer didn't move: ${drawer.progress}", drawer.progress < 1f)
    }

    @Test
    fun `a sideways swipe on the edge isn't the scroller's`() {
        drawer()
        rule.onNodeWithTag("drawer").performTouchInput {
            val y = trackY(height.toFloat(), 0.5f)
            swipe(Offset(width - 10f, y), Offset(width - 300f, y), durationMillis = 300)
        }
        rule.waitForIdle()
        assertEquals(0, grid.firstVisibleItemIndex)
        assertEquals(1f, drawer.progress)
        assertFalse(touched)
    }

    @Test
    fun `icons under the strip still take taps`() {
        drawer()
        // A4 is in the last column, under the strip.
        rule.onNodeWithText("A4").performTouchInput { click(Offset(width - 5f, height / 2f)) }
        rule.waitForIdle()
        assertEquals(listOf("A4"), clicked)
    }
}
