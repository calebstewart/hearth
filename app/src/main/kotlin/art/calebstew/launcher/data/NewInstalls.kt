package art.calebstew.launcher.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Telling apps that were just installed apart from everything else that makes an app appear
 * in the list, for *Add app icons to home screen*.
 *
 * Each profile's listed packages are remembered, with when they were listed. An app counts as
 * newly installed when it is listed now but wasn't then, *and* it was first installed after
 * then. Both are needed:
 *  - the first rule alone would also catch an app that is listed again after being disabled,
 *    mid-update or on unmounted storage, or after a listing that failed;
 *  - the second alone would catch an app installed just before a listing that came out
 *    without it.
 * Because the comparison is with the last listing rather than with a callback, installs
 * made while Hearth wasn't running are found when it next lists the apps, and installs
 * into a paused work profile when it is unpaused.
 *
 * A profile seen for the first time (Hearth's first run with this feature, or a new work
 * profile) only records what is there: nothing that was already installed is added.
 */
data class SeenApps(val packages: Set<String>, val listedAt: Long)

/** The outcome of [findNewInstalls]: packages to add, oldest install first, and what to remember. */
data class NewInstalls(val installed: List<String>, val seen: SeenApps)

/**
 * Compare a profile's [listed] packages, listed at [now] (taken before the listing), with
 * what was seen before ([previous], null for a profile not seen yet). [firstInstallTime] is
 * a package's first install time, or null if it can't be read (it is then not added).
 */
fun findNewInstalls(
    previous: SeenApps?,
    listed: Set<String>,
    now: Long,
    firstInstallTime: (String) -> Long?,
): NewInstalls {
    val seen = SeenApps(listed, now)
    if (previous == null) return NewInstalls(emptyList(), seen)
    val installed = (listed - previous.packages)
        .mapNotNull { pkg -> firstInstallTime(pkg)?.takeIf { it >= previous.listedAt }?.let { pkg to it } }
        .sortedWith(compareBy({ it.second }, { it.first }))
        .map { it.first }
    return NewInstalls(installed, seen)
}

/**
 * Whether new installs in a profile of [kind] are tracked, and may go on home: personal and
 * work, as on Pixel, never private space ([mayPlaceOnHome]). A paused profile lists nothing,
 * so it is left as it was until it is unpaused.
 */
fun tracksNewInstalls(kind: ProfileKind, paused: Boolean): Boolean = mayPlaceOnHome(kind) && !paused

/**
 * Which of [apps] (one profile's listed activities) to add to home for the newly [installed]
 * packages, in that order: a package's first activity, unless one of its activities is
 * already placed ([isPlaced]) or none is listed.
 */
fun <T> appsToAdd(installed: List<String>, apps: List<T>, packageOf: (T) -> String, isPlaced: (T) -> Boolean): List<T> {
    val byPackage = apps.groupBy(packageOf)
    return installed.mapNotNull { pkg ->
        val activities = byPackage[pkg].orEmpty()
        activities.firstOrNull()?.takeUnless { activities.any(isPlaced) }
    }
}

/** [SeenApps] per profile (by user serial number), kept across restarts. */
class SeenAppsStore(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences("seen_apps", Context.MODE_PRIVATE)

    fun get(userSerial: Long): SeenApps? {
        val packages = prefs.getStringSet(packagesKey(userSerial), null) ?: return null
        return SeenApps(packages.toSet(), prefs.getLong(listedAtKey(userSerial), 0L))
    }

    fun put(userSerial: Long, seen: SeenApps) = prefs.edit {
        putStringSet(packagesKey(userSerial), seen.packages)
        putLong(listedAtKey(userSerial), seen.listedAt)
    }

    private fun packagesKey(serial: Long) = "packages_$serial"
    private fun listedAtKey(serial: Long) = "listed_at_$serial"
}
