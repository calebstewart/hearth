package art.calebstew.launcher.data

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.Collator

/** Identifies one launchable activity in one user profile. */
data class AppKey(val component: ComponentName, val user: UserHandle) {
    val packageName: String get() = component.packageName
}

data class AppEntry(
    val key: AppKey,
    val label: String,
    val info: LauncherActivityInfo,
    val profile: ProfileKind,
) {
    val packageName: String get() = key.packageName
    val isMainProfile: Boolean get() = key.user == Process.myUserHandle()
}

/**
 * Live list of every launchable activity across the user's visible profiles (personal and
 * work), plus the profiles themselves. Apps of a paused (quiet mode) profile are not listed.
 * Private space is deliberately excluded for now; it needs its own locked section.
 */
class AppRepository(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val launcherApps = appContext.getSystemService(LauncherApps::class.java)
    private val userManager = appContext.getSystemService(UserManager::class.java)

    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()

    private val _profiles = MutableStateFlow<List<ProfileInfo>>(emptyList())
    val profiles: StateFlow<List<ProfileInfo>> = _profiles.asStateFlow()

    /** Reloads run one at a time, in order, so a stale result never overwrites a newer one. */
    private val reloadDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = reload()
        override fun onPackageAdded(packageName: String, user: UserHandle) = reload()
        override fun onPackageChanged(packageName: String, user: UserHandle) = reload()
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
        override fun onPackagesSuspended(packageNames: Array<out String>, user: UserHandle) = reload()
        override fun onPackagesUnsuspended(packageNames: Array<out String>, user: UserHandle) = reload()
    }

    /** Profiles added, removed, paused or unpaused. */
    private val profileReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = reload()
    }

    fun start() {
        launcherApps.registerCallback(callback)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
            addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNLOCKED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                addAction(Intent.ACTION_PROFILE_AVAILABLE)
                addAction(Intent.ACTION_PROFILE_UNAVAILABLE)
            }
        }
        // System broadcasts still reach a non-exported receiver.
        ContextCompat.registerReceiver(appContext, profileReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        reload()
    }

    fun stop() {
        launcherApps.unregisterCallback(callback)
        appContext.unregisterReceiver(profileReceiver)
    }

    fun reload() {
        scope.launch(reloadDispatcher) {
            val profiles = queryProfiles()
            _apps.value = query(profiles)
            _profiles.value = profiles
        }
    }

    /**
     * Pause ([paused] = true) or unpause [user]'s apps. Unpausing may first show the system's
     * confirmation or credential prompt. Only the default home app may do this, so it returns
     * false if the request is refused. The profile broadcasts trigger the reload.
     */
    fun setPaused(user: UserHandle, paused: Boolean): Boolean = try {
        userManager.requestQuietModeEnabled(paused, user)
        true
    } catch (e: SecurityException) {
        Log.w(TAG, "Can't change quiet mode; is Hearth the default home app?", e)
        false
    } catch (e: IllegalArgumentException) {
        // Before Android 15 every other profile counts as work (the type isn't visible), but
        // the system only accepts managed profiles here; a clone profile would throw.
        Log.w(TAG, "Can't change quiet mode for $user", e)
        false
    }

    /**
     * Whether [packageName] is still installed for [user]. Errors (e.g. a locked profile)
     * count as installed, so placements are never dropped by mistake.
     */
    fun isInstalled(packageName: String, user: UserHandle): Boolean = runCatching {
        launcherApps.getApplicationInfo(packageName, 0, user) != null
    }.getOrElse { it !is PackageManager.NameNotFoundException }

    fun userSerial(user: UserHandle): Long = userManager.getSerialNumberForUser(user)

    fun userForSerial(serial: Long): UserHandle? = userManager.getUserForSerialNumber(serial)

    private fun queryProfiles(): List<ProfileInfo> {
        val me = Process.myUserHandle()
        return launcherApps.profiles.mapNotNull { user ->
            val kind = if (user == me) ProfileKind.Personal else profileKind(user) ?: return@mapNotNull null
            ProfileInfo(user, kind, paused = userManager.isQuietModeEnabled(user))
        }
    }

    private fun query(profiles: List<ProfileInfo>): List<AppEntry> {
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        return profiles
            .filterNot { it.paused }
            .flatMap { profile -> launcherApps.getActivityList(null, profile.user).map { it to profile.kind } }
            .filterNot { (info, _) -> info.componentName.packageName == appContext.packageName }
            .map { (info, kind) -> AppEntry(AppKey(info.componentName, info.user), info.label.toString().trim(), info, kind) }
            .sortedWith(compareBy(collator) { it.label })
    }

    /**
     * Kind of a profile other than our own, or null to leave it out. Before Android 15 the
     * profile type isn't available to launchers, so every other profile counts as work, as in
     * Launcher3. From 15, managed profiles are work, private space is left out, and any other
     * type (e.g. a clone profile) is listed with the personal apps.
     */
    private fun profileKind(user: UserHandle): ProfileKind? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return ProfileKind.Work
        // Without ACCESS_HIDDEN_PROFILES the private profile is not listed at all, but be
        // defensive in case a future grant (or OEM build) exposes it.
        val type = runCatching { launcherApps.getLauncherUserInfo(user)?.userType }.getOrNull()
        return when (type) {
            UserManager.USER_TYPE_PROFILE_PRIVATE -> null
            UserManager.USER_TYPE_PROFILE_MANAGED, null -> ProfileKind.Work
            else -> ProfileKind.Personal
        }
    }

    private companion object {
        const val TAG = "AppRepository"
    }
}
