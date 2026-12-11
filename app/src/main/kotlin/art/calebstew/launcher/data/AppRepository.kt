package art.calebstew.launcher.data

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.LauncherUserInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import art.calebstew.launcher.BackgroundFailures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
    /**
     * Archived (Android 15+): the system took the app's code away to save space but kept its data
     * and listing. Launching it asks the system to restore it ([LauncherApps.startMainActivity]
     * starts the unarchival), so it shows and launches like any app.
     */
    val isArchived: Boolean = false,
) {
    val packageName: String get() = key.packageName
    val isMainProfile: Boolean get() = key.user == Process.myUserHandle()

    /** May appear in suggestions and feed the predictor's candidates ([maySuggest]). */
    val isSuggestible: Boolean get() = maySuggest(profile, isMainProfile)
}

/**
 * Apps and the profiles they came from, published together so the drawer never pairs one
 * reload's apps with another's profile states (e.g. an empty Work tab for a frame after
 * pausing, or a private section before its apps arrive).
 */
data class AppsState(
    val apps: List<AppEntry> = emptyList(),
    val profiles: List<ProfileInfo> = emptyList(),
    /** Wall-clock time just before this was listed (0 before the first listing). */
    val listedAt: Long = 0L,
) {
    val work: WorkProfileState
        get() = workProfileState(profiles.filter { it.kind == ProfileKind.Work }.map { it.paused })

    val privateSpace: PrivateSpaceState
        get() = profiles.firstOrNull { it.kind == ProfileKind.Private }
            .let { privateSpaceState(it?.paused, it?.hiddenWhenLocked ?: false) }

    fun profileOf(user: UserHandle): ProfileInfo? = profiles.firstOrNull { it.user == user }
}

/**
 * Live list of every launchable activity across the user's visible profiles (personal, work
 * and, on Android 15+ while Hearth is the default home app, private space), plus the profiles
 * themselves. Apps of a paused work profile or locked private space (quiet mode) are not listed.
 */
