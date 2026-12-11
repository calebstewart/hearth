package art.calebstew.launcher

import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.os.UserManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.data.AppRepository
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.data.PillApp
import art.calebstew.launcher.data.PillButton
import art.calebstew.launcher.data.ProfileKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Settings > Search > *Search bar button* (#126): what the button at the end of the search
 * pill does. Choosing *App* asks which app (personal and work apps only, never private
 * space); with an app chosen, a row shows it with a *Change* button.
 */
internal fun LazyListScope.pillButtonSetting(settings: LauncherSettings) {
    item(key = "pill-button") { PillButtonSetting(settings) }
}

@Composable
private fun PillButtonSetting(settings: LauncherSettings) {
    val choice by settings.pillButton.collectAsStateWithLifecycle()
    val appKey by settings.pillApp.collectAsStateWithLifecycle()
    val stored = remember(appKey) { PillApp.parse(appKey) }
    var picking by remember { mutableStateOf(false) }

    ListItem(supportingContent = { Text(stringResource(R.string.settings_pill_button_summary)) }) {
        Text(stringResource(R.string.settings_pill_button))
    }
    FlowRow(Modifier.padding(horizontal = 16.dp)) {
        PillButton.entries.forEach { option ->
            FilterChip(
                selected = option == choice,
                onClick = {
                    when {
                        option != PillButton.App -> settings.setPillButton(option)
                        // Back to the app chosen before; with none yet (or already on it), choose one.
                        stored != null && choice != PillButton.App -> settings.setPillButton(PillButton.App)
                        else -> picking = true
                    }
                },
                label = { Text(stringResource(option.label)) },
                modifier = Modifier.padding(end = 8.dp),
            )
        }
    }
    if (choice == PillButton.App && stored != null) ChosenAppItem(stored, onChange = { picking = true })
    if (picking) {
        AppPickerDialog(
            onPick = { app ->
                picking = false
                settings.setPillApp(app)
            },
            onDismiss = { picking = false },
        )
    }
}

/** A personal or work app that may be chosen. */
private class PickableApp(val app: PillApp, val info: LauncherActivityInfo, val label: String, val work: Boolean)

@Composable
private fun ChosenAppItem(app: PillApp, onChange: () -> Unit) {
    val context = LocalContext.current
    val iconPx = with(LocalDensity.current) { ICON.roundToPx() }
    // System calls and an icon render: off the main thread.
    // Outer null: still looking (so "not installed" doesn't flash up first); inner: not found.
    val loaded by produceState<Result<Pair<PickableApp, ImageBitmap?>?>?>(null, app, iconPx) {
        value = Result.success(
            withContext(Dispatchers.IO) {
                runCatching { findApp(context, app)?.let { it to icon(context, it.info, iconPx) } }.getOrNull()
            },
        )
    }
    val found = loaded?.getOrNull()
    val looking = loaded == null
    val changeDescription = stringResource(R.string.settings_pill_app_change_description)
    ListItem(
        leadingContent = { Box(Modifier.size(ICON)) { found?.second?.let { Image(it, contentDescription = null, Modifier.size(ICON)) } } },
        supportingContent = {
            Text(
                when {
                    looking -> ""
                    found == null -> stringResource(R.string.settings_pill_app_unavailable)
                    found.first.work -> stringResource(R.string.settings_pill_app_work)
                    else -> stringResource(R.string.settings_pill_app)
                },
            )
        },
        trailingContent = {
            TextButton(onClick = onChange, modifier = Modifier.semantics { contentDescription = changeDescription }) {
                Text(stringResource(R.string.settings_pill_app_change))
            }
        },
    ) { Text(found?.first?.label ?: app.component.packageName) }
}

@Composable
private fun AppPickerDialog(onPick: (PillApp) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val apps by produceState<List<PickableApp>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { pickableApps(context) }.getOrDefault(emptyList()) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_pill_app_choose)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                items(apps.orEmpty(), key = { it.app.key }) { app -> PickerRow(app, onClick = { onPick(app.app) }) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PickerRow(app: PickableApp, onClick: () -> Unit) {
    val context = LocalContext.current
    val iconPx = with(LocalDensity.current) { ICON.roundToPx() }
    // Each row's icon as it scrolls in, rather than every app's up front.
    val icon by produceState<ImageBitmap?>(null, app.app, iconPx) {
        value = withContext(Dispatchers.IO) { runCatching { icon(context, app.info, iconPx) }.getOrNull() }
    }
    val work = stringResource(R.string.settings_pill_app_work)
    ListItem(
        onClick = onClick,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Box(Modifier.size(ICON)) { icon?.let { Image(it, contentDescription = null, Modifier.size(ICON)) } } },
        supportingContent = if (app.work) { { Text(work) } } else null,
    ) { Text(app.label) }
}

/**
 * Apps the pill's button may open: every launcher activity of the personal and work
 * profiles (never private space, nor a profile whose kind can't be told), by name.
 */
private fun pickableApps(context: Context): List<PickableApp> {
    val launcherApps = context.getSystemService(LauncherApps::class.java)
    val users = context.getSystemService(UserManager::class.java)
    return launcherApps.profiles.flatMap { user ->
        val kind = AppRepository.knownKindOf(launcherApps, user)
        if (kind != ProfileKind.Personal && kind != ProfileKind.Work) return@flatMap emptyList()
        val serial = runCatching { users.getSerialNumberForUser(user) }.getOrDefault(-1L)
        if (serial < 0) return@flatMap emptyList()
        runCatching { launcherApps.getActivityList(null, user) }.getOrDefault(emptyList())
            .filterNot { it.componentName.packageName == context.packageName }
            .map { PickableApp(PillApp(it.componentName, serial), it, it.label.toString(), work = kind == ProfileKind.Work) }
    }
        // The list is keyed by this: a duplicate key would crash the picker.
        .distinctBy { it.app.key }
        .sortedWith(compareBy({ it.label.lowercase() }, { it.work }))
}

/** [app] if it's installed in a personal or work profile here; null otherwise. */
private fun findApp(context: Context, app: PillApp): PickableApp? {
    val user = context.getSystemService(UserManager::class.java).getUserForSerialNumber(app.userSerial) ?: return null
    val launcherApps = context.getSystemService(LauncherApps::class.java)
    // Never a private space app's name or icon, even for an imported serial that is private space here.
    val kind = AppRepository.knownKindOf(launcherApps, user)
    if (kind != ProfileKind.Personal && kind != ProfileKind.Work) return null
    val info = launcherApps.getActivityList(app.component.packageName, user).firstOrNull { it.componentName == app.component } ?: return null
    return PickableApp(app, info, info.label.toString(), work = kind == ProfileKind.Work)
}

/** Badged: a work app's icon has the work badge. */
private fun icon(context: Context, info: LauncherActivityInfo, px: Int): ImageBitmap =
    info.getBadgedIcon(context.resources.displayMetrics.densityDpi).toBitmap(px, px).asImageBitmap()

private val ICON = 40.dp
