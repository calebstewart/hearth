package art.calebstew.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.first

/**
 * Tells every long-press menu and dialog on home to close: Home pressed, home left for
 * another app, or something placed that home shows (#110). Each one keeps its own open
 * state, so rather than reaching into them, [dismissAll] bumps a counter they watch
 * ([DismissOnHome]).
 */
@Stable
class OverlayDismissal {
    var generation by mutableIntStateOf(0)
        private set

    fun dismissAll() {
        generation++
    }
}

val LocalOverlayDismissal = staticCompositionLocalOf { OverlayDismissal() }

/**
 * Calls [onDismiss] once [OverlayDismissal.dismissAll] is called after this enters the
 * composition. Call it from inside the `if (open)` that shows a menu or dialog.
 */
@Composable
fun DismissOnHome(onDismiss: () -> Unit) {
    val dismissal = LocalOverlayDismissal.current
    // Read without observing, so the owner isn't recomposed by the counter itself.
    val openedAt = remember(dismissal) { Snapshot.withoutReadObservation { dismissal.generation } }
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(dismissal, openedAt) {
        snapshotFlow { dismissal.generation }.first { it != openedAt }
        dismiss()
    }
}
