package art.calebstew.launcher.safemode

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Process
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.MainActivity
import art.calebstew.launcher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.system.exitProcess

private const val TAG = "SafeMode"

/**
 * Show safe mode in [activity]: [SafeModeScreen], or [SafeModeFallback] if that has itself
 * crashed repeatedly ([CrashGuard.safeModeKeepsCrashing]).
 */
fun showSafeMode(activity: ComponentActivity) {
    if (CrashGuard.safeModeKeepsCrashing(activity)) {
        Log.w(TAG, "safe mode keeps crashing: showing the plain fallback")
        activity.setContentView(SafeModeFallback.view(activity))
    } else {
        activity.setContent { SafeModeScreen(activity) }
    }
}

/**
 * What home shows after repeated start-up crashes ([CrashGuard]). Deliberately plain: fixed
 * dark Material colours, no view model, layout, widgets, At a Glance, settings or icons, just
 * enough to get to an app, recover the layout or switch to another home app.
 */
@Composable
fun SafeModeScreen(activity: Activity) {
    // Dark, to go with home's light system-bar icons.
    MaterialTheme(colorScheme = darkColorScheme()) {
        var showApps by rememberSaveable { mutableStateOf(false) }
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .safeDrawingPadding(),
        ) {
            if (showApps) {
                BackHandler { showApps = false }
                AppList(activity)
            } else {
                Menu(activity, onOpenApps = { showApps = true })
            }
        }
    }
}

private enum class Reset(@StringRes val title: Int, @StringRes val message: Int) {
    HomePages(R.string.safe_mode_reset_pages, R.string.safe_mode_reset_pages_confirm),
    Everything(R.string.safe_mode_reset_all, R.string.safe_mode_reset_all_confirm),
}

@Composable
private fun Menu(activity: Activity, onOpenApps: () -> Unit) {
    var confirm by remember { mutableStateOf<Reset?>(null) }
    // Re-read after each reset or restore.
    var hasBackup by remember { mutableStateOf(SafeModeLayout.hasBackup(activity)) }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.safe_mode_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.safe_mode_explanation), style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onOpenApps, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.safe_mode_open_apps))
        }
        Button(onClick = { tryAgain(activity) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.safe_mode_try_again))
        }
        OutlinedButton(onClick = { confirm = Reset.HomePages }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.safe_mode_reset_pages))
        }
        OutlinedButton(onClick = { confirm = Reset.Everything }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.safe_mode_reset_all))
        }
        if (hasBackup) {
            OutlinedButton(
                onClick = {
                    toast(activity, if (SafeModeLayout.restore(activity)) R.string.safe_mode_restored else R.string.safe_mode_failed)
                    hasBackup = SafeModeLayout.hasBackup(activity)
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.safe_mode_restore))
            }
        }
        OutlinedButton(onClick = { chooseHome(activity) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.safe_mode_choose_home))
        }
        OutlinedButton(onClick = { shareCrash(activity) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.safe_mode_share_crash))
        }
    }

    confirm?.let { reset ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(reset.title)) },
            text = { Text(stringResource(reset.message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    val done = when (reset) {
                        Reset.HomePages -> SafeModeLayout.resetHomePages(activity)
                        Reset.Everything -> SafeModeLayout.resetAll(activity)
                    }
                    toast(activity, if (done) R.string.safe_mode_reset_done else R.string.safe_mode_failed)
                    hasBackup = SafeModeLayout.hasBackup(activity)
                }) { Text(stringResource(R.string.safe_mode_reset)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

private data class SafeApp(val label: String, val component: ComponentName, val user: UserHandle)

/** Launchable apps of every profile the launcher can see, personal first, by name. */
@Composable
private fun AppList(activity: Activity) {
    val context = LocalContext.current
    val apps by produceState<List<SafeApp>?>(null) {
        value = withContext(Dispatchers.IO) { loadApps(context.getSystemService(LauncherApps::class.java)) }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Text(
                stringResource(R.string.safe_mode_open_apps),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(24.dp),
            )
        }
        items(apps.orEmpty()) { app ->
            val other = app.user != Process.myUserHandle()
            Text(
                if (other) stringResource(R.string.safe_mode_app_other_profile, app.label) else app.label,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { launch(activity, app) }
                    .padding(horizontal = 24.dp, vertical = 14.dp),
            )
        }
    }
}

private fun loadApps(launcherApps: LauncherApps): List<SafeApp> {
    val me = Process.myUserHandle()
    val profiles = runCatching { launcherApps.profiles }.getOrDefault(listOf(me)).ifEmpty { listOf(me) }
    return profiles.flatMap { user ->
        runCatching {
            launcherApps.getActivityList(null, user).map { SafeApp(it.label.toString(), it.componentName, user) }
        }.onFailure { Log.w(TAG, "couldn't list the apps of $user", it) }.getOrDefault(emptyList())
    }.sortedWith(compareBy<SafeApp>({ it.user != me }, { it.label.lowercase() }))
}

private fun launch(activity: Activity, app: SafeApp) {
    runCatching {
        activity.getSystemService(LauncherApps::class.java).startMainActivity(app.component, app.user, null, null)
    }.onFailure {
        Log.w(TAG, "launching ${app.component} failed", it)
        toast(activity, R.string.safe_mode_failed)
    }
}

/**
 * Start home normally once, in a new process: one that hasn't loaded anything safe mode
 * may have changed underneath it. If that start crashes too, home is back in safe mode.
 */
internal fun tryAgain(activity: Activity) {
    // Not saved: restarting would only come back here.
    if (!CrashGuard.allowOneTry(activity)) return toast(activity, R.string.safe_mode_failed)
    activity.startActivity(
        Intent(activity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
    )
    activity.finish()
    exitProcess(0)
}

internal fun shareCrash(activity: Activity) {
    val details = CrashGuard.lastCrash(activity) ?: return toast(activity, R.string.safe_mode_no_crash)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, activity.getString(R.string.safe_mode_crash_subject))
        .putExtra(Intent.EXTRA_TEXT, details)
    start(activity, Intent.createChooser(send, activity.getString(R.string.safe_mode_share_crash)))
}

/** The system's default home app setting, or the Settings app if a device doesn't have it. */
internal fun chooseHome(activity: Activity) {
    // Tried rather than resolved first: package visibility can hide the Settings app.
    runCatching { activity.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }.onFailure {
        Log.w(TAG, "no home settings page", it)
        start(activity, Intent(Settings.ACTION_SETTINGS))
    }
}

private fun start(activity: Activity, intent: Intent) {
    runCatching { activity.startActivity(intent) }.onFailure {
        Log.w(TAG, "couldn't start $intent", it)
        toast(activity, R.string.safe_mode_failed)
    }
}

private fun toast(activity: Activity, @StringRes message: Int) =
    Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
