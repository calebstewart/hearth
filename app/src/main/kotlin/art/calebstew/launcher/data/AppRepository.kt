package art.calebstew.launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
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
) {
    val packageName: String get() = key.packageName
    val isMainProfile: Boolean get() = key.user == Process.myUserHandle()
}

/**
 * Live list of every launchable activity across the user's visible profiles (personal and
 * work). Private space is deliberately excluded for now; it needs its own locked section.
 */
class AppRepository(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val launcherApps = appContext.getSystemService(LauncherApps::class.java)
    private val userManager = appContext.getSystemService(UserManager::class.java)

    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = reload()
        override fun onPackageAdded(packageName: String, user: UserHandle) = reload()
        override fun onPackageChanged(packageName: String, user: UserHandle) = reload()
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
        override fun onPackagesSuspended(packageNames: Array<out String>, user: UserHandle) = reload()
        override fun onPackagesUnsuspended(packageNames: Array<out String>, user: UserHandle) = reload()
    }

    fun start() {
        launcherApps.registerCallback(callback)
        reload()
    }

    fun stop() {
        launcherApps.unregisterCallback(callback)
    }

    fun reload() {
        scope.launch(Dispatchers.IO) { _apps.value = query() }
    }

    /**
     * Whether [key]'s package is still installed for its user. Errors (e.g. a locked profile)
     * count as installed, so placements are never dropped by mistake.
     */
    fun isInstalled(key: AppKey): Boolean = runCatching {
        launcherApps.getApplicationInfo(key.packageName, 0, key.user) != null
    }.getOrElse { it !is PackageManager.NameNotFoundException }

    fun userSerial(user: UserHandle): Long = userManager.getSerialNumberForUser(user)

    fun userForSerial(serial: Long): UserHandle? = userManager.getUserForSerialNumber(serial)

    private fun query(): List<AppEntry> {
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        return launcherApps.profiles
            .filterNot(::isPrivateProfile)
            .filterNot(userManager::isQuietModeEnabled)
            .flatMap { user -> launcherApps.getActivityList(null, user) }
            .filterNot { it.componentName.packageName == appContext.packageName }
            .map { AppEntry(AppKey(it.componentName, it.user), it.label.toString().trim(), it) }
            .sortedWith(compareBy(collator) { it.label })
    }

    private fun isPrivateProfile(user: UserHandle): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return false
        // Without ACCESS_HIDDEN_PROFILES the private profile is not listed at all, but be
        // defensive in case a future grant (or OEM build) exposes it.
        return runCatching {
            launcherApps.getLauncherUserInfo(user)?.userType == UserManager.USER_TYPE_PROFILE_PRIVATE
        }.getOrDefault(false)
    }
}
