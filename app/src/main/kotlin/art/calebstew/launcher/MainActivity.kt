package art.calebstew.launcher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import art.calebstew.launcher.ui.HomeEvent
import art.calebstew.launcher.ui.HomeScreen
import art.calebstew.launcher.ui.LauncherTheme
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow

class MainActivity : ComponentActivity() {
    private val vm: LauncherViewModel by viewModels()
    private val events = MutableSharedFlow<HomeEvent>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Light system-bar icons: home content sits on the wallpaper, drawer on a dark/tinted scrim.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            LauncherTheme {
                HomeScreen(vm, events)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.onHomeVisible()
    }

    override fun onStop() {
        super.onStop()
        // Coming back from an app should land on the home screen, not the drawer.
        events.tryEmit(HomeEvent.Hidden)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home pressed while already visible (activities are paused, not stopped, before
        // onNewIntent): animate back to the home screen. From another app we were stopped,
        // and onStop already reset the drawer.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)
        ) {
            events.tryEmit(HomeEvent.HomePressed)
        }
    }
}
