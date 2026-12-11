package art.calebstew.launcher

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.data.glance.GlanceSettings
import art.calebstew.launcher.notifications.NotificationDotsService
import art.calebstew.launcher.system.SystemActions
import art.calebstew.launcher.ui.LauncherTheme

/**
 * At a Glance's settings page ([glancePage]). Opened from *Customise At a Glance* in the
 * home menu (long-press At a Glance) or from Home settings. Changes apply to home live.
 */
class GlanceSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val glance = GlanceSettings(this)
        val actions = SystemActions(this)
        setContent {
            LauncherTheme {
                GlanceSettingsScreen(glance, actions, onBack = ::finish)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GlanceSettingsScreen(glance: GlanceSettings, actions: SystemActions, onBack: () -> Unit) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val enabled by glance.enabled.collectAsStateWithLifecycle()
    val items by glance.items.collectAsStateWithLifecycle()

    // Notification access is granted in system Settings; re-check whenever we come back.
    val context = LocalContext.current
    var hasNotificationAccess by remember { mutableStateOf(notificationAccess(context)) }
    LifecycleResumeEffect(Unit) {
        hasNotificationAccess = notificationAccess(context)
        onPauseOrDispose { }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.settings_glance)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                },
                scrollBehavior = scroll,
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            glancePage(glance, enabled, items, hasNotificationAccess, openNotificationAccess = actions::openNotificationAccessSettings)
        }
    }
}

// A binder call: a failure reads as "not allowed" rather than closing the page.
private fun notificationAccess(context: android.content.Context): Boolean =
    runCatching { NotificationDotsService.hasAccess(context) }.getOrDefault(false)
