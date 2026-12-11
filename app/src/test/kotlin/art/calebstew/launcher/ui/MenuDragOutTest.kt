package art.calebstew.launcher.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Shortcuts dragged out of a long-press menu ([dragOutOfMenu]) in a menu taller than its
 * space, as with many notifications or a large font (#110): a vertical swipe on a row
 * scrolls the menu; a sideways one, or any after holding, drags the shortcut out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MenuDragOutTest {
    @get:Rule val rule = createComposeRule()

    private val started = mutableListOf<Int>()
    private val clicked = mutableListOf<Int>()
    private val ended = mutableListOf<Int>()
    private lateinit var scroll: ScrollState

    private fun menu(rows: Int = ROWS) {
        rule.setContent {
            scroll = rememberScrollState()
            Column(Modifier.height(200.dp).verticalScroll(scroll)) {
                repeat(rows) { i ->
                    Text(
                        "Shortcut $i",
                        Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .dragOutOfMenu(
                                key = i,
                                onArmed = {},
                                onDragStart = { started += i },
                                onDrag = {},
                                onDragEnd = { ended += i },
                                onGestureEnd = {},
                            )
                            .clickable { clicked += i },
                    )
                }
            }
        }
    }

    @Test
    fun verticalSwipeScrollsTheMenu() {
        menu()
        rule.onNodeWithText("Shortcut 2").performTouchInput { swipeUp() }
        rule.waitForIdle()

        assertTrue("didn't scroll", scroll.value > 0)
        assertEquals(emptyList<Int>(), started)
        assertEquals(emptyList<Int>(), clicked)
    }

    @Test
    fun verticalMoveOnAShortMenuNeitherDragsNorClicks() {
        // Nothing to scroll: the move is still left to the menu, and isn't a tap either.
        menu(rows = 2)
        rule.onNodeWithText("Shortcut 0").performTouchInput {
            down(center)
            moveBy(Offset(0f, -(viewConfiguration.touchSlop + 10f)))
            up()
        }
        rule.waitForIdle()

        assertEquals(emptyList<Int>(), started)
        assertEquals(emptyList<Int>(), clicked)
    }

    @Test
    fun sidewaysSwipeDragsTheShortcutOut() {
        menu()
        rule.onNodeWithText("Shortcut 1").performTouchInput { swipeLeft() }
        rule.waitForIdle()

        assertEquals(listOf(1), started)
        assertEquals(listOf(1), ended)
        assertEquals(0, scroll.value)
        assertEquals(emptyList<Int>(), clicked)
    }

    @Test
    fun heldThenMovedDownDragsTheShortcutOut() {
        menu()
        rule.onNodeWithText("Shortcut 1").performTouchInput {
            down(center)
            moveBy(Offset.Zero, delayMillis = viewConfiguration.longPressTimeoutMillis + 100)
            moveBy(Offset(0f, 150f))
            moveBy(Offset(0f, 150f))
            up()
        }
        rule.waitForIdle()

        assertEquals(listOf(1), started)
        assertEquals(listOf(1), ended)
        assertEquals(0, scroll.value)
        assertEquals(emptyList<Int>(), clicked)
    }

    private companion object {
        const val ROWS = 8
    }
}
