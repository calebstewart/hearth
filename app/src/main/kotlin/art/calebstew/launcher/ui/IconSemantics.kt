package art.calebstew.launcher.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics

/**
 * Whether an accessibility service (TalkBack, Switch Access, ...) is on. Icons only load
 * what just a screen reader needs (an app's shortcuts, as actions) while it is.
 */
val LocalAccessibilityOn = staticCompositionLocalOf { false }

/** [LocalAccessibilityOn]'s value, kept up to date as services are turned on and off. */
@Composable
internal fun rememberAccessibilityOn(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { runCatching { context.getSystemService(AccessibilityManager::class.java) }.getOrNull() }
    var on by remember(manager) { mutableStateOf(manager?.isEnabled == true) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.AccessibilityStateChangeListener { on = it }
        manager?.addAccessibilityStateChangeListener(listener)
        on = manager?.isEnabled == true
        onDispose { manager?.removeAccessibilityStateChangeListener(listener) }
    }
    return on
}

/**
 * An icon (its image and label) as one screen-reader stop: read as [description], activated
 * with [click] (what a tap does), long-pressed with [longClick] (its menu), and with
 * [actions] for what its long-press menu and dragging offer.
 *
 * Semantics only: taps, long-presses and drags still go through [iconGestures], untouched.
 */
internal fun Modifier.iconSemantics(
    description: String,
    clickLabel: String?,
    click: () -> Unit,
    longClickLabel: String,
    longClick: () -> Unit,
    actions: List<CustomAccessibilityAction>,
): Modifier = semantics(mergeDescendants = true) {
    contentDescription = description
    onClick(label = clickLabel) { click(); true }
    onLongClick(label = longClickLabel) { longClick(); true }
    if (actions.isNotEmpty()) customActions = actions
}

/** [menuActions], the entries of an icon's long-press menu, as accessibility actions. */
@Composable
internal fun menuAccessibilityActions(menuActions: List<IconMenuAction>): List<CustomAccessibilityAction> =
    menuActions.map { action -> CustomAccessibilityAction(stringResource(action.label)) { action.onClick(); true } }
