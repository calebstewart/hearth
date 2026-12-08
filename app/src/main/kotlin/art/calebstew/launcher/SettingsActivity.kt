package art.calebstew.launcher

import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.data.GridPreset
import art.calebstew.launcher.data.IconRenderer
import art.calebstew.launcher.data.IconShape
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.notifications.NotificationDotsService
import art.calebstew.launcher.predict.UsageHistory
import art.calebstew.launcher.system.SystemActions
import art.calebstew.launcher.ui.LauncherTheme
import art.calebstew.launcher.ui.rememberIconStyle
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Hearth's settings. Opened from the home long-press menu ("Home settings") or the gear on
 * Hearth's App info page (APPLICATION_PREFERENCES). Changes apply to the home screen live.
 */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val settings = LauncherSettings(this)
        val actions = SystemActions(this)
        val usage = UsageHistory(this)
        setContent {
            LauncherTheme {
                SettingsScreen(settings, actions, usage, onBack = ::finish)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    settings: LauncherSettings,
    actions: SystemActions,
    usage: UsageHistory,
    onBack: () -> Unit,
) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val grid by settings.grid.collectAsStateWithLifecycle()
    val dockSuggestions by settings.dockSuggestions.collectAsStateWithLifecycle()
    val drawerSuggestions by settings.drawerSuggestions.collectAsStateWithLifecycle()
    val swipeDown by settings.swipeDownForNotifications.collectAsStateWithLifecycle()
    val blocked by settings.blockedSuggestions.collectAsStateWithLifecycle()
    // Large screens always rotate (see homeOrientation), so there's nothing to choose there.
    val rotationOption = LocalConfiguration.current.smallestScreenWidthDp < ROTATING_SMALLEST_WIDTH_DP

    // Usage access is granted in system Settings; re-check whenever we come back.
    // The same goes for notification access (notification dots).
    val context = LocalContext.current
    var hasUsageAccess by remember { mutableStateOf(usage.hasUsageAccess()) }
    var hasNotificationAccess by remember { mutableStateOf(NotificationDotsService.hasAccess(context)) }
    LifecycleResumeEffect(Unit) {
        hasUsageAccess = usage.hasUsageAccess()
        hasNotificationAccess = NotificationDotsService.hasAccess(context)
        onPauseOrDispose { }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Home settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
                scrollBehavior = scroll,
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            section("Home screen")
            item(key = "grid") {
                ListItem(
                    supportingContent = {
                        Text("Apps that no longer fit move to the nearest free spot, or are removed if the grid is full.")
                    },
                ) { Text("Grid") }
                FlowRow(Modifier.padding(horizontal = 16.dp)) {
                    GridPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = preset == grid,
                            onClick = { settings.setGrid(preset) },
                            label = { Text(preset.label) },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
            }
            item(key = "swipe-down") {
                SwitchItem(
                    title = "Swipe down for notifications",
                    summary = "Swipe down anywhere on the home screen to open the notification shade",
                    checked = swipeDown,
                    onChange = settings::setSwipeDownForNotifications,
                )
            }
            if (rotationOption) {
                item(key = "rotation") {
                    val allowRotation by settings.allowRotation.collectAsStateWithLifecycle()
                    SwitchItem(
                        title = "Allow home screen rotation",
                        summary = "When phone is rotated",
                        checked = allowRotation,
                        onChange = settings::setAllowRotation,
                    )
                }
            }
            item(key = "wallpaper") {
                LinkItem("Wallpaper & style", onClick = actions::openWallpaperPicker)
            }

            section("Icons")
            item(key = "icon-preview") { IconPreview(settings) }
            item(key = "themed-icons") {
                val themed by settings.themedIcons.collectAsStateWithLifecycle()
                SwitchItem(
                    title = "Themed icons",
                    summary = "Tint icons to match your wallpaper colours (apps that support it)",
                    checked = themed,
                    onChange = settings::setThemedIcons,
                )
            }
            item(key = "icon-shape") {
                val shape by settings.iconShape.collectAsStateWithLifecycle()
                ListItem(supportingContent = { Text("Applies to every icon, including older apps") }) { Text("Icon shape") }
                FlowRow(Modifier.padding(horizontal = 16.dp)) {
                    IconShape.entries.forEach { option ->
                        FilterChip(
                            selected = option == shape,
                            onClick = { settings.setIconShape(option) },
                            label = { Text(option.label) },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
            }
            item(key = "notification-dots") {
                LinkItem(
                    title = "Notification dots",
                    summary = if (hasNotificationAccess) {
                        "On: apps with notifications show a dot. Turn off by removing notification access."
                    } else {
                        "Off: allow notification access to show a dot on apps with notifications"
                    },
                    onClick = actions::openNotificationAccessSettings,
                )
            }

            glanceSection()

            section("Suggestions")
            item(key = "dock-suggestions") {
                SwitchItem(
                    title = "Suggestions in the dock",
                    summary = "Fill empty dock slots with suggested apps",
                    checked = dockSuggestions,
                    onChange = settings::setDockSuggestions,
                )
            }
            item(key = "drawer-suggestions") {
                SwitchItem(
                    title = "Suggestions in the app drawer",
                    summary = "Show a row of suggested apps above the app list",
                    checked = drawerSuggestions,
                    onChange = settings::setDrawerSuggestions,
                )
            }
            item(key = "usage-access") {
                LinkItem(
                    title = "Usage access",
                    summary = if (hasUsageAccess) {
                        "Allowed: suggestions learn from every app you open"
                    } else {
                        "Not allowed: suggestions only learn from apps opened from Hearth"
                    },
                    onClick = actions::openUsageAccessSettings,
                )
            }
            hiddenSuggestions(blocked, settings)

            section("System")
            item(key = "default-home") {
                LinkItem("Default home app", onClick = actions::openHomeSettings)
            }
            item(key = "about") {
                val version = remember {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
                }
                ListItem(supportingContent = { Text(version) }) { Text("Version") }
            }
        }
    }
}

private fun LazyListScope.hiddenSuggestions(blocked: Set<String>, settings: LauncherSettings) {
    item(key = "hidden-header") {
        ListItem(
            supportingContent = {
                Text(if (blocked.isEmpty()) "None. Long-press a suggestion and choose “Don't suggest app” to hide it." else "These apps are never suggested.")
            },
            trailingContent = if (blocked.size > 1) {
                { TextButton(onClick = settings::clearBlockedSuggestions) { Text("Restore all") } }
            } else {
                null
            },
        ) { Text("Hidden suggestions") }
    }
    items(blocked.sorted(), key = { "hidden:$it" }) { pkg ->
        HiddenAppItem(pkg, onRestore = { settings.unblockSuggestion(pkg) })
    }
}

@Composable
private fun HiddenAppItem(packageName: String, onRestore: () -> Unit) {
    val context = LocalContext.current
    val iconPx = with(LocalDensity.current) { 40.dp.roundToPx() }
    val (label, icon) = remember(packageName) { appLabelAndIcon(context, packageName, iconPx) }
    ListItem(
        leadingContent = {
            Box(Modifier.size(40.dp)) { icon?.let { Image(it, contentDescription = null, Modifier.size(40.dp)) } }
        },
        trailingContent = { TextButton(onClick = onRestore) { Text("Restore") } },
    ) { Text(label) }
}

private fun appLabelAndIcon(context: android.content.Context, packageName: String, iconPx: Int): Pair<String, ImageBitmap?> {
    val info = context.getSystemService(LauncherApps::class.java)
        .getActivityList(packageName, Process.myUserHandle())
        .firstOrNull()
        ?: return packageName to null
    val icon = info.getBadgedIcon(context.resources.displayMetrics.densityDpi).toBitmap(iconPx, iconPx).asImageBitmap()
    return info.label.toString() to icon
}

internal fun LazyListScope.section(title: String) {
    item(key = "section:$title") {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(PaddingValues(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp)),
        )
    }
}

@Composable
private fun SwitchItem(title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // Toggleable list item: the whole row flips the switch, with switch semantics.
    ListItem(
        checked = checked,
        onCheckedChange = onChange,
        supportingContent = { Text(summary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
    ) { Text(title) }
}

@Composable
internal fun LinkItem(title: String, summary: String? = null, onClick: () -> Unit) {
    ListItem(onClick = onClick, supportingContent = summary?.let { { Text(it) } }) { Text(title) }
}

/**
 * A row of real app icons rendered with the current icon settings. Apps with a monochrome
 * layer come first, so the themed-icons switch visibly does something.
 */
@Composable
private fun IconPreview(settings: LauncherSettings) {
    val context = LocalContext.current
    val style = rememberIconStyle(settings)
    val px = with(LocalDensity.current) { PREVIEW_ICON.roundToPx() }
    val density = LocalConfiguration.current.densityDpi
    val icons by produceState(emptyList<ImageBitmap>(), style, px, density) {
        value = withContext(Dispatchers.IO) {
            val renderer = IconRenderer(context)
            context.getSystemService(LauncherApps::class.java)
                .getActivityList(null, Process.myUserHandle())
                .filterNot { it.componentName.packageName == context.packageName }
                .map { it to it.getIcon(density) }
                .sortedWith(compareBy({ (_, icon) -> !icon.hasMonochrome() }, { (info, _) -> info.label.toString().lowercase() }))
                .take(PREVIEW_COUNT)
                .map { (info, icon) -> renderer.render(icon, info.user, px, style).asImageBitmap() }
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        icons.forEach { Image(it, contentDescription = null, Modifier.size(PREVIEW_ICON)) }
    }
}

private fun android.graphics.drawable.Drawable.hasMonochrome(): Boolean =
    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
        this is AdaptiveIconDrawable && monochrome != null

private val PREVIEW_ICON = 48.dp
private const val PREVIEW_COUNT = 5