class AppRepository(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val launcherApps = appContext.getSystemService(LauncherApps::class.java)
    private val userManager = appContext.getSystemService(UserManager::class.java)

    private val _state = MutableStateFlow(AppsState())
    val state: StateFlow<AppsState> = _state.asStateFlow()

    /** Just the apps, for callers that don't care about profiles. */
    val apps: StateFlow<List<AppEntry>> = _state
        .map { it.apps }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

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
                // Any profile type, including private space being locked and unlocked.
                addAction(Intent.ACTION_PROFILE_ADDED)
                addAction(Intent.ACTION_PROFILE_REMOVED)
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
        listInBackground {
            val now = System.currentTimeMillis()
            val profiles = queryProfiles()
            _state.value = AppsState(query(profiles), profiles, now)
        }
    }

    /**
     * Run [list] off the main thread, one listing at a time. A listing that fails (a system
     * service throwing) is logged and leaves the last state as it was: the next change lists
     * again. It must never crash home, whatever scope it runs in.
     */
    private fun listInBackground(list: () -> Unit) {
        scope.launch(reloadDispatcher) {
            try {
                list()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackgroundFailures.report(TAG, "Can't list apps", e)
            }
        }
    }

    /**
     * Reload if the profiles changed without a broadcast: private space appears once Hearth
     * becomes the default home app (and disappears when it stops being it), and its "hide
     * when locked" setting has no broadcast. Cheap: a few binder calls, no app lists.
     */
    fun refreshProfiles() {
        listInBackground {
            val now = System.currentTimeMillis()
            val profiles = queryProfiles()
            if (profiles != _state.value.profiles) _state.value = AppsState(query(profiles), profiles, now)
        }
    }

    /**
     * Pause ([paused] = true) or unpause [user]'s apps: a work profile, or locking and
     * unlocking private space. Unpausing may first show the system's confirmation or
     * credential prompt. Only the foreground default home app may do this, so it returns false
     * if the request is refused. The profile broadcasts trigger the reload.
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
     * Whether [packageName] is still installed for [user]. An archived app (Android 15+) is:
     * its data and listing are kept, and it comes back when launched, so its icons and
     * widgets must stay. Errors (e.g. a locked profile) count as installed, so placements
     * are never dropped by mistake.
     */
    fun isInstalled(packageName: String, user: UserHandle): Boolean = runCatching {
        launcherApps.getApplicationInfo(packageName, 0, user) != null
    }.getOrElse { it !is PackageManager.NameNotFoundException } || isArchived(packageName, user)

    /**
     * Whether [packageName] is archived for [user] (Android 15+). An archived package isn't
     * installed for the user, so it is only found when asking for uninstalled ones too.
     * (`MATCH_ARCHIVED_PACKAGES` is a `long` flag and LauncherApps only takes `int` ones.)
     * Errors count as archived, as in [isInstalled].
     */
    private fun isArchived(packageName: String, user: UserHandle): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return false
        return runCatching {
            launcherApps.getApplicationInfo(packageName, PackageManager.MATCH_UNINSTALLED_PACKAGES, user)?.isArchived == true
        }.getOrElse { it !is PackageManager.NameNotFoundException }
    }

    /** Whether [info]'s app is archived (Android 15+): listed, but restored when launched. */
    private fun isArchived(info: LauncherActivityInfo): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
            runCatching { info.applicationInfo.isArchived }.getOrDefault(false)

    /**
     * When [app]'s package was first installed in its profile, or null if that can't be read
     * (uninstalled meanwhile, its profile went away, ...). A binder call: not on the main thread.
     */
    fun firstInstallTime(app: AppEntry): Long? = runCatching { app.info.firstInstallTime }
        .onFailure { Log.w(TAG, "Can't read the install time of ${app.packageName}", it) }
        .getOrNull()
        ?.takeIf { it > 0 }

    /**
     * Packages with an install in progress (Play restoring apps on a new phone, say), with
     * their profile, in every profile the launcher can see. Empty if they can't be listed.
     */
    fun installingPackages(): Set<Pair<String, UserHandle>> = runCatching {
        launcherApps.allPackageInstallerSessions.mapNotNullTo(HashSet()) { session ->
            session.appPackageName?.let { it to session.user }
        }
    }.getOrElse {
        Log.w(TAG, "Can't list install sessions", it)
        emptySet()
    }

    fun userSerial(user: UserHandle): Long = userManager.getSerialNumberForUser(user)

    fun userForSerial(serial: Long): UserHandle? = userManager.getUserForSerialNumber(serial)

    /** Serials of the system's profiles of this user, or null if they can't be read. */
    fun profileSerials(): Set<Long>? = runCatching {
        userManager.userProfiles.mapTo(HashSet(), userManager::getSerialNumberForUser).apply { remove(-1L) }
    }.onFailure { Log.w(TAG, "Can't list profiles", it) }.getOrNull()

    /** Whether the system has a user with [serial], or null if that can't be told. */
    fun userExists(serial: Long): Boolean? = runCatching { userManager.getUserForSerialNumber(serial) != null }.getOrNull()

    private fun queryProfiles(): List<ProfileInfo> {
        val me = Process.myUserHandle()
        return launcherApps.profiles.map { user ->
            val paused = userManager.isQuietModeEnabled(user)
            when {
                user == me -> ProfileInfo(user, ProfileKind.Personal, paused)
                // Before Android 15 the profile type isn't available to launchers.
                Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM -> ProfileInfo(user, ProfileKind.Work, paused)
                else -> {
                    val info = runCatching { launcherApps.getLauncherUserInfo(user) }.getOrNull()
                    val kind = profileKind(info?.userType)
                    val hidden = kind == ProfileKind.Private && info != null && isEntryPointHidden(info)
                    ProfileInfo(user, kind, paused, hiddenWhenLocked = hidden, kindKnown = info != null)
                }
            }
        }
    }

    /**
     * [user]'s launchable activities. A profile can become inaccessible between listing it and
     * asking for its apps (e.g. private space once Hearth stops being the default home app);
     * that profile then contributes nothing rather than crashing the reload.
     */
    private fun activities(user: UserHandle): List<LauncherActivityInfo> = try {
        launcherApps.getActivityList(null, user)
    } catch (e: SecurityException) {
        Log.w(TAG, "Can't list apps for $user", e)
        emptyList()
    }

    /** Private space's "Hide private space when it's locked" setting (Android 16+). */
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun isEntryPointHidden(info: LauncherUserInfo): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            info.userConfig.getBoolean(LauncherUserInfo.PRIVATE_SPACE_ENTRYPOINT_HIDDEN, false)

    private fun query(profiles: List<ProfileInfo>): List<AppEntry> {
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        return profiles
            .filterNot { it.paused }
            .flatMap { profile -> activities(profile.user).map { it to profile.kind } }
            .filterNot { (info, _) -> info.componentName.packageName == appContext.packageName }
            .map { (info, kind) -> AppEntry(AppKey(info.componentName, info.user), info.label.toString().trim(), info, kind, isArchived(info)) }
            .sortedWith(compareBy(collator) { it.label })
    }

    companion object {
        private const val TAG = "AppRepository"

        /**
         * Kind of a profile other than our own, from its [type] (null before Android 15, where
         * launchers can't see it, or if the lookup failed). Unknown profiles count as work, as in
         * Launcher3. From 15, managed profiles are work, the private profile is private space, and
         * any other type (e.g. a clone profile) is listed with the personal apps.
         *
         * The private profile is only listed at all while Hearth is the default home app, thanks to
         * the ACCESS_HIDDEN_PROFILES permission (see the manifest).
         */
        private fun profileKind(type: String?): ProfileKind = when (type) {
            UserManager.USER_TYPE_PROFILE_PRIVATE -> ProfileKind.Private
            UserManager.USER_TYPE_PROFILE_MANAGED, null -> ProfileKind.Work
            else -> ProfileKind.Personal
        }

        /**
         * Kind of [user]'s profile, as [queryProfiles] sees it, or null if it can't be told
         * for sure (Android 15+ and its type can't be read: it might be private space).
         */
        fun knownKindOf(launcherApps: LauncherApps, user: UserHandle): ProfileKind? = when {
            user == Process.myUserHandle() -> ProfileKind.Personal
            Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM -> ProfileKind.Work
            else -> runCatching { launcherApps.getLauncherUserInfo(user) }.getOrNull()?.let { profileKind(it.userType) }
        }
    }
}
