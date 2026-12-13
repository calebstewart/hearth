package art.calebstew.launcher

import android.Manifest
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import android.os.Bundle
import android.os.Process
import android.os.UserManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import art.calebstew.launcher.data.AppRepository
import art.calebstew.launcher.data.HiddenApp
import art.calebstew.launcher.data.ProfileKind
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.data.GridPreset
import art.calebstew.launcher.data.IconRenderer
import art.calebstew.launcher.data.IconShape
import art.calebstew.launcher.data.IconSizePreset
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.notifications.NotificationDotsService
import art.calebstew.launcher.predict.UsageHistory
import art.calebstew.launcher.system.SystemActions
import art.calebstew.launcher.ui.LauncherTheme
import art.calebstew.launcher.ui.rememberIconStyle
import art.calebstew.launcher.ui.rememberIconSize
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
    val hiddenApps by settings.hiddenApps.collectAsStateWithLifecycle()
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
                title = { Text(stringResource(R.string.home_settings)) },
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
            section(R.string.settings_home_screen)
            item(key = "grid") {
                ListItem(
                    supportingContent = {
                        Text(stringResource(R.string.settings_grid_summary))
                    },
                ) { Text(stringResource(R.string.settings_grid)) }
                FlowRow(Modifier.padding(horizontal = 16.dp)) {
                    GridPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = preset == grid,
                            onClick = { settings.setGrid(preset) },
                            label = { Text(stringResource(R.string.size_in_cells, preset.columns, preset.rows)) },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
            }
            item(key = "add-new-apps") {
                val addNewApps by settings.addNewApps.collectAsStateWithLifecycle()
                SwitchItem(
                    title = stringResource(R.string.settings_add_new_apps),
                    summary = stringResource(R.string.settings_add_new_apps_summary),
                    checked = addNewApps,
                    onChange = settings::setAddNewApps,
                )
            }
            item(key = "swipe-down") {
                SwitchItem(
                    title = stringResource(R.string.settings_swipe_down),
                    summary = stringResource(R.string.settings_swipe_down_summary),
                    checked = swipeDown,
                    onChange = settings::setSwipeDownForNotifications,
                )
            }
            if (rotationOption) {
                item(key = "rotation") {
                    val allowRotation by settings.allowRotation.collectAsStateWithLifecycle()
                    SwitchItem(
                        title = stringResource(R.string.settings_rotation),
                        summary = stringResource(R.string.settings_rotation_summary),
                        checked = allowRotation,
                        onChange = settings::setAllowRotation,
                    )
                }
            }
            item(key = "wallpaper") {
                LinkItem(stringResource(R.string.wallpaper_and_style), onClick = actions::openWallpaperPicker)
            }

            section(R.string.settings_icons)
            item(key = "icon-preview") { IconPreview(settings) }
            item(key = "themed-icons") {
                val themed by settings.themedIcons.collectAsStateWithLifecycle()
                SwitchItem(
                    title = stringResource(R.string.settings_themed_icons),
                    summary = stringResource(R.string.settings_themed_icons_summary),
                    checked = themed,
                    onChange = settings::setThemedIcons,
                )
            }
            item(key = "icon-shape") {
                val shape by settings.iconShape.collectAsStateWithLifecycle()
                ListItem(supportingContent = { Text(stringResource(R.string.settings_icon_shape_summary)) }) { Text(stringResource(R.string.settings_icon_shape)) }
                FlowRow(Modifier.padding(horizontal = 16.dp)) {
                    IconShape.entries.forEach { option ->
                        FilterChip(
                            selected = option == shape,
                            onClick = { settings.setIconShape(option) },
                            label = { Text(stringResource(option.label)) },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
            }
            item(key = "icon-size") {
                val iconSize by settings.iconSize.collectAsStateWithLifecycle()
                ListItem(supportingContent = { Text(stringResource(R.string.settings_icon_size_summary)) }) { Text(stringResource(R.string.settings_icon_size)) }
                FlowRow(Modifier.padding(horizontal = 16.dp)) {
                    IconSizePreset.entries.forEach { option ->
                        FilterChip(
                            selected = option == iconSize,
                            onClick = { settings.setIconSize(option) },
                            label = { Text(stringResource(option.label)) },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
            }
            item(key = "home-labels") {
                val homeLabels by settings.homeLabels.collectAsStateWithLifecycle()
                SwitchItem(
                    title = stringResource(R.string.settings_home_labels),
                    summary = stringResource(R.string.settings_home_labels_summary),
                    checked = homeLabels,
                    onChange = settings::setHomeLabels,
                )
            }
            item(key = "notification-dots") {
                LinkItem(
                    title = stringResource(R.string.settings_notification_dots),
                    summary = if (hasNotificationAccess) {
                        stringResource(R.string.settings_notification_dots_on)
                    } else {
                        stringResource(R.string.settings_notification_dots_off)
                    },
                    onClick = actions::openNotificationAccessSettings,
                )
            }

            glanceSection()

            section(R.string.settings_suggestions)
            item(key = "dock-suggestions") {
                SwitchItem(
                    title = stringResource(R.string.settings_dock_suggestions),
                    summary = stringResource(R.string.settings_dock_suggestions_summary),
                    checked = dockSuggestions,
                    onChange = settings::setDockSuggestions,
                )
            }
            item(key = "drawer-suggestions") {
                SwitchItem(
                    title = stringResource(R.string.settings_drawer_suggestions),
                    summary = stringResource(R.string.settings_drawer_suggestions_summary),
                    checked = drawerSuggestions,
                    onChange = settings::setDrawerSuggestions,
                )
            }
            item(key = "usage-access") {
                LinkItem(
                    title = stringResource(R.string.settings_usage_access),
                    summary = if (hasUsageAccess) {
                        stringResource(R.string.settings_usage_access_allowed)
                    } else {
                        stringResource(R.string.settings_usage_access_not_allowed)
                    },
                    onClick = actions::openUsageAccessSettings,
                )
            }
            hiddenSuggestions(blocked, settings)

            section(R.string.settings_app_drawer)
            item(key = "keyboard-on-swipe") {
                val keyboardOnSwipe by settings.keyboardOnSwipe.collectAsStateWithLifecycle()
                SwitchItem(
                    title = stringResource(R.string.settings_keyboard_on_swipe),
                    summary = stringResource(R.string.settings_keyboard_on_swipe_summary),
                    checked = keyboardOnSwipe,
                    onChange = settings::setKeyboardOnSwipe,
                )
            }
            item(key = "hidden-in-search") {
                val showHidden by settings.showHiddenInSearch.collectAsStateWithLifecycle()
                SwitchItem(
                    title = stringResource(R.string.settings_hidden_in_search),
                    summary = stringResource(R.string.settings_hidden_in_search_summary),
                    checked = showHidden,
                    onChange = settings::setShowHiddenInSearch,
                )
            }
            hiddenApps(hiddenApps, settings)

            section(R.string.settings_search)
            pillButtonSetting(settings)
            item(key = "web-suggestions") {
                val webSuggestions by settings.webSuggestions.collectAsStateWithLifecycle()
                SwitchItem(
                    title = stringResource(R.string.settings_web_suggestions),
                    summary = stringResource(R.string.settings_web_suggestions_summary),
                    checked = webSuggestions,
                    onChange = settings::setWebSuggestions,
                )
            }
            item(key = "contacts-search") { ContactsSearchItem(settings) }

            backupSection()

            section(R.string.settings_system)
            item(key = "default-home") {
                LinkItem(stringResource(R.string.settings_default_home), onClick = actions::openHomeSettings)
            }
            item(key = "about") {
                val unknown = stringResource(R.string.settings_version_unknown)
                val version = remember(unknown) {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: unknown
                }
                ListItem(supportingContent = { Text(version) }) { Text(stringResource(R.string.settings_version)) }
            }
        }
    }
}

/**
 * Contacts in drawer search (opt-in). On only while both the setting and READ_CONTACTS are:
 * turning it on asks for the permission and only switches on once it's granted. If the
 * system won't ask any more (denied for good), it opens App info instead, where contacts
 * access can be allowed: the setting stays on if access was granted there, and goes off
 * when Hearth comes back without it. It also goes off whenever access is found missing
 * (here, or on home), so the switch always shows what's stored and can be turned off.
 */
@Composable
private fun ContactsSearchItem(settings: LauncherSettings) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val enabled by settings.contactsSearch.collectAsStateWithLifecycle()

    // Contacts access can also change in system Settings; re-check whenever we come back.
    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(hasPermission()) }
    LifecycleResumeEffect(Unit) {
        granted = hasPermission()
        // Without access (revoked, or not granted in App info) the setting goes off, so it
        // can be turned on again from here and doesn't silently come back with the permission.
        if (!granted && settings.contactsSearch.value) settings.setContactsSearch(false)
        onPauseOrDispose { }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (ok) settings.setContactsSearch(true)
    }

    SwitchItem(
        title = stringResource(R.string.settings_contacts_search),
        summary = stringResource(R.string.settings_contacts_search_summary),
        checked = enabled && granted,
        onChange = { on ->
            when {
                !on -> settings.setContactsSearch(false)
                granted -> settings.setContactsSearch(true)
                // Denied for good: the system won't show the dialog again, so send them to App info.
                activity != null && settings.contactsPermissionAsked &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.READ_CONTACTS) -> {
                    settings.setContactsSearch(true)
                    openAppDetails(context)
                }
                else -> {
                    settings.contactsPermissionAsked = true
                    request.launch(Manifest.permission.READ_CONTACTS)
                }
            }
        },
    )
}

private fun LazyListScope.hiddenSuggestions(blocked: Set<String>, settings: LauncherSettings) {
    item(key = "hidden-header") {
        ListItem(
            supportingContent = {
                Text(stringResource(if (blocked.isEmpty()) R.string.settings_hidden_suggestions_none else R.string.settings_hidden_suggestions_summary))
            },
            trailingContent = if (blocked.size > 1) {
                { TextButton(onClick = settings::clearBlockedSuggestions) { Text(stringResource(R.string.settings_restore_all)) } }
            } else {
                null
            },
        ) { Text(stringResource(R.string.settings_hidden_suggestions)) }
    }
    items(blocked.sorted(), key = { "hidden:$it" }) { pkg ->
        HiddenAppItem(pkg, onRestore = { settings.unblockSuggestion(pkg) })
    }
}

@Composable
private fun HiddenAppItem(packageName: String, onRestore: () -> Unit) {
    val context = LocalContext.current
    val iconPx = with(LocalDensity.current) { 40.dp.roundToPx() }
    // A system call and an icon render: off the main thread, showing the package name meanwhile.
    val loaded by produceState<Pair<String, ImageBitmap?>>(packageName to null, packageName, iconPx) {
        withContext(Dispatchers.IO) { runCatching { appLabelAndIcon(context, packageName, iconPx) }.getOrNull() }
            ?.let { value = it }
    }
    val (label, icon) = loaded
    ListItem(
        leadingContent = {
            Box(Modifier.size(40.dp)) { icon?.let { Image(it, contentDescription = null, Modifier.size(40.dp)) } }
        },
        trailingContent = { TextButton(onClick = onRestore) { Text(stringResource(R.string.settings_restore)) } },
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

/**
 * Apps hidden from the drawer (#120), stored as [keys] ([HiddenApp.key]), each with an
 * Unhide button. Entries whose profile isn't available right now are listed too (by package
 * name), so they can still be unhidden.
 */
private fun LazyListScope.hiddenApps(keys: Set<String>, settings: LauncherSettings) {
    val apps = keys.mapNotNull(HiddenApp::parse).sortedWith(compareBy(HiddenApp::packageName, HiddenApp::userSerial))
    item(key = "hidden-apps-header") {
        ListItem(
            supportingContent = {
                Text(stringResource(if (keys.isEmpty()) R.string.settings_hidden_apps_none else R.string.settings_hidden_apps_summary))
            },
            trailingContent = if (keys.size > 1) {
                { TextButton(onClick = settings::unhideAllApps) { Text(stringResource(R.string.settings_unhide_all)) } }
            } else {
                null
            },
        ) { Text(stringResource(R.string.settings_hidden_apps)) }
    }
    items(apps, key = { "hidden-app:" + it.key }) { app ->
        HiddenFromDrawerItem(app, onUnhide = { settings.unhideApp(app) })
    }
}

/** A hidden app as looked up: [label] null if it isn't installed in a profile available now. */
private class LoadedHiddenApp(val label: String?, val icon: ImageBitmap?, val work: Boolean)

@Composable
private fun HiddenFromDrawerItem(app: HiddenApp, onUnhide: () -> Unit) {
    val context = LocalContext.current
    val iconPx = with(LocalDensity.current) { 40.dp.roundToPx() }
    // System calls and an icon render: off the main thread, showing the package name meanwhile.
    val loaded by produceState<LoadedHiddenApp?>(null, app, iconPx) {
        value = withContext(Dispatchers.IO) { runCatching { loadHiddenApp(context, app, iconPx) }.getOrNull() }
            ?: LoadedHiddenApp(null, null, work = false)
    }
    val label = loaded?.label ?: app.packageName
    val summary = when {
        loaded == null -> null
        loaded?.label == null -> stringResource(R.string.settings_hidden_app_unavailable)
        loaded?.work == true -> stringResource(R.string.settings_hidden_app_work)
        else -> null
    }
    val unhideDescription = stringResource(R.string.settings_unhide_app, label)
    ListItem(
        leadingContent = {
            Box(Modifier.size(40.dp)) { loaded?.icon?.let { Image(it, contentDescription = null, Modifier.size(40.dp)) } }
        },
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = {
            // Says which app: TalkBack reads the button on its own.
            TextButton(onClick = onUnhide, modifier = Modifier.semantics { contentDescription = unhideDescription }) {
                Text(stringResource(R.string.settings_unhide))
            }
        },
    ) { Text(label) }
}

private fun loadHiddenApp(context: android.content.Context, app: HiddenApp, iconPx: Int): LoadedHiddenApp {
    val user = context.getSystemService(UserManager::class.java).getUserForSerialNumber(app.userSerial)
        ?: return LoadedHiddenApp(null, null, work = false)
    val launcherApps = context.getSystemService(LauncherApps::class.java)
    // Personal and work profiles only: an entry whose serial is private space's here (say,
    // a work entry imported from another device) never shows a private app's name or icon.
    val kind = AppRepository.knownKindOf(launcherApps, user)
    if (kind != ProfileKind.Personal && kind != ProfileKind.Work) return LoadedHiddenApp(null, null, work = false)
    val info = launcherApps.getActivityList(app.packageName, user).firstOrNull()
        ?: return LoadedHiddenApp(null, null, work = false)
    // Badged: a work app's icon has the work badge.
    val icon = info.getBadgedIcon(context.resources.displayMetrics.densityDpi).toBitmap(iconPx, iconPx).asImageBitmap()
    return LoadedHiddenApp(info.label.toString(), icon, work = kind == ProfileKind.Work)
}

internal fun LazyListScope.section(@StringRes title: Int) {
    item(key = "section:$title") {
        Text(
            stringResource(title),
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
 * A row of real app icons rendered with the current icon settings, at the chosen size (as
 * many as fit). Apps with a monochrome layer come first, so the themed-icons switch visibly
 * does something.
 */
@Composable
private fun IconPreview(settings: LauncherSettings) {
    val context = LocalContext.current
    val style = rememberIconStyle(settings)
    val iconSize = rememberIconSize(settings)
    val px = with(LocalDensity.current) { iconSize.roundToPx() }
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
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        val fits = (maxWidth / (iconSize + PREVIEW_GAP)).toInt().coerceIn(1, PREVIEW_COUNT)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            icons.take(fits).forEach { Image(it, contentDescription = null, Modifier.size(iconSize)) }
        }
    }
}

private fun android.graphics.drawable.Drawable.hasMonochrome(): Boolean =
    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
        this is AdaptiveIconDrawable && monochrome != null

/** The least space between preview icons. */
private val PREVIEW_GAP = 8.dp
private const val PREVIEW_COUNT = 5
